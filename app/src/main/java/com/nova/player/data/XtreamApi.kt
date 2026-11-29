package com.nova.player.data

import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.net.URLEncoder

class XtreamApi(
    private val http: OkHttpClient,
    server: String,
    private val user: String,
    private val pass: String
) {
    val base: String = normalize(server)

    companion object {
        fun normalize(server: String): String = server.trim().trimEnd('/').let {
            if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it"
        }

        private val CATEGORY_KEYS = setOf("category_id", "category_name")
        private val STREAM_KEYS = setOf(
            "name", "category_id", "stream_id", "series_id", "stream_icon", "cover",
            "epg_channel_id", "container_extension", "rating", "year", "releaseDate", "release_date"
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun call(action: String?, extra: String = ""): Response {
        val sb = StringBuilder(base).append("/player_api.php?username=")
            .append(enc(user)).append("&password=").append(enc(pass))
        if (action != null) sb.append("&action=").append(action)
        sb.append(extra)
        val req = Request.Builder().url(sb.toString()).header("User-Agent", Net.UA).build()
        val r = http.newCall(req).execute()
        if (!r.isSuccessful) {
            val code = r.code
            r.close()
            throw IOException("Server antwortet mit HTTP $code")
        }
        return r
    }

    private fun text(action: String?, extra: String = ""): String =
        call(action, extra).use { it.body?.string() ?: "" }

    private fun obj(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw IOException("Ungültige Serverantwort")
    }

    fun account(): AccountInfo {
        val o = obj(text(null))
        val u = o.optJSONObject("user_info") ?: throw IOException("Login fehlgeschlagen")
        if (u.optInt("auth", 1) == 0) throw IOException("Benutzername oder Passwort falsch")
        return AccountInfo(u.str("status"), u.str("exp_date")?.toLongOrNull(), u.str("max_connections"))
    }

    // ------------------------------------------------------------ große Listen: gestreamt lesen

    /**
     * Liest ein JSON-Array von Objekten Stück für Stück direkt aus dem Netzwerk-Stream.
     * Die Antwort (bei großen Anbietern 30 MB und mehr) liegt dadurch nie komplett im Speicher.
     */
    private fun forEachObject(
        reader: JsonReader,
        wanted: Set<String>,
        m: HashMap<String, String>,
        block: () -> Unit
    ) {
        val first = try {
            reader.peek()
        } catch (e: EOFException) {
            return
        }
        when (first) {
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        readFlat(reader, wanted, m)
                        block()
                    } else reader.skipValue()
                }
                reader.endArray()
            }
            // manche Panels liefern {"1":{…},"2":{…}} statt eines Arrays
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                while (reader.hasNext()) {
                    reader.nextName()
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        readFlat(reader, wanted, m)
                        block()
                    } else reader.skipValue()
                }
                reader.endObject()
            }
            else -> reader.skipValue()
        }
    }

    private fun readFlat(reader: JsonReader, wanted: Set<String>, m: HashMap<String, String>) {
        m.clear()
        reader.beginObject()
        while (reader.hasNext()) {
            val k = reader.nextName()
            if (wanted.contains(k)) {
                when (reader.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> {
                        val v = reader.nextString().trim()
                        if (v.isNotEmpty() && v != "null") m[k] = v
                    }
                    else -> reader.skipValue()
                }
            } else reader.skipValue()
        }
        reader.endObject()
    }

    fun categories(type: ContentType): List<Category> {
        val action = when (type) {
            ContentType.LIVE -> "get_live_categories"
            ContentType.MOVIE -> "get_vod_categories"
            ContentType.SERIES -> "get_series_categories"
        }
        val out = ArrayList<Category>()
        val m = HashMap<String, String>()
        call(action).use { r ->
            val body = r.body ?: return out
            val reader = JsonReader(body.charStream())
            reader.isLenient = true
            forEachObject(reader, CATEGORY_KEYS, m) {
                out.add(Category(m["category_id"] ?: "", m["category_name"] ?: "Ohne Name"))
            }
        }
        return out
    }

    fun streams(type: ContentType): List<StreamItem> {
        val action = when (type) {
            ContentType.LIVE -> "get_live_streams"
            ContentType.MOVIE -> "get_vod_streams"
            ContentType.SERIES -> "get_series"
        }
        val out = ArrayList<StreamItem>(2048)
        val catPool = HashMap<String, String>()
        val m = HashMap<String, String>(16)
        call(action).use { r ->
            val body = r.body ?: return out
            val reader = JsonReader(body.charStream())
            reader.isLenient = true
            forEachObject(reader, STREAM_KEYS, m) {
                val name = m["name"] ?: ""
                val rawCat = m["category_id"] ?: ""
                val cat = catPool.getOrPut(rawCat) { rawCat }
                when (type) {
                    ContentType.LIVE -> {
                        val id = m["stream_id"]
                        if (id != null) out.add(
                            StreamItem(id, name, m["stream_icon"], null, cat, type, epgId = m["epg_channel_id"], streamId = id)
                        )
                    }
                    ContentType.MOVIE -> {
                        val id = m["stream_id"]
                        if (id != null) out.add(
                            StreamItem(
                                id, name, m["stream_icon"], null, cat, type,
                                rating = m["rating"], year = m["year"], streamId = id,
                                ext = m["container_extension"]
                            )
                        )
                    }
                    ContentType.SERIES -> {
                        val id = m["series_id"]
                        if (id != null) out.add(
                            StreamItem(
                                id, name, m["cover"], null, cat, type,
                                rating = m["rating"],
                                year = (m["releaseDate"] ?: m["release_date"] ?: m["year"])?.take(4),
                                streamId = id
                            )
                        )
                    }
                }
            }
        }
        out.trimToSize()
        return out
    }

    // ------------------------------------------------------------ kleine Antworten

    fun liveUrl(id: String, format: String) = "$base/live/$user/$pass/$id.$format"
    fun movieUrl(id: String, ext: String?) = "$base/movie/$user/$pass/$id.${ext ?: "mp4"}"

    fun vodInfo(vodId: String): VodInfo {
        val o = obj(text("get_vod_info", "&vod_id=$vodId"))
        val info = o.opt("info") as? JSONObject ?: JSONObject()
        return VodInfo(
            plot = info.str("plot") ?: info.str("description"),
            genre = info.str("genre"),
            cast = info.str("cast") ?: info.str("actors"),
            director = info.str("director"),
            rating = info.str("rating"),
            duration = info.str("duration"),
            year = (info.str("releasedate") ?: info.str("release_date"))?.take(4),
            backdrop = backdrop(info)
        )
    }

    fun seriesInfo(seriesId: String): SeriesInfo {
        val o = obj(text("get_series_info", "&series_id=$seriesId"))
        val info = o.opt("info") as? JSONObject ?: JSONObject()
        val seasons = sortedMapOf<Int, MutableList<Episode>>()

        fun addEp(e: JSONObject, seasonKey: Int) {
            val id = e.str("id") ?: return
            val ext = e.str("container_extension") ?: "mp4"
            val s = e.str("season")?.toIntOrNull() ?: seasonKey
            val ei = e.opt("info") as? JSONObject
            val ep = Episode(
                id = id,
                title = e.str("title") ?: "Episode",
                season = s,
                number = e.str("episode_num")?.toIntOrNull() ?: 0,
                url = "$base/series/$user/$pass/$id.$ext",
                plot = ei?.str("plot"),
                image = ei?.str("movie_image"),
                duration = ei?.str("duration")
            )
            seasons.getOrPut(s) { mutableListOf() }.add(ep)
        }

        when (val eps = o.opt("episodes")) {
            is JSONObject -> {
                val keys = eps.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = eps.optJSONArray(k) ?: continue
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { addEp(it, k.toIntOrNull() ?: 0) }
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until eps.length()) {
                    val x = eps.opt(i)
                    if (x is JSONArray) {
                        for (j in 0 until x.length()) x.optJSONObject(j)?.let { addEp(it, i + 1) }
                    } else if (x is JSONObject) {
                        addEp(x, i + 1)
                    }
                }
            }
        }
        seasons.values.forEach { list -> list.sortBy { it.number } }

        return SeriesInfo(
            plot = info.str("plot"),
            genre = info.str("genre"),
            cast = info.str("cast"),
            rating = info.str("rating"),
            year = (info.str("releaseDate") ?: info.str("release_date"))?.take(4),
            backdrop = backdrop(info) ?: info.str("cover"),
            seasons = seasons
        )
    }

    fun shortEpg(streamId: String, limit: Int = 4): List<EpgEntry> {
        val o = obj(text("get_short_epg", "&stream_id=$streamId&limit=$limit"))
        val arr = o.optJSONArray("epg_listings") ?: return emptyList()
        val out = ArrayList<EpgEntry>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            out += EpgEntry(
                title = b64(e.str("title")),
                description = b64(e.str("description")),
                start = (e.str("start_timestamp")?.toLongOrNull() ?: 0L) * 1000L,
                end = (e.str("stop_timestamp")?.toLongOrNull() ?: 0L) * 1000L
            )
        }
        return out
    }

    private fun backdrop(info: JSONObject): String? = when (val b = info.opt("backdrop_path")) {
        is JSONArray -> if (b.length() > 0) b.optString(0).takeIf { it.isNotBlank() && it != "null" } else null
        is String -> b.takeIf { it.isNotBlank() && it != "null" }
        else -> null
    }

    private fun b64(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return try {
            String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) {
            s
        }
    }
}
