package com.freakyfish.crtcamera.ui

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val MIN_REFRESH_HZ = 40.0
const val MAX_REFRESH_HZ = 160.0

/** ISO doubles for each stop, so the slider gives every stop the same width. */
fun isoToFraction(iso: Int, range: IntRange): Float {
    if (range.first <= 0 || range.last <= range.first) return 0f
    val value = iso.coerceIn(range).toDouble()
    return (ln(value / range.first) / ln(range.last.toDouble() / range.first)).toFloat()
}

fun fractionToIso(fraction: Float, range: IntRange): Int {
    if (range.first <= 0 || range.last <= range.first) return range.first
    val ratio = range.last.toDouble() / range.first
    return (range.first * ratio.pow(fraction.coerceIn(0f, 1f).toDouble())).roundToInt().coerceIn(range)
}

/** Slider position 0..1 for a value in [from]..[to]. */
fun valueToFraction(value: Float, from: Float, to: Float): Float =
    ((value - from) / (to - from)).coerceIn(0f, 1f)

/** Two-sided sliders stick to zero near the middle, because a finger can't hit it exactly. */
fun fractionToValue(fraction: Float, from: Float, to: Float): Float {
    val value = from + (to - from) * fraction.coerceIn(0f, 1f)
    val twoSided = from < 0f && to > 0f
    return if (twoSided && abs(value) < 0.03f * (to - from) / 2) 0f else value
}

/** Kelvin in steps of 50, spaced like ISO because the same step shows less at the cool end. */
fun fractionToKelvin(fraction: Float, range: IntRange): Int =
    ((fractionToIso(fraction, range) + 25) / 50 * 50).coerceIn(range)

/** "0", "+35" or "-20" for -1..1. */
fun formatAmount(value: Float, signed: Boolean): String {
    val percent = (value * 100).roundToInt()
    return if (signed && percent > 0) "+$percent" else "$percent"
}

/** "0:07", "12:30" or "1:02:03". */
fun formatDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) {
        String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    } else {
        String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }
}

/** "0.5×", "1×", "2.5×". */
fun formatZoom(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}×" else String.format(Locale.US, "%.1f×", zoom)
}

fun formatHz(hz: Double, decimals: Int): String = String.format(Locale.US, "%.${decimals}f", hz)

/** Rounds so that many small steps don't pile up floating point dust. */
fun stepRefresh(hz: Double, step: Double): Double =
    (((hz + step) * 10_000).roundToLong() / 10_000.0).coerceIn(MIN_REFRESH_HZ, MAX_REFRESH_HZ)

fun sameRefresh(a: Double, b: Double): Boolean = abs(a - b) < 0.0005

/** Which controls work right now. */
data class Enabled(
    /** Everything that needs the camera or encoder set up again. */
    val setup: Boolean,
    val detect: Boolean,
    val refresh: Boolean,
    /** Picking any rate or setup, and turning sync on or off. */
    val rates: Boolean,
    /** Moving the band. */
    val band: Boolean,
    /** Without sync the exposure is automatic. */
    val iso: Boolean,
    val autoIso: Boolean,
    val shutter: Boolean,
    /** Tapping the picture to focus. */
    val touchFocus: Boolean,
)

fun enabledFor(state: UiState): Enabled {
    val detecting = state.detectProgress != null
    val quiet = !state.recording && !state.busy && state.blocker == null
    return Enabled(
        setup = quiet && !detecting,
        detect = quiet && !detecting,
        refresh = !detecting,
        rates = !detecting && !state.recording,
        band = state.sync && !detecting && (!state.busy || state.recording),
        iso = state.sync && !detecting,
        autoIso = state.sync && !detecting && quiet,
        shutter = !state.busy && !detecting && state.blocker == null,
        touchFocus = !detecting && state.blocker == null,
    )
}

/** The sound level comes many times a second; then only the meter needs a new look. */
fun onlySoundLevelChanged(before: UiState?, after: UiState): Boolean =
    before != null &&
        (before.soundLevel == null) == (after.soundLevel == null) &&
        before.copy(soundLevel = after.soundLevel) == after

/** The nearest of 0, 90, 180 and 270. */
fun quarterTurn(degrees: Int): Int = ((Math.floorMod(degrees, 360) + 45) / 90 * 90) % 360

/** The angle equal to [target] that is the shortest turn away from [current]. */
fun nearestAngle(current: Float, target: Float): Float {
    val delta = (((target - current) % 360f) + 540f) % 360f - 180f
    return current + delta
}

/**
 * How far the phone is turned clockwise from upright, -180..180, from gravity along its right and upper
 * side. Null when it lies too flat to tell.
 */
fun clockwiseTurn(right: Float, up: Float): Float? =
    if (hypot(right, up) < 3f) null else Math.toDegrees(atan2(-right, up).toDouble()).toFloat()

/** How far a phone turned by [turn] is off its hold, -180..180, clockwise being positive. */
fun tilt(turn: Float, rotation: Int): Float = Math.floorMod(((turn - rotation) * 100).roundToInt() + 18000, 36000) / 100f - 180f
