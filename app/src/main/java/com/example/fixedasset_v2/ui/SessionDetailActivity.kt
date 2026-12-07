package com.example.fixedasset_v2.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.databinding.ActivitySessionDetailBinding
import com.example.fixedasset_v2.store.AppDatabase
import com.example.fixedasset_v2.store.SessionStore
import kotlinx.coroutines.launch

/** Read-only view of one finished session: per-area tables (missing first) and misplaced machines. */
class SessionDetailActivity : AppCompatActivity() {

    private lateinit var b: ActivitySessionDetailBinding
    private lateinit var store: SessionStore
    private lateinit var csv: CsvExport
    private val adapter = AreaListAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySessionDetailBinding.inflate(layoutInflater)
        setContentView(b.root)
        applySystemBarPadding(b.root)
        val overlay = LoadingOverlay(this)
        store = SessionStore(AppDatabase.get(this))
        csv = CsvExport(this) { busy -> if (busy) overlay.show(R.string.exporting) else overlay.hide() }
        b.rvAreas.layoutManager = LinearLayoutManager(this)
        b.rvAreas.adapter = adapter

        val id = intent.getLongExtra(EXTRA_ID, -1)
        b.btnExport.isEnabled = false
        b.btnExport.setOnClickListener { csv.export { listOfNotNull(store.get(id)) } }

        overlay.show(R.string.loading_detail)
        lifecycleScope.launch {
            val r = try {
                store.get(id)
            } finally {
                overlay.hide()
            } ?: return@launch finish()
            b.btnExport.isEnabled = true
            b.tvTitle.text = getString(R.string.detail_title, r.id, HistoryActivity.areasLabel(this@SessionDetailActivity, r))
            b.tvSub.text = getString(R.string.history_row_sub, r.found, r.total,
                HistoryActivity.statusLabel(this@SessionDetailActivity, r.status),
                HistoryActivity.formatTime(this@SessionDetailActivity, r.finishedAt ?: r.startedAt))
            adapter.submit(r.areas)
            if (r.misplaced.isNotEmpty()) {
                b.tvMisplaced.visibility = View.VISIBLE
                b.tvMisplaced.text = buildString {
                    append(getString(R.string.misplaced_title, r.misplaced.size))
                    for (m in r.misplaced) {
                        append('\n').append(getString(R.string.misplaced_row, m.machineCode, m.area.factory, m.area.positionAA))
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_ID = "sessionId"

        fun open(ctx: Context, id: Long) =
            ctx.startActivity(Intent(ctx, SessionDetailActivity::class.java).putExtra(EXTRA_ID, id))
    }
}
