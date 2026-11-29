package com.nova.player

import com.nova.player.data.ContentType
import com.nova.player.data.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader

class M3uParserTest {

    private fun parse(text: String) = M3uParser.parse(BufferedReader(StringReader(text)))

    @Test
    fun parsesAttributesNamesAndGroups() {
        val r = parse(
            "﻿#EXTM3U\n" +
                "#EXTINF:-1 tvg-id=\"ard.de\" tvg-name=\"Das Erste\" tvg-logo=\"http://logo/ard.png\" group-title=\"Deutschland\",Das Erste HD\n" +
                "http://host/live/u/p/1.ts\n" +
                "#EXTINF:-1 tvg-logo=\"\" group-title=\"News, Doku\",Welt, der Sender\n" +
                "http://host/live/u/p/2.ts\n" +
                "#EXTINF:-1,Ohne Attribute\n" +
                "http://host/stream/3\n"
        )
        val live = r.itemsOf(ContentType.LIVE)
        assertEquals(3, live.size)
        assertEquals("Das Erste HD", live[0].name)
        assertEquals("http://logo/ard.png", live[0].logo)
        assertEquals("Deutschland", live[0].categoryId)
        assertEquals("ard.de", live[0].epgId)
        // Komma in Gruppe und im Titel darf nichts zerreißen
        assertEquals("Welt, der Sender", live[1].name)
        assertEquals("News, Doku", live[1].categoryId)
        assertNull(live[1].logo)
        assertEquals("Ohne Attribute", live[2].name)
        assertEquals("Ohne Kategorie", live[2].categoryId)
        assertEquals(listOf("Deutschland", "News, Doku", "Ohne Kategorie"), r.categoriesOf(ContentType.LIVE).map { it.name })
    }

    @Test
    fun sortsMoviesAndSeriesByUrl() {
        val r = parse(
            "#EXTM3U\r\n" +
                "#EXTINF:-1 group-title=\"Action\",Ein Film\r\n" +
                "http://host/movie/u/p/10.mkv\r\n" +
                "#EXTINF:-1 group-title=\"Drama\",Serie S01 E01\r\n" +
                "http://host/series/u/p/20.mp4\r\n" +
                "#EXTINF:-1,Datei\r\n" +
                "http://cdn/video/film.mp4?token=abc.def\r\n" +
                "#EXTGRP:Sport\r\n" +
                "#EXTINF:-1,Sender\r\n" +
                "http://host/play/live.m3u8\r\n"
        )
        assertEquals(2, r.itemsOf(ContentType.MOVIE).size)
        assertEquals(1, r.itemsOf(ContentType.SERIES).size)
        assertEquals(1, r.itemsOf(ContentType.LIVE).size)
        assertEquals(4, r.total())
        assertEquals("Ein Film", r.itemsOf(ContentType.MOVIE)[0].name)
        assertTrue(r.itemsOf(ContentType.MOVIE)[0].url!!.endsWith("10.mkv"))
    }

    @Test
    fun fallsBackToTvgNameAndFileName() {
        val r = parse(
            "#EXTINF:-1 tvg-name=\"Nur tvg-name\" group-title=\"A\",\n" +
                "http://host/a\n" +
                "http://host/pfad/ohne-extinf.ts\n"
        )
        val live = r.itemsOf(ContentType.LIVE)
        assertEquals("Nur tvg-name", live[0].name)
        assertEquals("ohne-extinf.ts", live[1].name)
    }

    @Test
    fun handlesLargePlaylistsQuickly() {
        val sb = StringBuilder("#EXTM3U\n")
        for (i in 0 until 100_000) {
            sb.append("#EXTINF:-1 tvg-id=\"id").append(i).append("\" tvg-logo=\"http://l/").append(i)
                .append(".png\" group-title=\"Gruppe ").append(i % 50).append("\",Sender ").append(i).append('\n')
            sb.append("http://host/live/u/p/").append(i).append(".ts\n")
        }
        val t0 = System.currentTimeMillis()
        val r = parse(sb.toString())
        val ms = System.currentTimeMillis() - t0
        assertEquals(100_000, r.itemsOf(ContentType.LIVE).size)
        assertEquals(50, r.categoriesOf(ContentType.LIVE).size)
        assertTrue("Parsen dauerte $ms ms", ms < 5000)
    }
}
