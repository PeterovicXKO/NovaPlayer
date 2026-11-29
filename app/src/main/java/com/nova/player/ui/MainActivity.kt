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
    private lateinit var panelInfo: TextView
    private lateinit var counts: Map<ContentType, TextView>
    private var shownPid: String? = null
    private var askedForPlaylist = false
    private var loadJob: Job? = null
    private var resumed = false

    private val storeListener: () -> Unit = {
        // Playlist wurde geändert (z. B. über das Web-Panel) -> Startseite neu aufbauen
        shownPid = null
        if (resumed) refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        playlistName = findViewById(R.id.playlistName)
        accountInfo = findViewById(R.id.accountInfo)
        status = findViewById(R.id.status)
        panelInfo = findViewById(R.id.panelInfo)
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
            repo.refresh()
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
        repo.store.addListener(storeListener)
    }

    override fun onDestroy() {
        repo.store.removeListener(storeListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        val addr = App.panel.address()
        panelInfo.text = if (addr != null)
            "Web-Panel:  $addr   ·   Code:  ${spacedCode(App.panel.pin)}"
        else "Web-Panel: kein Netzwerk gefunden"
        refresh()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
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
        askedForPlaylist = false
        if (shownPid == p.id) return
        shownPid = p.id

        playlistName.text = p.name
        accountInfo.text = if (p.isXtream) "Xtream Codes" else "M3U-Playlist"
        status.text = ""
        for (t in ContentType.values()) {
            val c = repo.cached(t)
            counts[t]?.text = if (c != null) "${c.items.size} Einträge" else "Lädt …"
        }

        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            // Nacheinander laden: viele Anbieter erlauben nur eine Verbindung gleichzeitig
            for (t in ContentType.values()) {
                try {
                    val catalog = repo.load(t)
                    counts[t]?.text = "${catalog.items.size} Einträge"
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    counts[t]?.text = "Nicht geladen"
                    shownPid = null   // beim nächsten Öffnen der Startseite erneut versuchen
                    status.text = "Fehler beim Laden: ${e.message ?: e.javaClass.simpleName}"
                    if (!p.isXtream) {
                        ContentType.values().forEach { other -> if (other != t) counts[other]?.text = "Nicht geladen" }
                        break
                    }
                }
            }
            android.util.Log.i(
                "NovaUi",
                "home ready " + ContentType.values().joinToString(" ") { t -> t.name + "=" + (repo.cached(t)?.items?.size ?: -1) }
            )
            if (p.isXtream) {
                try {
                    val acc = repo.account()
                    if (acc != null) {
                        val parts = mutableListOf<String>()
                        acc.status?.let { parts += it }
                        parts += acc.expires?.let { "gültig bis ${formatDate(it * 1000)}" } ?: "unbegrenzt"
                        acc.maxConnections?.let { parts += "$it Verbindung(en)" }
                        accountInfo.text = parts.joinToString("  ·  ")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Kontoinfo ist nur Beiwerk
                }
            }
        }
    }
}
