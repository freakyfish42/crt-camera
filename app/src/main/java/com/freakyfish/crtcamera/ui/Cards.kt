package com.freakyfish.crtcamera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.freakyfish.crtcamera.R

/** What a measurement found, large enough to read at arm's length. Goes away by itself or with a tap. */
@SuppressLint("ViewConstructor")
internal class ResultCard(context: Context) : LinearLayout(context) {
    private val title = context.label(sp = 34f)
    private val text = context.label(sp = 15f, color = Palette.TEXT)
    private val leave = Runnable { hide() }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = rounded(0xF0181C1F.toInt(), dp(16).toFloat())
        setPadding(dp(24), dp(14), dp(24), dp(16))
        title.style(34f, bold = true)
        title.gravity = Gravity.CENTER
        text.gravity = Gravity.CENTER
        text.maxWidth = dp(300)
        addView(title, params(WRAP, WRAP))
        addView(text, params(WRAP, WRAP))
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setOnClickListener { hide() }
        visibility = GONE
    }

    /** [hz] is null when nothing was found. */
    fun show(hz: Double?) {
        title.show(if (hz == null) context.getString(R.string.nothing_found) else context.getString(R.string.hz_value, formatHz(hz, 3)))
        title.setTextColor(if (hz == null) Palette.WARNING else Palette.ACCENT)
        text.show(context.getString(if (hz == null) R.string.nothing_found_help else R.string.found_help))
        animate().cancel()
        alpha = 0f
        visibility = VISIBLE
        animate().alpha(1f).setDuration(130).withEndAction(null)
        removeCallbacks(leave)
        postDelayed(leave, if (hz == null) 7000L else 3500L)
    }

    fun hide() {
        removeCallbacks(leave)
        if (visibility != VISIBLE) return
        animate().alpha(0f).setDuration(130).withEndAction { visibility = GONE }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(leave)
        visibility = GONE
        super.onDetachedFromWindow()
    }
}

/** Three steps for the first time the app is used, remembered once they are dismissed. */
@SuppressLint("ViewConstructor")
internal class FirstSteps(context: Context) : LinearLayout(context) {
    private val saved = context.getSharedPreferences("hints", Context.MODE_PRIVATE)
    var seen = saved.getBoolean(KEY, false)
        private set

    init {
        orientation = VERTICAL
        background = rounded(0xF0181C1F.toInt(), dp(16).toFloat())
        setPadding(dp(18), dp(10), dp(18), dp(8))
        isClickable = true
        for ((index, step) in listOf(R.string.step_point, R.string.step_detect, R.string.step_record).withIndex()) {
            val row = context.row()
            val number = context.label((index + 1).toString(), 20f, Palette.ACCENT)
            number.style(20f, Palette.ACCENT, bold = true)
            row.addView(number, params(dp(28), WRAP))
            row.addView(context.label(context.getString(step), 15f, Palette.TEXT), params(0, WRAP, 1f))
            row.minimumHeight = dp(40)
            addView(row, params(MATCH, WRAP))
        }
        val done = context.pill(context.getString(R.string.got_it))
        done.isSelected = true
        done.setOnClickListener { dismiss() }
        addView(done, params(WRAP, WRAP).apply { gravity = Gravity.END })
        visibility = if (seen) View.GONE else View.VISIBLE
    }

    fun dismiss() {
        if (seen) return
        seen = true
        saved.edit().putBoolean(KEY, true).apply()
        visibility = GONE
    }

    private companion object {
        const val KEY = "first_steps_seen"
    }
}
