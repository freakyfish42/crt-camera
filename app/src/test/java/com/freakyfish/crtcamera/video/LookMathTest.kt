package com.freakyfish.crtcamera.video

import com.freakyfish.crtcamera.Look
import com.freakyfish.crtcamera.Phosphor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

class LookMathTest {
    private fun ColorSettings.linear(r: Float, g: Float, b: Float) =
        FloatArray(3) { matrix[it] * r + matrix[it + 3] * g + matrix[it + 6] * b + offset[it] }

    /** What is left of a pattern that repeats every [period] pixels. */
    private fun DetailSettings.remaining(period: Double): Double {
        val sourcePeriod = if (reduce) period / 2 else period
        val blurred = taps.offsets.indices.sumOf { 2 * taps.weights[it] * cos(2 * PI * taps.offsets[it] / sourcePeriod) }
        val halved = if (reduce) cos(PI / period) else 1.0
        val pixel = (if (reduce) 2 else 1) * (if (halfSize) 2 else 1)
        val enlarged = if (pixel == 1) 1.0 else (sin(PI * pixel / period) / (PI * pixel / period)).pow(2)
        return abs(blurred * halved * enlarged)
    }

    @Test
    fun neutralLookChangesNothing() {
        val color = ColorSettings(Look())
        assertTrue(color.neutral)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), color.gain, 1e-6f)
        assertEquals(1f, color.exponent, 0f)
        assertArrayEquals(floatArrayOf(0.2f, 0.5f, 0.8f), color.linear(0.2f, 0.5f, 0.8f), 1e-6f)
        val detail = DetailSettings(Look(), 1920, 1080)
        assertFalse(detail.blur)
        assertEquals(0f, detail.detail, 0f)
    }

    @Test
    fun detailSettingsDoNotTouchColor() {
        assertTrue(ColorSettings(Look(sharpness = 1f, scanlineFilter = 1f, soften = 1f)).neutral)
        assertFalse(ColorSettings(Look(warmth = 0.1f)).neutral)
    }

    @Test
    fun warmthAndTintKeepTheBrightnessOfGray() {
        for (look in listOf(Look(warmth = 1f), Look(warmth = -1f), Look(tint = 1f), Look(tint = -1f))) {
            val gain = ColorSettings(look).gain
            assertEquals(1f, gain[0] * 0.2126f + gain[1] * 0.7152f + gain[2] * 0.0722f, 1e-5f)
        }
        val warm = ColorSettings(Look(warmth = 0.5f)).gain
        assertTrue(warm[0] > warm[1] && warm[1] > warm[2])
    }

    @Test
    fun noSaturationGivesGray() {
        val gray = ColorSettings(Look(saturation = -1f)).linear(0.9f, 0.1f, 0.3f)
        assertEquals(gray[0], gray[1], 1e-6f)
        assertEquals(gray[1], gray[2], 1e-6f)
    }

    @Test
    fun phosphorDependsOnBrightnessOnly() {
        val color = ColorSettings(Look(phosphor = Phosphor.GREEN))
        val white = color.linear(1f, 1f, 1f)
        assertEquals(1f, white[1], 1e-5f)
        assertTrue(white[0] < white[1] && white[2] < white[1])
        val green = color.linear(0f, 1f, 0f)
        assertEquals(white[0] / white[1], green[0] / green[1], 1e-5f)
        assertEquals(0.7152f, green[1], 1e-5f)
    }

    @Test
    fun fadeLiftsBlackAndDimsWhite() {
        val color = ColorSettings(Look(fade = 1f))
        assertTrue(color.linear(0f, 0f, 0f)[0] > 0.05f)
        assertTrue(color.linear(1f, 1f, 1f)[0] < 0.95f)
    }

    @Test
    fun kernelsAddUpToOneAndFitTheShader() {
        for (sigma in listOf(0.1f, 0.5f, 1f, 2f, 4f, 6f)) for (between in listOf(false, true)) {
            val taps = Taps.gaussian(sigma, between)
            assertTrue(taps.offsets.size <= Taps.MAX)
            assertEquals(1f, 2 * taps.weights.sum(), 1e-5f)
        }
    }

    @Test
    fun fullFilterRemovesScanlinesAndMask() {
        for (height in listOf(1080, 2160)) {
            val filter = DetailSettings(Look(scanlineFilter = 1f), height * 16 / 9, height)
            assertTrue(filter.remaining(height / 240.0) < 0.04)
            assertTrue(filter.remaining(height / 480.0) < 0.01)
            assertTrue(filter.remaining(height / 20.0) > 0.95)
        }
    }

    @Test
    fun filterLooksTheSameInHdAnd4k() {
        for (setting in listOf(0.2f, 0.5f, 1f)) {
            val hd = DetailSettings(Look(scanlineFilter = setting, soften = 0.3f), 1920, 1080)
            val uhd = DetailSettings(Look(scanlineFilter = setting, soften = 0.3f), 3840, 2160)
            assertEquals(2 * hd.sigma, uhd.sigma, 1e-5f)
            assertEquals(2 * hd.detailRadius, uhd.detailRadius, 1e-5f)
            assertEquals(hd.remaining(4.5), uhd.remaining(9.0), 0.03)
        }
    }

    @Test
    fun strongBlurOf4kWorksAtHdSize() {
        for (i in 4..20) {
            val look = Look(soften = i / 20f)
            val hd = DetailSettings(look, 1920, 1080)
            val uhd = DetailSettings(look, 3840, 2160)
            assertTrue(uhd.reduce)
            assertEquals(hd.blurWidth, uhd.blurWidth)
            assertTrue(uhd.taps.offsets.size <= 7)
            for (period in listOf(4.0, 6.0, 12.0)) assertEquals("$i $period", hd.remaining(period), uhd.remaining(2 * period), 0.03)
        }
    }

    @Test
    fun strongerSettingBlursMore() {
        val sigmas = (0..10).map { DetailSettings(Look(scanlineFilter = it / 10f), 1920, 1080).sigma }
        assertEquals(sigmas.sorted().distinct(), sigmas)
    }
}
