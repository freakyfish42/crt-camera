package com.freakyfish.crtcamera.ui

import android.content.Context
import android.widget.TextView
import com.freakyfish.crtcamera.OutputRate
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.Resolution
import com.freakyfish.crtcamera.video.Codec
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun zoomChoices(context: Context, actions: UiActions, view: android.view.ViewGroup) =
    Choices<Float>(context.getString(R.string.zoom), ::formatZoom, { _, zoom -> actions.setZoom(zoom) }, view)

internal fun selectedZoom(state: UiState): Int = state.zooms.indexOfFirst { abs(it - state.zoom) < 0.01f }

internal class CameraPage(context: Context, private val actions: UiActions) : Page(context) {
    private var isoRange = UiState().isoRange
    private val zoomTitle: TextView
    private val zooms: Choices<Float>
    private val resolutions: Choices<Resolution>
    private val rates: Choices<OutputRate>
    private val codecs: Choices<Codec>
    private val iso: SliderRow
    private val autoIso = context.pill(text(R.string.iso_auto))
    private val focusModes: Choices<Boolean>
    private val focus: SliderRow
    private val peaking: ToggleRow
    private val whiteBalance: ToggleRow
    private val sound: ToggleRow
    private val microphoneTitle: TextView
    private val microphones: Choices<String>

    init {
        zoomTitle = title(R.string.zoom)
        zooms = zoomChoices(context, actions, add(FlowLayout(context)))
        title(R.string.resolution)
        resolutions = Choices(
            text(R.string.resolution), { it.label }, { _, it -> actions.setResolution(it) }, add(FlowLayout(context)),
        )
        title(R.string.output_rate)
        rates = Choices(
            text(R.string.output_rate), { it.fps.toString() }, { _, it -> actions.setOutputRate(it) }, add(FlowLayout(context)),
        )
        title(R.string.codec)
        codecs = Choices(text(R.string.codec), { it.label }, { _, it -> actions.setCodec(it) }, add(FlowLayout(context)))

        iso = SliderRow(context, text(R.string.iso_title), { fractionToIso(it, isoRange).toString() }) {
            actions.setIso(fractionToIso(it, isoRange))
        }
        autoIso.contentDescription = text(R.string.iso_auto_description)
        autoIso.setOnClickListener { actions.autoIso() }
        val isoRow = context.row()
        isoRow.addView(iso, params(0, WRAP, 1f))
        isoRow.addView(autoIso, params(WRAP, WRAP).apply { marginStart = dp(12) })
        add(isoRow, top = 12)

        title(R.string.focus)
        focusModes = Choices(
            text(R.string.focus),
            { manual -> text(if (manual) R.string.focus_manual else R.string.focus_auto) },
            { _, it -> actions.setManualFocus(it) },
            add(FlowLayout(context)),
        )
        focus = SliderRow(context, text(R.string.focus_distance), ::focusText) { actions.setFocus(it) }
        add(focus)
        peaking = add(ToggleRow(context, text(R.string.peaking)) { actions.setPeaking(it) })
        whiteBalance = add(ToggleRow(context, text(R.string.white_balance_lock)) { actions.setWhiteBalanceLocked(it) })
        sound = add(ToggleRow(context, text(R.string.sound)) { actions.setSound(it) })
        microphoneTitle = title(R.string.microphone)
        microphones = Choices(
            text(R.string.microphone), { it }, { index, _ -> actions.setMicrophone(index) }, add(FlowLayout(context)),
        )

        val copy = context.pill(text(R.string.copy_report))
        copy.setOnClickListener { actions.copyReport() }
        content.addView(copy, params(WRAP, WRAP, top = dp(12)))
    }

    private fun title(id: Int): TextView = add(context.label(text(id)), top = 10)

    private fun focusText(fraction: Float): String = when ((fraction * 100).roundToInt()) {
        0 -> text(R.string.focus_far)
        100 -> text(R.string.focus_near)
        else -> context.getString(R.string.percent, (fraction * 100).roundToInt())
    }

    override fun render(state: UiState, enabled: Enabled) {
        isoRange = state.isoRange
        zoomTitle.shown(state.zooms.size > 1)
        zooms.view.shown(state.zooms.size > 1)
        zooms.render(state.zooms, selectedZoom(state)) { enabled.setup }
        resolutions.render(state.resolutions, state.resolutions.indexOf(state.resolution)) { enabled.setup }
        rates.render(OutputRate.entries, state.outputRate.ordinal) { enabled.setup && it in state.availableRates }
        codecs.render(Codec.entries, state.codec.ordinal) { enabled.setup }
        iso.render(isoToFraction(state.iso, state.isoRange))
        focusModes.render(listOf(false, true), if (state.manualFocus) 1 else 0) { true }
        focus.render(state.focus, state.manualFocus)
        peaking.render(state.peaking, true)
        whiteBalance.render(state.whiteBalanceLocked, true)
        sound.render(state.sound, enabled.setup)
        val severalMicrophones = state.microphones.size > 1
        microphoneTitle.shown(severalMicrophones)
        microphones.view.shown(severalMicrophones)
        microphones.render(state.microphones, state.microphone) { enabled.setup && state.sound }
    }
}
