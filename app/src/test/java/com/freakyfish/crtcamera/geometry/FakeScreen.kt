package com.freakyfish.crtcamera.geometry

import java.util.Random
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws a crosshatch as a camera would see it on a CRT with known geometry errors. Positions on the tube go from
 * -1 to 1 across the grid; [bend] moves them, in parts of half the grid's height.
 */
class FakeScreen(
    val columns: Int = 13,
    val rows: Int = 10,
    val width: Int = 1920,
    val height: Int = 1080,
    val focal: Float = 1500f,
    /** Half the grid's height, as a part of its distance from the camera. */
    val size: Float = 0.27f,
    val aspect: Float = 4f / 3,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val roll: Float = 0f,
    val bend: (Float, Float) -> Pair<Float, Float> = { _, _ -> 0f to 0f },
) {
    private fun rad(degrees: Float) = Math.toRadians(degrees.toDouble()).toFloat()

    /** Where the camera sees a spot on the tube. */
    fun seen(u: Float, v: Float): Pair<Float, Float> {
        val (bx, by) = bend(u, v)
        var x = (u * aspect + bx) * size
        var y = (v + by) * size
        var z = 1f
        // Turning the camera one way turns the world the other way.
        rad(yaw).let { a -> val nx = x * cos(a) - z * sin(a); z = x * sin(a) + z * cos(a); x = nx }
        rad(pitch).let { a -> val ny = y * cos(a) + z * sin(a); z = -y * sin(a) + z * cos(a); y = ny }
        rad(roll).let { a -> val nx = x * cos(a) + y * sin(a); y = -x * sin(a) + y * cos(a); x = nx }
        return (width - 1) / 2f + focal * x / z to (height - 1) / 2f + focal * y / z
    }

    /** What the gravity sensor would say is up, for a camera that looks along z with y down. */
    fun up(): FloatArray {
        val p = rad(pitch)
        val r = rad(roll)
        val y = -cos(p)
        val z = sin(p)
        return floatArrayOf(y * sin(r), y * cos(r), z)
    }

    fun picture(noise: Float = 0.03f, thickness: Float = 2.2f, circle: Boolean = false, scanlines: Boolean = false, frame: Boolean = true): GrayImage {
        val pixels = FloatArray(width * height)
        fun dot(u: Float, v: Float) {
            val (x, y) = seen(u, v)
            // Lines are lit line by line, with darker gaps between.
            val light = if (scanlines) 0.55f + 0.45f * cos((v + 1) * 120 * 2 * Math.PI).toFloat() else 1f
            val reach = (thickness * 3).toInt() + 1
            for (py in y.toInt() - reach..y.toInt() + reach) for (px in x.toInt() - reach..x.toInt() + reach) {
                if (px !in 0 until width || py !in 0 until height) continue
                val d = hypot(px - x, py - y) / thickness
                val i = py * width + px
                pixels[i] = maxOf(pixels[i], light * exp(-d * d / 2 * 1.4f))
            }
        }
        val fine = 2400
        for (c in 0 until columns) for (k in 0..fine) dot(c * 2f / (columns - 1) - 1, k * 2f / fine - 1)
        for (r in 0 until rows) for (k in 0..fine) dot(k * 2f / fine - 1, r * 2f / (rows - 1) - 1)
        if (circle) for (k in 0..3 * fine) dot(0.7f * cos(k * 2.1e-3f) / aspect, 0.7f * sin(k * 2.1e-3f))
        val random = Random(4)
        for (i in pixels.indices) {
            var value = pixels[i] * 0.85f + 0.06f
            if (frame && i % width < width / 12) value += 0.25f
            pixels[i] = value + random.nextGaussian().toFloat() * noise
        }
        return GrayImage(width, height, pixels)
    }
}
