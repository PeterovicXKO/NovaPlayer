package com.nova.player.data

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "NovaPlayer/1.0 (Linux; Android) ExoPlayerLib"

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
