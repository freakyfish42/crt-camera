package com.freakyfish.crtcamera.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TextureMatrixTest {
    private fun apply(m: FloatArray, x: Float, y: Float) =
        floatArrayOf(m[0] * x + m[4] * y + m[12], m[1] * x + m[5] * y + m[13])

    private fun assertPoint(x: Float, y: Float, actual: FloatArray) = assertArrayEquals(floatArrayOf(x, y), actual, 1e-5f)

    /** Built like GLConsumer::computeTransformMatrix: mirror, quarter turn, crop, then a vertical flip. */
    private fun surfaceTexture(quarterTurns: Int, mirror: Boolean = false, crop: Boolean = false): FloatArray {
        val rot90 = floatArrayOf(0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 1f)
        val flipH = floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 1f)
        var m = TextureMatrix.IDENTITY
        if (mirror) m = TextureMatrix.multiply(m, flipH)
        repeat(quarterTurns) { m = TextureMatrix.multiply(m, rot90) }
        if (crop) {
            val c = floatArrayOf(0.9f, 0f, 0f, 0f, 0f, 0.8f, 0f, 0f, 0f, 0f, 1f, 0f, 0.05f, 0.2f, 0f, 1f)
            m = TextureMatrix.multiply(c, m)
        }
        return TextureMatrix.multiply(TextureMatrix.FLIP_VERTICAL, m)
    }

    @Test
    fun usualPhoneMatrixIsKnown() {
        // What phones with a sensor at 90 degrees report.
        val expected = floatArrayOf(0f, -1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        assertArrayEquals(expected, surfaceTexture(1), 1e-6f)
        val split = TextureMatrix.split(expected)
        assertEquals(90, split.clockwiseDegrees)
        assertArrayEquals(TextureMatrix.clockwise(90), split.upright, 1e-6f)
    }

    @Test
    fun sensorPictureIsNeverTurned() {
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val sensor = TextureMatrix.split(surfaceTexture(turns, mirror)).sensor
            // The buffer's first row belongs at the top of the drawn picture, where y is 1.
            assertPoint(0f, 0f, apply(sensor, 0f, 1f))
            assertPoint(1f, 0f, apply(sensor, 1f, 1f))
            assertPoint(0f, 1f, apply(sensor, 0f, 0f))
        }
    }

    @Test
    fun cropIsKept() {
        for (turns in 0..3) {
            val sensor = TextureMatrix.split(surfaceTexture(turns, crop = true)).sensor
            assertPoint(0.05f, 0f, apply(sensor, 0f, 1f))
            assertPoint(0.95f, 0.8f, apply(sensor, 1f, 0f))
        }
    }

    @Test
    fun previewViaLandscapePictureEqualsTheOriginalMatrix() {
        for (turns in 0..3) for (mirror in listOf(false, true)) for (crop in listOf(false, true)) {
            val original = surfaceTexture(turns, mirror, crop)
            val split = TextureMatrix.split(original)
            assertArrayEquals(original, TextureMatrix.multiply(split.sensor, split.upright), 1e-5f)
        }
    }

    @Test
    fun clockwiseTurnMovesBottomLeftToTopLeft() {
        assertPoint(0f, 0f, apply(TextureMatrix.clockwise(90), 0f, 1f))
        assertPoint(0f, 1f, apply(TextureMatrix.clockwise(90), 1f, 1f))
        assertPoint(1f, 0f, apply(TextureMatrix.clockwise(180), 0f, 1f))
        assertPoint(1f, 1f, apply(TextureMatrix.clockwise(270), 0f, 1f))
        assertPoint(1f, 1f, apply(TextureMatrix.clockwise(-90), 0f, 1f))
    }

    @Test
    fun unusableMatrixFallsBackToUnturned() {
        val split = TextureMatrix.split(FloatArray(16))
        assertEquals(0, split.clockwiseDegrees)
        assertPoint(0f, 0f, apply(split.sensor, 0f, 1f))
    }

    @Test
    fun viewportKeepsTheShape() {
        assertEquals(Viewport(0, 0, 1008, 1792), Viewport.fit(1080, 1920, 1008, 1792))
        assertEquals(Viewport(0, 0, 1007, 1792), Viewport.fit(1080, 1920, 1007, 1792))
        assertEquals(Viewport(0, 240, 1080, 1920), Viewport.fit(1080, 1920, 1080, 2400))
    }
}
