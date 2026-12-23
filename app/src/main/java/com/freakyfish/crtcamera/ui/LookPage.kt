package com.freakyfish.crtcamera.ui

import android.content.Context
import com.freakyfish.crtcamera.Look
import com.freakyfish.crtcamera.LookPreset
import com.freakyfish.crtcamera.Phosphor
import com.freakyfish.crtcamera.R

/** One slider of the Look tab. Two-sided ones run from -1 to 1, the others from 0 to 1. */
internal enum class LookField(
    val title: Int,
    val twoSided: Boolean,
    val get: (Look) -> Float,
    val set: (Look, Float) -> Look,
) {
    SCANLINE_FILTER(R.string.look_moire, false, { it.scanlineFilter }, { look, v -> look.copy(scanlineFilter = v) }),
    SOFTEN(R.string.look_soften, false, { it.soften }, { look, v -> look.copy(soften = v) }),
    BRIGHTNESS(R.string.look_brightness, true, { it.brightness }, { look, v -> look.copy(brightness = v) }),
    CONTRAST(R.string.look_contrast, true, { it.contrast }, { look, v -> look.copy(contrast = v) }),
    SATURATION(R.string.look_saturation, true, { it.saturation }, { look, v -> look.copy(saturation = v) }),
    WARMTH(R.string.look_warmth, true, { it.warmth }, { look, v -> look.copy(warmth = v) }),
    TINT(R.string.look_tint, true, { it.tint }, { look, v -> look.copy(tint = v) }),
    SHARPNESS(R.string.look_sharpness, true, { it.sharpness }, { look, v -> look.copy(sharpness = v) }),
    FADE(R.string.look_fade, false, { it.fade }, { look, v -> look.copy(fade = v) });

    val from get() = if (twoSided) -1f else 0f
}

internal class LookPage(context: Context, private val actions: UiActions) : Page(context) {
    private var look = Look()
    private val presets = Choices<LookPreset>(
        text(R.string.look_preset), { it.label }, { _, preset -> actions.setLook(preset.look, preset) }, add(FlowLayout(context)),
    )
    private val sliders = LookField.entries.map { field ->
        val slider = SliderRow(
            context,
            text(field.title),
            valueToFraction(0f, field.from, 1f),
            { formatAmount(fractionToValue(it, field.from, 1f), field.twoSided) },
        ) { actions.setLook(field.set(look, fractionToValue(it, field.from, 1f)), null) }
        field to add(slider, top = 2)
    }
    private val phosphors: Choices<Phosphor?>

    init {
        phosphors = Choices(
            text(R.string.look_phosphor),
            { phosphorName(it) },
            { _, it -> actions.setLook(look.copy(phosphor = it), null) },
            FlowLayout(context),
        )
        add(LabeledRow(context, text(R.string.look_phosphor), phosphors.view))
        val reset = context.pill(text(R.string.look_reset))
        reset.setOnClickListener { actions.setLook(Look(), LookPreset.NATURAL) }
        content.addView(reset, params(WRAP, WRAP, top = dp(8)))
    }

    private fun phosphorName(phosphor: Phosphor?): String = text(
        when (phosphor) {
            null -> R.string.phosphor_off
            Phosphor.GREEN -> R.string.phosphor_green
            Phosphor.AMBER -> R.string.phosphor_amber
        },
    )

    override fun render(state: UiState, enabled: Enabled) {
        look = state.look
        presets.render(LookPreset.entries, state.preset?.ordinal ?: -1) { true }
        for ((field, slider) in sliders) slider.render(valueToFraction(field.get(look), field.from, 1f))
        phosphors.render(PHOSPHORS, PHOSPHORS.indexOf(look.phosphor)) { true }
    }

    private companion object {
        val PHOSPHORS = listOf(null) + Phosphor.entries
    }
}
