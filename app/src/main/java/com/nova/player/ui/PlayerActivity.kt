package com.nova.player.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.TrackSelectionDialogBuilder
import coil.load
import com.nova.player.App
import com.nova.player.R
import com.nova.player.data.PlayItem
import com.nova.player.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Vollbild-Player (Media3/ExoPlayer).
 * Live: ▲/▼ oder CH+/CH- zappen, OK = Infoleiste.
 * VOD: ◀/▶ spulen 10 s, Fortsetzen, nächste Episode automatisch.
 * MENÜ-Taste: Audiospur, Untertitel, Seitenverhältnis.
 */
class PlayerActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "NovaPlayer"
        private const val EXTRA_INDEX = "index"
        private const val EXTRA_FROM_START = "from_start"
        private const val MAX_RETRIES = 4

        fun start(ctx: Context, index: Int, fromStart: Boolean = false) {
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .putExtra(EXTRA_INDEX, index)
                    .putExtra(EXTRA_FROM_START, fromStart)
            )
        }
    }

    private val repo get() = App.repo
    private lateinit var playerView: PlayerView
    private lateinit var info: View
    private lateinit var infoNumber: TextView
    private lateinit var infoLogo: ImageView
    private lateinit var infoTitle: TextView
    private lateinit var infoEpg: TextView
    private lateinit var errorText: TextView
    private lateinit var seekInfo: TextView

    private var player: ExoPlayer? = null
    private var queue: List<PlayItem> = emptyList()
    private var index = 0
    private var current: PlayItem? = null
    private var fromStart = false
    private var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var epgJob: Job? = null

    // Fehlerbehandlung für den aktuellen Eintrag
    private var forceHls = false
    private var everReady = false
    private var errors = 0

    private val handler = Handler(Looper.getMainLooper())
    private val hideInfo = Runnable { info.visible(false) }
    private val hideSeek = Runnable { seekInfo.visible(false) }
    private val retry = Runnable { restartCurrent() }

    private val pid: String get() = repo.active()?.id ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.playerView)
        info = findViewById(R.id.info)
        infoNumber = findViewById(R.id.infoNumber)
        infoLogo = findViewById(R.id.infoLogo)
        infoTitle = findViewById(R.id.infoTitle)
        infoEpg = findViewById(R.id.infoEpg)
        errorText = findViewById(R.id.errorText)
        seekInfo = findViewById(R.id.seekInfo)
        infoLogo.rounded(8f)

        queue = repo.queue
        if (queue.isEmpty()) {
            finish()
            return
        }
        index = (savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0))
            .coerceIn(0, queue.size - 1)
        fromStart = intent.getBooleanExtra(EXTRA_FROM_START, false)

        playerView.setShowSubtitleButton(true)
        playerView.controllerShowTimeoutMs = 4000
        // Steuerleiste nur auf Tastendruck: so funktionieren Zappen und Spulen sofort nach dem Start
        playerView.controllerAutoShow = false
        playerView.requestFocus()
        applySubtitleStyle()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (playerView.isControllerFullyVisible) playerView.hideController()
                else finish()
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
    }

    override fun onStart() {
        super.onStart()
        if (queue.isEmpty()) return
        initPlayer()
        play(index, resume = !fromStart)
        fromStart = false
    }

    override fun onPause() {
        super.onPause()
        // schon hier speichern: die Detailseite liest die Position, bevor onStop läuft
        savePosition()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        epgJob?.cancel()
        savePosition()
        player?.release()
        player = null
        playerView.player = null
    }

    private fun initPlayer() {
        val p = PlayerFactory.create(this)
        player = p
        playerView.player = p
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = handleError(error)

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        everReady = true
                        errors = 0
                        errorText.visible(false)
                        Log.i(TAG, "READY " + (current?.title ?: ""))
                    }
                    Player.STATE_ENDED -> onEnded()
                    else -> Unit
                }
            }
        })
    }

    private fun play(i: Int, resume: Boolean) {
        val p = player ?: return
        val item = queue.getOrNull(i) ?: return
        index = i
        current = item
        forceHls = false
        everReady = false
        errors = 0
        handler.removeCallbacks(retry)
        errorText.visible(false)
        seekInfo.visible(false)

        if (item.url.isEmpty()) {
            showError("Für diesen Eintrag gibt es keine Stream-Adresse")
            return
        }
        Log.i(TAG, "play " + item.title)
        p.setMediaItem(PlayerFactory.mediaItem(item.url))
        if (!item.live && resume) {
            val pos = repo.store.position(pid, item.key)
            if (pos > 0) {
                p.seekTo(pos)
                toast("Fortgesetzt bei ${formatTime(pos)}")
            }
        }
        p.prepare()
        p.playWhenReady = true
        showInfo(item)
    }

    /** Verbindet den aktuellen Eintrag neu (nach Fehlern oder Stream-Ende bei Live). */
    private fun restartCurrent() {
        val p = player ?: return
        val item = current ?: return
        if (!item.live && everReady) {
            // Film/Serie: an der aktuellen Stelle weitermachen
            p.prepare()
            return
        }
        p.setMediaItem(PlayerFactory.mediaItem(item.url, forceHls))
        p.prepare()
        p.playWhenReady = true
    }

    private fun showError(text: String) {
        errorText.text = text
        errorText.visible(true)
    }

    private fun handleError(error: PlaybackException) {
        val p = player ?: return
        val item = current ?: return
        Log.i(TAG, "ERROR " + error.errorCodeName + " " + item.title)

        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            p.seekToDefaultPosition()
            p.prepare()
            return
        }
        errors++

        // 1. Versuch bei Startproblemen: dieselbe Adresse als HLS lesen (manche Server liefern HLS ohne .m3u8)
        if (!everReady && errors == 1 && !PlayerFactory.isHls(item.url)) {
            forceHls = true
            restartCurrent()
            return
        }
        if (!everReady && errors == 2 && forceHls) forceHls = false

        // danach: ein paar Mal neu verbinden, statt sofort aufzugeben
        val mayRetry = if (item.live) errors <= MAX_RETRIES else everReady && errors <= 2
        if (mayRetry) {
            showError("Verbindung wird wiederhergestellt …")
            handler.removeCallbacks(retry)
            handler.postDelayed(retry, 1200L * errors)
            return
        }
        showError("Stream kann nicht abgespielt werden\n(${error.errorCodeName})")
    }

    private fun onEnded() {
        val item = current ?: return
        if (item.live) {
            // Livestream vom Server beendet -> neu verbinden
            handler.removeCallbacks(retry)
            handler.postDelayed(retry, 1000)
            return
        }
        repo.store.clearPosition(pid, item.key)
        if (Settings.autoNextEpisode && index < queue.size - 1) play(index + 1, resume = false)
        else finish()
    }

    private fun savePosition() {
        val p = player ?: return
        val item = current ?: return
        if (item.live || !everReady) return
        repo.store.savePosition(pid, item.key, p.currentPosition, p.duration)
    }

    private fun zap(delta: Int) {
        if (queue.size < 2) return
        val n = ((index + delta) % queue.size + queue.size) % queue.size
        play(n, resume = false)
    }

    private fun showInfo(item: PlayItem) {
        infoNumber.text = if (item.live) (index + 1).toString() else ""
        infoNumber.visible(item.live)
        infoTitle.text = item.title
        infoLogo.load(item.logo) {
            placeholder(R.drawable.ph_logo)
            error(R.drawable.ph_logo)
            fallback(R.drawable.ph_logo)
        }
        infoEpg.text = ""
        info.visible(true)
        handler.removeCallbacks(hideInfo)
        handler.postDelayed(hideInfo, 5000)

        epgJob?.cancel()
        val api = repo.api()
        val sid = item.streamId
        if (item.live && api != null && sid != null) {
            epgJob = lifecycleScope.launch {
                try {
                    val list = withContext(Dispatchers.IO) { api.shortEpg(sid, 2) }
                    val now = list.getOrNull(0)
                    val next = list.getOrNull(1)
                    infoEpg.text = listOfNotNull(
                        now?.let { "Jetzt   ${clock(it.start)} – ${clock(it.end)}   ${it.title}" },
                        next?.let { "Danach   ${clock(it.start)}   ${it.title}" }
                    ).joinToString("\n")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // ohne EPG geht es auch
                }
            }
        }
    }

    // ---------------------------------------------------------------- Fernbedienung
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::playerView.isInitialized) return super.dispatchKeyEvent(event)
        val item = current
        if (item != null) {
            // Wichtig: Drücken UND Loslassen selbst verbrauchen. Sonst blendet die Steuerleiste
            // sich beim Loslassen ein und blockiert den nächsten Tastendruck.
            val down = event.action == KeyEvent.ACTION_DOWN
            val first = down && event.repeatCount == 0
            val controllerVisible = playerView.isControllerFullyVisible
            val handled = when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP -> { if (first) zap(-1); true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (first) zap(1); true }
                KeyEvent.KEYCODE_MENU -> { if (first) showOptions(); true }
                KeyEvent.KEYCODE_DPAD_UP ->
                    if (item.live && !controllerVisible) { if (first) zap(-1); true } else false
                KeyEvent.KEYCODE_DPAD_DOWN ->
                    if (item.live && !controllerVisible) { if (first) zap(1); true } else false
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                    if (!item.live && !controllerVisible) { if (down) seekBy(-10_000); true } else false
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                    if (!item.live && !controllerVisible) { if (down) seekBy(10_000); true } else false
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    if (item.live && !controllerVisible) { if (first) showInfo(item); true } else false
                else -> false
            }
            if (handled) return true
        }
        return playerView.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    /** Spult, ohne die Steuerleiste einzublenden – so kann man ◀/▶ mehrfach hintereinander drücken. */
    private fun seekBy(ms: Long) {
        val p = player ?: return
        val dur = p.duration
        var target = p.currentPosition + ms
        if (target < 0) target = 0
        if (dur > 0 && target > dur - 2000) target = (dur - 2000).coerceAtLeast(0)
        p.seekTo(target)
        Log.i(TAG, "seek to " + target)
        seekInfo.text = (if (ms > 0) "▶▶  " else "◀◀  ") + formatTime(target) +
            (if (dur > 0) "  /  " + formatTime(dur) else "")
        seekInfo.visible(true)
        handler.removeCallbacks(hideSeek)
        handler.postDelayed(hideSeek, 1500)
    }

    // ---------------------------------------------------------------- Optionen
    private fun showOptions() {
        val p = player ?: return
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "Einpassen",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "Strecken",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom"
        )
        val currentMode = modes.firstOrNull { it.first == resizeMode }?.second ?: "Einpassen"
        val entries = arrayOf(
            "Audiospur",
            "Untertitel",
            "Bildformat: $currentMode",
            "Untertitelgröße: " + when (Settings.subtitleSize) { 0 -> "Klein"; 2 -> "Groß"; else -> "Mittel" }
        )
        AlertDialog.Builder(this)
            .setTitle("Optionen")
            .setItems(entries) { _, which ->
                when (which) {
                    0 -> TrackSelectionDialogBuilder(this, "Audiospur", p, C.TRACK_TYPE_AUDIO)
                        .build().show()
                    1 -> TrackSelectionDialogBuilder(this, "Untertitel", p, C.TRACK_TYPE_TEXT)
                        .setShowDisableOption(true)
                        .build().show()
                    2 -> {
                        val i = modes.indexOfFirst { it.first == resizeMode }
                        val next = modes[(i + 1) % modes.size]
                        resizeMode = next.first
                        playerView.resizeMode = resizeMode
                        toast("Bildformat: ${next.second}")
                    }
                    3 -> {
                        Settings.subtitleSize = (Settings.subtitleSize + 1) % 3
                        applySubtitleStyle()
                    }
                }
            }
            .show()
    }

    private fun applySubtitleStyle() {
        val sv = playerView.subtitleView ?: return
        sv.setStyle(
            CaptionStyleCompat(
                Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null
            )
        )
        val factor = when (Settings.subtitleSize) { 0 -> 0.85f; 2 -> 1.4f; else -> 1.1f }
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * factor)
    }
}
