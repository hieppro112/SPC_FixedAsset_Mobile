package com.example.fixedasset_v2.rfid

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.rscja.deviceapi.RFIDWithUHFUART
import com.rscja.deviceapi.entity.UHFTAGInfo
import com.rscja.deviceapi.interfaces.IUHFInventoryCallback
import java.util.concurrent.Executors

/** Chainway C72 UHF reader (logic taken from scan_machine/MainActivity). */
class RfidReader(context: Context) {

    private val appContext = context.applicationContext
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var reader: RFIDWithUHFUART? = null
    private var released = false

    val isReady: Boolean get() = reader != null
    val isScanning: Boolean get() = reader?.isInventorying == true

    /** Powering up the UHF module takes a few seconds, so do it off the UI thread. */
    fun init(power: Int, onResult: (Result<Unit>) -> Unit) {
        ioExecutor.execute {
            val result = runCatching {
                val r = RFIDWithUHFUART.getInstance()
                check(r.init(appContext)) { "init() = false" }
                r.setPower(power)
                r
            }
            main.post {
                if (released) {
                    // The screen went away while the module was powering up: power it down again.
                    result.onSuccess { it.free() }
                    return@post
                }
                result.onSuccess { reader = it }
                onResult(result.map { })
            }
        }
    }

    fun setPower(dbm: Int): Boolean = reader?.setPower(dbm) == true

    /** onEpc runs on the SDK's thread, once per read (the same tag repeats many times). */
    fun start(onEpc: (String) -> Unit): Boolean {
        val r = reader ?: return false
        r.setInventoryCallback(IUHFInventoryCallback { info: UHFTAGInfo? ->
            info?.epc?.takeIf { it.isNotBlank() }?.let(onEpc)
        })
        return r.startInventoryTag()
    }

    fun stop() {
        reader?.stopInventory()
    }

    fun release() {
        released = true
        reader?.let {
            if (it.isInventorying) it.stopInventory()
            it.setInventoryCallback(null)
            it.free()
        }
        reader = null
        ioExecutor.shutdown()
    }

    companion object {
        /** C72 pistol-grip trigger and side scan keys (key codes taken from the Chainway demo). */
        val TRIGGER_KEY_CODES = setOf(139, 280, 291, 293, 294, 311, 312, 313, 315, 591, 593, 594, 595, 596)
    }
}
