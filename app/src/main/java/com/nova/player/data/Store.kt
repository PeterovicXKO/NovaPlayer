package com.nova.player.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList

/** Playlists, Favoriten und Wiedergabepositionen (lokal, SharedPreferences). */
class PlaylistStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
    private val resume = ctx.getSharedPreferences("nova_resume", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Wird im UI-Thread aufgerufen, wenn sich Playlists ändern (auch über das Web-Panel). */
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun notifyChanged() { main.post { listeners.forEach { it() } } }

    @Synchronized
    fun playlists(): List<Playlist> {
        val arr = try { JSONArray(prefs.getString("playlists", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { Playlist.fromJson(it) }
    }

    private fun saveAll(list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("playlists", arr.toString()).commit()
    }

    /** Fügt hinzu und macht die Playlist aktiv. */
    @Synchronized
    fun add(p: Playlist) {
        saveAll(playlists().filter { it.id != p.id } + p)
        prefs.edit().putString("active", p.id).commit()
        notifyChanged()
    }

    @Synchronized
    fun remove(id: String) {
        val rest = playlists().filter { it.id != id }
        saveAll(rest)
        val e = prefs.edit().remove("fav_$id")
        if (prefs.getString("active", null) == id) e.putString("active", rest.firstOrNull()?.id)
        e.commit()
        notifyChanged()
    }

    @Synchronized
    fun activate(id: String): Boolean {
        if (playlists().none { it.id == id }) return false
        prefs.edit().putString("active", id).commit()
        notifyChanged()
        return true
    }

    val activeId: String? get() = prefs.getString("active", null)

    @Synchronized
    fun active(): Playlist? {
        val all = playlists()
        val id = activeId
        return all.firstOrNull { it.id == id } ?: all.firstOrNull()
    }

    /** Sechsstelliger Geräte-Code für das Web-Panel. */
    val pin: String
        @Synchronized get() {
            prefs.getString("pin", null)?.let { return it }
            val p = (100000 + SecureRandom().nextInt(900000)).toString()
            prefs.edit().putString("pin", p).commit()
            return p
        }

    // ---- Favoriten ----
    fun favorites(pid: String): Set<String> = prefs.getStringSet("fav_$pid", emptySet())?.toSet() ?: emptySet()

    /** @return true, wenn jetzt Favorit */
    fun toggleFavorite(pid: String, key: String): Boolean {
        val set = favorites(pid).toMutableSet()
        val now = if (set.contains(key)) { set.remove(key); false } else { set.add(key); true }
        prefs.edit().putStringSet("fav_$pid", set).apply()
        return now
    }

    // ---- Weiterschauen ----
    private fun rk(pid: String, key: String) = "$pid#$key"

    fun position(pid: String, key: String): Long = resume.getLong(rk(pid, key), 0L)

    fun savePosition(pid: String, key: String, pos: Long, duration: Long) {
        val e = resume.edit()
        if (duration > 0 && pos > 15_000 && pos < duration - 60_000) e.putLong(rk(pid, key), pos)
        else e.remove(rk(pid, key))
        e.apply()
    }

    fun clearPosition(pid: String, key: String) { resume.edit().remove(rk(pid, key)).apply() }

    fun resumeKeys(pid: String): Set<String> =
        resume.all.keys.filter { it.startsWith("$pid#") }.map { it.substringAfter('#') }.toSet()
}

object Settings {
    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
    }

    /** "ts" oder "m3u8" für Xtream-Livestreams */
    var liveFormat: String
        get() = prefs.getString("live_format", "ts") ?: "ts"
        set(v) { prefs.edit().putString("live_format", v).apply() }

    /** "off", "de", "en" */
    var subtitleLang: String
        get() = prefs.getString("sub_lang", "off") ?: "off"
        set(v) { prefs.edit().putString("sub_lang", v).apply() }

    /** "de", "en", "orig" */
    var audioLang: String
        get() = prefs.getString("audio_lang", "de") ?: "de"
        set(v) { prefs.edit().putString("audio_lang", v).apply() }

    /** 0 = klein, 1 = mittel, 2 = groß */
    var subtitleSize: Int
        get() = prefs.getInt("sub_size", 1)
        set(v) { prefs.edit().putInt("sub_size", v).apply() }

    var autoNextEpisode: Boolean
        get() = prefs.getBoolean("auto_next", true)
        set(v) { prefs.edit().putBoolean("auto_next", v).apply() }

    /** Vorschaufenster in der Senderliste (auf schwachen Sticks abschaltbar) */
    var livePreview: Boolean
        get() = prefs.getBoolean("live_preview", true)
        set(v) { prefs.edit().putBoolean("live_preview", v).apply() }
}
