package com.freakyfish.crtcamera

import kotlin.math.roundToInt

/** A rectangle on the camera's sensor, in the pixels of its active area. */
data class SensorBox(val left: Int, val top: Int, val width: Int, val height: Int)

/** Side of the focus area as a part of the picture's long side. */
private const val FOCUS_SIZE = 0.1

/**
 * Where a tap on the upright 9:16 preview lies on the sensor. [x] and [y] are parts of the preview's width and
 * height, [turn] is how far the sensor's picture is turned clockwise to stand upright. The video picture is the
 * widest 16:9 part in the middle of the sensor.
 */
fun focusBox(x: Float, y: Float, turn: Int, sensorWidth: Int, sensorHeight: Int): SensorBox {
    val (u, v) = when (turn) {
        90 -> y to 1 - x
        180 -> 1 - x to 1 - y
        270 -> 1 - y to x
        else -> x to y
    }
    val pictureWidth = minOf(sensorWidth.toDouble(), sensorHeight * 16.0 / 9)
    val pictureHeight = pictureWidth * 9 / 16
    val size = (pictureWidth * FOCUS_SIZE).roundToInt()
    val centerX = (sensorWidth - pictureWidth) / 2 + u.coerceIn(0f, 1f) * pictureWidth
    val centerY = (sensorHeight - pictureHeight) / 2 + v.coerceIn(0f, 1f) * pictureHeight
    return SensorBox(
        (centerX - size / 2.0).roundToInt().coerceIn(0, sensorWidth - size),
        (centerY - size / 2.0).roundToInt().coerceIn(0, sensorHeight - size),
        size,
        size,
    )
}
