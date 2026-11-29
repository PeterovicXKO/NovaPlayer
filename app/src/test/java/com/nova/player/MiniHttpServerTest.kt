package com.nova.player

import com.nova.player.web.HttpResponse
import com.nova.player.web.MiniHttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class MiniHttpServerTest {

    private lateinit var server: MiniHttpServer
    private var port = 0

    @Before
    fun start() {
        server = MiniHttpServer { req ->
            when {
                req.path == "/hello" -> HttpResponse.text(200, "Hallo " + (req.query["name"] ?: "?"))
                req.path == "/form" && req.method == "POST" -> {
                    val f = req.form()
                    HttpResponse.json(200, "{\"url\":\"" + f["url"] + "\",\"pin\":\"" + req.headers["x-pin"] + "\"}")
                }
                req.path == "/upload" -> {
                    var n = 0L
                    val buf = ByteArray(8192)
                    while (true) {
                        val r = req.body.read(buf)
                        if (r < 0) break
                        n += r
                    }
                    HttpResponse.text(200, "bytes=$n")
                }
                req.path == "/boom" -> throw IllegalStateException("kaputt")
                else -> HttpResponse.text(404, "nix")
            }
        }
        port = server.start(listOf(0))
        assertTrue(port > 0)
    }

    @After
    fun stop() {
        server.stop()
    }

    private fun open(path: String) = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection

    private fun body(c: HttpURLConnection): String =
        (if (c.responseCode >= 400) c.errorStream else c.inputStream).use { String(it.readBytes(), Charsets.UTF_8) }

    @Test
    fun getWithQuery() {
        val c = open("/hello?name=J%C3%BCrgen+M")
        assertEquals(200, c.responseCode)
        assertEquals("Hallo Jürgen M", body(c))
    }

    @Test
    fun postFormWithHeader() {
        val c = open("/form")
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
        c.setRequestProperty("X-Pin", "123456")
        c.outputStream.use { it.write("name=Test&url=http%3A%2F%2Fa.b%2Fget.php%3Fusername%3Du%26password%3Dp".toByteArray()) }
        assertEquals(200, c.responseCode)
        assertEquals("{\"url\":\"http://a.b/get.php?username=u&password=p\",\"pin\":\"123456\"}", body(c))
    }

    @Test
    fun largeUploadIsStreamed() {
        val data = ByteArray(3 * 1024 * 1024) { (it % 251).toByte() }
        val c = open("/upload?name=x")
        c.requestMethod = "POST"
        c.doOutput = true
        c.setFixedLengthStreamingMode(data.size)
        c.outputStream.use { it.write(data) }
        assertEquals(200, c.responseCode)
        assertEquals("bytes=" + data.size, body(c))
    }

    @Test
    fun unknownPathAndHandlerErrors() {
        assertEquals(404, open("/gibtsnicht").responseCode)
        val c = open("/boom")
        assertEquals(500, c.responseCode)
        assertTrue(body(c).contains("kaputt"))
    }
}
