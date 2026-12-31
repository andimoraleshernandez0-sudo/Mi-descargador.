package com.gg.descargadoraccesible

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

data class Respuesta(val texto: String, val url: String, val tipo: String)

class ErrorHttp(val codigo: Int) : IOException(
    when (codigo) {
        404 -> "la página no existe o el enlace está incompleto (error 404)"
        403 -> "el sitio bloqueó el acceso automático (error 403)"
        else -> "el sitio respondió con error $codigo"
    }
)

/** Conexiones de red y búsqueda de videos. */
object Buscador {
    const val AGENTE = "Mozilla/5.0 (Linux; Android 14; moto g power 5G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** Sigue las redirecciones a mano, también de http a https. */
    fun abrir(url: String, referer: String, rango: String? = null): HttpURLConnection {
        var actual = url
        repeat(8) {
            val con = URL(actual).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.setRequestProperty("User-Agent", AGENTE)
            con.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,video/mp4,*/*;q=0.8")
            con.setRequestProperty("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
            con.setRequestProperty("Referer", referer)
            if (rango != null) con.setRequestProperty("Range", rango)
            con.connectTimeout = 20000
            con.readTimeout = 30000
            val codigo = con.responseCode
            if (codigo < 300) return con
            val destino = con.getHeaderField("Location")
            con.disconnect()
            if (codigo >= 400 || destino == null) throw ErrorHttp(codigo)
            actual = URL(URL(actual), destino).toString()
        }
        throw IOException("la página redirige demasiadas veces")
    }

    fun texto(url: String, referer: String, siempre: Boolean = false): Respuesta {
        val con = try {
            abrir(url, referer)
        } catch (e: ErrorHttp) {
            if (e.codigo != 403 && e.codigo != 404) throw e
            val otra = if ("://www." in url) url.replaceFirst("://www.", "://") else url.replaceFirst("://", "://www.")
            try { abrir(otra, referer) } catch (e2: IOException) { throw e }
        }
        try {
            val tipo = con.contentType.orEmpty().lowercase()
            val leer = siempre || tipo.isEmpty() || listOf("text", "html", "xml", "mpegurl").any { it in tipo } ||
                Analizador.tipoDe(con.url.toString()) == Tipo.LISTA
            val juego = Regex("charset=\"?([\\w-]+)").find(tipo)?.groupValues?.get(1) ?: "UTF-8"
            val charset = runCatching { Charset.forName(juego) }.getOrDefault(Charsets.UTF_8)
            val contenido = StringBuilder()
            if (leer) {
                val trozo = CharArray(16384)
                con.inputStream.reader(charset).use { lector ->
                    while (contenido.length < 6_000_000) {
                        val n = lector.read(trozo)
                        if (n < 0) break
                        contenido.append(trozo, 0, n)
                    }
                }
            }
            return Respuesta(contenido.toString().removePrefix("\uFEFF"), con.url.toString(), tipo)
        } finally {
            con.disconnect()
        }
    }

    private fun tipoDeRespuesta(r: Respuesta): Tipo? = when {
        "mpegurl" in r.tipo || r.texto.startsWith("#EXTM3U") -> Tipo.LISTA
        r.tipo.startsWith("video/") || "octet-stream" in r.tipo -> Tipo.ARCHIVO
        else -> null
    }

    fun detectar(url: String): List<Video> {
        Analizador.tipoDe(url)?.let {
            val nombre = if (it == Tipo.PLATAFORMA) "Video de plataforma" else "Video directo"
            return listOf(Video(nombre, url, url, it))
        }
        val pagina = texto(url, url)
        tipoDeRespuesta(pagina)?.let { return listOf(Video("Video del enlace", pagina.url, url, it)) }
        val encontrados = LinkedHashMap<String, Video>()
        val titulo = Analizador.tituloDe(pagina.texto)
        val reproductores = Analizador.analizar(pagina.texto, pagina.url, titulo, encontrados)
        for (reproductor in reproductores.take(8)) {
            try {
                val r = texto(reproductor, pagina.url)
                val tipo = tipoDeRespuesta(r)
                if (tipo != null) encontrados.getOrPut(r.url) { Video(titulo, r.url, pagina.url, tipo) }
                else Analizador.analizar(r.texto, r.url, titulo, encontrados)
            } catch (e: Exception) {
                // Un reproductor que falla no debe detener la búsqueda en los demás.
            }
        }
        return encontrados.values.take(50)
    }
}
