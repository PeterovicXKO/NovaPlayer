package com.nova.player.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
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
import com.nova.player.data.Repository
import com.nova.player.data.StreamItem
import com.nova.player.data.label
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
    private lateinit var loading: ProgressBar
    private lateinit var empty: TextView

    private lateinit var previewPanel: View
    private lateinit var previewView: PlayerView
    private lateinit var previewHint: TextView
    private lateinit var previewLogo: ImageView
    private lateinit var previewTitle: TextView
    private lateinit var previewEpg: TextView

    private lateinit var catAdapter: CategoryAdapter
    private var channelAdapter: ChannelAdapter? = null
    private var posterAdapter: PosterAdapter? = null

    private var allItems: List<StreamItem> = emptyList()
    private var current: List<StreamItem> = emptyList()
    private var currentCat: String = Repository.CAT_ALL
    private var currentCatName: String = "Alle"

    private var previewPlayer: ExoPlayer? = null
    private var previewItem: StreamItem? = null
    private var previewTriedHls = false

    private val handler = Handler(Looper.getMainLooper())
    private var pendingCat: Runnable? = null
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
        previewEpg = findViewById(R.id.previewEpg)

        findViewById<TextView>(R.id.title).text = type.label()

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
        catList.adapter = catAdapter

        contentList.itemAnimator = null
        if (type == ContentType.LIVE) {
            val a = ChannelAdapter(
                onClick = { item, pos -> onChannelClick(item, pos) },
                onLong = { item, pos -> toggleFavorite(item, pos) },
                onFocus = { _, _ -> }
            )
            channelAdapter = a
            contentList.layoutManager = LinearLayoutManager(this)
            contentList.adapter = a
            previewPanel.visible(true)
        } else {
            val a = PosterAdapter(
                onClick = { item, _ -> onPosterClick(item) },
                onLong = { item, pos -> toggleFavorite(item, pos) }
            )
            posterAdapter = a
            contentList.layoutManager = GridLayoutManager(this, 5)
            contentList.adapter = a
            previewPanel.visible(false)
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter()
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
                val (cats, items) = repo.load(type)
                allItems = items
                val favs = repo.store.favorites(pid)
                val counts = items.groupingBy { it.categoryId }.eachCount()

                val rows = mutableListOf<CategoryRow>()
                rows += CategoryRow(Repository.CAT_ALL, "Alle", items.size)
                rows += CategoryRow(Repository.CAT_FAV, "★ Favoriten", items.count { favs.contains(it.key) })
                if (type == ContentType.MOVIE) {
                    val resume = repo.store.resumeKeys(pid)
                    rows += CategoryRow(Repository.CAT_RESUME, "▶ Weiterschauen", items.count { resume.contains(it.key) })
                }
                val known = HashSet<String>()
                cats.forEach {
                    known += it.id
                    rows += CategoryRow(it.id, it.name, counts[it.id] ?: 0)
                }
                // Kategorien, die nur in den Streams vorkommen
                counts.keys.filter { it.isNotEmpty() && !known.contains(it) }.forEach {
                    rows += CategoryRow(it, it, counts[it] ?: 0)
                }

                catAdapter.submit(rows)
                selectCategory(rows[0])
                catList.post {
                    catList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }
            } catch (e: Exception) {
                empty.text = "Fehler beim Laden:\n${e.message ?: e.javaClass.simpleName}"
                empty.visible(true)
            } finally {
                loading.visible(false)
            }
        }
    }

    private fun selectCategory(row: CategoryRow) {
        currentCat = row.id
        currentCatName = row.name
        catAdapter.select(row.id)
        if (search.text.isNotEmpty()) search.setText("") // löst applyFilter aus
        else applyFilter()
    }

    private fun applyFilter() {
        filterJob?.cancel()
        val q = search.text.toString().trim()
        val cat = currentCat
        val favs = repo.store.favorites(pid)
        val resume = if (cat == Repository.CAT_RESUME) repo.store.resumeKeys(pid) else emptySet()
        val source = allItems

        filterJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                val base = if (q.isNotEmpty()) source else when (cat) {
                    Repository.CAT_ALL -> source
                    Repository.CAT_FAV -> source.filter { favs.contains(it.key) }
                    Repository.CAT_RESUME -> source.filter { resume.contains(it.key) }
                    else -> source.filter { it.categoryId == cat }
                }
                if (q.isEmpty()) base else base.filter { it.name.contains(q, ignoreCase = true) }
            }
            current = result
            header.text = if (q.isNotEmpty()) "Suche „$q“ · ${result.size}" else "$currentCatName · ${result.size}"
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
                "Noch keine Favoriten.\nLange OK drücken, um etwas hinzuzufügen."
            else "Keine Einträge"
            empty.visible(result.isEmpty() && !loading.isShown)
        }
    }

    private fun focusFirstContent() {
        val lm = contentList.layoutManager ?: return
        val v = lm.findViewByPosition(0) ?: contentList.getChildAt(0) ?: return
        val target = v.findViewById<View>(R.id.card) ?: v
        target.requestFocus()
    }

    private fun refreshFavorites() {
        if (allItems.isEmpty()) return
        val favs = repo.store.favorites(pid)
        channelAdapter?.let { it.favorites = favs; it.notifyDataSetChanged() }
        posterAdapter?.let { it.favorites = favs; it.notifyDataSetChanged() }
        catAdapter.updateCount(Repository.CAT_FAV, allItems.count { favs.contains(it.key) })
        if (type == ContentType.MOVIE) {
            val resume = repo.store.resumeKeys(pid)
            catAdapter.updateCount(Repository.CAT_RESUME, allItems.count { resume.contains(it.key) })
        }
    }

    private fun toggleFavorite(item: StreamItem, pos: Int) {
        val now = repo.store.toggleFavorite(pid, item.key)
        toast(if (now) "Zu Favoriten hinzugefügt" else "Aus Favoriten entfernt")
        val favs = repo.store.favorites(pid)
        channelAdapter?.let { it.favorites = favs; if (pos >= 0) it.notifyItemChanged(pos) }
        posterAdapter?.let { it.favorites = favs; if (pos >= 0) it.notifyItemChanged(pos) }
        catAdapter.updateCount(Repository.CAT_FAV, allItems.count { favs.contains(it.key) })
    }

    // ---------------------------------------------------------------- Live
    private fun onChannelClick(item: StreamItem, pos: Int) {
        if (previewItem?.key == item.key) openPlayer(pos) else startPreview(item)
    }

    private fun openPlayer(pos: Int) {
        if (pos < 0) return
        repo.queue = current.map { it.toPlayItem() }
        stopPreview()
        PlayerActivity.start(this, pos)
    }

    private fun startPreview(item: StreamItem) {
        val url = item.url ?: return
        val p = previewPlayer ?: PlayerFactory.create(this).also { pl ->
            previewPlayer = pl
            previewView.player = pl
            pl.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val cur = previewItem?.url ?: return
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
                    if (state == Player.STATE_READY) previewHint.visible(false)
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
        previewPlayer?.release()
        previewPlayer = null
        previewView.player = null
        previewItem = null
        channelAdapter?.setPlaying(null)
        if (::previewHint.isInitialized) {
            previewHint.text = "OK drücken für Vorschau"
            previewHint.visible(true)
        }
    }

    private fun loadEpg(item: StreamItem) {
        epgJob?.cancel()
        val api = repo.api()
        val sid = item.streamId
        if (api == null || sid == null) {
            previewEpg.text = "Keine EPG-Daten"
            return
        }
        previewEpg.text = "EPG wird geladen …"
        epgJob = lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { api.shortEpg(sid, 5) }
                previewEpg.text = if (list.isEmpty()) "Keine EPG-Daten" else
                    list.joinToString("\n") { "${clock(it.start)} – ${clock(it.end)}   ${it.title}" }
            } catch (e: Exception) {
                previewEpg.text = "Keine EPG-Daten"
            }
        }
    }

    // ---------------------------------------------------------------- Filme / Serien
    private fun onPosterClick(item: StreamItem) {
        if (item.type == ContentType.SERIES && item.url != null) {
            // Serien-Einträge aus M3U-Listen sind direkt abspielbare Episoden
            repo.queue = listOf(item.toPlayItem())
            PlayerActivity.start(this, 0)
            return
        }
        repo.selectedItem = item
        startActivity(Intent(this, DetailActivity::class.java))
    }
}
