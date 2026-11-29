package com.nova.player.data

import java.io.BufferedReader

class M3uResult {
    val categories = HashMap<ContentType, LinkedHashMap<String, Category>>()
    val items = HashMap<ContentType, ArrayList<StreamItem>>()

    fun categoriesOf(t: ContentType): List<Category> = categories[t]?.values?.toList() ?: emptyList()
    fun itemsOf(t: ContentType): List<StreamItem> = items[t] ?: emptyList()
}

object M3uParser {
    private val ATTR = Regex("([\\w-]+)=\"([^\"]*)\"")
    private val VOD_EXT = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm", "wmv", "flv", "mpg", "mpeg")

    fun parse(reader: BufferedReader): M3uResult {
        val res = M3uResult()
        var name: String? = null
        var logo: String? = null
        var group: String? = null
        var tvgId: String? = null

        reader.useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        val attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                        val lastQuote = line.lastIndexOf('"')
                        val comma = line.indexOf(',', if (lastQuote >= 0) lastQuote else 0)
                        var n = if (comma >= 0) line.substring(comma + 1).trim() else ""
                        if (n.isBlank()) n = attrs["tvg-name"] ?: ""
                        name = n.ifBlank { null }
                        logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                        group = attrs["group-title"]?.takeIf { it.isNotBlank() }
                        tvgId = attrs["tvg-id"]?.takeIf { it.isNotBlank() }
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                        val g = line.substringAfter(':').trim()
                        if (g.isNotEmpty()) group = g
                    }
                    line.startsWith("#") -> Unit
                    else -> {
                        val url = line
                        val type = classify(url)
                        val g = group ?: "Ohne Kategorie"
                        res.categories.getOrPut(type) { LinkedHashMap() }.getOrPut(g) { Category(g, g) }
                        val title = name ?: url.substringBefore('?').substringAfterLast('/')
                        val id = Integer.toHexString(url.hashCode())
                        res.items.getOrPut(type) { ArrayList() }
                            .add(StreamItem(id, title, logo, url, g, type, epgId = tvgId))
                        name = null; logo = null; group = null; tvgId = null
                    }
                }
            }
        }
        return res
    }

    fun classify(url: String): ContentType {
        val u = url.lowercase().substringBefore('?')
        return when {
            u.contains("/movie/") -> ContentType.MOVIE
            u.contains("/series/") -> ContentType.SERIES
            VOD_EXT.contains(u.substringAfterLast('.', "")) -> ContentType.MOVIE
            else -> ContentType.LIVE
        }
    }
}
