package com.freakyfish.crtcamera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import com.freakyfish.crtcamera.R
import kotlin.math.roundToInt

/** What filming needs most, on the picture while the panel is closed. */
internal class QuickStrip(context: Context, private val actions: UiActions, onRates: () -> Unit) : LinearLayout(context) {
    private var measuring = false
    private val rate = button()
    private val detect = button()
    private val band = LinearLayout(context)
    private val up = context.iconButton(R.drawable.ic_up, context.getString(R.string.band_up))
    private val bandLabel = context.label(context.getString(R.string.band), color = Palette.TEXT)
    private val down = context.iconButton(R.drawable.ic_down, context.getString(R.string.band_down))

    init {
        rate.setOnClickListener { onRates() }
        detect.setOnClickListener { if (measuring) actions.cancelDetect() else actions.detect() }
        repeatWhileHeld(up) { actions.moveBand(-BAND_STEP) }
        repeatWhileHeld(down) { actions.moveBand(BAND_STEP) }
        // A near miss must not set the focus on the picture behind.
        isClickable = true
        // The arrows say it themselves.
        bandLabel.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        band.background = rounded(Palette.SCRIM, dp(12).toFloat())
        band.gravity = Gravity.CENTER
        band.addView(up)
        band.addView(bandLabel)
        band.addView(down)
        addView(rate)
        addView(detect)
        addView(band)
        arrange(sideways = false)
    }

    private fun button() = ProgressButton(context).apply {
        style(15f, bold = true)
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    fun arrange(sideways: Boolean) {
        orientation = if (sideways) VERTICAL else HORIZONTAL
        gravity = Gravity.CENTER
        val gap = dp(8)
        val size = dp(48)
        setPadding(if (sideways) dp(4) else dp(12), 0, if (sideways) dp(4) else dp(12), 0)
        rate.layoutParams = if (sideways) LayoutParams(MATCH, size) else LayoutParams(0, size, 1f)
        detect.layoutParams =
            if (sideways) LayoutParams(MATCH, size).apply { topMargin = gap }
            else LayoutParams(0, size, 1f).apply { leftMargin = gap }
        band.layoutParams =
            if (sideways) LayoutParams(MATCH, WRAP).apply { topMargin = gap }
            else LayoutParams(WRAP, size).apply { leftMargin = gap }
        band.orientation = orientation
        up.layoutParams = LayoutParams(if (sideways) MATCH else size, size)
        down.layoutParams = LayoutParams(if (sideways) MATCH else size, size)
    }

    fun render(state: UiState, enabled: Enabled) {
        val hz = context.getString(R.string.hz_value, formatHz(state.refreshHz, 2))
        val text = if (state.sync) hz else context.getString(R.string.sync_is_off)
        if (rate.text.toString() != text) {
            rate.text = text
            rate.contentDescription = context.getString(R.string.refresh_choose, text)
        }
        rate.setTextColor(if (state.sync) Palette.ACCENT else Palette.MUTED)
        rate.enable(enabled.rates)

        measuring = state.detectProgress != null
        val percent = ((state.detectProgress ?: 0f) * 100).roundToInt()
        detect.show(if (measuring) context.getString(R.string.cancel_percent, percent) else context.getString(R.string.detect_short))
        detect.fill(state.detectProgress ?: 0f)
        val description = context.getString(if (measuring) R.string.detect_cancel else R.string.detect)
        if (detect.contentDescription != description) detect.contentDescription = description
        detect.enable(measuring || enabled.detect)

        up.enable(enabled.band)
        down.enable(enabled.band)
        bandLabel.enable(enabled.band)
    }
}

/** A button on the picture that can fill up from the left. */
// Built in code only, never from a layout file.
@SuppressLint("ViewConstructor", "AppCompatCustomView")
private class ProgressButton(context: Context) : Button(context, null, 0, 0) {
    private val paint = Paint().apply { color = 0x595CE1A5 }
    private var part = 0f

    init {
        val radius = dp(12).toFloat()
        background = context.pressable(rounded(Palette.SCRIM, radius), radius)
        clipToOutline = true
        gravity = Gravity.CENTER
        setPadding(dp(6), 0, dp(6), 0)
        isFocusable = true
    }

    fun fill(part: Float) {
        if (part == this.part) return
        this.part = part
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (part > 0f) canvas.drawRect(0f, 0f, width * part, height.toFloat(), paint)
        super.onDraw(canvas)
    }
}
