package com.nova.player.web

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val contentLength: Long,
    val body: InputStream
) {
    /** Liest einen kleinen Body komplett (Formulare). */
    fun bodyText(limit: Int = 256 * 1024): String {
        if (contentLength > limit) throw IOException("Anfrage zu groß")
        val out = ByteArrayOutputStream()
        body.copyTo(out)
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun form(): Map<String, String> = MiniHttpServer.parseQuery(bodyText())
}

class HttpResponse(
    val status: Int,
    val contentType: String,
    val body: ByteArray
) {
    companion object {
        fun text(status: Int, text: String, type: String = "text/plain; charset=utf-8") =
            HttpResponse(status, type, text.toByteArray(Charsets.UTF_8))

        fun json(status: Int, json: String) = text(status, json, "application/json; charset=utf-8")
    }
}

/**
 * Sehr kleiner HTTP-Server für das Web-Panel im Heimnetz.
 * Eine Anfrage pro Verbindung, kein Keep-Alive – das reicht für ein Formular völlig.
 */
class MiniHttpServer(private val handler: (HttpRequest) -> HttpResponse) {

    companion object {
        private const val MAX_LINE = 16 * 1024

        fun parseQuery(s: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            if (s.isEmpty()) return out
            for (part in s.split('&')) {
                if (part.isEmpty()) continue
                val i = part.indexOf('=')
                val k = if (i >= 0) part.substring(0, i) else part
                val v = if (i >= 0) part.substring(i + 1) else ""
                try {
                    out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
                } catch (e: Exception) {
                    // kaputte Kodierung ignorieren
                }
            }
            return out
        }

        private fun reason(code: Int) = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            else -> "Error"
        }
    }

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    private var socket: ServerSocket? = null
    private var pool: ExecutorService? = null

    /** Probiert die Ports der Reihe nach; 0 = irgendein freier Port. @return der benutzte Port oder 0 */
    fun start(ports: List<Int>): Int {
        for (p in ports) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(p))
                socket = s
                port = s.localPort
                break
            } catch (e: IOException) {
                // nächster Port
            }
        }
        val s = socket ?: return 0
        val ex = Executors.newFixedThreadPool(4)
        pool = ex
        val t = Thread({
            while (!s.isClosed) {
                try {
                    val client = s.accept()
                    ex.execute { serve(client) }
                } catch (e: Exception) {
                    if (s.isClosed) break
                }
            }
        }, "nova-http")
        t.isDaemon = true
        t.start()
        return port
    }

    fun stop() {
        try { socket?.close() } catch (e: Exception) { }
        pool?.shutdownNow()
        socket = null
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = 20_000
            val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
            val out = client.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }

            val q = target.indexOf('?')
            val path = if (q >= 0) target.substring(0, q) else target
            val query = if (q >= 0) parseQuery(target.substring(q + 1)) else emptyMap()
            val length = headers["content-length"]?.toLongOrNull() ?: 0L

            if (headers["expect"].equals("100-continue", ignoreCase = true)) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()
            }

            val response = try {
                handler(HttpRequest(method, path, query, headers, length, Limited(input, length)))
            } catch (e: Exception) {
                HttpResponse.text(500, "Fehler: " + (e.message ?: e.javaClass.simpleName))
            }

            val head = "HTTP/1.1 ${response.status} ${reason(response.status)}\r\n" +
                "Content-Type: ${response.contentType}\r\n" +
                "Content-Length: ${response.body.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            if (method != "HEAD") out.write(response.body)
            out.flush()
        } catch (e: Exception) {
            // Verbindung abgebrochen – egal
        } finally {
            try { client.close() } catch (e: Exception) { }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_LINE) throw IOException("Zeile zu lang")
        }
        return sb.toString()
    }

    /** Gibt höchstens so viele Bytes heraus, wie Content-Length angekündigt hat. */
    private class Limited(private val src: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = src.read()
            if (b >= 0) left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }
}
