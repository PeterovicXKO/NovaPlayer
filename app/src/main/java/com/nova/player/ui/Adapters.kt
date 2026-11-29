package com.nova.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.nova.player.R
import com.nova.player.data.Episode
import com.nova.player.data.Playlist
import com.nova.player.data.StreamItem

private fun ViewGroup.inflate(layout: Int): View =
    LayoutInflater.from(context).inflate(layout, this, false)

// ---------------------------------------------------------------- Kategorien
data class CategoryRow(val id: String, val name: String, val count: Int)

class CategoryAdapter(
    private val onClick: (CategoryRow) -> Unit,
    private val onFocus: (CategoryRow) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.VH>() {

    var items: List<CategoryRow> = emptyList()
        private set
    private var selectedId: String? = null

    fun submit(list: List<CategoryRow>) {
        items = list
        notifyDataSetChanged()
    }

    fun select(id: String) {
        val old = items.indexOfFirst { it.id == selectedId }
        selectedId = id
        val new = items.indexOfFirst { it.id == id }
        if (old >= 0) notifyItemChanged(old)
        if (new >= 0 && new != old) notifyItemChanged(new)
    }

    fun updateCount(id: String, count: Int) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items = items.toMutableList().also { it[i] = it[i].copy(count = count) }
        notifyItemChanged(i)
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_category))

    override fun onBindViewHolder(h: VH, position: Int) {
        val row = items[position]
        h.name.text = row.name
        h.count.text = row.count.toString()
        h.itemView.isSelected = row.id == selectedId
        h.itemView.setOnClickListener { onClick(row) }
        h.itemView.setOnFocusChangeListener { _, has -> if (has) onFocus(row) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val count: TextView = v.findViewById(R.id.count)
    }
}

// ---------------------------------------------------------------- Live-Kanäle
class ChannelAdapter(
    private val onClick: (StreamItem, Int) -> Unit,
    private val onLong: (StreamItem, Int) -> Unit,
    private val onFocus: (StreamItem, Int) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    var items: List<StreamItem> = emptyList()
        private set
    var favorites: Set<String> = emptySet()
    private var playingKey: String? = null

    fun submit(list: List<StreamItem>) {
        items = list
        notifyDataSetChanged()
    }

    fun setPlaying(key: String?) {
        val old = items.indexOfFirst { it.key == playingKey }
        playingKey = key
        val new = items.indexOfFirst { it.key == key }
        if (old >= 0) notifyItemChanged(old)
        if (new >= 0 && new != old) notifyItemChanged(new)
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_channel))

    override fun onBindViewHolder(h: VH, position: Int) {
        val item = items[position]
        h.number.text = (position + 1).toString()
        h.name.text = item.name
        h.logo.load(item.logo) {
            placeholder(R.drawable.ph_logo)
            error(R.drawable.ph_logo)
            fallback(R.drawable.ph_logo)
        }
        h.playing.visible(item.key == playingKey)
        h.fav.visible(favorites.contains(item.key))
        h.itemView.setOnClickListener { onClick(item, h.bindingAdapterPosition) }
        h.itemView.setOnLongClickListener { onLong(item, h.bindingAdapterPosition); true }
        h.itemView.setOnFocusChangeListener { _, has -> if (has) onFocus(item, h.bindingAdapterPosition) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val number: TextView = v.findViewById(R.id.number)
        val logo: ImageView = v.findViewById<ImageView>(R.id.logo).also { it.rounded(8f) }
        val name: TextView = v.findViewById(R.id.name)
        val playing: ImageView = v.findViewById(R.id.playing)
        val fav: ImageView = v.findViewById(R.id.fav)
    }
}

