package com.freakyfish.crtcamera.ui

import android.content.Context
import com.freakyfish.crtcamera.ColorStep
import com.freakyfish.crtcamera.Guide
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.SoftFocus
import com.freakyfish.crtcamera.WhiteBalance
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun zoomChoices(context: Context, actions: UiActions, view: android.view.ViewGroup) = Choices<Float>(
    context.getString(R.string.zoom), ::formatZoom, { _, zoom -> actions.setZoom(zoom) }, view, onPicture = true,
)

internal fun selectedZoom(state: UiState): Int = state.zooms.indexOfFirst { abs(it - state.zoom) < 0.01f }

/** What can change at any time, also while recording. */
internal class CameraPage(context: Context, private val actions: UiActions) : Page(context) {
    private var isoRange = UiState().isoRange
    private var kelvinRange = UiState().kelvinRange
    private val iso: SliderRow
    private val autoIso = context.pill(text(R.string.iso_auto))
    private val focusModes: Choices<Boolean>
    private val focus: SliderRow
    private val soft: SliderRow
    private val softRow = context.row()
    private val softAuto = context.pill(text(R.string.iso_auto))
    private val softHelp = context.label(text(R.string.soft_focus_help))
    private val peaking: ToggleRow
    private val whiteBalance: Choices<WhiteBalance>
    private val kelvin: SliderRow
    private val kelvinRow = context.row()
    private val matchWhite = context.pill(text(R.string.white_match))
    private val whiteHelp = context.label(text(R.string.white_match_help))
    private val fixColors: ToggleRow
    private val colorRow = context.row()
    private val colorHelp = context.label()
    private val nextColor = context.pill("")
    private val guides: Choices<Guide>

    init {
        iso = SliderRow(context, text(R.string.iso_title), format = { fractionToIso(it, isoRange).toString() }) {
            actions.setIso(fractionToIso(it, isoRange))
        }
        autoIso.contentDescription = text(R.string.iso_auto_description)
        autoIso.setOnClickListener { actions.autoIso() }
        val isoRow = context.row()
        isoRow.addView(iso, params(0, WRAP, 1f))
        isoRow.addView(autoIso, params(WRAP, WRAP).apply { marginStart = dp(12) })
        add(isoRow)

        focusModes = Choices(
            text(R.string.focus),
            { manual -> text(if (manual) R.string.focus_manual else R.string.focus_auto) },
            { _, it -> actions.setManualFocus(it) },
            FlowLayout(context),
        )
        add(LabeledRow(context, text(R.string.focus), focusModes.view))
        focus = SliderRow(context, text(R.string.focus_distance), format = ::focusText) { actions.setFocus(it) }
        add(focus)
        peaking = add(ToggleRow(context, text(R.string.peaking)) { actions.setPeaking(it) })
        soft = SliderRow(context, text(R.string.soft_focus), SoftFocus.USUAL_BLUR / SoftFocus.MAX_BLUR, ::softText) {
            actions.setSoftBlur(it * SoftFocus.MAX_BLUR)
        }
        softAuto.contentDescription = text(R.string.soft_focus_auto_description)
        softAuto.setOnClickListener { actions.autoSoft() }
        softRow.addView(soft, params(0, WRAP, 1f))
        softRow.addView(softAuto, params(WRAP, WRAP).apply { marginStart = dp(12) })
        add(softRow)
        add(softHelp, top = 0)

        whiteBalance = Choices(
            text(R.string.white_balance),
            {
                text(
                    when (it) {
                        WhiteBalance.AUTO -> R.string.white_balance_auto
                        WhiteBalance.LOCKED -> R.string.white_balance_locked
                        WhiteBalance.MANUAL -> R.string.white_balance_manual
                    },
                )
            },
            { _, it -> actions.setWhiteBalance(it) },
            FlowLayout(context),
        )
        add(LabeledRow(context, text(R.string.white_balance), whiteBalance.view))
        kelvin = SliderRow(
            context,
            text(R.string.color_temperature),
            isoToFraction(DAYLIGHT, kelvinRange),
            { context.getString(R.string.kelvin_value, fractionToKelvin(it, kelvinRange)) },
        ) { actions.setKelvin(fractionToKelvin(it, kelvinRange)) }
        matchWhite.setOnClickListener { actions.matchWhite() }
        kelvinRow.addView(kelvin, params(0, WRAP, 1f))
        kelvinRow.addView(matchWhite, params(WRAP, WRAP).apply { marginStart = dp(12) })
        add(kelvinRow)
        add(whiteHelp, top = 0)
        fixColors = add(ToggleRow(context, text(R.string.fix_colors)) { actions.setFixColors(it) })
        nextColor.setOnClickListener { actions.nextColor() }
        colorRow.addView(colorHelp, params(0, WRAP, 1f))
        colorRow.addView(nextColor, params(WRAP, WRAP).apply { marginStart = dp(12) })
        add(colorRow)

        guides = Choices(
            text(R.string.guide),
            {
                text(
                    when (it) {
                        Guide.NONE -> R.string.guide_none
                        Guide.GRID -> R.string.guide_grid
                        Guide.SCREEN_4_3 -> R.string.guide_screen
                        Guide.SCREEN_16_9 -> R.string.guide_wide_screen
                    },
                )
            },
            { _, it -> actions.setGuide(it) },
            FlowLayout(context),
        )
        add(LabeledRow(context, text(R.string.guide), guides.view))
    }

