package com.bossleader.python.preview

import android.net.Uri
import android.webkit.MimeTypeMap
import com.bossleader.python.workspace.Workspace
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal data class Resolution(val title: String, val width: Int = 0, val height: Int = 0) {
    companion object {
        val desktop = Resolution("Desktop viewport", 1280, 720)
        val options = listOf(
            Resolution("Default (Device)"),
            Resolution("1366 x 768 (Laptop)", 1366, 768),
            Resolution("1440 x 900 (MacBook)", 1440, 900),
            Resolution("360 x 640 (Galaxy S5)", 360, 640),
            Resolution("393 x 851 (Pixel 7)", 393, 851),
            Resolution("800 × 1280 (Galaxy Tab)", 800, 1280),
            Resolution("810 x 1080 (Tab S6 Lite)", 810, 1080)
        )
    }
}

internal class PreviewServer(private val root: File, val entry: String) : Closeable {
    private val listener = ServerSocket(0, 32, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val authority = "127.0.0.1:${listener.localPort}"
    private val key = UUID.randomUUID().toString()
    private val endpoint = "/__python_preview_${key}"
    private val cookie = "python_preview_${listener.localPort}"
    private val encodedEntry = "/" + entry.split('/').joinToString("/") { Uri.encode(it) }
    private val workers = ThreadPoolExecutor(4, 4, 1, TimeUnit.MINUTES, ArrayBlockingQueue(32))
    private val sockets = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()

    init {
        thread(name = "IDE preview listener", isDaemon = true) {
            while (!listener.isClosed) {
                val client = try { listener.accept() } catch (_: java.io.IOException) { break }
                sockets.add(client)
                try {
                    workers.execute {
                        try {
                            client.use { runCatching { serve(it) } }
                        } finally {
                            sockets.remove(client)
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    sockets.remove(client)
                    client.close()
                }
            }
        }
    }

    val browserUrl get() = "http://$authority$endpoint/open"
    fun url(resolution: Resolution): String = if (resolution.width == 0) browserUrl
        else "http://$authority$endpoint/viewport?width=${resolution.width}&height=${resolution.height}"

    fun owns(uri: Uri): Boolean = uri.scheme == "http" && uri.encodedAuthority == authority

    private fun serve(client: Socket) {
        client.soTimeout = 3000
        val input = BufferedInputStream(client.getInputStream())
        val output = client.getOutputStream().buffered()
        val command = input.line()?.split(' ') ?: return
        if (command.size != 3) return
        val (method, request) = command
        val headers = mutableMapOf<String, String>()
        repeat(64) {
            val line = input.line() ?: return
            if (line.isEmpty()) {
                respond(output, method, request, headers)
                output.flush()
                return
            }
            if (':' !in line) return
            val name = line.substringBefore(':').lowercase()
            if (name in headers && name in setOf("host", "cookie", "sec-fetch-site")) return
            headers[name] = line.substringAfter(':').trim()
        }
    }

    private fun respond(output: OutputStream, method: String, request: String, headers: Map<String, String>) {
        if (headers["host"] != authority || headers["sec-fetch-site"] == "cross-site") {
            output.reply("403 Forbidden")
            return
        }
        if (method != "GET" && method != "HEAD") {
            output.reply("405 Method Not Allowed")
            return
        }
        val uri = runCatching { URI(request) }.getOrNull()
        if (uri == null || uri.isAbsolute || uri.rawAuthority != null || uri.path?.startsWith('/') != true) {
            output.reply("400 Bad Request")
            return
        }
        val path = uri.path
        val session = "Set-Cookie: $cookie=$key; Path=/; HttpOnly; SameSite=Strict\r\n"
        if (path == "$endpoint/open") {
            output.reply("302 Found", extra = session + "Location: $encodedEntry\r\n")
            return
        }
        if (path == "$endpoint/viewport") {
            val parts = uri.rawQuery.orEmpty().split('&')
            val size = (Resolution.options + Resolution.desktop).firstOrNull {
                it.width > 0 && parts == listOf("width=${it.width}", "height=${it.height}")
            } ?: return output.reply("400 Bad Request")
            val bytes = frame(size).toByteArray()
            output.reply("200 OK", "text/html; charset=utf-8", bytes.size.toLong(), session)
            if (method == "GET") output.write(bytes)
            return
        }
        if (headers["cookie"].orEmpty().split(';').none { it.trim() == "$cookie=$key" }) {
            output.reply("403 Forbidden")
            return
        }
        val relative = path.removePrefix("/").trimEnd('/').ifEmpty { "index.html" }
        if (relative.split('/').any { it.startsWith(".") }) return output.reply("404 Not Found")
        val file = runCatching { Workspace.resolve(root, relative) }.getOrNull()?.let {
            if (it.isDirectory) runCatching { Workspace.resolve(root, "$relative/index.html") }.getOrNull() else it
        }
        if (file?.isFile != true) {
            output.reply("404 Not Found")
            return
        }
        val mime = when (file.extension.lowercase()) {
            "html", "htm" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js", "mjs" -> "text/javascript; charset=utf-8"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "wasm" -> "application/wasm"
            "woff2" -> "font/woff2"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                ?: "application/octet-stream"
        }
        file.inputStream().use { content ->
            output.reply("200 OK", mime, file.length())
            if (method == "GET") content.copyTo(output)
        }
    }

    private fun frame(size: Resolution) = """
        <!doctype html>
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
          html,body{margin:0;background:#1f1f1f;overflow:hidden}
          main{position:absolute;top:0;left:50%;transform-origin:top left}
          iframe{border:0;display:block;background:white}
        </style></head><body><main id="device">
        <iframe title="Project preview" src="$encodedEntry" width="${size.width}" height="${size.height}"></iframe>
        </main><script>
          const device = document.getElementById('device');
          const fit = () => {
            const scale = Math.min(innerWidth / ${size.width}, innerHeight / ${size.height}, 1);
            device.style.marginLeft = (-${size.width} * scale / 2) + 'px';
            device.style.transform = 'scale(' + scale + ')';
          };
          addEventListener('resize', fit);
          fit();
        </script></body></html>
    """.trimIndent()

    override fun close() {
        listener.close()
        workers.shutdownNow()
        sockets.forEach { runCatching { it.close() } }
    }

    private fun BufferedInputStream.line(): String? {
        val bytes = java.io.ByteArrayOutputStream()
        while (bytes.size() < 8192) {
            val value = read()
            if (value == -1) return null
            if (value == 10) return bytes.toString("ISO-8859-1").trimEnd('\r')
            bytes.write(value)
        }
        return null
    }

    private fun OutputStream.reply(status: String, mime: String = "text/plain", length: Long = 0, extra: String = "") {
        write(("HTTP/1.1 $status\r\nContent-Type: $mime\r\nContent-Length: $length\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\nReferrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n$extra\r\n").toByteArray(StandardCharsets.US_ASCII))
    }
}
