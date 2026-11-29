package com.nova.player

import com.nova.player.data.Catalog
import com.nova.player.data.CatalogCache
import com.nova.player.data.Category
import com.nova.player.data.ContentType
import com.nova.player.data.StreamItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CatalogCacheTest {

    @Test
    fun roundTripKeepsEverything() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nova-test-" + System.nanoTime()).apply { mkdirs() }
        try {
            val cats = listOf(Category("1", "Sport"), Category("2", "Kino üäö"))
            val items = ArrayList<StreamItem>()
            items += StreamItem("100", "Sender Eins", "http://logo/1.png", null, "1", ContentType.LIVE, epgId = "eins.de", streamId = "100")
            items += StreamItem("200", "Film", null, null, "2", ContentType.MOVIE, rating = "7.5", year = "2021", streamId = "200", ext = "mkv")
            items += StreamItem("abc", "M3U-Eintrag", null, "http://host/x.ts", "Gruppe", ContentType.LIVE)
            for (i in 0 until 5000) items += StreamItem("n$i", "Nr $i", null, null, "1", ContentType.LIVE, streamId = "n$i")

            val f = CatalogCache.file(dir, "playlist", ContentType.LIVE)
            CatalogCache.write(f, Catalog(cats, items, 123456789L))
            val back = CatalogCache.read(f)
            assertNotNull(back)
            back!!
            assertEquals(123456789L, back.savedAt)
            assertEquals(cats, back.categories)
            assertEquals(items.size, back.items.size)
            assertEquals(items[0], back.items[0])
            assertEquals(items[1], back.items[1])
            assertEquals(items[2], back.items[2])
            assertEquals(items.last(), back.items.last())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun brokenOrMissingFileGivesNull() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nova-test-" + System.nanoTime()).apply { mkdirs() }
        try {
            assertNull(CatalogCache.read(File(dir, "gibtsnicht.bin")))
            val broken = File(dir, "kaputt.bin")
            broken.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))
            assertNull(CatalogCache.read(broken))
        } finally {
            dir.deleteRecursively()
        }
    }
}
