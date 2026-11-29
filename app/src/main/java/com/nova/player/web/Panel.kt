package com.nova.player.web

import android.content.Context
import android.os.Build
import android.util.Log
import com.nova.player.CrashLog
import com.nova.player.data.Net
import com.nova.player.data.Playlist
import com.nova.player.data.Repository
import com.nova.player.data.XtreamApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.UUID

/**
 * Web-Panel wie bei IBO Player – nur ohne Cloud: Die App selbst stellt im Heimnetz
 * eine kleine Webseite bereit, über die man Playlists am Handy oder PC eintragen kann.
 */
class Panel(private val ctx: Context, private val repo: Repository) {

    companion object {
        private const val TAG = "NovaPanel"
        private const val MAX_UPLOAD = 150L * 1024 * 1024
    }

    private val server = MiniHttpServer { handle(it) }
    private var page: ByteArray? = null
    private var failed = 0
    private var lockedUntil = 0L

    val port: Int get() = server.port
    val pin: String get() = repo.store.pin

    /** Startet den Server in einem eigenen Thread (Netzwerk gehört nicht in den UI-Thread). */
    fun start() {
        val code = pin
        val t = Thread({
            val p = server.start(listOf(8080, 8081, 8088, 8181, 0))
            Log.i(TAG, "listening port=$p pin=$code")
        }, "nova-panel-start")
        t.isDaemon = true
        t.start()
        try {
            t.join(800)
        } catch (e: InterruptedException) {
            // dann eben ohne zu warten
        }
    }

    /** Adresse fürs Handy/den PC, z. B. http://192.168.178.50:8080 – oder null ohne Netzwerk. */
    fun address(): String? {
        val ip = localIp() ?: return null
        if (port == 0) return null
        return "http://$ip:$port"
    }

    private fun localIp(): String? {
        try {
            val candidates = ArrayList<String>()
            for (nif in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (addr.isSiteLocalAddress) return host
                        candidates.add(host)
                    }
                }
            }
            return candidates.firstOrNull()
        } catch (e: Exception) {
            return null
        }
    }

    private fun versionName(): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    // ------------------------------------------------------------ Anfragen

    private fun ok(o: JSONObject = JSONObject()) = HttpResponse.json(200, o.put("ok", true).toString())
    private fun err(status: Int, msg: String) =
        HttpResponse.json(status, JSONObject().put("ok", false).put("error", msg).toString())

    private fun handle(req: HttpRequest): HttpResponse {
        val path = req.path
        if (path == "/" || path == "/index.html") {
            val bytes = page ?: ctx.assets.open("panel.html").use { it.readBytes() }.also { page = it }
            return HttpResponse(200, "text/html; charset=utf-8", bytes)
        }
        if (path == "/favicon.ico") return HttpResponse.text(404, "")
        if (!path.startsWith("/api/")) return HttpResponse.text(404, "Nicht gefunden")

        if (path == "/api/info") {
            return ok(
                JSONObject().put("app", "Nova Player").put("version", versionName())
                    .put("device", (Build.MANUFACTURER + " " + Build.MODEL).trim())
            )
        }

        // alles Weitere nur mit dem Geräte-Code, der auf dem Fernseher steht
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now < lockedUntil) return err(429, "Zu viele Fehlversuche. Bitte eine Minute warten.")
            val given = (req.headers["x-pin"] ?: req.query["pin"] ?: "").replace(" ", "")
            if (given != pin) {
                failed++
                if (failed >= 10) {
                    failed = 0
                    lockedUntil = now + 60_000
                }
                return err(401, "Geräte-Code stimmt nicht")
            }
            failed = 0
        }

        return when {
            path == "/api/state" && req.method == "GET" -> ok(state())
            path == "/api/crash" && req.method == "GET" -> ok(JSONObject().put("text", CrashLog.read() ?: ""))
            req.method != "POST" -> err(404, "Unbekannte Anfrage")
            path == "/api/add" -> add(req.form())
            path == "/api/upload" -> upload(req)
            path == "/api/delete" -> {
                repo.deletePlaylist(req.form()["id"] ?: "")
                ok(state())
            }
            path == "/api/activate" -> {
                if (!repo.store.activate(req.form()["id"] ?: "")) err(404, "Playlist nicht gefunden")
                else {
                    repo.invalidate()
                    ok(state())
                }
            }
            path == "/api/reload" -> {
                repo.refresh()
                repo.store.notifyChanged()
                ok(state())
            }
            else -> err(404, "Unbekannte Anfrage")
        }
    }

    private fun state(): JSONObject {
        val active = repo.store.active()?.id
        val arr = JSONArray()
        for (p in repo.store.playlists()) {
            arr.put(
                JSONObject().put("id", p.id).put("name", p.name).put("type", p.type)
                    .put("info", p.summary()).put("active", p.id == active)
            )
        }
        return JSONObject().put("playlists", arr).put("version", versionName())
            .put("device", (Build.MANUFACTURER + " " + Build.MODEL).trim())
            .put("hasCrash", CrashLog.read() != null)
    }

    private fun add(f: Map<String, String>): HttpResponse {
        val name = (f["name"] ?: "").trim()
        val playlist: Playlist
        if (f["type"] == Playlist.TYPE_XTREAM) {
            val server = (f["server"] ?: "").trim()
            val user = (f["username"] ?: "").trim()
            val pass = (f["password"] ?: "").trim()
            if (server.isEmpty() || user.isEmpty() || pass.isEmpty())
                return err(400, "Bitte Server, Benutzername und Passwort ausfüllen")
            playlist = Repository.xtreamPlaylist(server, user, pass, name)
        } else {
            val url = (f["url"] ?: "").trim()
            if (url.isEmpty()) return err(400, "Bitte eine Playlist-Adresse eingeben")
            playlist = Repository.playlistFromUrl(url, name)
        }
        if (playlist.isXtream) {
            try {
                XtreamApi(Net.http, playlist.server, playlist.username, playlist.password).account()
            } catch (e: Exception) {
                return err(400, "Login fehlgeschlagen: " + (e.message ?: e.javaClass.simpleName))
            }
        }
        repo.store.add(playlist)
        repo.invalidate()
        return ok(state())
    }

    /** M3U-Datei direkt vom Handy/PC hochladen (Body = Dateiinhalt). */
    private fun upload(req: HttpRequest): HttpResponse {
        if (req.contentLength <= 0) return err(400, "Die Datei ist leer")
        if (req.contentLength > MAX_UPLOAD) return err(413, "Die Datei ist zu groß (max. 150 MB)")
        val id = UUID.randomUUID().toString()
        val file = File(repo.uploadDir, "$id.m3u")
        try {
            file.outputStream().use { req.body.copyTo(it, 64 * 1024) }
            if (file.length() != req.contentLength) throw java.io.IOException("Upload unvollständig")
        } catch (e: Exception) {
            file.delete()
            return err(400, "Upload fehlgeschlagen: " + (e.message ?: ""))
        }
        val name = (req.query["name"] ?: "").trim().ifEmpty { "Hochgeladene Playlist" }
        repo.store.add(Playlist(id, name, Playlist.TYPE_M3U, url = "file://" + file.absolutePath))
        repo.invalidate()
        return ok(state())
    }
}
