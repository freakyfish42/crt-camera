package com.freakyfish.crtcamera.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.freakyfish.crtcamera.R

/** Recording time, sound and one line on what the camera really does, each on its own dark patch. */
internal class StatusLines(context: Context, onReleaseFocus: () -> Unit) : FrameLayout(context) {
    private val flow = FlowLayout(context)
    private val time = context.label(sp = 20f, color = Palette.TEXT)
    private val line = context.label(sp = 14f, color = Palette.TEXT)
    private val meterPatch = FrameLayout(context)
    private val fine = dot(Palette.ACCENT)
    private val worry = dot(Palette.WARNING)
    private val off = dot(Palette.MUTED)
    private val focusHeld = context.label(context.getString(R.string.focus_held), 14f, Palette.TEXT)
    val meter = SoundMeter(context)

    init {
        setPadding(dp(12), dp(6), dp(12), 0)
        addView(flow, LayoutParams(MATCH, WRAP))

        time.style(20f, bold = true)
        patch(time, Palette.RED_FILL)
        lead(time, dot(Palette.TEXT))
        flow.addView(time, ViewGroup.LayoutParams(WRAP, WRAP))

        meterPatch.background = rounded(Palette.SCRIM, dp(8).toFloat())
        meterPatch.addView(meter, LayoutParams(dp(72), dp(8), Gravity.CENTER).apply { setMargins(dp(10), 0, dp(10), 0) })
        meterPatch.minimumHeight = dp(34)
        flow.addView(meterPatch, ViewGroup.LayoutParams(WRAP, WRAP))

        patch(line, Palette.SCRIM)
        patch(focusHeld, Palette.SCRIM)
        focusHeld.minHeight = dp(48)
        focusHeld.setOnClickListener { onReleaseFocus() }
        line.maxLines = 2
        line.ellipsize = TextUtils.TruncateAt.END
        flow.addView(line, ViewGroup.LayoutParams(WRAP, WRAP))
        flow.addView(focusHeld, ViewGroup.LayoutParams(WRAP, WRAP))
    }

    private fun patch(view: TextView, color: Int) {
        view.background = rounded(color, dp(8).toFloat())
        view.setPadding(dp(10), dp(4), dp(10), dp(4))
        view.minHeight = dp(34)
        view.gravity = Gravity.CENTER_VERTICAL
        view.compoundDrawablePadding = dp(8)
    }

    private fun dot(color: Int): Drawable =
        rounded(color, dp(4).toFloat()).apply { setBounds(0, 0, dp(8), dp(8)) }

    private fun lead(view: TextView, dot: Drawable) {
        if (view.compoundDrawablesRelative[0] !== dot) view.setCompoundDrawablesRelative(dot, null, null, null)
    }

    fun render(state: UiState) {
        val counting = if (state.recording) formatDuration(state.recordedSeconds) else ""
        if (time.text.toString() != counting) {
            time.text = counting
            time.contentDescription = context.getString(R.string.recording_time, counting)
        }
        time.shown(state.recording)
        meterPatch.shown(state.soundLevel != null)
        state.soundLevel?.let(meter::render)

        val measuring = state.detectProgress != null
        val warning = state.warning && !measuring
        line.show(if (measuring) context.getString(R.string.measuring_hold_still) else state.status)
        line.setTextColor(if (warning) Palette.WARNING else Palette.TEXT)
        lead(line, if (warning) worry else if (state.sync && state.refreshKnown) fine else off)
        line.shown(line.text.isNotEmpty())
        val held = state.focusPoint?.state?.let { it != FocusState.SEARCHING } ?: false
        focusHeld.shown(held && !measuring)
        val live = if (warning) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
        if (line.accessibilityLiveRegion != live) line.accessibilityLiveRegion = live
    }
}
