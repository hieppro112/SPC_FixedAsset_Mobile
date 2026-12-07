package com.example.fixedasset_v2.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.data.Settings
import com.example.fixedasset_v2.databinding.ActivityScanBinding
import com.example.fixedasset_v2.rfid.RfidReader
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.Mode
import kotlinx.coroutines.launch

class ScanActivity : AppCompatActivity() {

    private lateinit var b: ActivityScanBinding
    private val vm: ScanViewModel by viewModels()
    private lateinit var reader: RfidReader
    private lateinit var adapter: AreaListAdapter
    private var shownLayouts: Map<AreaKey, AreaLayout>? = null
    private var tone: ToneGenerator? = null
    private var shownAreas: List<AreaStatus>? = null
    private var readerError: String? = null
    private lateinit var overlay: LoadingOverlay

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityScanBinding.inflate(layoutInflater)
        setContentView(b.root)
        applySystemBarPadding(b.root)
        overlay = LoadingOverlay(this)

        tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100) }.getOrNull()

        val mode = Mode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: Mode.SINGLE.name)
        // SINGLE: one big plan above the list. MULTI: each area's own plan inside its group.
        // A resumed session's real mode comes from the store; render() keeps both in sync.
        adapter = AreaListAdapter(showPlans = mode == Mode.MULTI)
        b.rvAreas.layoutManager = LinearLayoutManager(this)
        b.rvAreas.adapter = adapter
        val factory = intent.getStringExtra(EXTRA_FACTORY)
        val position = intent.getStringExtra(EXTRA_POSITION)
        val area = if (factory != null && position != null) AreaKey(factory, position) else null
        vm.open(mode, area, intent.getBooleanExtra(EXTRA_RESUME, false))

        b.btnRetry.setOnClickListener { vm.retry() }
        b.btnScan.setOnClickListener { toggleScan() }
        b.btnFinish.setOnClickListener { confirmFinish() }
        b.btnCancel.setOnClickListener { confirmCancel() }
        b.tvBanner.setOnClickListener { vm.dismissBanner() }

        reader = RfidReader(this)
        b.tvStatus.setText(R.string.status_initializing)
        reader.init(Settings(this).readerPower) { result ->
            if (isDestroyed) return@init
            readerError = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
            render(vm.state.value)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.state.collect { render(it) } }
                launch { vm.effects.collect { onEffect(it) } }
            }
        }
    }

    private fun render(s: ScanViewModel.UiState) {
        when {
            s.closing == ScanViewModel.Closing.SAVING -> overlay.show(R.string.saving)
            s.closing == ScanViewModel.Closing.CANCELLING -> overlay.show(R.string.cancelling)
            s.loading -> overlay.show(R.string.loading_session)
            else -> overlay.hide()
        }
        b.groupAwaiting.visibility = if (s.awaiting && s.info == null && s.ready) View.VISIBLE else View.GONE
        b.groupError.visibility = if (s.error != null) View.VISIBLE else View.GONE
        b.tvError.text = s.error
        b.tvBanner.visibility = if (s.banner != null) View.VISIBLE else View.GONE
        b.tvBanner.text = s.banner
        b.tvInfo.visibility = if (s.info != null) View.VISIBLE else View.GONE
        b.tvInfo.text = s.info

        val locked = s.lockedArea
        b.tvTitle.text = when {
            s.mode == Mode.MULTI -> getString(R.string.title_multi, s.areas.size)
            locked != null -> getString(R.string.area_header, locked.factory, locked.positionAA)
            else -> getString(R.string.title_waiting_area)
        }
        b.tvCount.text = if (s.areas.isEmpty()) "" else getString(R.string.count, s.areas.sumOf { it.found }, s.areas.sumOf { it.total })

        b.tvStatus.text = when {
            readerError != null -> getString(R.string.status_init_failed, readerError)
            !reader.isReady -> getString(R.string.status_initializing)
            reader.isScanning -> getString(R.string.status_scanning)
            else -> getString(R.string.status_ready)
        }
        b.progressReader.visibility = if (readerError == null && !reader.isReady) View.VISIBLE else View.GONE
        b.btnScan.isEnabled = reader.isReady && s.ready
        b.btnScan.setText(if (reader.isScanning) R.string.stop_scan else R.string.start_scan)
        b.btnFinish.isEnabled = s.ready && !s.awaiting
        b.btnCancel.isEnabled = s.ready

        val multi = s.mode == Mode.MULTI
        if (multi != adapter.showsPlans) {
            // A resumed session's mode is only known once it has loaded.
            adapter = AreaListAdapter(showPlans = multi)
            b.rvAreas.adapter = adapter
            shownAreas = null
        }
        if (s.areas !== shownAreas || s.layouts !== shownLayouts) {
            shownAreas = s.areas
            shownLayouts = s.layouts
            adapter.submit(s.areas, s.layouts)
        }

        // SINGLE: the locked area's plan above the list. MULTI: plans live in the list instead.
        val plan = if (multi) null else s.lockedArea?.let { s.layouts[it] }
        b.floorPlan.visibility = if (plan != null && s.error == null) View.VISIBLE else View.GONE
        if (plan != null) b.floorPlan.show(plan, s.areas.firstOrNull { it.area == s.lockedArea }?.items.orEmpty())
    }

    private fun toggleScan() {
        if (reader.isScanning) stopScan() else startScan()
    }

    private fun startScan() {
        if (!reader.isReady || !vm.state.value.ready) return
        // The button flips to "Dừng" at once; the module starts in the background.
        reader.start({ vm.onEpc(it) }) { ok ->
            if (isDestroyed) return@start
            if (!ok) Toast.makeText(this, R.string.status_start_failed, Toast.LENGTH_SHORT).show()
            render(vm.state.value)
        }
        render(vm.state.value)
    }

    private fun stopScan() {
        reader.stop()
        render(vm.state.value)
    }

    private fun onEffect(e: ScanViewModel.Effect) {
        when (e) {
            ScanViewModel.Effect.Beep -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            is ScanViewModel.Effect.Done -> {
                stopScan()
                Toast.makeText(this, if (e.completed) R.string.completed else R.string.saved, Toast.LENGTH_LONG).show()
                SessionDetailActivity.open(this, e.sessionId)
                finish()
            }
            ScanViewModel.Effect.Cancelled -> {
                stopScan()
                finish()
            }
        }
    }

    private fun confirmFinish() {
        val s = vm.state.value
        if (s.awaiting) return
        // Nothing to report yet: saving would put an empty 0/0 session in the history.
        if (s.areas.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage(R.string.confirm_cancel_empty)
                .setPositiveButton(R.string.ok) { _, _ -> stopScan(); vm.cancelSession() }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        val missing = s.missing
        if (missing == 0) {
            stopScan()
            vm.finishSession()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.confirm_finish, missing))
            .setPositiveButton(R.string.ok) { _, _ -> stopScan(); vm.finishSession() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmCancel() {
        AlertDialog.Builder(this)
            .setMessage(R.string.confirm_cancel)
            .setPositiveButton(R.string.ok) { _, _ -> stopScan(); vm.cancelSession() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode in RfidReader.TRIGGER_KEY_CODES) {
            if (event.repeatCount == 0) toggleScan()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        if (reader.isScanning) stopScan()
        vm.flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        reader.release()
        tone?.release()
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_FACTORY = "factory"
        private const val EXTRA_POSITION = "positionAA"
        private const val EXTRA_RESUME = "resume"

        fun startNew(ctx: Context, mode: Mode, area: AreaKey?) = ctx.startActivity(
            Intent(ctx, ScanActivity::class.java)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_FACTORY, area?.factory)
                .putExtra(EXTRA_POSITION, area?.positionAA)
        )

        fun resume(ctx: Context) = ctx.startActivity(Intent(ctx, ScanActivity::class.java).putExtra(EXTRA_RESUME, true))
    }
}
