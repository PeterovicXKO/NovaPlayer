package com.nova.player.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Speichert den geladenen Katalog kompakt auf dem Gerät.
 * Beim nächsten Start ist die Liste sofort da, ohne Download und ohne Parsen.
 */
object CatalogCache {
    private const val MAGIC = 0x4E4F5633 // "NOV3"
    private const val MAX_LEN = 6000

    fun file(dir: File, playlistId: String, type: ContentType) = File(dir, playlistId + "_" + type.name + ".bin")

    fun write(f: File, catalog: Catalog) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { o ->
                o.writeInt(MAGIC)
                o.writeLong(catalog.savedAt)
                o.writeInt(catalog.categories.size)
                for (c in catalog.categories) {
                    o.writeUTF(cut(c.id))
                    o.writeUTF(cut(c.name))
                }
                o.writeInt(catalog.items.size)
                for (i in catalog.items) {
                    o.writeUTF(cut(i.id))
                    o.writeUTF(cut(i.name))
                    opt(o, i.logo)
                    opt(o, i.url)
                    o.writeUTF(cut(i.categoryId))
                    o.writeByte(i.type.ordinal)
                    opt(o, i.epgId)
                    opt(o, i.rating)
                    opt(o, i.year)
                    o.writeBoolean(i.streamId != null)
                    opt(o, i.ext)
                }
            }
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (e: Exception) {
            tmp.delete()
        }
    }

    fun read(f: File): Catalog? {
        if (!f.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(f), 1 shl 16)).use { i ->
                if (i.readInt() != MAGIC) return null
                val savedAt = i.readLong()
                val nc = i.readInt()
                val cats = ArrayList<Category>(nc)
                val pool = HashMap<String, String>()
                repeat(nc) {
                    val id = i.readUTF()
                    pool[id] = id
                    cats.add(Category(id, i.readUTF()))
                }
                val ni = i.readInt()
                val types = ContentType.values()
                val items = ArrayList<StreamItem>(ni)
                repeat(ni) {
                    val id = i.readUTF()
                    val name = i.readUTF()
                    val logo = opt(i)
                    val url = opt(i)
                    val rawCat = i.readUTF()
                    val cat = pool.getOrPut(rawCat) { rawCat }
                    val type = types[i.readByte().toInt()]
                    val epg = opt(i)
                    val rating = opt(i)
                    val year = opt(i)
                    val hasStreamId = i.readBoolean()
                    val ext = opt(i)
                    items.add(
                        StreamItem(
                            id, name, logo, url, cat, type, epg, rating, year,
                            if (hasStreamId) id else null, ext
                        )
                    )
                }
                Catalog(cats, items, savedAt)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun cut(s: String): String = if (s.length > MAX_LEN) s.substring(0, MAX_LEN) else s

    private fun opt(o: DataOutputStream, s: String?) {
        if (s == null) {
            o.writeBoolean(false)
        } else {
            o.writeBoolean(true)
            o.writeUTF(cut(s))
        }
    }

    private fun opt(i: DataInputStream): String? = if (i.readBoolean()) i.readUTF() else null
}