// ---------------------------------------------------------------- Poster (Filme / Serien)
class PosterAdapter(
    private val onClick: (StreamItem, Int) -> Unit,
    private val onLong: (StreamItem, Int) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    var items: List<StreamItem> = emptyList()
        private set
    var favorites: Set<String> = emptySet()

    fun submit(list: List<StreamItem>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_poster))

    override fun onBindViewHolder(h: VH, position: Int) {
        val item = items[position]
        h.title.text = item.name
        h.poster.load(item.logo) {
            placeholder(R.drawable.ph_poster)
            error(R.drawable.ph_poster)
            fallback(R.drawable.ph_poster)
        }
        val r = item.rating?.toDoubleOrNull()
        h.rating.visible(r != null && r > 0)
        if (r != null) h.rating.text = "★ " + String.format(java.util.Locale.US, "%.1f", r)
        h.fav.visible(favorites.contains(item.key))
        h.card.setOnClickListener { onClick(item, h.bindingAdapterPosition) }
        h.card.setOnLongClickListener { onLong(item, h.bindingAdapterPosition); true }
        h.card.setOnFocusChangeListener { v, has ->
            v.animateFocus(has, 1.08f)
            h.itemView.translationZ = if (has) 8f else 0f   // fokussierte Karte liegt über den Nachbarn
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val card: View = v.findViewById<View>(R.id.card).also { it.rounded(10f) }
        val poster: ImageView = v.findViewById(R.id.poster)
        val title: TextView = v.findViewById(R.id.title)
        val rating: TextView = v.findViewById(R.id.rating)
        val fav: ImageView = v.findViewById(R.id.fav)
    }
}

// ---------------------------------------------------------------- Staffeln
class SeasonAdapter(private val onClick: (Int) -> Unit) : RecyclerView.Adapter<SeasonAdapter.VH>() {
    private var seasons: List<Int> = emptyList()
    private var selected: Int? = null

    fun submit(list: List<Int>) {
        seasons = list
        notifyDataSetChanged()
    }

    fun select(s: Int) {
        val old = seasons.indexOf(selected)
        selected = s
        val new = seasons.indexOf(s)
        if (old >= 0) notifyItemChanged(old)
        if (new >= 0 && new != old) notifyItemChanged(new)
    }

    override fun getItemCount() = seasons.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_season))

    override fun onBindViewHolder(h: VH, position: Int) {
        val s = seasons[position]
        h.name.text = "Staffel $s"
        h.itemView.isSelected = s == selected
        h.itemView.setOnClickListener { onClick(s) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
    }
}

// ---------------------------------------------------------------- Episoden
class EpisodeAdapter(
    private val resumeOf: (Episode) -> Long,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.VH>() {
    private var items: List<Episode> = emptyList()

    fun submit(list: List<Episode>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_episode))

    override fun onBindViewHolder(h: VH, position: Int) {
        val e = items[position]
        h.title.text = "${e.number}. ${e.title}"
        val parts = mutableListOf<String>()
        e.duration?.let { parts += it }
        val pos = resumeOf(e)
        if (pos > 0) parts += "▶ weiter bei ${formatTime(pos)}"
        if (!e.plot.isNullOrBlank()) parts += e.plot
        h.sub.text = parts.joinToString("  ·  ")
        h.thumb.load(e.image) {
            placeholder(R.drawable.ph_logo)
            error(R.drawable.ph_logo)
            fallback(R.drawable.ph_logo)
        }
        h.itemView.setOnClickListener { onClick(h.bindingAdapterPosition) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById<ImageView>(R.id.thumb).also { it.rounded(8f) }
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
    }
}

// ---------------------------------------------------------------- Playlists
class PlaylistAdapter(
    private val onClick: (Playlist) -> Unit,
    private val onLong: (Playlist) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.VH>() {
    private var items: List<Playlist> = emptyList()
    private var activeId: String? = null

    fun submit(list: List<Playlist>, active: String?) {
        items = list
        activeId = active
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(parent.inflate(R.layout.item_playlist))

    override fun onBindViewHolder(h: VH, position: Int) {
        val p = items[position]
        h.name.text = p.name
        h.sub.text = p.summary()
        h.active.visible(p.id == activeId)
        h.itemView.setOnClickListener { onClick(p) }
        h.itemView.setOnLongClickListener { onLong(p); true }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val active: TextView = v.findViewById(R.id.active)
    }
}
