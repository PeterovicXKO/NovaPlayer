package com.nova.player.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException

class Repository(ctx: Context) {

    companion object {
        const val CAT_ALL = "__all"
        const val CAT_FAV = "__fav"
        const val CAT_RESUME = "__resume"
    }

    val store = PlaylistStore(ctx)
    private val mutex = Mutex()
    private var loadedPid: String? = null
    private val cache = HashMap<ContentType, Pair<List<Category>, List<StreamItem>>>()

    /** Warteschlange für den Player (Kanalliste zum Zappen, Episoden einer Staffel …) */
    var queue: List<PlayItem> = emptyList()

    /** Ausgewählter Eintrag für die Detailseite */
    var selectedItem: StreamItem? = null

    fun active(): Playlist? = store.active()

    fun api(): XtreamApi? {
        val p = active() ?: return null
        if (!p.isXtream) return null
        return XtreamApi(Net.http, p.server, p.username, p.password, Settings.liveFormat)
    }

    fun invalidate() {
        cache.clear()
        loadedPid = null
    }

    suspend fun account(): AccountInfo? = withContext(Dispatchers.IO) { api()?.account() }

    suspend fun load(type: ContentType): Pair<List<Category>, List<StreamItem>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val p = active() ?: throw IOException("Keine Playlist ausgewählt")
            if (loadedPid != p.id) {
                cache.clear()
                loadedPid = p.id
            }
            val cached = cache[type]
            if (cached != null) return@withLock cached

            if (p.isXtream) {
                val api = XtreamApi(Net.http, p.server, p.username, p.password, Settings.liveFormat)
                val cats = api.categories(type)
                val items = api.streams(type)
                cache[type] = cats to items
            } else {
                val parsed = fetchM3u(p.url)
                for (t in ContentType.values()) cache[t] = parsed.categoriesOf(t) to parsed.itemsOf(t)
            }
            cache[type] ?: (emptyList<Category>() to emptyList())
        }
    }

    private fun fetchM3u(url: String): M3uResult {
        val req = Request.Builder().url(url).header("User-Agent", Net.UA).build()
        Net.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Playlist nicht erreichbar (HTTP ${r.code})")
            val body = r.body ?: throw IOException("Leere Antwort vom Server")
            return M3uParser.parse(body.byteStream().bufferedReader())
        }
    }
}
