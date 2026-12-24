package com.freakyfish.crtcamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenColorsTest {
    private operator fun ScreenColors.times(color: List<Double>) =
        List(3) { row -> (0..2).sumOf { rows[row * 3 + it] * color[it] } }

    private fun assertColor(expected: List<Double>, actual: List<Double>) =
        expected.zip(actual).forEach { (a, b) -> assertEquals("$expected $actual", a, b, 1e-4) }

    @Test
    fun undoesWhatTheCameraMixes() {
        // How much of each screen color ends up in the camera's red, green and blue. White comes out white.
        val camera = listOf(listOf(0.9, 0.08, 0.02), listOf(0.05, 0.83, 0.12), listOf(0.01, 0.04, 0.95))
        fun seen(color: List<Double>) = camera.map { row -> row.zip(color).sumOf { (a, b) -> a * b } }
        val colors = ScreenColors.of(
            seen(listOf(0.3, 0.0, 0.0)), seen(listOf(0.0, 0.8, 0.0)), seen(listOf(0.0, 0.0, 0.5)),
        )!!
        for (color in listOf(listOf(1.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0), listOf(0.7, 0.2, 0.0), listOf(0.03, 0.0, 0.48))) {
            assertColor(color, colors * seen(color))
        }
    }

    @Test
    fun theUsualOneOnlyMovesBlue() {
        assertColor(listOf(1.0, 1.0, 1.0), ScreenColors.USUAL * listOf(1.0, 1.0, 1.0))
        // The sky of Green Hill Zone as filmed, and an orange next to it.
        assertEquals(0.0, (ScreenColors.USUAL * listOf(0.015, 0.116, 1.0))[1], 0.01)
        assertEquals(0.21, (ScreenColors.USUAL * listOf(1.0, 0.19, 0.007))[1], 0.01)
    }

    @Test
    fun turnsDownWrongScreens() {
        val red = listOf(1.0, 0.05, 0.0)
        val blue = listOf(0.0, 0.1, 1.0)
        assertNull(ScreenColors.of(red, red, blue))
        assertNull(ScreenColors.of(red, listOf(0.0, 0.0, 0.0), blue))
        assertNull(ScreenColors.of(red, listOf(0.9, 1.0, 0.9), blue))
        assertTrue(ScreenColors.fits(ColorStep.RED, red))
        assertFalse(ScreenColors.fits(ColorStep.GREEN, red))
        assertFalse(ScreenColors.fits(ColorStep.BLUE, listOf(0.8, 0.9, 1.0)))
    }

    @Test
    fun comesBackFromText() {
        assertEquals(ScreenColors.USUAL, ScreenColors.decode(ScreenColors.USUAL.encode()))
        assertNull(ScreenColors.decode(null))
        assertNull(ScreenColors.decode("1,2,NaN"))
        assertNull(ScreenColors.decode("1,0,0,0,NaN,0,0,0,1"))
    }
}
