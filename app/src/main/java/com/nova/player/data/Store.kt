package com.nova.player.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** Playlists, Favoriten und Wiedergabepositionen (lokal, SharedPreferences). */
class PlaylistStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
    private val resume = ctx.getSharedPreferences("nova_resume", Context.MODE_PRIVATE)

    fun playlists(): List<Playlist> {
        val arr = try { JSONArray(prefs.getString("playlists", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { Playlist.fromJson(it) }
    }

    private fun saveAll(list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("playlists", arr.toString()).apply()
    }

    fun add(p: Playlist) {
        saveAll(playlists().filter { it.id != p.id } + p)
    }

    fun remove(id: String) {
        saveAll(playlists().filter { it.id != id })
        if (activeId == id) activeId = playlists().firstOrNull()?.id
        prefs.edit().remove("fav_$id").apply()
    }

    var activeId: String?
        get() = prefs.getString("active", null)
        set(v) { prefs.edit().putString("active", v).apply() }

    fun active(): Playlist? {
        val all = playlists()
        return all.firstOrNull { it.id == activeId } ?: all.firstOrNull()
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
}
