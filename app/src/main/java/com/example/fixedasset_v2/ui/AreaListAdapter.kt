package com.example.fixedasset_v2.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.databinding.ItemAreaHeaderBinding
import com.example.fixedasset_v2.databinding.ItemAreaPlanBinding
import com.example.fixedasset_v2.databinding.ItemMachineBinding
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.ItemState
import com.example.fixedasset_v2.session.ItemStatus

/**
 * Collapsible per-area tables: one header row per area, missing machines first. With
 * [showPlans] (multi-area mode) an expanded area also shows its own floor plan under the header.
 */
class AreaListAdapter(private val showPlans: Boolean = false) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    val showsPlans: Boolean get() = showPlans

    private sealed interface Row { val id: Long }
    private data class Header(val area: AreaStatus, val collapsed: Boolean) : Row {
        override val id: Long get() = stableId("h", area.area)
    }
    private data class Plan(val area: AreaStatus, val layout: AreaLayout) : Row {
        override val id: Long get() = stableId("p", area.area)
    }
    private data class Item(val area: AreaKey, val item: ItemStatus) : Row {
        override val id: Long get() = stableId("i", area, item.machine.machineCode)
    }

    private var areas: List<AreaStatus> = emptyList()
    private var layouts: Map<AreaKey, AreaLayout> = emptyMap()
    private val collapsed = HashSet<AreaKey>()
    private var rows: List<Row> = emptyList()

    init {
        // Same id → same view on refresh, so a plan keeps its zoom and its flash isn't cut short.
        setHasStableIds(true)
    }

    fun submit(newAreas: List<AreaStatus>, newLayouts: Map<AreaKey, AreaLayout> = emptyMap()) {
        areas = newAreas
        layouts = newLayouts
        rebuild()
    }

    private fun rebuild() {
        rows = areas.flatMap { a ->
            val header = Header(a, a.area in collapsed)
            if (header.collapsed) return@flatMap listOf(header)
            val plan = layouts[a.area]?.takeIf { showPlans }?.let { Plan(a, it) }
            listOfNotNull(header, plan) + a.items.sortedBy { it.state == ItemState.SCANNED }.map { Item(a.area, it) }
        }
        // Lists are small (an area has at most ~120 machines); a full refresh keeps this simple.
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun getItemId(position: Int) = rows[position].id

    override fun getItemViewType(position: Int) = when (rows[position]) {
        is Header -> TYPE_HEADER
        is Plan -> TYPE_PLAN
        is Item -> TYPE_ITEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemAreaHeaderBinding.inflate(inf, parent, false))
            TYPE_PLAN -> PlanVH(ItemAreaPlanBinding.inflate(inf, parent, false))
            else -> ItemVH(ItemMachineBinding.inflate(inf, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Header -> (holder as HeaderVH).bind(row)
            is Plan -> (holder as PlanVH).b.floorPlan.show(row.layout, row.area.items)
            is Item -> (holder as ItemVH).bind(row.item)
        }
    }

    private class PlanVH(val b: ItemAreaPlanBinding) : RecyclerView.ViewHolder(b.root)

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
        const val TYPE_PLAN = 2

        fun stableId(vararg parts: Any): Long = parts.joinToString("\u0000").hashCode().toLong()
    }
}
