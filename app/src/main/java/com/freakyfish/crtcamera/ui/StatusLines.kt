package com.freakyfish.crtcamera.ui

import android.content.Context
import android.text.TextUtils
import android.widget.LinearLayout
import com.freakyfish.crtcamera.R

/** Refresh rate, recording time and sound on one line, what the camera really does on the next. */
internal class StatusLines(context: Context) : LinearLayout(context) {
    private val refresh = context.label(sp = 14f, color = Palette.ACCENT)
    private val time = context.label(sp = 14f, color = Palette.TEXT)
    private val line = context.label(sp = 13f, color = Palette.TEXT)
    val meter = SoundMeter(context)

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.SCRIM)
        setPadding(dp(16), dp(6), dp(16), dp(6))
        val top = context.row()
        top.addView(refresh, params(0, WRAP, 1f))
        time.setCompoundDrawablesRelative(
            rounded(Palette.RED, dp(5).toFloat()).apply { setBounds(0, 0, dp(10), dp(10)) }, null, null, null,
        )
        time.compoundDrawablePadding = dp(6)
        top.addView(time, params(WRAP, WRAP).apply { marginEnd = dp(12) })
        top.addView(meter, params(dp(64), dp(8)))
        addView(top, params(MATCH, WRAP))
        line.maxLines = 2
        line.ellipsize = TextUtils.TruncateAt.END
        addView(line, params(MATCH, WRAP))
    }

    fun render(state: UiState) {
        val hz = context.getString(R.string.hz_value, formatHz(state.refreshHz, 2))
        refresh.show(if (state.sync) hz else context.getString(R.string.sync_is_off))
        val counting = if (state.recording) formatDuration(state.recordedSeconds) else ""
        time.show(counting)
        time.contentDescription = context.getString(R.string.recording_time, counting)
        time.shown(state.recording)
        meter.shown(state.soundLevel != null)
        state.soundLevel?.let(meter::render)
        line.show(state.status)
        line.setTextColor(if (state.warning) Palette.WARNING else Palette.TEXT)
        line.shown(state.status.isNotEmpty())
    }
}
