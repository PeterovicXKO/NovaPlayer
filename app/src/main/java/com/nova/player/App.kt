package com.nova.player

import android.app.Application
import android.content.Context
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.nova.player.data.Net
import com.nova.player.data.Repository
import com.nova.player.data.Settings
import com.nova.player.web.Panel
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application(), ImageLoaderFactory {
    lateinit var repository: Repository
        private set
    lateinit var webPanel: Panel
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        Settings.init(this)
        repository = Repository(this)
        webPanel = Panel(this, repository)
        webPanel.start()
    }

    /** Bilder: klein dekodieren, auf Platte puffern, wenig Arbeitsspeicher belegen. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Net.images }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.12).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "images"))
                .maxSizeBytes(96L * 1024 * 1024)
                .build()
        }
        .allowRgb565(true)
        .crossfade(false)
        .respectCacheHeaders(false)
        .build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            try {
                coil.Coil.imageLoader(this).memoryCache?.clear()
            } catch (e: Exception) {
                // egal
            }
        }
    }

    companion object {
        lateinit var instance: App
            private set
        val repo: Repository get() = instance.repository
        val panel: Panel get() = instance.webPanel
    }
}

/** Schreibt bei einem Absturz die Ursache in eine Datei – einsehbar in den Einstellungen und im Web-Panel. */
object CrashLog {
    private var file: File? = null

    fun install(ctx: Context) {
        file = File(ctx.filesDir, "last_crash.txt")
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val rt = Runtime.getRuntime()
                val text = "Zeit: " + SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date()) + "\n" +
                    "Version: " + version + "\n" +
                    "Gerät: " + Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")\n" +
                    "Speicher: " + ((rt.totalMemory() - rt.freeMemory()) shr 20) + " von " + (rt.maxMemory() shr 20) + " MB belegt\n" +
                    "Thread: " + thread.name + "\n\n" + sw
                file?.writeText(text)
            } catch (ignored: Throwable) {
                // beim Absturz nichts mehr riskieren
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(): String? = try {
        val f = file
        if (f != null && f.exists()) f.readText().ifBlank { null } else null
    } catch (e: Exception) {
        null
    }

    fun clear() {
        try { file?.delete() } catch (e: Exception) { }
    }
}
