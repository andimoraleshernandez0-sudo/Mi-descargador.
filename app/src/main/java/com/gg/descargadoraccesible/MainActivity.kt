package com.gg.descargadoraccesible

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.net.CookieHandler
import java.net.CookieManager
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var estado: TextView
    private lateinit var lista: LinearLayout
    private lateinit var campoUrl: EditText
    private var busqueda = 0
    private val enCurso = HashSet<String>()
    private val carpeta = "Videos descargados de Descargador Accesible"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieHandler.setDefault(CookieManager())
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        raiz.addView(TextView(this).apply {
            text = "Descargador Accesible, versión 1.3"
            textSize = 24f
        })
        raiz.addView(TextView(this).apply {
            text = "Pega el enlace de una página con videos, por ejemplo una página de Dragon Ball o de películas, o el enlace directo de un video. La aplicación buscará los videos disponibles, también dentro de los reproductores incrustados de la página, y te mostrará botones para reproducir, compartir y descargar cada uno."
            textSize = 17f
        })
        campoUrl = EditText(this).apply {
            hint = "Pega aquí el enlace de la página o del video"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textSize = 18f
            minHeight = 140
        }
        raiz.addView(campoUrl)
        raiz.addView(boton("Buscar videos en esta página", 20f) { buscarVideos() })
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

    private fun boton(etiqueta: String, tamano: Float = 19f, accion: () -> Unit) = Button(this).apply {
        text = etiqueta
        textSize = tamano
        minHeight = 140
        setOnClickListener { accion() }
    }

    private fun decir(texto: String) {
        runOnUiThread { estado.text = texto }
    }

    private fun explicar(e: Throwable) = when (e) {
        is UnknownHostException -> "no encontré ese sitio; revisa el enlace y tu internet"
        is SocketTimeoutException -> "el sitio tardó demasiado en responder"
        is SSLException -> "falló la conexión segura con el sitio"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun buscarVideos() {
        val url = Analizador.enlaceDe(campoUrl.text.toString().trim())
            ?: return decir("Primero pega un enlace completo.")
        val actual = ++busqueda
        decir("Buscando videos, espera un momento.")
        lista.removeAllViews()
        thread {
            val resultado = runCatching { Buscador.detectar(url) }
            runOnUiThread {
                // Si ya empezó otra búsqueda, este resultado es viejo.
                if (actual != busqueda || isDestroyed) return@runOnUiThread
                resultado.onSuccess { videos ->
                    if (videos.isEmpty()) {
                        decir("No encontré videos descargables en esa página. Puede que los videos estén protegidos o que la página cargue los videos de otra forma. Prueba con el enlace directo del video.")
                    } else {
                        val cuantos = if (videos.size == 1) "1 video" else "${videos.size} videos"
                        decir("Encontré $cuantos. Abajo tienes cada uno con sus botones Reproducir, Compartir y Descargar.")
                        videos.forEachIndexed { i, v -> agregarVideo(i + 1, v) }
                    }
                }.onFailure { decir("No pude abrir esa página: ${explicar(it)}.") }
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
        lista.addView(boton("Reproducir $nombre") { reproducir(video) })
        lista.addView(boton("Compartir $nombre") {
            val enviar = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, video.url)
            }
            startActivity(Intent.createChooser(enviar, "Compartir video"))
        })
        lista.addView(boton("Descargar $nombre") { descargarVideo(video) })
    }

    private fun reproducir(video: Video) {
        val uri = Uri.parse(video.url)
        val mime = when (video.tipo) {
            Tipo.ARCHIVO -> "video/*"
            Tipo.LISTA -> "application/x-mpegURL"
            Tipo.PLATAFORMA -> null
        }
        try {
            try {
                val ver = Intent(Intent.ACTION_VIEW)
                if (mime == null) ver.data = uri else ver.setDataAndType(uri, mime)
                startActivity(ver)
            } catch (e: ActivityNotFoundException) {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        } catch (e: Exception) {
            decir("No pude abrir el reproductor para este video.")
        }
    }

    private fun descargarVideo(video: Video) {
        when (video.tipo) {
            Tipo.ARCHIVO -> descargarArchivo(video)
            Tipo.LISTA -> {
                if (!enCurso.add(video.url)) return decir("Ese video ya se está descargando.")
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                thread {
                    descargarLista(video)
                    runOnUiThread {
                        enCurso.remove(video.url)
                        if (enCurso.isEmpty()) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
            Tipo.PLATAFORMA -> decir("Este video es de una plataforma como YouTube o de un reproductor web y no se puede descargar directo desde aquí. Sí puedes reproducirlo y compartirlo con sus botones.")
        }
    }

    private fun limpiarNombre(texto: String) = texto.replace(Regex("[^\\p{L}\\p{M}\\p{N}-]+"), "_")
        .trim('_').take(60).ifEmpty { "video" }

    private fun descargarArchivo(video: Video) {
        try {
            val original = Uri.parse(video.url).lastPathSegment.orEmpty()
            val ext = listOf("mp4", "webm", "mkv", "mov", "m4v").firstOrNull { original.lowercase().endsWith(".$it") }
            val base = if (ext != null) original.dropLast(ext.length + 1) else video.titulo
            val nombreArchivo = "${limpiarNombre(base)}.${ext ?: "mp4"}"
            val pedido = DownloadManager.Request(Uri.parse(video.url)).apply {
                setTitle(nombreArchivo)
                setDescription("Descargando con Descargador Accesible")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "$carpeta/$nombreArchivo")
                addRequestHeader("User-Agent", Buscador.AGENTE)
                addRequestHeader("Referer", video.referer)
                addRequestHeader("Accept", "video/mp4,video/*,*/*")
            }
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(pedido)
            decir("Descarga iniciada. El video se guardará en Descargas, en la carpeta $carpeta. Revisa las notificaciones para saber cuándo termine.")
        } catch (e: Exception) {
            decir("No pude iniciar la descarga: ${explicar(e)}.")
        }
    }

    /** Baja el pedazo a un archivo temporal para que un reintento no duplique datos. */
    private fun bajarPedazo(pedazo: Pedazo, referer: String, temporal: File) {
        var intento = 0
        while (true) {
            try {
                val rango = if (pedazo.largo > 0) "bytes=${pedazo.desde}-${pedazo.desde + pedazo.largo - 1}" else null
                val con = Buscador.abrir(pedazo.url, referer, rango)
                try {
                    if (rango != null && con.responseCode != 206) throw IOException("el servidor no permite descargar por partes")
                    con.inputStream.use { entrada -> temporal.outputStream().use { entrada.copyTo(it) } }
                } finally {
                    con.disconnect()
                }
                return
            } catch (e: IOException) {
                if (++intento >= 3) throw e
                Thread.sleep(1000L * intento)
            }
        }
    }

    private fun descargarLista(video: Video) {
        var destino: Uri? = null
        val temporal = File(cacheDir, "pedazo-${System.nanoTime()}.tmp")
        try {
            decir("Descargando el video por pedazos. No salgas de la aplicación hasta que termine; te avisaré el avance.")
            var (texto, url) = Buscador.texto(video.url, video.referer, siempre = true)
            if ("#EXT-X-STREAM-INF" in texto) {
                val r = Buscador.texto(Analizador.mejorVariante(texto, url), video.referer, siempre = true)
                texto = r.texto
                url = r.url
            }
            if (!texto.trimStart().startsWith("#EXTM3U")) throw IOException("el enlace no entregó una lista de video")
            val datos = Analizador.leerLista(texto, url)
            if (datos.protegida) throw IOException("está protegido con clave")
            if (datos.pedazos.isEmpty()) throw IOException("la lista del video no trae pedazos")

            val ext = if (datos.mp4) "mp4" else "ts"
            var nombre = "${limpiarNombre(video.titulo)}-${System.currentTimeMillis() % 100000}.$ext"
            val valores = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
                // Se usa el tipo que Android asocia a la extensión, para que no cambie el nombre.
                put(MediaStore.MediaColumns.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    ?: if (datos.mp4) "video/mp4" else "video/mp2t")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$carpeta")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
                ?: throw IOException("no pude crear el archivo en Descargas")
            destino = uri
            val salida = contentResolver.openOutputStream(uri) ?: throw IOException("no pude abrir el archivo en Descargas")
            salida.use { flujo ->
                datos.pedazos.forEachIndexed { i, pedazo ->
                    bajarPedazo(pedazo, video.referer, temporal)
                    temporal.inputStream().use { it.copyTo(flujo) }
                    if ((i + 1) % 20 == 0 || i + 1 == datos.pedazos.size) {
                        decir("Descargando: van ${i + 1} de ${datos.pedazos.size} pedazos.")
                    }
                }
            }
            val listo = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            contentResolver.update(uri, listo, null, null)
            destino = null
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) nombre = it.getString(0) }
            val vivo = if (datos.enVivo) " Parece una transmisión en vivo, así que solo se guardó la parte disponible." else ""
            decir("Descarga terminada. El video quedó en Descargas, en la carpeta $carpeta, con el nombre $nombre.$vivo Si tu reproductor no lo abre, prueba con VLC.")
        } catch (e: Exception) {
            destino?.let { contentResolver.delete(it, null, null) }
            decir("No pude descargar este video: ${explicar(e)}. Puedes intentar reproducirlo con su botón.")
        } finally {
            temporal.delete()
        }
    }
}
