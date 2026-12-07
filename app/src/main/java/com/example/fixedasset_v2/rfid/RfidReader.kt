package com.example.fixedasset_v2.rfid

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.rscja.deviceapi.RFIDWithUHFUART
import com.rscja.deviceapi.entity.UHFTAGInfo
import com.rscja.deviceapi.interfaces.IUHFInventoryCallback
import java.util.concurrent.Executors

/**
 * Chainway C72 UHF reader (logic taken from scan_machine/MainActivity).
 *
 * Every SDK call talks to the UHF module over a serial port and can block for hundreds of
 * milliseconds (free() for over a second), so none of them run on the main thread: they all go
 * through [hardware], one shared thread for the whole process. Sharing it keeps the calls in
 * order across screens, e.g. the old scan screen powers the module down before a new one
 * powers it up again.
 *
 * Call the public methods from the main thread; callbacks are delivered on the main thread.
 */
class RfidReader(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    // Written on the main thread only.
    private var reader: RFIDWithUHFUART? = null
    private var released = false

    val isReady: Boolean get() = reader != null

    /**
     * The UI's view of the inventory state. It flips as soon as start()/stop() is called, so the
     * screen updates immediately instead of asking the SDK (a hardware call) from the main thread.
     */
    var isScanning = false
        private set

    /** Powering up the UHF module takes a few seconds; [onResult] runs on the main thread. */
    fun init(power: Int, onResult: (Result<Unit>) -> Unit) {
        hardware.execute {
            val result = runCatching {
                val r = RFIDWithUHFUART.getInstance()
                check(r.init(appContext)) { "init() = false" }
                r.setPower(power)
                r
            }
            main.post {
                if (released) {
                    // The screen went away while the module was powering up: power it down again.
                    result.onSuccess { r -> hardware.execute { runCatching { r.free() } } }
                    return@post
                }
                result.onSuccess { reader = it }
                onResult(result.map { })
            }
        }
    }

    /**
     * Starts continuous inventory. [onEpc] runs on the SDK's thread, once per read (the same tag
     * repeats many times). [onResult] runs on the main thread with whether the module started.
     */
    fun start(onEpc: (String) -> Unit, onResult: (Boolean) -> Unit) {
        val r = reader
        if (r == null) {
            onResult(false)
            return
        }
        if (isScanning) {
            onResult(true)
            return
        }
        isScanning = true
        hardware.execute {
            val ok = runCatching {
                r.setInventoryCallback(IUHFInventoryCallback { info: UHFTAGInfo? ->
                    info?.epc?.takeIf { it.isNotBlank() }?.let(onEpc)
                })
                r.startInventoryTag()
            }.getOrDefault(false)
            main.post {
                if (released) return@post
                if (!ok) isScanning = false
                onResult(ok)
            }
        }
    }

    fun stop() {
        val r = reader ?: return
        isScanning = false
        hardware.execute { runCatching { if (r.isInventorying) r.stopInventory() } }
    }

    /** Stops and powers the module down in the background; safe to call from onDestroy. */
    fun release() {
        if (released) return
        released = true
        val r = reader
        reader = null
        isScanning = false
        if (r != null) {
            hardware.execute {
                runCatching {
                    if (r.isInventorying) r.stopInventory()
                    r.setInventoryCallback(null)
                    r.free()
                }
            }
        }
    }

    companion object {
        /** C72 pistol-grip trigger and side scan keys (key codes taken from the Chainway demo). */
        val TRIGGER_KEY_CODES = setOf(139, 280, 291, 293, 294, 311, 312, 313, 315, 591, 593, 594, 595, 596)

        // One thread for every SDK call in the process, so calls from different screens never overlap.
        private val hardware = Executors.newSingleThreadExecutor { r -> Thread(r, "rfid-hardware") }
    }
}
