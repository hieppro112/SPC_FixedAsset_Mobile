package com.example.fixedasset_v2.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.store.CsvExporter
import com.example.fixedasset_v2.store.CsvFileWriter
import com.example.fixedasset_v2.store.SessionRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Exports sessions to Download, asking for the storage permission first on API 23-28. Create in onCreate.
 * [onBusy] is called with true when writing starts and false when it ends, to show a spinner.
 */
class CsvExport(
    private val activity: AppCompatActivity,
    private val onBusy: (Boolean) -> Unit = {},
) {

    private var pending: (suspend () -> List<SessionRecord>)? = null
    private var busy = false

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val load = pending
        pending = null
        if (granted && load != null) write(load)
    }

    fun export(load: suspend () -> List<SessionRecord>) {
        if (busy) return // a second tap while the first export is still writing
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pending = load
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            write(load)
        }
    }

    private fun write(load: suspend () -> List<SessionRecord>) {
        if (busy) return
        busy = true
        onBusy(true)
        activity.lifecycleScope.launch {
            try {
                val result = runCatching {
                    val records = load()
                    val name = CsvFileWriter.fileName()
                    withContext(Dispatchers.IO) { CsvFileWriter.writeToDownloads(activity, name, CsvExporter.toCsv(records)) }
                    name
                }
                val text = result.fold(
                    { activity.getString(R.string.exported, it) },
                    { activity.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
                )
                Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
                onBusy(false)
            }
        }
    }
}
