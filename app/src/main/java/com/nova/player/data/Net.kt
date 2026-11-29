package com.nova.player.data

import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "NovaPlayer/1.1 (Linux; Android) ExoPlayerLib"

    /** Für Playlists und API-Aufrufe. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Für Logos/Poster: kurze Timeouts, damit tote Bild-Server die Liste nicht ausbremsen. */
    val images: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .dispatcher(Dispatcher().apply { maxRequests = 12; maxRequestsPerHost = 6 })
            .build()
    }
}
