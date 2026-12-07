package com.example.fixedasset_v2.ui

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.data.ApiClient
import com.example.fixedasset_v2.data.AreaSummary
import com.example.fixedasset_v2.data.Settings
import com.example.fixedasset_v2.databinding.ActivityHomeBinding
import com.example.fixedasset_v2.databinding.ItemAreaPickBinding
import com.example.fixedasset_v2.rfid.RfidReader
import com.example.fixedasset_v2.session.Mode
import com.example.fixedasset_v2.store.AppDatabase
import com.example.fixedasset_v2.store.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeActivity : AppCompatActivity() {

    private lateinit var b: ActivityHomeBinding
    private lateinit var settings: Settings
    private lateinit var store: SessionStore
    private val areaAdapter = AreaPickAdapter()

    private var factories: List<String> = emptyList()
    private var areas: List<AreaSummary> = emptyList()
    private var hasOpenSession = false
    private var loads = 0
    private var factoriesJob: Job? = null
    private var areasJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(b.root)
        applySystemBarPadding(b.root)
        settings = Settings(this)
        store = SessionStore(AppDatabase.get(this))

        b.rvAreas.layoutManager = LinearLayoutManager(this)
        b.rvAreas.adapter = areaAdapter
        b.rgMode.setOnCheckedChangeListener { _, _ -> showModeViews() }
        b.etSearch.doAfterTextChanged { filterAreas() }
        b.spFactory.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = loadAreas(factories[pos])
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        b.btnStartFree.setOnClickListener { startFree() }
        b.btnResume.setOnClickListener { ScanActivity.resume(this) }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.btnHistory.setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        b.btnRetry.setOnClickListener { retry() }
        showModeViews()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun mode() = if (b.rbMulti.isChecked) Mode.MULTI else Mode.SINGLE

    private fun showModeViews() {
        b.groupAreas.visibility = if (mode() == Mode.SINGLE) View.VISIBLE else View.GONE
        b.tvFreeHint.visibility = if (mode() == Mode.SINGLE) View.VISIBLE else View.GONE
    }

    /** Only one session may be open: while one is IN_PROGRESS, offer to resume it instead of the pickers. */
    private fun refresh() {
        lifecycleScope.launch {
            val open = store.inProgress()
            hasOpenSession = open != null
            b.groupResume.visibility = if (open != null) View.VISIBLE else View.GONE
            b.groupPick.visibility = if (open != null) View.GONE else View.VISIBLE
            if (open != null) {
                val locked = open.lockedArea
                b.tvResume.text = when {
                    open.mode == Mode.MULTI -> getString(R.string.resume_multi, open.areas.size)
                    locked != null -> getString(R.string.resume_single, "${locked.factory} · ${locked.positionAA}")
                    else -> getString(R.string.resume_single_unlocked)
                }
                return@launch
            }
            if (settings.apiBaseUrl.isBlank()) {
                showError(getString(R.string.error_no_api))
                return@launch
            }
            if (factories.isEmpty() && factoriesJob?.isActive != true) loadFactories()
        }
    }

    private fun retry() {
        val pos = b.spFactory.selectedItemPosition
        if (factories.isEmpty() || pos !in factories.indices) refresh() else loadAreas(factories[pos])
    }

    private fun showError(text: String?) {
        b.groupError.visibility = if (text != null) View.VISIBLE else View.GONE
        b.tvError.text = text
    }

    /** Counts running loads; the spinner row stays up until the last one ends. */
    private fun busy(delta: Int, @StringRes text: Int = 0) {
        loads += delta
        if (text != 0) b.tvLoading.setText(text)
        b.groupLoading.visibility = if (loads > 0) View.VISIBLE else View.GONE
        b.btnRetry.isEnabled = loads == 0
    }

    private fun loadFactories() {
        showError(null)
        busy(+1, R.string.loading_factories)
        factoriesJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { runCatching { ApiClient(settings.apiBaseUrl).factories() } }
                result.onSuccess {
                    factories = it
                    b.spFactory.adapter = ArrayAdapter(this@HomeActivity, android.R.layout.simple_spinner_dropdown_item, it)
                }.onFailure { showError(it.message) }
            } finally {
                busy(-1)
            }
        }
    }

    private fun loadAreas(factory: String) {
        showError(null)
        // A newer pick wins: drop the old request so its late answer can't replace this one.
        areasJob?.cancel()
        busy(+1, R.string.loading_areas)
        areasJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { runCatching { ApiClient(settings.apiBaseUrl).areas(factory) } }
                result.onSuccess {
                    areas = it
                    filterAreas()
                }.onFailure { showError(it.message) }
            } finally {
                busy(-1)
            }
        }
    }

    private fun filterAreas() {
        val q = b.etSearch.text.toString().trim()
        areaAdapter.submit(if (q.isEmpty()) areas else areas.filter { it.area.positionAA.contains(q, ignoreCase = true) })
    }

    private fun startFree() {
        if (hasOpenSession) return
        ScanActivity.startNew(this, mode(), null)
    }

    /** Pulling the trigger on Home starts a session where the first tag decides the area. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode in RfidReader.TRIGGER_KEY_CODES) {
            if (event.repeatCount == 0) {
                if (hasOpenSession) ScanActivity.resume(this) else startFree()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private inner class AreaPickAdapter : RecyclerView.Adapter<AreaPickAdapter.VH>() {
        private var items: List<AreaSummary> = emptyList()

        fun submit(list: List<AreaSummary>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemAreaPickBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val a = items[position]
            holder.b.tvArea.text = getString(R.string.area_summary, a.area.positionAA, a.total, a.tagged)
            holder.b.root.setOnClickListener { if (!hasOpenSession) ScanActivity.startNew(this@HomeActivity, Mode.SINGLE, a.area) }
        }

        inner class VH(val b: ItemAreaPickBinding) : RecyclerView.ViewHolder(b.root)
    }
}
