package com.nova.player.data

import org.json.JSONObject

enum class ContentType { LIVE, MOVIE, SERIES }

fun ContentType.label(): String = when (this) {
    ContentType.LIVE -> "Live TV"
    ContentType.MOVIE -> "Filme"
    ContentType.SERIES -> "Serien"
}

data class Playlist(
    val id: String,
    val name: String,
    val type: String,
    val url: String = "",
    val server: String = "",
    val username: String = "",
    val password: String = ""
) {
    val isXtream: Boolean get() = type == TYPE_XTREAM
    val isLocalFile: Boolean get() = url.startsWith("file:")

    /** Kurzbeschreibung ohne Passwort (für Listen und das Web-Panel). */
    fun summary(): String = when {
        isXtream -> "Xtream Codes · $server · $username"
        isLocalFile -> "M3U · hochgeladene Datei"
        else -> "M3U · " + url.substringBefore('?')
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type).put("url", url)
        .put("server", server).put("username", username).put("password", password)

    companion object {
        const val TYPE_M3U = "m3u"
        const val TYPE_XTREAM = "xtream"

        fun fromJson(o: JSONObject) = Playlist(
            id = o.optString("id"),
            name = o.optString("name"),
            type = o.optString("type", TYPE_M3U),
            url = o.optString("url"),
            server = o.optString("server"),
            username = o.optString("username"),
            password = o.optString("password")
        )
    }
}

data class Category(val id: String, val name: String)

/**
 * Ein Eintrag im Katalog. Bei Xtream ist [url] null und wird erst beim Abspielen
 * aus Server + Zugangsdaten gebaut – das spart bei großen Listen viel Speicher.
 */
data class StreamItem(
    val id: String,
    val name: String,
    val logo: String?,
    val url: String?,
    val categoryId: String,
    val type: ContentType,
    val epgId: String? = null,
    val rating: String? = null,
    val year: String? = null,
    val streamId: String? = null,
    val ext: String? = null
) {
    val key: String get() = type.name + "|" + id
}

class Catalog(val categories: List<Category>, val items: List<StreamItem>, val savedAt: Long)

data class PlayItem(
    val key: String,
    val title: String,
    val url: String,
    val logo: String? = null,
    val live: Boolean = false,
    val streamId: String? = null
)

data class Episode(
    val id: String,
    val title: String,
    val season: Int,
    val number: Int,
    val url: String,
    val plot: String?,
    val image: String?,
    val duration: String?
) {
    val key: String get() = "EP|$id"
}

data class SeriesInfo(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val rating: String?,
    val year: String?,
    val backdrop: String?,
    val seasons: Map<Int, List<Episode>>
)

data class VodInfo(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    val rating: String?,
    val duration: String?,
    val year: String?,
    val backdrop: String?
)

data class EpgEntry(val title: String, val description: String, val start: Long, val end: Long)

data class AccountInfo(val status: String?, val expires: Long?, val maxConnections: String?)

/** Liefert null für fehlende, leere oder "null"-Werte (org.json gibt sonst "null" zurück). */
fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val v = optString(key).trim()
    return if (v.isEmpty() || v == "null") null else v
}
