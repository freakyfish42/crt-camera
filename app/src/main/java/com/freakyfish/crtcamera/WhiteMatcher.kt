package com.freakyfish.crtcamera

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A white: its color temperature, and how much greener than daylight it is, in the unit of [daylightTint]. */
data class White(val kelvin: Int, val tint: Int)

/**
 * Finds the white balance that makes a white or gray spot on the CRT come out neutral. It corrects step by step from
 * what the camera really delivers, so it doesn't matter how exact the camera's own numbers are.
 */
class WhiteMatcher(private val range: IntRange, start: White) {
    private var current = start
    private var readings = 0
    private var smallest = Double.MAX_VALUE

    var best = start
        private set

    val matched get() = smallest < USABLE

    /** What to try next after the spot had this much [red], [green] and [blue] light, or null when it is finished. */
    fun next(red: Double, green: Double, blue: Double): White? {
        val tooBlue = ln(blue.coerceAtLeast(TINY) / red.coerceAtLeast(TINY))
        val tooGreen = ln(green.coerceAtLeast(TINY) / sqrt(red.coerceAtLeast(TINY) * blue.coerceAtLeast(TINY)))
        val error = abs(tooBlue) + abs(tooGreen)
        if (error < smallest) {
            smallest = error
            best = current
        }
        if (error < CLOSE || ++readings >= MOST_READINGS) return null
        // The same step in 1/K looks equally large everywhere. One step at a time is limited, as dim colors mislead.
        val warmer = (tooBlue / PER_MIRED).coerceIn(-MOST_MIRED, MOST_MIRED)
        val mired = (1e6 / current.kelvin - warmer).coerceIn(1e6 / range.last, 1e6 / range.first)
        val tint = current.tint + (tooGreen * TINT_STEP).coerceIn(-25.0, 25.0)
        val next = White((1e6 / mired).roundToInt().coerceIn(range), tint.roundToInt().coerceIn(-MOST_TINT, MOST_TINT))
        if (next == current) return null
        current = next
        return next
    }

    companion object {
        const val MOST_TINT = 60
        private const val MOST_READINGS = 10
        private const val CLOSE = 0.025
        private const val USABLE = 0.12
        private const val TINY = 1e-4
        /** How much the ratio of blue to red changes for each step of 1/K, as a logarithm. */
        private const val PER_MIRED = 0.011
        private const val MOST_MIRED = 60.0
        private const val TINT_STEP = 300.0
    }
}
