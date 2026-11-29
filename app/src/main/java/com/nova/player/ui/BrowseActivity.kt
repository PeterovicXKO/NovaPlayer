package com.nova.player.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.nova.player.App
import com.nova.player.R
import com.nova.player.data.ContentType
import com.nova.player.data.EpgEntry
import com.nova.player.data.Repository
import com.nova.player.data.Settings
import com.nova.player.data.StreamItem
import com.nova.player.data.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Links Kategorien, Mitte Inhalte.
 * Live TV: Kanalliste + Vorschaufenster mit EPG (wie IBO Player).
 * Filme/Serien: Poster-Raster.
 */
class BrowseActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_TYPE = "type"
        fun start(ctx: Context, type: ContentType) {
            ctx.startActivity(Intent(ctx, BrowseActivity::class.java).putExtra(EXTRA_TYPE, type.name))
        }
    }

    private val repo get() = App.repo
    private lateinit var type: ContentType

    private lateinit var catList: RecyclerView
    private lateinit var contentList: RecyclerView
    private lateinit var header: TextView
    private lateinit var search: EditText
    private lateinit var loading: View
    private lateinit var empty: TextView

    private lateinit var previewPanel: View
    private lateinit var previewView: PlayerView
    private lateinit var previewHint: TextView
    private lateinit var previewLogo: ImageView
    private lateinit var previewTitle: TextView
    private lateinit var previewNow: TextView
    private lateinit var previewProgress: ProgressBar
    private lateinit var previewEpg: TextView

    private lateinit var catAdapter: CategoryAdapter
    private var channelAdapter: ChannelAdapter? = null
    private var posterAdapter: PosterAdapter? = null

    private var allItems: List<StreamItem> = emptyList()
    private var current: List<StreamItem> = emptyList()
    private var currentCat: String = Repository.CAT_ALL
    private var currentCatName: String = "Alle"
    private var favorites: Set<String> = emptySet()
    private var loaded = false
    private var usePreview = true

    private var previewPlayer: ExoPlayer? = null
    private var previewItem: StreamItem? = null
    private var previewTriedHls = false

    private val handler = Handler(Looper.getMainLooper())
    private var pendingCat: Runnable? = null
    private val searchRunnable = Runnable { applyFilter() }
    private var filterJob: Job? = null
    private var epgJob: Job? = null

    private val pid: String get() = repo.active()?.id ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        type = try {
            ContentType.valueOf(intent.getStringExtra(EXTRA_TYPE) ?: "LIVE")
        } catch (e: Exception) {
            ContentType.LIVE
        }
        setContentView(R.layout.activity_browse)

        catList = findViewById(R.id.categories)
        contentList = findViewById(R.id.content)
        header = findViewById(R.id.header)
        search = findViewById(R.id.search)
        loading = findViewById(R.id.loading)
        empty = findViewById(R.id.empty)
        previewPanel = findViewById(R.id.previewPanel)
        previewView = findViewById(R.id.preview)
        previewHint = findViewById(R.id.previewHint)
        previewLogo = findViewById(R.id.previewLogo)
        previewTitle = findViewById(R.id.previewTitle)
        previewNow = findViewById(R.id.previewNow)
        previewProgress = findViewById(R.id.previewProgress)
        previewEpg = findViewById(R.id.previewEpg)

        findViewById<TextView>(R.id.title).text = type.label()
        findViewById<View>(R.id.previewFrame).rounded(12f)
        usePreview = type == ContentType.LIVE && Settings.livePreview

        catAdapter = CategoryAdapter(
            onClick = { row ->
                cancelPendingCat()
                selectCategory(row)
                contentList.post { focusFirstContent() }
            },
            onFocus = { row ->
                cancelPendingCat()
                if (row.id != currentCat) {
                    val r = Runnable { selectCategory(row) }
                    pendingCat = r
                    handler.postDelayed(r, 350)
                }
            }
        )
        catList.layoutManager = LinearLayoutManager(this)
        catList.itemAnimator = null
        catList.setHasFixedSize(true)
        catList.adapter = catAdapter

        contentList.itemAnimator = null
        contentList.setHasFixedSize(true)
        if (type == ContentType.LIVE) {
            val a = ChannelAdapter(
                onClick = { item, pos -> onChannelClick(item, pos) },
                onLong = { item, pos -> toggleFavorite(item, pos) },
                onFocus = { _, _ -> }
            )
            channelAdapter = a
            contentList.layoutManager = LinearLayoutManager(this)
            contentList.adapter = a
        } else {
            val a = PosterAdapter(
                onClick = { item, _ -> onPosterClick(item) },
                onLong = { item, pos -> toggleFavorite(item, pos) }
            )
            posterAdapter = a
            contentList.layoutManager = GridLayoutManager(this, 5)
            contentList.setItemViewCacheSize(10)
            contentList.adapter = a
        }
        previewPanel.visible(usePreview)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                // nicht bei jedem Tastendruck die ganze Liste filtern
                handler.removeCallbacks(searchRunnable)
                handler.postDelayed(searchRunnable, 300)
            }
        })

        load()
    }

    override fun onResume() {
        super.onResume()
        refreshFavorites()
    }

    override fun onStop() {
        super.onStop()
        stopPreview()
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelPendingCat()
        handler.removeCallbacks(searchRunnable)
    }

    private fun cancelPendingCat() {
        pendingCat?.let { handler.removeCallbacks(it) }
        pendingCat = null
    }

    // ---------------------------------------------------------------- Laden
    private fun load() {
        loading.visible(true)
        empty.visible(false)
        lifecycleScope.launch {
            try {
                val catalog = repo.load(type)
                val items = catalog.items
                allItems = items
                favorites = repo.store.favorites(pid)
                val favs = favorites
                val resume = if (type == ContentType.MOVIE) repo.store.resumeKeys(pid) else emptySet()

                val rows = withContext(Dispatchers.Default) {
                    val counts = HashMap<String, Int>()
                    var favCount = 0
                    var resumeCount = 0
                    for (item in items) {
                        counts[item.categoryId] = (counts[item.categoryId] ?: 0) + 1
                        if (favs.isNotEmpty() || resume.isNotEmpty()) {
                            val k = item.key
                            if (favs.contains(k)) favCount++
                            if (resume.contains(k)) resumeCount++
                        }
                    }
                    val list = ArrayList<CategoryRow>()
                    list += CategoryRow(Repository.CAT_ALL, "Alle", items.size)
                    list += CategoryRow(Repository.CAT_FAV, "★  Favoriten", favCount)
                    if (type == ContentType.MOVIE) list += CategoryRow(Repository.CAT_RESUME, "▶  Weiterschauen", resumeCount)
                    val known = HashSet<String>()
                    for (c in catalog.categories) {
                        if (!known.add(c.id)) continue
                        list += CategoryRow(c.id, c.name, counts[c.id] ?: 0)
                    }
                    // Kategorien, die nur in den Streams vorkommen
                    for ((id, n) in counts) {
                        if (id.isNotEmpty() && known.add(id)) list += CategoryRow(id, id, n)
                    }
                    list
                }

                loaded = true
                loading.visible(false)
                catAdapter.submit(rows)
                selectCategory(rows[0])
                catList.post {
                    catList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }
                Log.i("NovaUi", "browse ${type.name} ready n=${items.size}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading.visible(false)
                empty.text = "Fehler beim Laden:\n${e.message ?: e.javaClass.simpleName}"
                empty.visible(true)
            }
        }
    }

    private fun selectCategory(row: CategoryRow) {
        currentCat = row.id
        currentCatName = row.name
        catAdapter.select(row.id)
        handler.removeCallbacks(searchRunnable)
        if (search.text.isNotEmpty()) search.setText("")
        handler.removeCallbacks(searchRunnable)
        applyFilter()
    }

    private fun applyFilter() {
        if (!loaded) return
        filterJob?.cancel()
        val q = search.text.toString().trim()
        val cat = currentCat
        val favs = favorites
        val resume = if (cat == Repository.CAT_RESUME) repo.store.resumeKeys(pid) else emptySet()
        val source = allItems

        filterJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                when {
                    q.isNotEmpty() -> source.filter { it.name.contains(q, ignoreCase = true) }
                    cat == Repository.CAT_ALL -> source
                    cat == Repository.CAT_FAV -> if (favs.isEmpty()) emptyList() else source.filter { favs.contains(it.key) }
                    cat == Repository.CAT_RESUME -> if (resume.isEmpty()) emptyList() else source.filter { resume.contains(it.key) }
                    else -> source.filter { it.categoryId == cat }
                }
            }
            current = result
            header.text = if (q.isNotEmpty()) "Suche „$q“  ·  ${result.size}" else "$currentCatName  ·  ${result.size}"
            channelAdapter?.let {
                it.favorites = favs
                it.submit(result)
                it.setPlaying(previewItem?.key)
            }
            posterAdapter?.let {
                it.favorites = favs
                it.submit(result)
            }
            contentList.scrollToPosition(0)
            empty.text = if (cat == Repository.CAT_FAV && q.isEmpty())
                "Noch keine Favoriten.\nOK lange drücken, um etwas hinzuzufügen."
            else "Keine Einträge"
            empty.visible(result.isEmpty())
        }
    }

    private fun focusFirstContent() {
        val lm = contentList.layoutManager ?: return
        val v = lm.findViewByPosition(0) ?: contentList.getChildAt(0) ?: return
        val target = v.findViewById<View>(R.id.card) ?: v
        target.requestFocus()
    }

    private fun countFavorites(): Int {
        val favs = favorites
        if (favs.isEmpty()) return 0
        return allItems.count { favs.contains(it.key) }
    }

    private fun refreshFavorites() {
        if (!loaded) return
        val favs = repo.store.favorites(pid)
        if (favs != favorites) {
            favorites = favs
            channelAdapter?.let { it.favorites = favs; it.notifyDataSetChanged() }
            posterAdapter?.let { it.favorites = favs; it.notifyDataSetChanged() }
            catAdapter.updateCount(Repository.CAT_FAV, countFavorites())
        }
        if (type == ContentType.MOVIE) {
            val resume = repo.store.resumeKeys(pid)
            catAdapter.updateCount(
                Repository.CAT_RESUME,
                if (resume.isEmpty()) 0 else allItems.count { resume.contains(it.key) }
            )
        }
    }

    private fun toggleFavorite(item: StreamItem, pos: Int) {
        val now = repo.store.toggleFavorite(pid, item.key)
        toast(if (now) "Zu Favoriten hinzugefügt" else "Aus Favoriten entfernt")
        favorites = repo.store.favorites(pid)
        channelAdapter?.let { it.favorites = favorites; if (pos >= 0) it.notifyItemChanged(pos) }
        posterAdapter?.let { it.favorites = favorites; if (pos >= 0) it.notifyItemChanged(pos) }
        catAdapter.updateCount(Repository.CAT_FAV, countFavorites())
    }

    // ---------------------------------------------------------------- Live
    private fun onChannelClick(item: StreamItem, pos: Int) {
        if (!usePreview || previewItem?.key == item.key) openPlayer(pos) else startPreview(item)
    }

    private fun openPlayer(pos: Int) {
        if (pos < 0 || pos >= current.size) return
        stopPreview()
        repo.queue = repo.playItems(current)
        PlayerActivity.start(this, pos)
    }

    private fun startPreview(item: StreamItem) {
        val url = repo.urlOf(item) ?: return
        val p = previewPlayer ?: PlayerFactory.create(this, preview = true).also { pl ->
            previewPlayer = pl
            previewView.player = pl
            pl.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val cur = previewItem?.let { repo.urlOf(it) } ?: return
                    if (!previewTriedHls && !PlayerFactory.isHls(cur)) {
                        previewTriedHls = true
                        pl.setMediaItem(PlayerFactory.mediaItem(cur, forceHls = true))
                        pl.prepare()
                    } else {
                        previewHint.text = "Stream nicht verfügbar"
                        previewHint.visible(true)
                    }
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) {
                        previewHint.visible(false)
                        Log.i("NovaPlayer", "preview READY")
                    }
                }
            })
        }
        previewItem = item
        previewTriedHls = false
        previewHint.text = "Lädt …"
        previewHint.visible(true)
        p.setMediaItem(PlayerFactory.mediaItem(url))
        p.prepare()
        p.playWhenReady = true

        previewTitle.text = item.name
        previewLogo.load(item.logo) {
            placeholder(R.drawable.ph_logo)
            error(R.drawable.ph_logo)
            fallback(R.drawable.ph_logo)
        }
        channelAdapter?.setPlaying(item.key)
        loadEpg(item)
    }

    private fun stopPreview() {
        epgJob?.cancel()
        previewPlayer?.release()
        previewPlayer = null
        if (::previewView.isInitialized) previewView.player = null
        previewItem = null
        channelAdapter?.setPlaying(null)
        if (::previewHint.isInitialized) {
            previewHint.text = "OK drücken für Vorschau"
            previewHint.visible(true)
        }
    }

    private fun showEpg(list: List<EpgEntry>) {
        val now = System.currentTimeMillis()
        val cur = list.firstOrNull { it.start <= now && now < it.end } ?: list.firstOrNull()
        if (cur == null) {
            previewNow.text = "Keine Programmdaten"
            previewProgress.visible(false)
            previewEpg.text = ""
            return
        }
        previewNow.text = "${clock(cur.start)} – ${clock(cur.end)}   ${cur.title}"
        val span = cur.end - cur.start
        if (span > 0 && now >= cur.start) {
            previewProgress.max = 1000
            previewProgress.progress = (((now - cur.start) * 1000) / span).toInt().coerceIn(0, 1000)
            previewProgress.visible(true)
        } else previewProgress.visible(false)
        previewEpg.text = list.filter { it.start > cur.start }.take(4)
            .joinToString("\n") { "${clock(it.start)}   ${it.title}" }
    }

    private fun loadEpg(item: StreamItem) {
        epgJob?.cancel()
        previewProgress.visible(false)
        previewEpg.text = ""
        val api = repo.api()
        val sid = item.streamId
        if (api == null || sid == null) {
            previewNow.text = "Keine Programmdaten"
            return
        }
        previewNow.text = "Programm wird geladen …"
        epgJob = lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { api.shortEpg(sid, 5) }
                showEpg(list)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                previewNow.text = "Keine Programmdaten"
            }
        }
    }

    // ---------------------------------------------------------------- Filme / Serien
    private fun onPosterClick(item: StreamItem) {
        if (item.type == ContentType.SERIES && item.url != null) {
            // Serien-Einträge aus M3U-Listen sind direkt abspielbare Episoden
            repo.queue = listOf(repo.playItem(item))
            PlayerActivity.start(this, 0)
            return
        }
        repo.selectedItem = item
        startActivity(Intent(this, DetailActivity::class.java))
    }
}
