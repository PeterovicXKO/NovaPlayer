package com.nova.player.ui

import android.os.Bundle
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.nova.player.App
import com.nova.player.R
import com.nova.player.data.ContentType
import com.nova.player.data.Episode
import com.nova.player.data.PlayItem
import com.nova.player.data.StreamItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Detailseite für Filme (Infos, Abspielen, Fortsetzen) und Serien (Staffeln, Episoden). */
class DetailActivity : AppCompatActivity() {

    private val repo get() = App.repo
    private lateinit var item: StreamItem

    private lateinit var backdrop: ImageView
    private lateinit var poster: ImageView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var plot: TextView
    private lateinit var cast: TextView
    private lateinit var btnPlay: TextView
    private lateinit var btnResume: TextView
    private lateinit var btnFav: TextView
    private lateinit var seasonsList: RecyclerView
    private lateinit var episodesList: RecyclerView
    private lateinit var loading: ProgressBar

    private var seasons: Map<Int, List<Episode>> = emptyMap()
    private var currentSeason = 0
    private var seasonAdapter: SeasonAdapter? = null
    private var episodeAdapter: EpisodeAdapter? = null

    private val pid: String get() = repo.active()?.id ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sel = repo.selectedItem
        if (sel == null) {
            finish()
            return
        }
        item = sel
        setContentView(R.layout.activity_detail)

        backdrop = findViewById(R.id.backdrop)
        poster = findViewById(R.id.poster)
        title = findViewById(R.id.title)
        meta = findViewById(R.id.meta)
        plot = findViewById(R.id.plot)
        cast = findViewById(R.id.cast)
        btnPlay = findViewById(R.id.btnPlay)
        btnResume = findViewById(R.id.btnResume)
        btnFav = findViewById(R.id.btnFav)
        seasonsList = findViewById(R.id.seasons)
        episodesList = findViewById(R.id.episodes)
        loading = findViewById(R.id.loading)

        listOf(btnPlay, btnResume, btnFav).forEach { it.focusScale(1.06f) }
        poster.rounded(12f)

        title.text = item.name
        poster.load(item.logo) {
            placeholder(R.drawable.ph_poster)
            error(R.drawable.ph_poster)
            fallback(R.drawable.ph_poster)
        }
        backdrop.load(item.logo)
        meta.text = listOfNotNull(item.year, item.rating?.let { "★ $it" }).joinToString("   ·   ")

        btnFav.setOnClickListener {
            repo.store.toggleFavorite(pid, item.key)
            updateFav()
        }
        updateFav()

        if (item.type == ContentType.SERIES) setupSeries() else setupMovie()
        btnPlay.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        if (!::item.isInitialized) return
        if (item.type == ContentType.MOVIE) updateResume()
        episodeAdapter?.notifyDataSetChanged()
    }

    private fun updateFav() {
        val fav = repo.store.favorites(pid).contains(item.key)
        btnFav.text = if (fav) "★  Favorit" else "☆  Favorit"
    }

    // ---------------------------------------------------------------- Film
    private fun setupMovie() {
        seasonsList.visible(false)
        episodesList.visible(false)
        btnPlay.setOnClickListener { playMovie(fromStart = true) }
        btnResume.setOnClickListener { playMovie(fromStart = false) }
        updateResume()

        val api = repo.api() ?: return
        val sid = item.streamId ?: return
        loading.visible(true)
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { api.vodInfo(sid) }
                showInfo(info.plot, info.genre, info.cast, info.director, info.rating, info.duration, info.year, info.backdrop)
            } catch (e: Exception) {
                // Zusatzinfos sind optional – der Film lässt sich trotzdem abspielen
            } finally {
                loading.visible(false)
            }
        }
    }

    private fun updateResume() {
        val pos = repo.store.position(pid, item.key)
        android.util.Log.i("NovaUi", "detail resume pos=" + pos)
        btnResume.visible(pos > 0)
        if (pos > 0) btnResume.text = "⏯  Fortsetzen (${formatTime(pos)})"
    }

    private fun playMovie(fromStart: Boolean) {
        repo.queue = listOf(repo.playItem(item))
        PlayerActivity.start(this, 0, fromStart)
    }

    // ---------------------------------------------------------------- Serie
    private fun setupSeries() {
        btnResume.visible(false)
        seasonsList.visible(true)
        episodesList.visible(true)

        val sa = SeasonAdapter { s -> showSeason(s) }
        seasonAdapter = sa
        seasonsList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        seasonsList.itemAnimator = null
        seasonsList.adapter = sa

        val ea = EpisodeAdapter(
            resumeOf = { e -> repo.store.position(pid, e.key) },
            onClick = { idx -> playEpisode(idx) }
        )
        episodeAdapter = ea
        episodesList.layoutManager = LinearLayoutManager(this)
        episodesList.itemAnimator = null
        episodesList.adapter = ea

        btnPlay.text = "▶  Abspielen"
        btnPlay.setOnClickListener { playEpisode(firstUnfinishedIndex()) }

        val api = repo.api() ?: return
        val sid = item.streamId ?: item.id
        loading.visible(true)
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { api.seriesInfo(sid) }
                seasons = info.seasons
                showInfo(info.plot, info.genre, info.cast, null, info.rating, null, info.year, info.backdrop)
                val keys = seasons.keys.sorted()
                sa.submit(keys)
                if (keys.isNotEmpty()) showSeason(keys.first())
                else plot.text = (plot.text.toString() + "\n\nKeine Episoden gefunden.").trim()
            } catch (e: Exception) {
                plot.text = "Serie konnte nicht geladen werden: ${e.message}"
            } finally {
                loading.visible(false)
            }
        }
    }

    private fun showSeason(s: Int) {
        currentSeason = s
        seasonAdapter?.select(s)
        episodeAdapter?.submit(seasons[s] ?: emptyList())
    }

    private fun firstUnfinishedIndex(): Int {
        val eps = seasons[currentSeason] ?: return 0
        val i = eps.indexOfFirst { repo.store.position(pid, it.key) > 0 }
        return if (i >= 0) i else 0
    }

    private fun playEpisode(idx: Int) {
        val eps = seasons[currentSeason] ?: return
        if (eps.isEmpty() || idx < 0) return
        repo.queue = eps.map { e ->
            PlayItem(
                key = e.key,
                title = "${item.name} – S${e.season} E${e.number}  ${e.title}",
                url = e.url,
                logo = e.image ?: item.logo
            )
        }
        PlayerActivity.start(this, idx.coerceAtMost(eps.size - 1), false)
    }

    // ---------------------------------------------------------------- gemeinsam
    private fun showInfo(
        p: String?, genre: String?, castText: String?, director: String?,
        rating: String?, duration: String?, year: String?, back: String?
    ) {
        val m = listOfNotNull(
            year ?: item.year,
            (rating ?: item.rating)?.let { "★ $it" },
            duration,
            genre
        ).filter { it.isNotBlank() }
        meta.text = m.joinToString("   ·   ")
        plot.text = p ?: ""
        cast.text = listOfNotNull(
            director?.let { "Regie: $it" },
            castText?.let { "Mit: $it" }
        ).joinToString("\n")
        if (!back.isNullOrBlank()) backdrop.load(back)
    }
}
