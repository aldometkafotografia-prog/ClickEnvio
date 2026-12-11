package com.clickenvio.app

import android.graphics.Bitmap
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PhotoItem(val original: File, val edited: File?)

class PhotoAdapter(
    private val scope: CoroutineScope,
    private val onOpen: (Int) -> Unit,
    private val onLongClick: (PhotoItem) -> Unit,
    private val onSelectionChanged: (Int) -> Unit,
) : RecyclerView.Adapter<PhotoAdapter.VH>() {

    private var items: List<PhotoItem> = emptyList()
    private val selected = LinkedHashSet<String>()

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.img)
        val num: TextView = v.findViewById(R.id.num)
        val badge: TextView = v.findViewById(R.id.badge)
        val check: TextView = v.findViewById(R.id.check)
        val checkArea: View = v.findViewById(R.id.checkArea)
        var job: Job? = null
    }

    fun submit(list: List<PhotoItem>) {
        items = list
        selected.retainAll(list.map { it.original.path }.toSet())
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    fun all(): List<PhotoItem> = items
    fun selectedItems(): List<PhotoItem> = items.filter { it.original.path in selected }

    fun selectedCount() = selected.size

    /** Seleciona as fotos das posições [from] (inclusive) até [to] (exclusive). */
    fun selectRange(from: Int, to: Int) {
        val a = from.coerceIn(0, items.size)
        val b = to.coerceIn(a, items.size)
        setSelection(items.subList(a, b))
    }

    fun setSelection(list: List<PhotoItem>) {
        selected.clear()
        selected.addAll(list.map { it.original.path })
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    fun clearSelection() = setSelection(emptyList())

    fun isSelected(item: PhotoItem) = item.original.path in selected

    /** Marca ou desmarca uma foto. */
    fun toggle(item: PhotoItem) {
        val p = item.original.path
        if (!selected.remove(p)) selected.add(p)
        val pos = items.indexOf(item)
        if (pos >= 0) notifyItemChanged(pos)
        onSelectionChanged(selected.size)
    }

    fun toggleAll() {
        if (selected.size == items.size) selected.clear()
        else {
            selected.clear()
            selected.addAll(items.map { it.original.path })
        }
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
        val width = if (parent.width > 0) parent.width else parent.resources.displayMetrics.widthPixels
        v.layoutParams = v.layoutParams.apply { height = width / 3 }
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val file = item.edited ?: item.original
        val key = file.path + "@" + file.lastModified()

        holder.num.text = (position + 1).toString()
        holder.badge.visibility = if (item.edited != null) View.VISIBLE else View.GONE
        val isSel = item.original.path in selected
        holder.check.setBackgroundResource(if (isSel) R.drawable.selecao_cheia else R.drawable.selecao_vazia)
        holder.check.text = if (isSel) "✓" else ""
        holder.img.alpha = if (isSel) 0.7f else 1f

        holder.job?.cancel()
        holder.img.tag = key
        val cached = cache.get(key)
        if (cached != null) {
            holder.img.setImageBitmap(cached)
        } else {
            holder.img.setImageDrawable(null)
            holder.job = scope.launch {
                val bmp = withContext(Dispatchers.IO) { ImageUtils.thumbnail(file, 300) }
                if (bmp != null) {
                    cache.put(key, bmp)
                    if (holder.img.tag == key) holder.img.setImageBitmap(bmp)
                }
            }
        }

        // toque na foto: tela cheia · toque no círculo: seleciona
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onOpen(pos)
        }
        holder.checkArea.setOnClickListener { toggle(item) }
        holder.itemView.setOnLongClickListener {
            onLongClick(item)
            true
        }
    }
}