    private fun focusText(fraction: Float): String = when ((fraction * 100).roundToInt()) {
        0 -> text(R.string.focus_far)
        100 -> text(R.string.focus_near)
        else -> context.getString(R.string.percent, (fraction * 100).roundToInt())
    }

    private fun softText(fraction: Float): String = when (val percent = (fraction * 100).roundToInt()) {
        0 -> text(R.string.soft_focus_off)
        else -> context.getString(R.string.percent, percent)
    }

    override fun render(state: UiState, enabled: Enabled) {
        isoRange = state.isoRange
        iso.render(isoToFraction(state.iso, state.isoRange))
        iso.enable(enabled.iso)
        autoIso.enable(enabled.autoIso)
        autoIso.isSelected = state.isoAuto
        // After a tap the lens is held, so neither fits; picking Auto lets it go.
        focusModes.render(FOCUS_MODES, if (state.manualFocus) 1 else if (state.focusPoint != null) -1 else 0) { true }
        focus.shown(state.manualFocus)
        focus.render(state.focus)
        softRow.shown(!state.manualFocus)
        softAuto.isSelected = state.softAuto
        soft.render(state.softBlur / SoftFocus.MAX_BLUR)
        softHelp.shown(!state.manualFocus && (state.softBlur > 0 || state.softAuto) && state.focusPoint == null)

        if (state.kelvinRange != kelvinRange) {
            kelvinRange = state.kelvinRange
            kelvin.restAt(isoToFraction(DAYLIGHT, kelvinRange))
        }
        val modes = if (state.manualWhiteBalance) WhiteBalance.entries else NO_MANUAL
        whiteBalance.render(modes, modes.indexOf(state.whiteBalance)) { true }
        val manualWhite = state.manualWhiteBalance && state.whiteBalance == WhiteBalance.MANUAL
        kelvinRow.shown(manualWhite)
        whiteHelp.shown(manualWhite)
        matchWhite.enable(enabled.setup)
        fixColors.render(state.fixColors, true)
        colorRow.shown(state.fixColors)
        nextColor.enable(enabled.setup)
        nextColor.text = text(if (state.colorStep == null) R.string.colors_fit else R.string.colors_next)
        colorHelp.text = text(
            when (state.colorStep) {
                null -> R.string.colors_help
                ColorStep.WHITE -> R.string.colors_white
                ColorStep.RED -> R.string.colors_red
                ColorStep.GREEN -> R.string.colors_green
                ColorStep.BLUE -> R.string.colors_blue
            },
        )
        kelvin.render(isoToFraction(state.kelvin, state.kelvinRange))

        guides.render(Guide.entries, state.guide.ordinal) { true }
        // Only of use to whoever focuses by hand.
        peaking.shown(state.manualFocus)
        peaking.render(state.peaking, true)
    }

    private companion object {
        /** The white that TVs aim for. */
        const val DAYLIGHT = 6500
        val FOCUS_MODES = listOf(false, true)
        val NO_MANUAL = listOf(WhiteBalance.AUTO, WhiteBalance.LOCKED)
    }
}
