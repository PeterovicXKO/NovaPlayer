package com.nova.player.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.nova.player.App
import com.nova.player.R
import com.nova.player.data.ContentType
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Startbildschirm im IBO-Stil: große Kacheln Live TV / Filme / Serien. */
class MainActivity : AppCompatActivity() {

    private val repo get() = App.repo
    private lateinit var playlistName: TextView
    private lateinit var accountInfo: TextView
    private lateinit var status: TextView
    private lateinit var counts: Map<ContentType, TextView>
    private var shownPid: String? = null
    private var askedForPlaylist = false
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        playlistName = findViewById(R.id.playlistName)
        accountInfo = findViewById(R.id.accountInfo)
        status = findViewById(R.id.status)
        counts = mapOf(
            ContentType.LIVE to findViewById<TextView>(R.id.countLive),
            ContentType.MOVIE to findViewById<TextView>(R.id.countMovies),
            ContentType.SERIES to findViewById<TextView>(R.id.countSeries)
        )

        mapOf(
            R.id.tileLive to ContentType.LIVE,
            R.id.tileMovies to ContentType.MOVIE,
            R.id.tileSeries to ContentType.SERIES
        ).forEach { (id, type) ->
            findViewById<View>(id).apply {
                focusScale(1.05f)
                setOnClickListener { BrowseActivity.start(this@MainActivity, type) }
            }
        }

        findViewById<View>(R.id.btnPlaylists).setOnClickListener {
            startActivity(Intent(this, PlaylistActivity::class.java))
        }
        findViewById<View>(R.id.btnReload).setOnClickListener {
            repo.invalidate()
            shownPid = null
            refresh()
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        listOf(R.id.btnPlaylists, R.id.btnReload, R.id.btnSettings).forEach {
            findViewById<View>(it).focusScale(1.05f)
        }
        findViewById<View>(R.id.tileLive).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val p = repo.active()
        if (p == null) {
            if (askedForPlaylist) {
                finish()
                return
            }
            askedForPlaylist = true
            startActivity(Intent(this, PlaylistActivity::class.java))
            return
        }
        if (shownPid == p.id) return
        shownPid = p.id

        playlistName.text = p.name
        accountInfo.text = if (p.isXtream) "Xtream Codes" else "M3U-Playlist"
        counts.values.forEach { it.text = "Lädt …" }
        status.text = ""

        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            if (p.isXtream) {
                try {
                    val acc = repo.account()
                    if (acc != null) {
                        val parts = mutableListOf<String>()
                        acc.status?.let { parts += "Status: $it" }
                        parts += acc.expires?.let { "Gültig bis ${formatDate(it * 1000)}" } ?: "Unbegrenzt"
                        acc.maxConnections?.let { parts += "Verbindungen: $it" }
                        accountInfo.text = parts.joinToString("  ·  ")
                    }
                } catch (e: Exception) {
                    accountInfo.text = "Konto: ${e.message}"
                }
            }
            for (t in ContentType.values()) {
                try {
                    val (_, items) = repo.load(t)
                    counts[t]?.text = "${items.size} Einträge"
                } catch (e: Exception) {
                    counts[t]?.text = "Fehler"
                    status.text = "Fehler beim Laden: ${e.message ?: e.javaClass.simpleName}"
                    if (!p.isXtream) break
                }
            }
        }
    }
}
