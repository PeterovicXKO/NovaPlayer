package com.nova.player.ui

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.nova.player.App
import com.nova.player.CrashLog
import com.nova.player.R
import com.nova.player.data.Settings

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        bind(R.id.setLiveFormat, {
            "Live-Stream-Format (Xtream):  " + if (Settings.liveFormat == "ts") "MPEG-TS (.ts)" else "HLS (.m3u8)"
        }) {
            Settings.liveFormat = if (Settings.liveFormat == "ts") "m3u8" else "ts"
        }

        bind(R.id.setPreview, {
            "Vorschaufenster in der Senderliste:  " + if (Settings.livePreview) "An" else "Aus (schneller)"
        }) {
            Settings.livePreview = !Settings.livePreview
        }

        bind(R.id.setAudioLang, {
            "Bevorzugte Audiosprache:  " + when (Settings.audioLang) { "de" -> "Deutsch"; "en" -> "Englisch"; else -> "Original" }
        }) {
            Settings.audioLang = when (Settings.audioLang) { "de" -> "en"; "en" -> "orig"; else -> "de" }
        }

        bind(R.id.setSubLang, {
            "Untertitel automatisch:  " + when (Settings.subtitleLang) { "de" -> "Deutsch"; "en" -> "Englisch"; else -> "Aus" }
        }) {
            Settings.subtitleLang = when (Settings.subtitleLang) { "off" -> "de"; "de" -> "en"; else -> "off" }
        }

        bind(R.id.setSubSize, {
            "Untertitelgröße:  " + when (Settings.subtitleSize) { 0 -> "Klein"; 2 -> "Groß"; else -> "Mittel" }
        }) {
            Settings.subtitleSize = (Settings.subtitleSize + 1) % 3
        }

        bind(R.id.setAutoNext, {
            "Nächste Episode automatisch:  " + if (Settings.autoNextEpisode) "An" else "Aus"
        }) {
            Settings.autoNextEpisode = !Settings.autoNextEpisode
        }

        bind(R.id.setCrash, {
            if (CrashLog.read() != null) "Letzten Absturzbericht anzeigen" else "Absturzbericht:  keiner vorhanden"
        }) {
            val text = CrashLog.read()
            if (text != null) {
                AlertDialog.Builder(this)
                    .setTitle("Letzter Absturz")
                    .setMessage(text.take(3000))
                    .setPositiveButton("Schließen", null)
                    .setNegativeButton("Bericht löschen") { _, _ ->
                        CrashLog.clear()
                        recreate()
                    }
                    .show()
            }
        }

        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        val addr = App.panel.address()
        findViewById<TextView>(R.id.about).text =
            "Nova Player $version\n" +
            (if (addr != null) "Web-Panel: $addr  ·  Code: ${spacedCode(App.panel.pin)}\n" else "") +
            "Im Player: MENÜ = Audiospur, Untertitel, Bildformat  ·  ▲▼ / CH± = Sender wechseln  ·  ◀▶ = 10 s spulen"

        findViewById<TextView>(R.id.setLiveFormat).requestFocus()
    }

    private fun bind(id: Int, label: () -> String, onClick: () -> Unit) {
        val v = findViewById<TextView>(id)
        v.text = label()
        v.focusScale(1.02f)
        v.setOnClickListener {
            onClick()
            v.text = label()
        }
    }
}
