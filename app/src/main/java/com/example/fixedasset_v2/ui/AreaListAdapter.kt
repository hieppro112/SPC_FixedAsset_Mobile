package com.example.fixedasset_v2.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.databinding.ItemAreaHeaderBinding
import com.example.fixedasset_v2.databinding.ItemMachineBinding
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.ItemState
import com.example.fixedasset_v2.session.ItemStatus

/** Collapsible per-area tables: one header row per area, missing machines first. */
class AreaListAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed interface Row
    private data class Header(val area: AreaStatus, val collapsed: Boolean) : Row
    private data class Item(val item: ItemStatus) : Row

    private var areas: List<AreaStatus> = emptyList()
    private val collapsed = HashSet<AreaKey>()
    private var rows: List<Row> = emptyList()

    fun submit(newAreas: List<AreaStatus>) {
        areas = newAreas
        rebuild()
    }

    private fun rebuild() {
        rows = areas.flatMap { a ->
            val header = Header(a, a.area in collapsed)
            if (header.collapsed) listOf(header)
            else listOf(header) + a.items.sortedBy { it.state == ItemState.SCANNED }.map { Item(it) }
        }
        // Lists are small (an area has at most ~120 machines); a full refresh keeps this simple.
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = if (rows[position] is Header) TYPE_HEADER else TYPE_ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) HeaderVH(ItemAreaHeaderBinding.inflate(inf, parent, false))
        else ItemVH(ItemMachineBinding.inflate(inf, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Header -> (holder as HeaderVH).bind(row)
            is Item -> (holder as ItemVH).bind(row.item)
        }
    }

    private inner class HeaderVH(val b: ItemAreaHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(h: Header) {
            val ctx = b.root.context
            val a = h.area
            b.tvArrow.text = if (h.collapsed) "▶" else "▼"
            b.tvArea.text = ctx.getString(R.string.area_header, a.area.factory, a.area.positionAA)
            b.tvCount.text = ctx.getString(R.string.count, a.found, a.total)
            if (a.isComplete) {
                b.tvMissing.text = ctx.getString(R.string.area_done)
                b.tvMissing.setBackgroundResource(R.drawable.bg_pill_ok)
                b.tvMissing.setTextColor(ContextCompat.getColor(ctx, R.color.status_ok))
            } else {
                b.tvMissing.text = ctx.getString(R.string.area_missing, a.total - a.found)
                b.tvMissing.setBackgroundResource(R.drawable.bg_pill_missing)
                b.tvMissing.setTextColor(ContextCompat.getColor(ctx, R.color.status_missing))
            }
            b.root.setOnClickListener {
                if (!collapsed.add(a.area)) collapsed.remove(a.area)
                rebuild()
            }
        }
    }

    private class ItemVH(val b: ItemMachineBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(i: ItemStatus) {
            val ctx = b.root.context
            b.tvCode.text = i.machine.machineCode
            b.tvName.text = i.machine.faName
            val (text, bg, color) = when (i.state) {
                ItemState.SCANNED -> Triple(R.string.state_scanned, R.drawable.bg_pill_ok, R.color.status_ok)
                ItemState.NOT_SCANNED -> Triple(R.string.state_not_scanned, R.drawable.bg_pill_missing, R.color.status_missing)
                ItemState.NO_TAG -> Triple(R.string.state_no_tag, R.drawable.bg_pill_unknown, R.color.status_unknown)
            }
            b.tvState.setText(text)
            b.tvState.setBackgroundResource(bg)
            b.tvState.setTextColor(ContextCompat.getColor(ctx, color))
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_ITEM = 1
    }
}
