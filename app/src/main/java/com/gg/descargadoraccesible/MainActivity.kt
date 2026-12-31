package com.gg.descargadoraccesible

import android.app.Activity
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var estado: TextView
    private lateinit var lista: LinearLayout
    private lateinit var campoUrl: EditText

    data class Video(val titulo: String, val url: String, val referer: String)

    private val agente = "Mozilla/5.0 (Linux; Android 14; moto g power 5G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val extensiones = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".m3u8")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        raiz.addView(TextView(this).apply {
            text = "Descargador Accesible, versión 1.2"
            textSize = 24f
        })
        raiz.addView(TextView(this).apply {
            text = "Pega el enlace de una página con videos, por ejemplo una página de Dragon Ball o de películas, o el enlace directo de un video. La aplicación buscará los videos disponibles, también dentro de los reproductores incrustados de la página, y te mostrará botones para reproducir, compartir y descargar cada uno."
            textSize = 17f
        })
        campoUrl = EditText(this).apply {
            hint = "Pega aquí el enlace de la página o del video"
            textSize = 18f
            minHeight = 140
        }
        raiz.addView(campoUrl)
        raiz.addView(Button(this).apply {
            text = "Buscar videos en esta página"
            textSize = 20f
            minHeight = 150
            setOnClickListener { buscarVideos() }
        })
        estado = TextView(this).apply {
            text = "Listo. Pega un enlace y toca Buscar videos."
            textSize = 18f
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        raiz.addView(estado)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(lista)
        setContentView(ScrollView(this).apply { addView(raiz) })
    }

    private fun decir(texto: String) {
        runOnUiThread { estado.text = texto }
    }

    private fun esDirecto(url: String): Boolean {
        val sinQuery = url.substringBefore("?").lowercase()
        return extensiones.any { sinQuery.endsWith(it) }
    }

    private fun buscarVideos() {
        val texto = campoUrl.text.toString().trim()
        if (texto.isEmpty()) { decir("Primero pega un enlace."); return }
        val enlaceEnTexto = Regex("""https?://[^\s"'<>]+""").find(texto)?.value
        var url = enlaceEnTexto ?: texto
        if (!url.startsWith("http")) url = "https://$url"
        decir("Buscando videos, espera un momento.")
        lista.removeAllViews()
        thread {
            try {
                val videos = detectarVideos(url)
                runOnUiThread {
                    if (videos.isEmpty()) {
                        decir("No encontré videos descargables en esa página. Puede que los videos estén protegidos o que la página cargue los videos de otra forma. Prueba con el enlace directo del video.")
                    } else {
                        decir("Encontré ${videos.size} video o videos. Abajo tienes cada uno con sus botones Reproducir, Compartir y Descargar.")
                        videos.forEachIndexed { i, v -> agregarVideo(i + 1, v) }
                    }
                }
            } catch (e: Exception) {
                decir("No pude abrir esa página. Revisa el enlace y tu internet. Error: ${e.message}")
            }
        }
    }

    private fun abrirConexion(url: String, referer: String): HttpURLConnection {
        val con = URL(url).openConnection() as HttpURLConnection
        con.instanceFollowRedirects = false
        con.setRequestProperty("User-Agent", agente)
        con.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,video/mp4,*/*;q=0.8")
        con.setRequestProperty("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
        con.setRequestProperty("Referer", referer)
        con.connectTimeout = 20000
        con.readTimeout = 30000
        return con
    }

    private fun descargarTexto(url: String, referer: String = url): Pair<String, String> {
        var actual = url
        var reintentado = false
        repeat(6) {
            val con = abrirConexion(actual, referer)
            val codigo = con.responseCode
            if (codigo == 403 || codigo == 404) {
                val alt = when {
                    actual.contains("://www.") -> actual.replace("://www.", "://")
                    actual.startsWith("https://") -> actual.replaceFirst("https://", "https://www.")
                    else -> actual
                }
                con.disconnect()
                if (alt != actual && !reintentado) {
                    reintentado = true
                    actual = alt
                } else {
                    throw Exception(if (codigo == 404) "la página no existe o el enlace está incompleto (error 404). Revisa que copiaste el enlace completo" else "la página bloqueó el acceso automático (error 403). Prueba con el enlace directo del video")
                }
            } else if (codigo in 300..399) {
                val destino = con.getHeaderField("Location") ?: return Pair("", actual)
                actual = URL(URL(actual), destino).toString()
                con.disconnect()
            } else if (codigo >= 400) {
                con.disconnect()
                throw Exception("la página respondió con error $codigo")
            } else {
                val tipo = con.contentType ?: ""
                val texto = if (tipo.contains("html") || tipo.contains("text") || tipo.contains("mpegurl")) {
                    con.inputStream.bufferedReader().use { it.readText() }
                } else ""
                con.disconnect()
                return Pair(texto, actual)
            }
        }
        return Pair("", actual)
    }

    private fun detectarVideos(url: String): List<Video> {
        val encontrados = LinkedHashMap<String, Video>()
        if (esDirecto(url)) {
            encontrados[url] = Video("Video directo", url, url)
            return encontrados.values.toList()
        }
        val (html, final) = descargarTexto(url)
        if (html.isEmpty()) {
            encontrados[final] = Video("Video de esta página", final, url)
            return encontrados.values.toList()
        }
        buscarEnHtml(html, final, encontrados, seguirReproductores = true)
        return encontrados.values.toList().take(50)
    }

    private fun buscarEnHtml(htmlCrudo: String, base: String, encontrados: LinkedHashMap<String, Video>, seguirReproductores: Boolean) {
        val html = htmlCrudo.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&")
        val tituloPagina = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), " ")?.trim()?.take(80)?.ifEmpty { "Video" } ?: "Video"

        fun agregar(titulo: String, enlace: String) {
            val limpio = enlace.trim()
            if (limpio.isNotEmpty() && !encontrados.containsKey(limpio)) {
                encontrados[limpio] = Video(titulo, limpio, base)
            }
        }
        fun absoluto(enlace: String): String =
            try { URL(URL(base), enlace).toString() } catch (e: Exception) { enlace }

        val patronArchivo = Regex("""(?i)https?://[^\s"'<>\\]+?\.(?:mp4|webm|mkv|mov|m4v|m3u8)(?:\?[^\s"'<>\\]*)?""")
        patronArchivo.findAll(html).forEach { agregar(tituloPagina, it.value) }

        val patronSrc = Regex("""(?is)<(?:video|source)[^>]+(?:src|data-src)=["']([^"']+)["']""")
        patronSrc.findAll(html).forEach { agregar(tituloPagina, absoluto(it.groupValues[1])) }

        val patronOg = Regex("""(?is)<meta[^>]+(?:property|name)=["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["'][^>]+content=["']([^"']+)["']""")
        patronOg.findAll(html).forEach { agregar(tituloPagina, absoluto(it.groupValues[1])) }
        val patronOg2 = Regex("""(?is)<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["']""")
        patronOg2.findAll(html).forEach { agregar(tituloPagina, absoluto(it.groupValues[1])) }

        val patronPlataforma = Regex("""(?i)https?://(?:www\.)?(?:youtube\.com/watch\?v=[\w-]+|youtu\.be/[\w-]+|facebook\.com/[^"'\s]+/videos/\d+|fb\.watch/[\w-]+|instagram\.com/(?:reel|p)/[\w-]+|tiktok\.com/@[^"'\s]+/video/\d+)""")
        patronPlataforma.findAll(html).forEach { agregar("Video de plataforma en $tituloPagina", it.value) }

        val patronEnlace = Regex("""(?is)<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""")
        patronEnlace.findAll(html).forEach { m ->
            val href = m.groupValues[1]
            val texto = m.groupValues[2].replace(Regex("<[^>]+>"), " ").trim().take(80)
            if (esDirecto(href)) {
                agregar(if (texto.isEmpty()) tituloPagina else texto, absoluto(href))
            }
        }

        if (seguirReproductores) {
            val patronIframe = Regex("""(?is)<iframe[^>]+(?:src|data-src)=["']([^"']+)["']""")
            val reproductores = patronIframe.findAll(html)
                .map { absoluto(it.groupValues[1]) }
                .filter { it.startsWith("http") }
                .distinct()
                .take(6)
                .toList()
            for (reproductor in reproductores) {
                try {
                    val (htmlReproductor, finalReproductor) = descargarTexto(reproductor, base)
                    if (htmlReproductor.isNotEmpty()) {
                        buscarEnHtml(htmlReproductor, finalReproductor, encontrados, seguirReproductores = false)
                    }
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun agregarVideo(numero: Int, video: Video) {
        val nombre = "Video $numero: ${video.titulo}"
        lista.addView(TextView(this).apply {
            text = nombre
            textSize = 19f
            setPadding(0, 28, 0, 8)
        })
        lista.addView(Button(this).apply {
            text = "Reproducir $nombre"
            textSize = 19f
            minHeight = 130
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(video.url)))
                } catch (e: Exception) {
                    decir("No pude abrir el reproductor para este video.")
                }
            }
        })
        lista.addView(Button(this).apply {
            text = "Compartir $nombre"
            textSize = 19f
            minHeight = 130
            setOnClickListener {
                val enviar = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, video.url)
                }
                startActivity(Intent.createChooser(enviar, "Compartir video"))
            }
        })
        lista.addView(Button(this).apply {
            text = "Descargar $nombre"
            textSize = 19f
            minHeight = 130
            setOnClickListener { descargarVideo(video) }
        })
    }

    private fun descargarVideo(video: Video) {
        val sinQuery = video.url.substringBefore("?").lowercase()
        when {
            sinQuery.endsWith(".m3u8") -> thread { descargarLista(video) }
            esDirecto(video.url) -> descargarArchivo(video)
            else -> decir("Este video es de una plataforma como YouTube o Facebook y no se puede descargar directo desde aquí. Sí puedes reproducirlo y compartirlo con sus botones.")
        }
    }

    private fun descargarArchivo(video: Video) {
        try {
            val nombreArchivo = video.url.substringBefore("?").substringAfterLast("/")
                .ifEmpty { "video.mp4" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val carpeta = "Videos descargados de Descargador Accesible"
            val pedido = DownloadManager.Request(Uri.parse(video.url)).apply {
                setTitle(nombreArchivo)
                setDescription("Descargando con Descargador Accesible")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "$carpeta/$nombreArchivo")
                addRequestHeader("User-Agent", agente)
                addRequestHeader("Referer", video.referer)
                addRequestHeader("Accept", "video/mp4,video/*,*/*")
            }
            val gestor = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            gestor.enqueue(pedido)
            decir("Descarga iniciada. El video se guardará en Descargas, en la carpeta Videos descargados de Descargador Accesible. Te llegará una notificación cuando termine.")
        } catch (e: Exception) {
            decir("No pude iniciar la descarga. Error: ${e.message}")
        }
    }

    private fun descargarLista(video: Video) {
        try {
            decir("Descargando el video por pedazos, espera. Te avisaré el avance.")
            var listaUrl = video.url
            var contenido = descargarTexto(listaUrl, video.referer).first
            if (contenido.isEmpty()) throw Exception("la lista del video llegó vacía")
            if (contenido.contains("#EXT-X-STREAM-INF")) {
                var mejorCalidad = -1L
                var mejorVariante: String? = null
                val lineas = contenido.lines()
                for (i in lineas.indices) {
                    val linea = lineas[i].trim()
                    if (linea.startsWith("#EXT-X-STREAM-INF")) {
                        val calidad = Regex("BANDWIDTH=(\\d+)").find(linea)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val variante = lineas.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                        if (variante != null && calidad >= mejorCalidad) {
                            mejorCalidad = calidad
                            mejorVariante = variante
                        }
                    }
                }
                val variante = mejorVariante ?: throw Exception("la lista del video no trae calidades")
                listaUrl = URL(URL(listaUrl), variante).toString()
                contenido = descargarTexto(listaUrl, video.referer).first
            }
            if (contenido.contains("#EXT-X-KEY") && !contenido.contains("METHOD=NONE")) {
                decir("Este video está protegido con clave y no se puede descargar. Sí puedes reproducirlo con su botón.")
                return
            }
            val pedazos = contenido.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { URL(URL(listaUrl), it).toString() }
            if (pedazos.isEmpty()) throw Exception("la lista del video no trae pedazos")

            val nombreBase = video.titulo.replace(Regex("[^A-Za-z0-9 _-]"), " ")
                .trim().replace(Regex("\\s+"), "_").take(60).ifEmpty { "video" }
            val nombreArchivo = nombreBase + "-" + (System.currentTimeMillis() % 100000) + ".ts"
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nombreArchivo)
                put(MediaStore.Downloads.MIME_TYPE, "video/mp2t")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Videos descargados de Descargador Accesible")
            }
            val destino = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
                ?: throw Exception("no pude crear el archivo en Descargas")
            val salida = contentResolver.openOutputStream(destino)
                ?: throw Exception("no pude abrir el archivo en Descargas")
            salida.use { flujo ->
                pedazos.forEachIndexed { i, pedazo ->
                    var intento = 0
                    while (true) {
                        try {
                            val con = abrirConexion(pedazo, video.referer)
                            con.instanceFollowRedirects = true
                            if (con.responseCode >= 400) {
                                val codigo = con.responseCode
                                con.disconnect()
                                throw Exception("un pedazo del video respondió error $codigo")
                            }
                            con.inputStream.use { entrada -> entrada.copyTo(flujo, 65536) }
                            con.disconnect()
                            break
                        } catch (e: Exception) {
                            intento++
                            if (intento >= 2) throw e
                        }
                    }
                    if ((i + 1) % 20 == 0 || i + 1 == pedazos.size) {
                        decir("Descargando: van ${i + 1} de ${pedazos.size} pedazos.")
                    }
                }
            }
            decir("Descarga terminada. El video quedó en Descargas, en la carpeta Videos descargados de Descargador Accesible, con el nombre $nombreArchivo. Si tu reproductor no lo abre, prueba con VLC, que sí abre este tipo de archivo.")
        } catch (e: Exception) {
            decir("No pude descargar este video. Error: ${e.message}. Sí puedes reproducirlo con su botón.")
        }
    }
}
