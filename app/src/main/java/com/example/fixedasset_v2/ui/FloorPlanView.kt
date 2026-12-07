package com.example.fixedasset_v2.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.data.LayoutInfo
import com.example.fixedasset_v2.session.ItemState
import com.example.fixedasset_v2.session.ItemStatus

/** An area's floor-plan picture plus the machine outlines drawn on it. */
class AreaLayout(val info: LayoutInfo, val image: Bitmap)

/**
 * Shows an area's floor plan with each machine filled by its scan state: green scanned,
 * orange not yet, grey no tag. A machine that has just been scanned flashes and gets its code
 * as a label. Pinch or double-tap to zoom, drag to move while zoomed.
 */
class FloorPlanView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var layout: AreaLayout? = null
    private val paths = HashMap<String, Path>()
    private val bounds = HashMap<String, RectF>()
    private var states: Map<String, ItemState> = emptyMap()

    // Null until the first show() of a layout, so machines already scanned before (a resumed
    // session) don't all flash at once.
    private var scanned: Set<String>? = null
    private var label: String? = null
    private var flashing: Set<String> = emptySet()
    private var flash = 1f // 0 → 1 while flashing, 1 when done

    private val flashAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        interpolator = DecelerateInterpolator()
        addUpdateListener {
            flash = it.animatedValue as Float
            invalidate()
        }
    }

    // Screen = fit (whole picture centered in the view) followed by the user's zoom/pan.
    private val fit = Matrix()
    private val user = Matrix()
    private val total = Matrix()
    private val values = FloatArray(9)
    private val rect = RectF()

    private val density = resources.displayMetrics.density
    private fun color(id: Int) = ContextCompat.getColor(context, id)
    private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a * 255).toInt() shl 24)

    private val okColor = color(R.color.status_ok)
    private val missingColor = color(R.color.status_missing)
    private val noTagColor = color(R.color.status_unknown)

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = okColor
    }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.text_primary)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        isFakeBoldText = true
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(R.color.white) }
    private val labelBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = okColor
    }
    private val captionBg = Paint().apply { color = withAlpha(color(R.color.white), 0.85f) }
    private val captionText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.text_secondary)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    }

    /** Call on every screen update; cheap when nothing changed. */
    fun show(layout: AreaLayout, items: List<ItemStatus>) {
        if (layout !== this.layout) setLayout(layout)
        val newStates = items.associate { it.machine.machineCode to it.state }
        val nowScanned = items.filter { it.state == ItemState.SCANNED }
        val before = scanned
        if (before != null) {
            val fresh = nowScanned.filter { it.machine.machineCode !in before && it.machine.machineCode in paths }
            if (fresh.isNotEmpty()) {
                flashing = fresh.map { it.machine.machineCode }.toSet()
                label = fresh.maxByOrNull { it.scannedAt ?: 0L }!!.machine.machineCode
                flashAnim.start()
            }
        }
        scanned = nowScanned.map { it.machine.machineCode }.toSet()
        if (newStates != states) {
            states = newStates
            invalidate()
        }
    }

    private fun setLayout(l: AreaLayout) {
        layout = l
        paths.clear()
        bounds.clear()
        for ((code, polys) in l.info.shapes) {
            val path = Path()
            for (p in polys) {
                path.moveTo(p[0], p[1])
                var i = 2
                while (i + 1 < p.size) {
                    path.lineTo(p[i], p[i + 1])
                    i += 2
                }
                path.close()
            }
            paths[code] = path
            bounds[code] = RectF().also { path.computeBounds(it, true) }
        }
        scanned = null
        label = null
        flashing = emptySet()
        flashAnim.cancel()
        flash = 1f
        user.reset()
        computeFit()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        computeFit()
        clampUser()
    }

    private fun computeFit() {
        val l = layout ?: return
        if (width == 0 || height == 0) return
        val iw = l.info.width.toFloat()
        val ih = l.info.height.toFloat()
        val s = minOf(width / iw, height / ih)
        fit.setScale(s, s)
        fit.postTranslate((width - iw * s) / 2, (height - ih * s) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: return
        total.set(fit)
        total.postConcat(user)
        total.getValues(values)
        val k = values[Matrix.MSCALE_X] // picture px → screen px

        canvas.save()
        canvas.concat(total)
        // The server picture may differ from width/height by a pixel; stretch it onto the layout.
        rect.set(0f, 0f, l.info.width.toFloat(), l.info.height.toFloat())
        canvas.drawBitmap(l.image, null, rect, bitmapPaint)

        stroke.strokeWidth = 1.5f * density / k
        // Grey on a grey drawing is easy to miss: untagged machines get a darker fill and a dashed edge.
        val dash = DashPathEffect(floatArrayOf(4f * density / k, 3f * density / k), 0f)
        for ((code, path) in paths) {
            val state = states[code]
            val c = when (state) {
                ItemState.SCANNED -> okColor
                ItemState.NO_TAG -> noTagColor
                else -> missingColor
            }
            fill.color = withAlpha(c, when (state) {
                ItemState.SCANNED -> 0.55f
                ItemState.NO_TAG -> 0.40f
                else -> 0.30f
            })
            stroke.color = c
            stroke.pathEffect = if (state == ItemState.NO_TAG) dash else null
            canvas.drawPath(path, fill)
            canvas.drawPath(path, stroke)
        }
        stroke.pathEffect = null
        if (flash < 1f) {
            ring.strokeWidth = (3f + 12f * flash) * density / k
            ring.alpha = ((1f - flash) * 255).toInt()
            for (code in flashing) paths[code]?.let { canvas.drawPath(it, ring) }
        }
        canvas.restore()

        label?.let { code -> bounds[code]?.let { b -> drawLabel(canvas, code, b) } }
        l.info.floorName.takeIf { it.isNotBlank() }?.let {
            val fm = captionText.fontMetrics
            val pad = 4 * density
            rect.set(0f, height - (fm.descent - fm.ascent) - 2 * pad, captionText.measureText(it) + 2 * pad, height.toFloat())
            canvas.drawRect(rect, captionBg)
            canvas.drawText(it, pad, height - pad - fm.descent, captionText)
        }
    }

    // Pill with the machine code just above the machine, kept inside the view.
    private fun drawLabel(canvas: Canvas, code: String, machine: RectF) {
        rect.set(machine)
        total.mapRect(rect)
        val padX = 6 * density
        val padY = 3 * density
        val tw = labelText.measureText(code)
        val fm = labelText.fontMetrics
        val th = fm.descent - fm.ascent
        val w = tw + 2 * padX
        val h = th + 2 * padY
        val left = (rect.centerX() - w / 2).coerceIn(0f, maxOf(0f, width - w))
        val top = (rect.top - h - 4 * density).let { if (it < 0) rect.bottom + 4 * density else it }
            .coerceIn(0f, maxOf(0f, height - h))
        val r = h / 2
        val pill = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(pill, r, r, labelBg)
        canvas.drawRoundRect(pill, r, r, labelBorder)
        canvas.drawText(code, left + padX, top + padY - fm.ascent, labelText)
    }

    // ---- zoom & pan ----

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            user.postScale(d.scaleFactor, d.scaleFactor, d.focusX, d.focusY)
            clampUser()
            invalidate()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (userScale() <= 1.001f) return false
            user.postTranslate(-dx, -dy)
            clampUser()
            invalidate()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (userScale() > 1.01f) user.reset() else user.setScale(DOUBLE_TAP_ZOOM, DOUBLE_TAP_ZOOM, e.x, e.y)
            clampUser()
            invalidate()
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (layout == null) return false
        // Inside a scrolling list, a one-finger drag on an unzoomed plan scrolls the list; once
        // zoomed, or with two fingers, the plan keeps the gesture.
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(e.pointerCount > 1 || userScale() > 1.001f)
        }
        scaleDetector.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    private fun userScale(): Float {
        user.getValues(values)
        return values[Matrix.MSCALE_X]
    }

    /** Zoom between 1x and MAX_ZOOM; the picture never leaves a gap it could fill. */
    private fun clampUser() {
        val l = layout ?: return
        val s = userScale()
        if (s < 1f) {
            user.reset()
            return
        }
        if (s > MAX_ZOOM) user.postScale(MAX_ZOOM / s, MAX_ZOOM / s, width / 2f, height / 2f)
        rect.set(0f, 0f, l.info.width.toFloat(), l.info.height.toFloat())
        fit.mapRect(rect)
        user.mapRect(rect)
        val dx = when {
            rect.width() <= width -> (width - rect.width()) / 2 - rect.left
            rect.left > 0 -> -rect.left
            rect.right < width -> width - rect.right
            else -> 0f
        }
        val dy = when {
            rect.height() <= height -> (height - rect.height()) / 2 - rect.top
            rect.top > 0 -> -rect.top
            rect.bottom < height -> height - rect.bottom
            else -> 0f
        }
        user.postTranslate(dx, dy)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        flashAnim.cancel()
    }

    private companion object {
        const val MAX_ZOOM = 6f
        const val DOUBLE_TAP_ZOOM = 2.5f
    }
}
