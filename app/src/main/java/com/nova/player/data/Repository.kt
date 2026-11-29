package com.nova.player.data

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Repository(ctx: Context) {

    companion object {
        const val CAT_ALL = "__all"
        const val CAT_FAV = "__fav"
        const val CAT_RESUME = "__resume"
        private const val TAG = "NovaRepo"
        private const val MAX_AGE_MS = 12 * 60 * 60 * 1000L

        /** get.php?username=…&password=… Links werden als Xtream erkannt (Kategorien, EPG, Serien). */
        fun playlistFromUrl(rawUrl: String, name: String): Playlist {
            val raw = rawUrl.trim()
            val url = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "http://$raw"
            try {
                val uri = Uri.parse(url)
                if ((uri.path ?: "").endsWith("get.php")) {
                    val u = uri.getQueryParameter("username")
                    val p = uri.getQueryParameter("password")
                    if (!u.isNullOrEmpty() && !p.isNullOrEmpty()) {
                        return Playlist(
                            UUID.randomUUID().toString(), name.ifBlank { uri.host ?: "Xtream" },
                            Playlist.TYPE_XTREAM,
                            server = uri.scheme + "://" + uri.encodedAuthority, username = u, password = p
                        )
                    }
                }
            } catch (e: Exception) {
                // dann eben als normale M3U
            }
            return Playlist(UUID.randomUUID().toString(), name.ifBlank { "Meine Playlist" }, Playlist.TYPE_M3U, url = url)
        }

        fun xtreamPlaylist(server: String, user: String, pass: String, name: String): Playlist {
            val s = server.trim()
            val host = try { Uri.parse(XtreamApi.normalize(s)).host } catch (e: Exception) { null }
            return Playlist(
                UUID.randomUUID().toString(), name.ifBlank { host ?: "Xtream" }, Playlist.TYPE_XTREAM,
                server = s, username = user.trim(), password = pass.trim()
            )
        }
    }

    val store = PlaylistStore(ctx)
    private val catalogDir = File(ctx.filesDir, "catalog").apply { mkdirs() }
    val uploadDir = File(ctx.filesDir, "uploads").apply { mkdirs() }

    private val cache = ConcurrentHashMap<ContentType, Catalog>()
    private var loadedPid: String? = null
    private val forced: MutableSet<ContentType> = Collections.synchronizedSet(EnumSet.noneOf(ContentType::class.java))
    private val m3uLock = Mutex()
    private val typeLocks = ContentType.values().associateWith { Mutex() }

    /** Warteschlange für den Player (Kanalliste zum Zappen, Episoden einer Staffel …) */
    @Volatile
    var queue: List<PlayItem> = emptyList()

    /** Ausgewählter Eintrag für die Detailseite */
    @Volatile
    var selectedItem: StreamItem? = null

    fun active(): Playlist? = store.active()

    fun api(): XtreamApi? {
        val p = active() ?: return null
        if (!p.isXtream) return null
        return XtreamApi(Net.http, p.server, p.username, p.password)
    }

    /** Katalog beim nächsten Laden frisch vom Server holen. */
    fun refresh() {
        forced.addAll(ContentType.values())
        cache.clear()
    }

    /** Nach Playlist-Wechsel: Speicher freigeben. */
    fun invalidate() {
        cache.clear()
    }

    fun cached(type: ContentType): Catalog? {
        val p = active() ?: return null
        synchronized(cache) { if (loadedPid != p.id) return null }
        return cache[type]
    }

    fun deletePlaylist(id: String) {
        val p = store.playlists().firstOrNull { it.id == id }
        store.remove(id)
        for (t in ContentType.values()) CatalogCache.file(catalogDir, id, t).delete()
        if (p != null && p.isLocalFile) File(uploadDir, "$id.m3u").delete()
        cache.clear()
    }

    suspend fun account(): AccountInfo? = withContext(Dispatchers.IO) { api()?.account() }

    /** Abspieladresse eines Eintrags (bei Xtream erst hier zusammengesetzt). */
    fun urlOf(item: StreamItem): String? {
        item.url?.let { return it }
        val api = api() ?: return null
        return when (item.type) {
            ContentType.LIVE -> api.liveUrl(item.id, Settings.liveFormat)
            ContentType.MOVIE -> api.movieUrl(item.id, item.ext)
            ContentType.SERIES -> null
        }
    }

    fun playItem(item: StreamItem): PlayItem = PlayItem(
        key = item.key,
        title = item.name,
        url = urlOf(item) ?: "",
        logo = item.logo,
        live = item.type == ContentType.LIVE,
        streamId = item.streamId
    )

    /**
     * Für Senderlisten: Warteschlange, die ihre Einträge erst bei Bedarf erzeugt.
     * So kostet das Öffnen eines Senders auch bei 50.000 Kanälen keine Zeit.
     */
    fun playItems(items: List<StreamItem>): List<PlayItem> {
        val api = api()
        val fmt = Settings.liveFormat
        return object : AbstractList<PlayItem>() {
            override val size: Int get() = items.size
            override fun get(index: Int): PlayItem {
                val item = items[index]
                val url = item.url ?: when {
                    api == null -> ""
                    item.type == ContentType.LIVE -> api.liveUrl(item.id, fmt)
                    item.type == ContentType.MOVIE -> api.movieUrl(item.id, item.ext)
                    else -> ""
                }
                return PlayItem(item.key, item.name, url, item.logo, item.type == ContentType.LIVE, item.streamId)
            }
        }
    }

    suspend fun load(type: ContentType): Catalog = withContext(Dispatchers.IO) {
        val p = active() ?: throw IOException("Keine Playlist ausgewählt")
        val lock = if (p.isXtream) typeLocks.getValue(type) else m3uLock
        lock.withLock {
            synchronized(cache) {
                if (loadedPid != p.id) {
                    cache.clear()
                    loadedPid = p.id
                }
            }
            val hit = if (forced.contains(type)) null else cache[type]
            if (hit != null) {
                hit
            } else {
                try {
                    loadLocked(p, type)
                } catch (e: OutOfMemoryError) {
                    cache.clear()
                    throw IOException("Zu wenig Speicher für diese Playlist")
                }
            }
        }
    }

    private fun put(p: Playlist, type: ContentType, c: Catalog) {
        synchronized(cache) { if (loadedPid == p.id) cache[type] = c }
    }

    private fun loadLocked(p: Playlist, type: ContentType): Catalog {
        val t0 = System.currentTimeMillis()
        val file = CatalogCache.file(catalogDir, p.id, type)
        val force = forced.contains(type)
        var stale: Catalog? = null

        if (!force) {
            val c = CatalogCache.read(file)
            if (c != null) {
                if (System.currentTimeMillis() - c.savedAt < MAX_AGE_MS) {
                    put(p, type, c)
                    Log.i(TAG, "loaded ${type.name} n=${c.items.size} source=disk ms=${System.currentTimeMillis() - t0}")
                    return c
                }
                stale = c
            }
        }

        try {
            val now = System.currentTimeMillis()
            val result: Catalog
            if (p.isXtream) {
                val api = XtreamApi(Net.http, p.server, p.username, p.password)
                result = Catalog(api.categories(type), api.streams(type), now)
                CatalogCache.write(file, result)
                put(p, type, result)
                forced.remove(type)
            } else {
                val parsed = fetchM3u(p)
                var mine: Catalog? = null
                for (t in ContentType.values()) {
                    val c = Catalog(parsed.categoriesOf(t), parsed.itemsOf(t), now)
                    CatalogCache.write(CatalogCache.file(catalogDir, p.id, t), c)
                    put(p, t, c)
                    if (t == type) mine = c
                }
                forced.clear()
                result = mine ?: Catalog(emptyList(), emptyList(), now)
            }
            Log.i(TAG, "loaded ${type.name} n=${result.items.size} source=network ms=${System.currentTimeMillis() - t0}")
            return result
        } catch (e: IOException) {
            // Server nicht erreichbar -> lieber die letzte bekannte Liste zeigen
            val old = stale ?: CatalogCache.read(file) ?: throw e
            put(p, type, old)
            forced.remove(type)
            Log.i(TAG, "loaded ${type.name} n=${old.items.size} source=stale err=${e.message}")
            return old
        }
    }

    private fun fetchM3u(p: Playlist): M3uResult {
        val result = if (p.isLocalFile) {
            val f = File(Uri.parse(p.url).path ?: "")
            if (!f.exists()) throw IOException("Hochgeladene Playlist-Datei fehlt")
            M3uParser.parse(f.bufferedReader())
        } else {
            val req = Request.Builder().url(p.url).header("User-Agent", Net.UA).build()
            Net.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Playlist nicht erreichbar (HTTP ${r.code})")
                val body = r.body ?: throw IOException("Leere Antwort vom Server")
                M3uParser.parse(body.byteStream().bufferedReader())
            }
        }
        if (result.total() == 0) throw IOException("In der Playlist wurden keine Einträge gefunden")
        return result
    }
}
