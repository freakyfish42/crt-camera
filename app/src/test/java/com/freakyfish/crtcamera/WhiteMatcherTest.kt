package com.freakyfish.crtcamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteMatcherTest {
    private val range = 2500..10_000

    /** Matches a white screen seen by a simulated phone, and returns the picture's red, green and blue at the end. */
    private fun match(matcher: WhiteMatcher, light: DoubleArray): DoubleArray {
        val phone = ManualWhiteBalanceTest.phone
        fun picture(white: White): DoubleArray {
            val correction = phone.correction(white.kelvin.toDouble(), whiteXy(white.kelvin.toDouble(), white.tint))
            return ManualWhiteBalanceTest.picture(correction, light)
        }
        var white: White? = matcher.best
        while (white != null) {
            val (r, g, b) = picture(white)
            white = matcher.next(r, g, b)
        }
        return picture(matcher.best)
    }

    private fun xyz(x: Double, y: Double) = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)

    @Test
    fun screensOfAllKindsComeOutNeutral() {
        // D65, 9300 K, a worn warm tube, a greenish and a pinkish one.
        for ((x, y) in listOf(0.3127 to 0.329, 0.283 to 0.297, 0.345 to 0.352, 0.305 to 0.335, 0.31 to 0.312)) {
            for (start in listOf(6500, 3000, 10_000)) {
                val matcher = WhiteMatcher(range, White(start, 0))
                val picture = match(matcher, xyz(x, y))
                assertTrue("$x $y from $start", matcher.matched)
                for (value in picture) assertEquals("$x $y from $start: ${matcher.best}", 1.0, value / picture[1], 0.04)
            }
        }
    }

    @Test
    fun aColoredSpotIsNotWhite() {
        val matcher = WhiteMatcher(range, White(6500, 0))
        match(matcher, xyz(0.16, 0.08))
        assertFalse(matcher.matched)
    }
}
