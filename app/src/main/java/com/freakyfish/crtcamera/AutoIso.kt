package com.freakyfish.crtcamera

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Picks the ISO from the picture on the CRT. The phone's own automatic exposure averages the whole scene, and in
 * a dark room that burns out the screen. Burnt out colors lose their hue too, so this keeps the brightest parts
 * just below the camera's limit. The shutter can't help, because it has to stay at one refresh.
 */
class AutoIso(private val range: IntRange) {
    private var darkReadings = 0

    /** Whether the picture is still burnt out at the lowest ISO, so only the CRT itself can be turned down. */
    var tooBright = false
        private set

    fun reset() {
        darkReadings = 0
        tooBright = false
    }

    /** The ISO to use next, given how the camera saw the picture at [iso]. [pixels] are ARGB colors. */
    fun next(iso: Int, pixels: IntArray): Int {
        val level = highlight(pixels)
        tooBright = level != null && level >= CLIPPED && iso <= range.first
        if (level == null || level in GOOD) {
            darkReadings = 0
            return iso
        }
        // Above the limit there is no telling by how much, so step down until there is.
        val factor = if (level >= CLIPPED) CLIPPED_STEP else (linear(TARGET) / linear(level)).coerceIn(CLIPPED_STEP, 1 / CLIPPED_STEP)
        if (factor > 1) {
            // A game often goes dark for a moment. Only brighten when it stays that way.
            if (++darkReadings < DARK_READINGS) return iso
            darkReadings = 0
            val highest = minOf(range.last, HIGHEST).coerceAtLeast(iso)
            return (iso * factor).roundToInt().coerceIn(iso, highest)
        }
        darkReadings = 0
        return (iso * factor).roundToInt().coerceIn(minOf(range.first, iso), iso)
    }

    companion object {
        /** Color values from 0 to 255, as they are in the video. */
        private const val TARGET = 225
        private val GOOD = 205..240
        private const val CLIPPED = 248
        private const val CLIPPED_STEP = 0.6
        private const val DARK_READINGS = 6
        /** A CRT that needs more than this is showing a dark picture. */
        private const val HIGHEST = 800
        /** Below this it is the room around the screen. */
        private const val LIT = 40

        /** How bright the strongest color of the brightest lit pixels is; null when hardly anything is lit. */
        internal fun highlight(pixels: IntArray): Int? {
            val counts = IntArray(256)
            for (p in pixels) counts[maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff)]++
            val lit = (LIT..255).sumOf { counts[it] }
            if (lit == 0 || lit < pixels.size / 100) return null
            // Leaves out the top 2 percent, such as a lamp or a power light.
            var above = 0
            return (255 downTo LIT).first { level ->
                above += counts[level]
                above > lit / 50
            }
        }

        private fun linear(value: Int): Double = (value / 255.0).pow(2.2)
    }
}
