package com.nova.player.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
        private const val EXTRA_INDEX = "index"
        private const val EXTRA_FROM_START = "from_start"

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

    private var player: ExoPlayer? = null
    private var queue: List<PlayItem> = emptyList()
    private var index = 0
    private var fromStart = false
    private var triedHls = false
    private var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var epgJob: Job? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideInfo = Runnable { info.visible(false) }

    private val pid: String get() = repo.active()?.id ?: ""
    private val currentItem: PlayItem? get() = queue.getOrNull(index)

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

    override fun onStop() {
        super.onStop()
        savePosition()
        player?.release()
        player = null
        playerView.player = null
        handler.removeCallbacks(hideInfo)
    }

    private fun initPlayer() {
        val p = PlayerFactory.create(this)
        player = p
        playerView.player = p
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = handleError(error)

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> errorText.visible(false)
                    Player.STATE_ENDED -> onEnded()
                    else -> Unit
                }
            }
        })
    }

    private fun play(i: Int, resume: Boolean) {
        val p = player ?: return
        index = i
        val item = currentItem ?: return
        triedHls = false
        errorText.visible(false)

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

    private fun handleError(error: PlaybackException) {
        val p = player ?: return
        val item = currentItem ?: return
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            p.seekToDefaultPosition()
            p.prepare()
            return
        }
        if (!triedHls && !PlayerFactory.isHls(item.url)) {
            triedHls = true
            p.setMediaItem(PlayerFactory.mediaItem(item.url, forceHls = true))
            p.prepare()
            return
        }
        errorText.text = "Stream kann nicht abgespielt werden\n(${error.errorCodeName})"
        errorText.visible(true)
    }

    private fun onEnded() {
        val item = currentItem ?: return
        if (item.live) {
            // Livestream unterbrochen -> neu verbinden
            player?.let { it.seekToDefaultPosition(); it.prepare() }
            return
        }
        repo.store.clearPosition(pid, item.key)
        if (Settings.autoNextEpisode && index < queue.size - 1) play(index + 1, resume = false)
        else finish()
    }

    private fun savePosition() {
        val p = player ?: return
        val item = currentItem ?: return
        if (item.live) return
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
                        now?.let { "Jetzt  ${clock(it.start)}–${clock(it.end)}  ${it.title}" },
                        next?.let { "Danach  ${clock(it.start)}  ${it.title}" }
                    ).joinToString("\n")
                } catch (e: Exception) {
                }
            }
        }
    }

    // ---------------------------------------------------------------- Fernbedienung
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val item = currentItem
        if (event.action == KeyEvent.ACTION_DOWN && item != null && ::playerView.isInitialized) {
            val controllerVisible = playerView.isControllerFullyVisible
            when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); return true }
                KeyEvent.KEYCODE_MENU -> { showOptions(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> if (item.live && !controllerVisible) { zap(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (item.live && !controllerVisible) { zap(1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!item.live && !controllerVisible) { seekBy(-10_000); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!item.live && !controllerVisible) { seekBy(10_000); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    if (item.live && !controllerVisible) showInfo(item)
            }
        }
        return playerView.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    private fun seekBy(ms: Long) {
        val p = player ?: return
        val dur = p.duration
        var target = p.currentPosition + ms
        if (target < 0) target = 0
        if (dur > 0 && target > dur) target = dur - 1000
        p.seekTo(target)
        playerView.showController()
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
