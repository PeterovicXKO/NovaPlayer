package com.nova.player.data

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

class XtreamApi(
    private val http: OkHttpClient,
    server: String,
    private val user: String,
    private val pass: String,
    private val liveExt: String
) {
    val base: String = server.trim().trimEnd('/').let {
        if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(action: String?, extra: String = ""): String {
        val sb = StringBuilder("$base/player_api.php?username=")
            .append(enc(user)).append("&password=").append(enc(pass))
        if (action != null) sb.append("&action=").append(action)
        sb.append(extra)
        val req = Request.Builder().url(sb.toString()).header("User-Agent", Net.UA).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Server antwortet mit HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    private fun obj(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw IOException("Ungültige Serverantwort")
    }

    private fun array(text: String): JSONArray {
        val t = text.trim()
        return if (t.startsWith("[")) JSONArray(t) else JSONArray()
    }

    fun account(): AccountInfo {
        val o = obj(get(null))
        val u = o.optJSONObject("user_info") ?: throw IOException("Login fehlgeschlagen")
        if (u.optInt("auth", 1) == 0) throw IOException("Benutzername oder Passwort falsch")
        return AccountInfo(u.str("status"), u.str("exp_date")?.toLongOrNull(), u.str("max_connections"))
    }

    fun categories(type: ContentType): List<Category> {
        val action = when (type) {
            ContentType.LIVE -> "get_live_categories"
            ContentType.MOVIE -> "get_vod_categories"
            ContentType.SERIES -> "get_series_categories"
        }
        val arr = array(get(action))
        val out = ArrayList<Category>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += Category(o.str("category_id") ?: "", o.str("category_name") ?: "Ohne Name")
        }
        return out
    }

    fun streams(type: ContentType): List<StreamItem> {
        val action = when (type) {
            ContentType.LIVE -> "get_live_streams"
            ContentType.MOVIE -> "get_vod_streams"
            ContentType.SERIES -> "get_series"
        }
        val arr = array(get(action))
        val out = ArrayList<StreamItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.str("name") ?: ""
            val cat = o.str("category_id") ?: ""
            when (type) {
                ContentType.LIVE -> {
                    val id = o.str("stream_id") ?: continue
                    out += StreamItem(
                        id, name, o.str("stream_icon"), "$base/live/$user/$pass/$id.$liveExt", cat, type,
                        epgId = o.str("epg_channel_id"), streamId = id
                    )
                }
                ContentType.MOVIE -> {
                    val id = o.str("stream_id") ?: continue
                    val ext = o.str("container_extension") ?: "mp4"
                    out += StreamItem(
                        id, name, o.str("stream_icon"), "$base/movie/$user/$pass/$id.$ext", cat, type,
                        rating = o.str("rating"), year = o.str("year"), streamId = id
                    )
                }
                ContentType.SERIES -> {
                    val id = o.str("series_id") ?: continue
                    out += StreamItem(
                        id, name, o.str("cover"), null, cat, type,
                        rating = o.str("rating"),
                        year = (o.str("releaseDate") ?: o.str("release_date"))?.take(4),
                        streamId = id
                    )
                }
            }
        }
        return out
    }

    fun vodInfo(vodId: String): VodInfo {
        val o = obj(get("get_vod_info", "&vod_id=$vodId"))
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
        val o = obj(get("get_series_info", "&series_id=$seriesId"))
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
        val o = obj(get("get_short_epg", "&stream_id=$streamId&limit=$limit"))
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
