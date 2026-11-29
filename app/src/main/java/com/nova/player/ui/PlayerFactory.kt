package com.nova.player.ui

import android.content.Context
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

    fun create(ctx: Context): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val dataSource = DefaultDataSource.Factory(ctx, http)

        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )

        val mediaSourceFactory = DefaultMediaSourceFactory(dataSource, extractors)
        val renderers = DefaultRenderersFactory(ctx).setEnableDecoderFallback(true)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 2_000, 4_000)
            .build()

        val player = ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        val b = player.trackSelectionParameters.buildUpon()
        when (Settings.audioLang) {
            "de" -> b.setPreferredAudioLanguage("de")
            "en" -> b.setPreferredAudioLanguage("en")
        }
        val sub = Settings.subtitleLang
        if (sub != "off") {
            b.setPreferredTextLanguage(sub)
            b.setSelectUndeterminedTextLanguage(true)
        }
        player.trackSelectionParameters = b.build()
        return player
    }

    fun mediaItem(url: String, forceHls: Boolean = false): MediaItem {
        val b = MediaItem.Builder().setUri(url)
        val path = url.substringBefore('?').lowercase()
        if (forceHls || path.endsWith(".m3u8") || path.endsWith(".m3u")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    fun isHls(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }
}
