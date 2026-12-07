package com.example.fixedasset_v2.ui

import android.content.Context
import android.os.Bundle
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.databinding.ActivityHistoryBinding
import com.example.fixedasset_v2.databinding.ItemHistoryBinding
import com.example.fixedasset_v2.session.Mode
import com.example.fixedasset_v2.store.AppDatabase
import com.example.fixedasset_v2.store.SessionRecord
import com.example.fixedasset_v2.store.SessionStatus
import com.example.fixedasset_v2.store.SessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Date

class HistoryActivity : AppCompatActivity() {

    private lateinit var b: ActivityHistoryBinding
    private lateinit var store: SessionStore
    private lateinit var csv: CsvExport
    private lateinit var overlay: LoadingOverlay
    private val adapter = HistoryAdapter()
    private var loaded = false
    private var exporting = false
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(b.root)
        applySystemBarPadding(b.root)
        overlay = LoadingOverlay(this)
        store = SessionStore(AppDatabase.get(this))
        csv = CsvExport(this) { busy ->
            exporting = busy
            if (busy) overlay.show(R.string.exporting) else overlay.hide()
        }

        b.rvHistory.layoutManager = LinearLayoutManager(this)
        b.rvHistory.adapter = adapter
        b.btnExportAll.isEnabled = false
        b.btnExportAll.setOnClickListener { csv.export { store.history() } }
    }

    override fun onResume() {
        super.onResume()
        if (loadJob?.isActive == true) return
        // Only the first load blocks the screen; coming back from a detail refreshes quietly.
        if (!loaded) overlay.show(R.string.loading_history)
        loadJob = lifecycleScope.launch {
            try {
                val list = store.history()
                loaded = true
                adapter.submit(list)
                b.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                b.btnExportAll.isEnabled = list.isNotEmpty()
            } finally {
                if (!exporting) overlay.hide()
            }
        }
    }

    private inner class HistoryAdapter : RecyclerView.Adapter<HistoryAdapter.VH>() {
        private var items: List<SessionRecord> = emptyList()

        fun submit(list: List<SessionRecord>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val r = items[position]
            val ctx = holder.b.root.context
            holder.b.tvTitle.text = ctx.getString(R.string.history_row, modeLabel(ctx, r.mode), areasLabel(ctx, r))
            holder.b.tvSub.text = ctx.getString(R.string.history_row_sub, r.found, r.total,
                statusLabel(ctx, r.status), formatTime(ctx, r.finishedAt ?: r.startedAt))
            bindStatusPill(holder.b.tvStatus, r.status)
            holder.b.root.setOnClickListener { SessionDetailActivity.open(ctx, r.id) }
        }

        inner class VH(val b: ItemHistoryBinding) : RecyclerView.ViewHolder(b.root)
    }

    companion object {
        fun modeLabel(ctx: Context, m: Mode) =
            ctx.getString(if (m == Mode.SINGLE) R.string.mode_single else R.string.mode_multi)

        fun areasLabel(ctx: Context, r: SessionRecord): String {
            val locked = r.lockedArea
            return if (r.mode == Mode.SINGLE && locked != null) "${locked.factory} · ${locked.positionAA}"
            else ctx.getString(R.string.areas_count, r.areas.size)
        }

        fun statusLabel(ctx: Context, s: SessionStatus) =
            ctx.getString(if (s == SessionStatus.COMPLETED) R.string.status_completed else R.string.status_incomplete)

        fun formatTime(ctx: Context, t: Long): String =
            DateFormat.getDateFormat(ctx).format(Date(t)) + " " + DateFormat.getTimeFormat(ctx).format(Date(t))

        fun bindStatusPill(tv: TextView, s: SessionStatus) {
            val ok = s == SessionStatus.COMPLETED
            tv.text = statusLabel(tv.context, s)
            tv.setBackgroundResource(if (ok) R.drawable.bg_pill_ok else R.drawable.bg_pill_missing)
            tv.setTextColor(ContextCompat.getColor(tv.context, if (ok) R.color.status_ok else R.color.status_missing))
        }
    }
}
