package com.nova.player

import android.app.Application
import com.nova.player.data.Repository
import com.nova.player.data.Settings

class App : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        Settings.init(this)
        repository = Repository(this)
    }

    companion object {
        lateinit var instance: App
            private set
        val repo: Repository get() = instance.repository
    }
}
