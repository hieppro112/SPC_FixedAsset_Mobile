package com.example.fixedasset_v2.ui

import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.data.ApiClient
import com.example.fixedasset_v2.data.Settings
import com.example.fixedasset_v2.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private lateinit var settings: Settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        applySystemBarPadding(b.root)
        settings = Settings(this)

        b.etApiUrl.setText(settings.apiBaseUrl)
        b.sbPower.max = Settings.MAX_POWER - Settings.MIN_POWER
        b.sbPower.progress = settings.readerPower - Settings.MIN_POWER
        showPower()
        b.sbPower.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) = showPower()
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        b.btnTest.setOnClickListener { testConnection() }
        b.btnSave.setOnClickListener {
            save()
            finish()
        }
    }

    private fun power() = b.sbPower.progress + Settings.MIN_POWER

    private fun showPower() {
        b.tvPower.text = getString(R.string.label_power, power())
    }

    private fun save() {
        settings.apiBaseUrl = b.etApiUrl.text.toString()
        settings.readerPower = power()
    }

    private fun testConnection() {
        val url = b.etApiUrl.text.toString()
        // Up to 10 s when the server can't be reached: show it's working and block repeat taps.
        b.btnTest.isEnabled = false
        b.progressTest.visibility = View.VISIBLE
        b.tvTestResult.setText(R.string.testing_connection)
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { runCatching { ApiClient(url).ping() } }
                b.tvTestResult.text = result.fold(
                    { ok -> if (ok) getString(R.string.connection_ok) else getString(R.string.connection_failed, "ping") },
                    { getString(R.string.connection_failed, it.message ?: it.javaClass.simpleName) },
                )
            } finally {
                b.btnTest.isEnabled = true
                b.progressTest.visibility = View.GONE
            }
        }
    }
}
