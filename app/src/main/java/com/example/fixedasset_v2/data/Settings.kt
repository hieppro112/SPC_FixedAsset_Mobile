package com.example.fixedasset_v2.data

import android.content.Context
import androidx.core.content.edit

class Settings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** e.g. http://192.168.x.x:8080 */
    var apiBaseUrl: String
        get() = prefs.getString(KEY_API, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_API, value.trim()) }

    /** Reader output power in dBm. */
    var readerPower: Int
        get() = prefs.getInt(KEY_POWER, DEFAULT_POWER).coerceIn(MIN_POWER, MAX_POWER)
        set(value) = prefs.edit { putInt(KEY_POWER, value.coerceIn(MIN_POWER, MAX_POWER)) }

    companion object {
        // Range from the Chainway UHF demo (arrayPower 1..30 dBm)
        const val MIN_POWER = 1
        const val MAX_POWER = 30
        const val DEFAULT_POWER = 20
        private const val KEY_API = "api_base_url"
        private const val KEY_POWER = "reader_power"
    }
}
