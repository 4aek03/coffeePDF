package app.watchpdf.data

import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * Маленький HTTP-сервер только для этого телефона (127.0.0.1:8765). Его спрашивает side service
 * мини-приложения coffeePDF, который работает внутри Zepp:
 *   GET  /manifest   — опубликованный список
 *   GET  /file/<id>  — файл из библиотеки (только из опубликованного списка)
 *   GET  /file64/<id> — тот же файл в base64 текстом: запасной путь, когда side service
 *                      не умеет скачивать файлы (так ведёт себя симулятор Zepp OS)
 *   GET  /pages/<id> — PDF: сколько страниц и как они нарезаны (страницы рисуются при первом запросе)
 *   GET  /img/<id>/<name>, /img64/<id>/<name> — картинка страницы (PNG; 64 — в base64)
 *   POST /status     — что сейчас лежит на часах
 */
class PhoneServer(
    private val manifest: () -> Manifest,
    private val file: (String) -> File?,
    private val onStatus: (WatchStatus) -> Unit,
    private val pages: (String) -> PagesInfo? = { null },
    private val image: (String, String) -> File? = { _, _ -> null },
    private val port: Int = PORT,
) {
    @Volatile private var socket: ServerSocket? = null

    fun start() {
        if (socket != null) return
        thread(name = "watchpdf-server", isDaemon = true) {
            try {
                val s = ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
                socket = s
                while (!s.isClosed) {
                    val client = s.accept()
                    thread(name = "watchpdf-client", isDaemon = true) { client.use(::handle) }
                }
            } catch (e: SocketException) {
                // закрыт stop()
            } catch (e: Exception) {
                Log.e(TAG, "server", e)
            }
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
    }

    private fun handle(client: Socket) {
        client.soTimeout = 15_000
        val input = BufferedInputStream(client.getInputStream())
        val out = client.getOutputStream()
        try {
            val requestLine = readLine(input) ?: return
            val (method, path) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
            var length = 0
            while (true) {
                val h = readLine(input) ?: break
                if (h.isEmpty()) break
                val i = h.indexOf(':')
                if (i > 0 && h.substring(0, i).trim().equals("Content-Length", true)) length = h.substring(i + 1).trim().toIntOrNull() ?: 0
            }
            val body = if (length in 1..MAX_BODY) input.readNBytes(length).decodeToString() else ""
            val clean = path.substringBefore('?')
            Log.i(TAG, "$method $clean")
            when {
                method == "POST" && clean == "/log" -> {
                    // Сообщения side service (в Zepp их больше нигде не увидеть) — в logcat с тегом coffeePDF-side.
                    Log.i("coffeePDF-side", body.take(2000))
                    respond(out, 200, "application/json", "{\"ok\":true}".encodeToByteArray())
                }
                method == "GET" && clean == "/manifest" ->
                    respond(out, 200, "application/json; charset=utf-8", linkJson.encodeToString(manifest()).encodeToByteArray())
                method == "GET" && clean.startsWith("/file/") -> {
                    val f = file(clean.removePrefix("/file/"))
                    if (f == null || !f.exists()) respond(out, 404, "text/plain", "not found".encodeToByteArray())
                    else f.inputStream().use { respondStream(out, "application/octet-stream", f.length(), it) }
                }
                method == "GET" && clean.startsWith("/file64/") -> {
                    val f = file(clean.removePrefix("/file64/"))
                    if (f == null || !f.exists()) respond(out, 404, "text/plain", "not found".encodeToByteArray())
                    else respond(out, 200, "text/plain; charset=us-ascii", java.util.Base64.getEncoder().encode(f.readBytes()))
                }
                method == "GET" && clean.startsWith("/pages/") -> {
                    val info = runCatching { pages(clean.removePrefix("/pages/")) }
                        .onFailure { Log.w(TAG, "render", it) }.getOrNull()
                    if (info == null) respond(out, 404, "text/plain", "not found".encodeToByteArray())
                    else respond(out, 200, "application/json; charset=utf-8", linkJson.encodeToString(info).encodeToByteArray())
                }
                method == "GET" && (clean.startsWith("/img/") || clean.startsWith("/img64/")) -> {
                    val b64 = clean.startsWith("/img64/")
                    val parts = clean.removePrefix(if (b64) "/img64/" else "/img/").split('/')
                    val f = if (parts.size == 2) image(parts[0], parts[1].removeSuffix(".png").removeSuffix(".tga")) else null
                    when {
                        f == null -> respond(out, 404, "text/plain", "not found".encodeToByteArray())
                        b64 -> respond(out, 200, "text/plain; charset=us-ascii", java.util.Base64.getEncoder().encode(f.readBytes()))
                        else -> f.inputStream().use { respondStream(out, "application/octet-stream", f.length(), it) }
                    }
                }
                method == "POST" && clean == "/status" -> {
                    val s = runCatching { linkJson.decodeFromString<WatchStatus>(body) }.getOrNull()
                    if (s == null) respond(out, 400, "text/plain", "bad json".encodeToByteArray())
                    else {
                        onStatus(s.copy(at = System.currentTimeMillis()))
                        respond(out, 200, "application/json", "{\"ok\":true}".encodeToByteArray())
                    }
                }
                method == "GET" && clean == "/" ->
                    respond(out, 200, "text/plain; charset=utf-8", "coffeePDF".encodeToByteArray())
                else -> respond(out, 404, "text/plain", "not found".encodeToByteArray())
            }
        } catch (e: Exception) {
            Log.w(TAG, "request", e)
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, bytes: ByteArray) {
        out.write(head(code, type, bytes.size.toLong()))
        out.write(bytes)
        out.flush()
    }

    private fun respondStream(out: OutputStream, type: String, length: Long, input: InputStream) {
        out.write(head(200, type, length))
        input.copyTo(out, 64 * 1024)
        out.flush()
    }

    private fun head(code: Int, type: String, length: Long): ByteArray {
        val text = when (code) { 200 -> "OK"; 400 -> "Bad Request"; else -> "Not Found" }
        return "HTTP/1.1 $code $text\r\nContent-Type: $type\r\nContent-Length: $length\r\nConnection: close\r\n\r\n"
            .encodeToByteArray()
    }

    companion object {
        const val PORT = 8765
        private const val MAX_BODY = 4 * 1024 * 1024
        private const val TAG = "coffeePDF"
    }
}
