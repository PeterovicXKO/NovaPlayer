package com.nova.player.data

import java.io.BufferedReader

class M3uResult {
    val categories = HashMap<ContentType, LinkedHashMap<String, Category>>()
    val items = HashMap<ContentType, ArrayList<StreamItem>>()

    fun categoriesOf(t: ContentType): List<Category> = categories[t]?.values?.toList() ?: emptyList()
    fun itemsOf(t: ContentType): List<StreamItem> = items[t] ?: emptyList()
    fun total(): Int = items.values.sumOf { it.size }
}

/**
 * Zeilenweiser M3U-Parser ohne reguläre Ausdrücke – liest auch Listen mit
 * über 100.000 Einträgen zügig und ohne die ganze Datei im Speicher zu halten.
 */
object M3uParser {
    private const val NO_GROUP = "Ohne Kategorie"
    private val VOD_EXT = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm", "wmv", "flv", "mpg", "mpeg")

    fun parse(reader: BufferedReader): M3uResult {
        val res = M3uResult()
        val groupPool = HashMap<String, String>()
        var name: String? = null
        var logo: String? = null
        var group: String? = null
        var tvgId: String? = null
        var first = true

        reader.forEachLine { raw ->
            var line = raw.trim()
            if (first) {
                first = false
                if (line.startsWith("﻿")) line = line.substring(1).trim()
            }
            if (line.isEmpty()) return@forEachLine

            if (line[0] == '#') {
                if (line.startsWith("#EXTINF", ignoreCase = true)) {
                    logo = attr(line, "tvg-logo")
                    group = attr(line, "group-title")
                    tvgId = attr(line, "tvg-id")
                    val comma = line.indexOf(',', attrsEnd(line))
                    var n = if (comma >= 0) line.substring(comma + 1).trim() else ""
                    if (n.isEmpty()) n = attr(line, "tvg-name") ?: ""
                    name = n.ifEmpty { null }
                } else if (line.startsWith("#EXTGRP:", ignoreCase = true)) {
                    val g = line.substring(8).trim()
                    if (g.isNotEmpty()) group = g
                }
                return@forEachLine
            }

            // alles andere ist eine Stream-Adresse
            val url = line
            val type = classify(url)
            val rawGroup = group ?: NO_GROUP
            val g = groupPool.getOrPut(rawGroup) { rawGroup }
            res.categories.getOrPut(type) { LinkedHashMap() }.getOrPut(g) { Category(g, g) }
            val title = name ?: url.substringBefore('?').substringAfterLast('/')
            val id = Integer.toHexString(url.hashCode())
            res.items.getOrPut(type) { ArrayList() }
                .add(StreamItem(id, title, logo, url, g, type, epgId = tvgId))
            name = null; logo = null; group = null; tvgId = null
        }
        return res
    }

    /** Wert eines Attributs wie tvg-logo="…" oder null. */
    internal fun attr(line: String, key: String): String? {
        var from = 0
        while (true) {
            val i = line.indexOf(key, from, ignoreCase = true)
            if (i < 0) return null
            val eq = i + key.length
            if (eq + 1 < line.length && line[eq] == '=' && line[eq + 1] == '"' &&
                (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t')
            ) {
                val end = line.indexOf('"', eq + 2)
                if (end < 0) return null
                val v = line.substring(eq + 2, end).trim()
                return v.ifEmpty { null }
            }
            from = eq
        }
    }

    /** Position hinter dem letzten key="value"-Attribut; dahinter folgt ", Titel". */
    internal fun attrsEnd(line: String): Int {
        var pos = 0
        var end = 0
        while (true) {
            val i = line.indexOf("=\"", pos)
            if (i < 0) break
            val close = line.indexOf('"', i + 2)
            if (close < 0) break
            end = close + 1
            pos = close + 1
        }
        return end
    }

    fun classify(url: String): ContentType {
        val u = url.substringBefore('?').lowercase()
        return when {
            u.contains("/movie/") -> ContentType.MOVIE
            u.contains("/series/") -> ContentType.SERIES
            VOD_EXT.contains(u.substringAfterLast('.', "")) -> ContentType.MOVIE
            else -> ContentType.LIVE
        }
    }
}
