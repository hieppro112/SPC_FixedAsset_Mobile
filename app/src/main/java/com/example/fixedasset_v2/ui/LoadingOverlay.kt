package com.example.fixedasset_v2.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import com.example.fixedasset_v2.databinding.ViewLoadingOverlayBinding

/**
 * A dimmed layer with a spinner and a message, laid over the whole screen while the screen
 * waits for something (database, network, file). It also swallows taps, so buttons can't be
 * pressed twice while the first press is still running.
 *
 * Create it in onCreate, after setContentView.
 */
class LoadingOverlay(activity: Activity) {

    private val b = ViewLoadingOverlayBinding.inflate(
        activity.layoutInflater,
        activity.findViewById<ViewGroup>(android.R.id.content),
        true,
    )

    val isShowing: Boolean get() = b.root.visibility == View.VISIBLE

    fun show(@StringRes text: Int) {
        b.tvLoadingText.setText(text)
        if (isShowing) return
        b.root.animate().cancel()
        b.root.alpha = 0f
        b.root.visibility = View.VISIBLE
        b.root.animate().alpha(1f).setDuration(FADE_MS).start()
    }

    fun hide() {
        if (!isShowing) return
        b.root.animate().cancel()
        b.root.visibility = View.GONE
    }

    private companion object {
        const val FADE_MS = 150L
    }
}
