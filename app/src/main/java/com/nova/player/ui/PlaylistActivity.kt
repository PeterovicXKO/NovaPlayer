package com.nova.player.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nova.player.App
import com.nova.player.R
import com.nova.player.data.Net
import com.nova.player.data.Playlist
import com.nova.player.data.Repository
import com.nova.player.data.XtreamApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Playlists verwalten. Rechts steht das Web-Panel: QR-Code scannen oder Adresse am
 * Handy/PC öffnen, Geräte-Code eingeben und die Playlist bequem dort eintippen.
 */
class PlaylistActivity : AppCompatActivity() {

    private val repo get() = App.repo
    private lateinit var adapter: PlaylistAdapter
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var btnAddM3u: View
    private lateinit var btnAddXtream: View
    private var startedEmpty = false

    private val storeListener: () -> Unit = {
        if (startedEmpty && repo.store.playlists().isNotEmpty()) {
            // erste Playlist kam über das Web-Panel -> direkt zur Startseite
            toast("Playlist empfangen")
            finish()
        } else reload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlists)

        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        btnAddM3u = findViewById(R.id.btnAddM3u)
        btnAddXtream = findViewById(R.id.btnAddXtream)
        btnAddM3u.focusScale(1.05f)
        btnAddXtream.focusScale(1.05f)

        adapter = PlaylistAdapter(
            onClick = { p ->
                if (repo.store.activeId != p.id) {
                    repo.store.activate(p.id)
                    repo.invalidate()
                }
                finish()
            },
            onLong = { p -> confirmDelete(p) }
        )
        list.layoutManager = LinearLayoutManager(this)
        list.itemAnimator = null
        list.adapter = adapter

        btnAddM3u.setOnClickListener { showAddDialog(xtream = false) }
        btnAddXtream.setOnClickListener { showAddDialog(xtream = true) }

        startedEmpty = repo.store.playlists().isEmpty()
        setupPanel()
        reload()
        repo.store.addListener(storeListener)
    }

    override fun onDestroy() {
        repo.store.removeListener(storeListener)
        super.onDestroy()
    }

    private fun setupPanel() {
        val url = findViewById<TextView>(R.id.panelUrl)
        val code = findViewById<TextView>(R.id.panelCode)
        val qr = findViewById<ImageView>(R.id.qr)
        qr.rounded(10f)
        val addr = App.panel.address()
        val pin = App.panel.pin
        code.text = spacedCode(pin)
        if (addr == null) {
            url.text = "Kein Netzwerk gefunden"
            qr.visible(false)
            return
        }
        url.text = addr.removePrefix("http://")
        val size = (150 * resources.displayMetrics.density).toInt()
        val bmp = qrBitmap("$addr/?pin=$pin", size)
        if (bmp != null) qr.setImageBitmap(bmp) else qr.visible(false)
    }

    private fun reload() {
        val l = repo.store.playlists()
        adapter.submit(l, repo.active()?.id)
        empty.visible(l.isEmpty())
        if (l.isEmpty()) btnAddM3u.requestFocus()
        else list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun confirmDelete(p: Playlist) {
        AlertDialog.Builder(this)
            .setTitle("Playlist löschen?")
            .setMessage("„${p.name}“ wird entfernt. Favoriten dieser Playlist gehen verloren.")
            .setPositiveButton("Löschen") { _, _ -> repo.deletePlaylist(p.id) }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun showAddDialog(xtream: Boolean) {
        val v = layoutInflater.inflate(R.layout.dialog_add_playlist, null)
        val name = v.findViewById<EditText>(R.id.inputName)
        val url = v.findViewById<EditText>(R.id.inputUrl)
        val server = v.findViewById<EditText>(R.id.inputServer)
        val user = v.findViewById<EditText>(R.id.inputUser)
        val pass = v.findViewById<EditText>(R.id.inputPass)
        url.visible(!xtream)
        server.visible(xtream)
        user.visible(xtream)
        pass.visible(xtream)

        val dlg = AlertDialog.Builder(this)
            .setTitle(if (xtream) "Xtream Codes hinzufügen" else "M3U-Playlist hinzufügen")
            .setView(v)
            .setPositiveButton("Speichern", null)
            .setNegativeButton("Abbrechen", null)
            .create()

        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = name.text.toString().trim()
                val playlist: Playlist
                if (xtream) {
                    val s = server.text.toString().trim()
                    val u = user.text.toString().trim()
                    val pw = pass.text.toString().trim()
                    if (s.isEmpty() || u.isEmpty() || pw.isEmpty()) {
                        toast("Bitte Server, Benutzername und Passwort eingeben")
                        return@setOnClickListener
                    }
                    playlist = Repository.xtreamPlaylist(s, u, pw, n)
                } else {
                    val raw = url.text.toString().trim()
                    if (raw.isEmpty()) {
                        toast("Bitte eine Playlist-URL eingeben")
                        return@setOnClickListener
                    }
                    playlist = Repository.playlistFromUrl(raw, n)
                }
                verifyAndSave(playlist, dlg)
            }
        }
        dlg.show()
    }

    private fun verifyAndSave(p: Playlist, dlg: AlertDialog) {
        if (!p.isXtream) {
            dlg.dismiss()
            save(p)
            return
        }
        val btn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
        btn.isEnabled = false
        btn.text = "Prüfe Login …"
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    XtreamApi(Net.http, p.server, p.username, p.password).account()
                }
                dlg.dismiss()
                save(p)
            } catch (e: Exception) {
                toast("Login fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
                btn.isEnabled = true
                btn.text = "Speichern"
            }
        }
    }

    private fun save(p: Playlist) {
        startedEmpty = false
        repo.store.add(p)
        repo.invalidate()
        toast("Playlist „${p.name}“ gespeichert")
        finish()
    }
}
