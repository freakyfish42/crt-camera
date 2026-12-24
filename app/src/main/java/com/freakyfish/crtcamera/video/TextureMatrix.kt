package com.freakyfish.crtcamera.video

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 4x4 matrices for texture coordinates, stored by column like OpenGL and [android.opengl.Matrix],
 * which can't run in unit tests. Coordinates run from 0 to 1 with (0, 0) at the bottom left.
 */
internal object TextureMatrix {
    val IDENTITY: FloatArray = affine(1f, 0f, 0f, 1f)

    /** x' = [xx]·x + [xy]·y, y' = [yx]·x + [yy]·y, about the middle of the picture. */
    private fun affine(xx: Float, xy: Float, yx: Float, yy: Float) = floatArrayOf(
        xx, yx, 0f, 0f,
        xy, yy, 0f, 0f,
        0f, 0f, 1f, 0f,
        0.5f - 0.5f * (xx + xy), 0.5f - 0.5f * (yx + yy), 0f, 1f,
    )

    val FLIP_VERTICAL: FloatArray = affine(1f, 0f, 0f, -1f)
    private val FLIP_HORIZONTAL = affine(-1f, 0f, 0f, 1f)

    /** Coordinates that show a picture turned clockwise by [degrees], a multiple of 90. */
    fun clockwise(degrees: Int): FloatArray = when (Math.floorMod(degrees, 360)) {
        90 -> affine(0f, -1f, 1f, 0f)
        180 -> affine(-1f, 0f, 0f, -1f)
        270 -> affine(0f, 1f, -1f, 0f)
        else -> IDENTITY.copyOf()
    }

    /** The matrix that applies [b] first and [a] second. */
    fun multiply(a: FloatArray, b: FloatArray) = FloatArray(16) { i ->
        val row = i % 4
        val column = i / 4 * 4
        (0..3).sumOf { (a[row + it * 4] * b[column + it]).toDouble() }.toFloat()
    }

    /** The step in texture coordinates for a step of ([dx], [dy]) before the matrix. */
    fun step(m: FloatArray, dx: Float, dy: Float) =
        floatArrayOf(m[0] * dx + m[4] * dy, m[1] * dx + m[5] * dy)

    /**
     * Splits the matrix of a camera SurfaceTexture. The camera service sets a turn that makes the picture
     * upright on a phone held normally, and the matrix holds that turn, the crop, and a vertical flip.
     */
    fun split(surfaceTexture: FloatArray): CameraMatrix {
        for (mirror in listOf(IDENTITY, FLIP_HORIZONTAL)) {
            for (degrees in 0 until 360 step 90) {
                val undo = multiply(clockwise(-degrees), mirror)
                val sensor = multiply(surfaceTexture, undo)
                // Buffer rows run from top to bottom, so an unturned picture has only the vertical flip.
                if (sensor[0] > abs(sensor[4]) && -sensor[5] > abs(sensor[1])) {
                    return CameraMatrix(sensor, multiply(mirror, clockwise(degrees)), degrees)
                }
            }
        }
        return CameraMatrix(FLIP_VERTICAL, IDENTITY, 0)
    }
}

/**
 * @property sensor from the unturned landscape picture to the camera texture.
 * @property upright from the picture as shown on the phone to the unturned landscape picture.
 * @property clockwiseDegrees how far the shown picture is turned from the sensor's.
 */
internal class CameraMatrix(val sensor: FloatArray, val upright: FloatArray, val clockwiseDegrees: Int)

internal data class Viewport(val x: Int, val y: Int, val width: Int, val height: Int) {
    companion object {
        /** The largest area with the picture's shape that fits; a pixel of rounding is not worth a border. */
        fun fit(pictureWidth: Int, pictureHeight: Int, width: Int, height: Int): Viewport {
            val scale = minOf(width.toDouble() / pictureWidth, height.toDouble() / pictureHeight)
            val w = (pictureWidth * scale).roundToInt().let { if (width - it <= 2) width else it }
            val h = (pictureHeight * scale).roundToInt().let { if (height - it <= 2) height else it }
            return Viewport((width - w) / 2, (height - h) / 2, w, h)
        }
    }
}
