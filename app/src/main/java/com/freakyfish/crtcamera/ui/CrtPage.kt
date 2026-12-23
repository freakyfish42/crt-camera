package com.freakyfish.crtcamera.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.RefreshPreset
import kotlin.math.roundToInt

internal class CrtPage(
    context: Context,
    private val actions: UiActions,
    onMorePresets: () -> Unit,
) : Page(context) {
    private var state = UiState()
    private val detect = context.bigButton(text(R.string.detect))
    private val measuring = context.row()
    private val measuringLabel = context.label(sp = 14f, color = Palette.TEXT)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val readout = context.label(sp = 28f, color = Palette.ACCENT)
    private val sync = ToggleRow(context, text(R.string.sync)) { actions.setSync(it) }
    private val steps = ArrayList<View>()
    private val presets = Choices<RefreshPreset>(
        text(R.string.refresh_rate), { it.label }, { _, preset -> actions.setRefresh(preset.hz) }, context.row().apply { spaceOut() },
    )
    private val more = context.pill(text(R.string.more_presets))
    private val bandHold = ToggleRow(context, text(R.string.band_hold)) { actions.setBandHold(it) }
    private val band = BandView(context) { actions.moveBand(it) }
    private val bandUp = context.iconButton(R.drawable.ic_up, text(R.string.band_up))
    private val bandDown = context.iconButton(R.drawable.ic_down, text(R.string.band_down))

    init {
        detect.setOnClickListener { actions.detect() }
        add(detect, top = 4)
        buildMeasuring()

        val head = context.row()
        readout.maxLines = 1
        readout.gravity = Gravity.CENTER_VERTICAL
        readout.setAutoSizeTextTypeUniformWithConfiguration(16, 28, 1, TypedValue.COMPLEX_UNIT_SP)
        head.addView(readout, params(0, dp(48), 1f))
        head.addView(sync, params(WRAP, WRAP))
        sync.switchPadding = dp(10)
        add(head, top = 8)
        buildSteps()

        more.setOnClickListener { onMorePresets() }
        more.contentDescription = text(R.string.presets_title)
        val shortcuts = context.row()
        shortcuts.addView(more)
        shortcuts.addView(presets.view)
        add(sideScroller(shortcuts), top = 4)

        add(bandHold)
        val bandRow = context.row()
        bandRow.addView(band, params(0, dp(112), 1f))
        val arrows = context.column()
        arrows.addView(bandUp, params(dp(56), dp(56)))
        arrows.addView(bandDown, params(dp(56), dp(56)))
        bandRow.addView(arrows)
        add(bandRow)
        add(context.label(text(R.string.band_hint)), top = 4)
        repeatWhileHeld(bandUp) { actions.moveBand(-BAND_STEP) }
        repeatWhileHeld(bandDown) { actions.moveBand(BAND_STEP) }
    }

    private fun buildMeasuring() {
        val texts = context.column()
        texts.addView(measuringLabel)
        progress.max = 100
        progress.progressTintList = ColorStateList.valueOf(Palette.ACCENT)
        texts.addView(progress, params(MATCH, WRAP))
        measuring.addView(texts, params(0, WRAP, 1f).apply { marginEnd = dp(12) })
        val cancel = context.pill(text(R.string.cancel))
        cancel.setOnClickListener { actions.cancelDetect() }
        measuring.addView(cancel)
        measuring.minimumHeight = dp(52)
        measuring.visibility = GONE
        add(measuring, top = 4)
    }

    private fun buildSteps() {
        val row = context.row()
        // While a button is held, steps add up here instead of waiting for the camera to answer.
        var hz = 0.0
        val names = listOf(
            -0.1 to R.string.minus_coarse, -0.01 to R.string.minus_fine,
            0.01 to R.string.plus_fine, 0.1 to R.string.plus_coarse,
        )
        for ((step, name) in names) {
            val button = context.pill(text(name))
            button.setPadding(0, dp(8), 0, dp(8))
            button.contentDescription = context.getString(R.string.refresh_step, text(name))
            repeatWhileHeld(button) { repeat ->
                hz = stepRefresh(if (repeat) hz else state.refreshHz, step)
                actions.setRefresh(hz)
            }
            steps += button
            val space = if (row.childCount == 0) 0 else dp(6)
            row.addView(button, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = space })
        }
        add(row, top = 4)
    }

    override fun render(state: UiState, enabled: Enabled) {
        this.state = state
        val measured = state.detectProgress
        detect.shown(measured == null)
        detect.enable(enabled.detect)
        measuring.shown(measured != null)
        if (measured != null) {
            val percent = (measured * 100).roundToInt()
            progress.progress = percent
            measuringLabel.show(context.getString(R.string.measuring, percent))
        }
        readout.show(context.getString(R.string.hz_value, formatHz(state.refreshHz, 3)))
        steps.forEach { it.enable(enabled.refresh) }
        val chosen = RefreshPresets.quick.indexOfFirst { sameRefresh(it.hz, state.refreshHz) }
        presets.render(RefreshPresets.quick, chosen) { enabled.refresh }
        more.enable(enabled.refresh)
        sync.render(state.sync, enabled.refresh)

        // Without sync the shutter is automatic and there is no band to park.
        val parked = state.sync && enabled.refresh
        bandHold.render(state.bandHold, parked)
        band.render(state.bandPosition, parked)
        bandUp.enable(parked)
        bandDown.enable(parked)
    }
}
