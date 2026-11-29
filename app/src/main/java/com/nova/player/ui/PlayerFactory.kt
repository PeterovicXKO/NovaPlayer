package com.nova.player.ui

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.nova.player.data.Net
import com.nova.player.data.Settings

object PlayerFactory {

    /**
     * @param preview kleines Vorschaufenster: deutlich kleinerer Puffer, damit zwei Player
     *                (Vorschau + Vollbild) nie gleichzeitig viel Speicher belegen.
     */
    fun create(ctx: Context, preview: Boolean = false): ExoPlayer {
        val app = ctx.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(20_000)
        val dataSource = DefaultDataSource.Factory(app, http)

        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )

        val mediaSourceFactory = DefaultMediaSourceFactory(dataSource, extractors)
        val renderers = DefaultRenderersFactory(app).setEnableDecoderFallback(true)

        // Der Videopuffer liegt im App-Speicher. Ohne Obergrenze reserviert ExoPlayer bis zu
        // ~130 MB – auf einem Fire TV Stick führt das bei hohen Bitraten zum Absturz.
        val mb = 1024L * 1024L
        val budget = if (preview) 8 * mb else (Runtime.getRuntime().maxMemory() / 6).coerceIn(16 * mb, 48 * mb)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(if (preview) 4_000 else 10_000, if (preview) 8_000 else 30_000, 1_200, 2_500)
            .setTargetBufferBytes(budget.toInt())
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val player = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            !preview
        )

        val b = player.trackSelectionParameters.buildUpon()
        when (Settings.audioLang) {
            "de" -> b.setPreferredAudioLanguage("de")
            "en" -> b.setPreferredAudioLanguage("en")
        }
        val sub = Settings.subtitleLang
        if (sub != "off" && !preview) {
            b.setPreferredTextLanguage(sub)
            b.setSelectUndeterminedTextLanguage(true)
        }
        player.trackSelectionParameters = b.build()
        return player
    }

    fun mediaItem(url: String, forceHls: Boolean = false): MediaItem {
        val b = MediaItem.Builder().setUri(url)
        if (forceHls || isHls(url)) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    fun isHls(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }
}
