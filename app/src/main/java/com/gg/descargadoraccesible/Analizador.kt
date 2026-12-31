package com.gg.descargadoraccesible

import java.net.URL
import java.net.URLEncoder

enum class Tipo { ARCHIVO, LISTA, PLATAFORMA }
data class Video(val titulo: String, val url: String, val referer: String, val tipo: Tipo)
class Pedazo(val url: String, val desde: Long = -1, val largo: Long = -1)
class Lista(val pedazos: List<Pedazo>, val mp4: Boolean, val enVivo: Boolean, val protegida: Boolean)

/** Lectura de enlaces, páginas y listas HLS. No depende de Android. */
object Analizador {
    private val extVideo = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v")
    private val noEsVideo = listOf(".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".mp3", ".m4a", ".ogg", ".wav", ".aac", ".vtt", ".srt")
    private val plataforma = Regex("""(?i)^https?://(?:[\w-]+\.)?(?:youtube\.com/(?:watch\?|shorts/|embed/|live/)|youtube-nocookie\.com/embed/|youtu\.be/[\w-]|vimeo\.com/(?:video/)?\d|dailymotion\.com/(?:video|embed)/|facebook\.com/(?:plugins/video|watch[/?]|reel/|[^\s"']+/videos/)|fb\.watch/|instagram\.com/(?:reel|p)/|tiktok\.com/(?:@[^\s/]+/video/|embed/))""")
    private val publicidad = Regex("(?i)googletagmanager|doubleclick|googlesyndication|google\\.com/recaptcha")
    private val etiqueta = Regex("""(?i)<(a|video|source|iframe|meta|base)\b((?:[^>"']++|"[^"]*"|'[^']*')*+)>""")
    private val atributo = Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val nombradas = mapOf("amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39, "nbsp" to 32,
        "aacute" to 225, "eacute" to 233, "iacute" to 237, "oacute" to 243, "uacute" to 250, "ntilde" to 241,
        "Aacute" to 193, "Eacute" to 201, "Iacute" to 205, "Oacute" to 211, "Uacute" to 218, "Ntilde" to 209,
        "uuml" to 252, "iquest" to 191, "iexcl" to 161, "ndash" to 8211, "mdash" to 8212, "hellip" to 8230)

    private fun sinExtra(url: String) = url.substringBefore('#').substringBefore('?').lowercase()

    fun tipoDe(url: String): Tipo? {
        val ruta = sinExtra(url)
        return when {
            ruta.endsWith(".m3u8") -> Tipo.LISTA
            extVideo.any { ruta.endsWith(it) } -> Tipo.ARCHIVO
            plataforma.containsMatchIn(url) -> Tipo.PLATAFORMA
            else -> null
        }
    }

    /** Los encabezados HTTP no admiten acentos ni espacios. */
    private fun ascii(url: String) = Regex("[^\\x21-\\x7E]+").replace(url) {
        URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")
    }

    fun enlaceDe(texto: String): String? {
        val hallado = Regex("""(?i)https?://[^\s"'<>]+""").find(texto)?.value
            ?: texto.split(Regex("\\s+")).firstOrNull {
                Regex("""(?i)[\w-]+(\.[\w-]+)*\.[a-z]{2,}([/?#]\S*)?""").matches(it)
            }?.let { "https://$it" }
            ?: return null
        val limpio = hallado.trimEnd('.', ',', ';', ':', '!', ']')
        return ascii(limpio.substringBefore("://").lowercase() + "://" + limpio.substringAfter("://"))
    }

    fun absoluto(base: String, enlace: String?): String? {
        if (enlace.isNullOrBlank()) return null
        return try {
            ascii(URL(URL(base), enlace.trim()).toString())
                .takeIf { it.startsWith("http://") || it.startsWith("https://") }
        } catch (e: Exception) { null }
    }

    private fun entidades(s: String): String = Regex("&(#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);").replace(s) { m ->
        val e = m.groupValues[1]
        val n = when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)
            e.startsWith("#") -> e.drop(1).toIntOrNull()
            else -> nombradas[e]
        }
        if (n != null && Character.isValidCodePoint(n)) String(Character.toChars(n)) else m.value
    }

    private fun limpiar(s: String) = entidades(s.replace(Regex("<[^>]+>"), " "))
        .replace(Regex("[\\s\\u00A0]+"), " ").trim().take(80)

    fun tituloDe(html: String) =
        limpiar(Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1).orEmpty()).ifEmpty { "Video" }

    private fun canonica(url: String): String {
        val id = Regex("""(?:youtube(?:-nocookie)?\.com/(?:watch\?(?:[^#]*&)?v=|embed/|shorts/|live/)|youtu\.be/)([\w-]{11})""")
            .find(url)?.groupValues?.get(1)
        return if (id == null || id == "videoseries") url else "https://www.youtube.com/watch?v=$id"
    }

    /** Agrega los videos de la página y devuelve los reproductores incrustados. */
    fun analizar(crudo: String, pagina: String, general: String, encontrados: LinkedHashMap<String, Video>): List<String> {
        val html = crudo.replace("\\/", "/").replace("\\u002F", "/", ignoreCase = true).replace("\\u0026", "&")
        var base = pagina
        val reproductores = LinkedHashSet<String>()

        fun agregar(enlace: String?, nombre: String = general, respaldo: Tipo? = null) {
            if (enlace == null) return
            val tipo = tipoDe(enlace) ?: respaldo ?: return
            val url = if (tipo == Tipo.PLATAFORMA) canonica(enlace) else enlace
            val previo = encontrados[url]
            if (previo == null) encontrados[url] = Video(nombre, url, pagina, tipo)
            else if (previo.titulo == general && nombre != general) encontrados[url] = previo.copy(titulo = nombre)
        }

        for (m in etiqueta.findAll(html)) {
            val a = atributo.findAll(m.groupValues[2]).associate { x ->
                x.groupValues[1].lowercase() to entidades(x.groupValues.drop(2).firstOrNull { it.isNotEmpty() } ?: "")
            }
            val fuentes = listOf("data-src", "data-lazy-src", "src").mapNotNull { absoluto(base, a[it]) }
            when (m.groupValues[1].lowercase()) {
                "base" -> base = absoluto(pagina, a["href"]) ?: base
                "a" -> {
                    val inicio = m.range.last + 1
                    val fin = html.indexOf("</a", inicio, ignoreCase = true)
                    val texto = if (fin < 0) "" else limpiar(html.substring(inicio, minOf(fin, inicio + 600)))
                    agregar(absoluto(base, a["href"]), texto.ifEmpty { general })
                }
                "video", "source" -> {
                    val mime = a["type"].orEmpty().lowercase()
                    val esLista = "mpegurl" in mime
                    if (esLista || !(mime.startsWith("audio/") || mime.startsWith("image/"))) {
                        fuentes.filter { u -> noEsVideo.none { sinExtra(u).endsWith(it) } }
                            .forEach { agregar(it, respaldo = if (esLista) Tipo.LISTA else Tipo.ARCHIVO) }
                    }
                }
                "iframe" -> for (u in fuentes.take(1)) {
                    if (tipoDe(u) != null) agregar(u)
                    else if (!publicidad.containsMatchIn(u)) reproductores.add(u)
                }
                "meta" -> {
                    val clave = (a["property"] ?: a["name"]).orEmpty().lowercase()
                    val enlace = absoluto(base, a["content"])
                    if (clave == "twitter:player:stream") agregar(enlace, respaldo = Tipo.ARCHIVO)
                    else if (clave in listOf("og:video", "og:video:url", "og:video:secure_url")) agregar(enlace, respaldo = Tipo.PLATAFORMA)
                }
            }
        }
        Regex("""(?i)https?://[^\s"'<>\\`|]+""").findAll(entidades(html)).forEach { m ->
            m.value.split(Regex(",(?=https?://)")).forEach { agregar(it.trimEnd(',', ';', ')', ']', '}', '.')) }
        }
        return reproductores.toList()
    }

    private fun campo(linea: String, nombre: String): String? =
        Regex("[,:]$nombre=(\"[^\"]*\"|[^,]*)").find(linea)?.groupValues?.get(1)?.trim('"')

    private fun lineas(texto: String) = texto.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun mejorVariante(texto: String, base: String): String {
        val todas = lineas(texto)
        val audios = todas.filter { it.startsWith("#EXT-X-MEDIA:") && campo(it, "TYPE") == "AUDIO" }
        val variantes = todas.indices.filter { todas[it].startsWith("#EXT-X-STREAM-INF") }.mapNotNull { i ->
            todas.drop(i + 1).firstOrNull { !it.startsWith("#") }?.let { todas[i] to it }
        }
        require(variantes.isNotEmpty()) { "la lista no trae calidades" }
        val conSonido = variantes.filter { (info, _) ->
            val grupo = campo(info, "AUDIO")
            val delGrupo = audios.filter { campo(it, "GROUP-ID") == grupo }
            delGrupo.isEmpty() || delGrupo.any { campo(it, "URI") == null }
        }
        val mejor = conSonido.maxByOrNull { campo(it.first, "BANDWIDTH")?.toLongOrNull() ?: 0L }
            ?: throw IllegalStateException("trae el audio aparte y quedaría sin sonido")
        return absoluto(base, mejor.second) ?: throw IllegalStateException("la lista trae un enlace no válido")
    }

    fun leerLista(texto: String, base: String): Lista {
        val pedazos = mutableListOf<Pedazo>()
        val finAnterior = HashMap<String, Long>()
        var rango: String? = null
        var mapa = ""
        var mp4 = false
        var protegida = false

        fun agregar(uri: String?, r: String?) {
            val url = absoluto(base, uri) ?: throw IllegalStateException("la lista trae un enlace no válido")
            if (r == null) { pedazos.add(Pedazo(url)); return }
            val largo = r.substringBefore('@').trim().toLong()
            val desde = if ('@' in r) r.substringAfter('@').trim().toLong() else finAnterior[url] ?: 0L
            finAnterior[url] = desde + largo
            pedazos.add(Pedazo(url, desde, largo))
        }

        for (l in lineas(texto)) {
            when {
                l.startsWith("#EXT-X-KEY:") -> if (campo(l, "METHOD") != "NONE") protegida = true
                l.startsWith("#EXT-X-MAP:") -> {
                    mp4 = true
                    if (l != mapa) { mapa = l; agregar(campo(l, "URI"), campo(l, "BYTERANGE")) }
                }
                l.startsWith("#EXT-X-BYTERANGE:") -> rango = l.substringAfter(':')
                !l.startsWith("#") -> { agregar(l, rango); rango = null }
            }
        }
        val enVivo = "#EXT-X-ENDLIST" !in texto && "PLAYLIST-TYPE:VOD" !in texto
        return Lista(pedazos, mp4 || pedazos.any { sinExtra(it.url).endsWith(".m4s") }, enVivo, protegida)
    }
}
