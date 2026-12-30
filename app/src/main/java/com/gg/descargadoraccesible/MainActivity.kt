package com.gg.descargadoraccesible

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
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

    data class Video(val titulo: String, val url: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        val titulo = TextView(this).apply {
            text = "Descargador Accesible, versión 1.0"
            textSize = 24f
        }
        raiz.addView(titulo)
        val ayuda = TextView(this).apply {
            text = "Pega el enlace de una página con videos, por ejemplo una página de Dragon Ball o de películas, o el enlace directo de un video. La aplicación buscará los videos disponibles y te mostrará botones para reproducir, compartir y descargar cada uno."
            textSize = 17f
        }
        raiz.addView(ayuda)
        campoUrl = EditText(this).apply {
            hint = "Pega aquí el enlace de la página o del video"
            textSize = 18f
            minHeight = 140
        }
        raiz.addView(campoUrl)
        val buscar = Button(this).apply {
            text = "Buscar videos en esta página"
            textSize = 20f
            minHeight = 150
            setOnClickListener { buscarVideos() }
        }
        raiz.addView(buscar)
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

    private fun buscarVideos() {
        var url = campoUrl.text.toString().trim()
        if (url.isEmpty()) { decir("Primero pega un enlace."); return }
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

    private fun descargarTexto(url: String): Pair<String, String> {
        var actual = url
        repeat(6) {
            val con = URL(actual).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            con.connectTimeout = 20000
            con.readTimeout = 30000
            val codigo = con.responseCode
            if (codigo in 300..399) {
                val destino = con.getHeaderField("Location") ?: return Pair("", actual)
                actual = URL(URL(actual), destino).toString()
                con.disconnect()
            } else {
                val tipo = con.contentType ?: ""
                val texto = if (tipo.contains("html") || tipo.contains("text")) {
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
        val extensiones = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v")
        fun agregar(titulo: String, enlace: String) {
            val limpio = enlace.replace("&amp;", "&").trim()
            if (limpio.isNotEmpty() && !encontrados.containsKey(limpio)) {
                encontrados[limpio] = Video(titulo, limpio)
            }
        }
        // Si el enlace ya es un video directo
        val sinQuery = url.substringBefore("?").lowercase()
        if (extensiones.any { sinQuery.endsWith(it) }) {
            agregar("Video directo", url)
            return encontrados.values.toList()
        }
        val (html, final) = descargarTexto(url)
        if (html.isEmpty()) {
            // Puede ser un enlace de plataforma; se ofrece tal cual
            agregar("Video de esta página", final)
            return encontrados.values.toList()
        }
        val tituloPagina = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.trim()?.take(80) ?: "Video"
        // Videos directos en el HTML
        val patronArchivo = Regex("""(?i)https?://[^\s"'<>]+?\.(?:mp4|webm|mkv|mov|m4v)(?:\?[^\s"'<>]*)?""")
        patronArchivo.findAll(html).forEach { agregar(tituloPagina, it.value) }
        // Etiquetas video y source con rutas relativas
        val patronSrc = Regex("""(?is)<(?:video|source)[^>]+src=["']([^"']+)["']""")
        patronSrc.findAll(html).forEach {
            val abs = URL(URL(final), it.groupValues[1]).toString()
            agregar(tituloPagina, abs)
        }
        // Enlaces a videos de plataformas conocidos dentro de la página
        val patronPlataforma = Regex("""(?i)https?://(?:www\.)?(?:youtube\.com/watch\?v=[\w-]+|youtu\.be/[\w-]+|facebook\.com/[^"'\s]+/videos/\d+|fb\.watch/[\w-]+|instagram\.com/(?:reel|p)/[\w-]+|tiktok\.com/@[^"'\s]+/video/\d+)""")
        patronPlataforma.findAll(html).forEach { agregar("Video de plataforma en $tituloPagina", it.value) }
        // Enlaces normales de la página que llevan a videos o episodios
        val patronEnlace = Regex("""(?is)<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""")
        patronEnlace.findAll(html).forEach { m ->
            val href = m.groupValues[1]
            val texto = m.groupValues[2].replace(Regex("<[^>]+>"), " ").trim().take(80)
            val bajo = href.lowercase()
            if (extensiones.any { bajo.substringBefore("?").endsWith(it) }) {
                agregar(if (texto.isEmpty()) tituloPagina else texto, URL(URL(final), href).toString())
            }
        }
        return encontrados.values.toList().take(50)
    }

    private fun agregarVideo(numero: Int, video: Video) {
        val nombre = "Video $numero: ${video.titulo}"
        val etiqueta = TextView(this).apply {
            text = nombre
            textSize = 19f
            setPadding(0, 28, 0, 8)
        }
        lista.addView(etiqueta)
        val reproducir = Button(this).apply {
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
        }
        lista.addView(reproducir)
        val compartir = Button(this).apply {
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
        }
        lista.addView(compartir)
        val descargar = Button(this).apply {
            text = "Descargar $nombre"
            textSize = 19f
            minHeight = 130
            setOnClickListener { descargarVideo(video) }
        }
        lista.addView(descargar)
    }

    private fun descargarVideo(video: Video) {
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
                addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            }
            val gestor = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            gestor.enqueue(pedido)
            decir("Descarga iniciada. El video se guardará en Descargas, en la carpeta Videos descargados de Descargador Accesible. Te llegará una notificación cuando termine.")
        } catch (e: Exception) {
            decir("No pude iniciar la descarga. Error: ${e.message}")
        }
    }
}
