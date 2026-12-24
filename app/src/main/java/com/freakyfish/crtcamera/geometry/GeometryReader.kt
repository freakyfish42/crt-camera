package com.freakyfish.crtcamera.geometry

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.math.max
import kotlin.math.min

/** One look at a test grid: the part of the picture it is in, where its crossings should be in there, and what is wrong. */
class GeometryReading(val picture: Bitmap, val wanted: List<Crossing>, val result: GeometryResult)

/** Reads the grid in [picture], which is as the phone is held. Takes about a second. Null when there is no grid. */
fun readGeometry(picture: Bitmap, view: CameraView): GeometryReading? {
    val grid = GridFinder.find(gray(picture)) ?: return null
    val result = GeometryCheck.analyze(grid, picture.width, picture.height, view) ?: return null
    val spots = grid.crossings + result.wanted
    val margin = 0.04f * (spots.maxOf { it.x } - spots.minOf { it.x })
    val part = Rect(
        max(0, (spots.minOf { it.x } - margin).toInt()),
        max(0, (spots.minOf { it.y } - margin).toInt()),
        min(picture.width, (spots.maxOf { it.x } + margin).toInt()),
        min(picture.height, (spots.maxOf { it.y } + margin).toInt()),
    )
    val cut = Bitmap.createBitmap(picture, part.left, part.top, part.width(), part.height())
    return GeometryReading(cut, result.wanted.map { it.copy(x = it.x - part.left, y = it.y - part.top) }, result)
}

private fun gray(picture: Bitmap): GrayImage {
    val pixels = FloatArray(picture.width * picture.height)
    val row = IntArray(picture.width)
    for (y in 0 until picture.height) {
        picture.getPixels(row, 0, picture.width, 0, y, picture.width, 1)
        for (x in row.indices) {
            val color = row[x]
            pixels[y * picture.width + x] =
                (0.3f * (color shr 16 and 0xff) + 0.6f * (color shr 8 and 0xff) + 0.1f * (color and 0xff)) / 255
        }
    }
    return GrayImage(picture.width, picture.height, pixels)
}

/**
 * Up as the camera sees it, with x right, y down and z ahead in a picture turned as the phone is held. [gravity] is
 * what the sensor gives along the phone's own axes, and [deviceDegrees] how far the phone is turned clockwise.
 */
fun upInPicture(gravity: FloatArray, deviceDegrees: Int): FloatArray {
    val (x, y, z) = gravity
    return when (Math.floorMod(deviceDegrees, 360)) {
        90 -> floatArrayOf(y, x, -z)
        180 -> floatArrayOf(-x, y, -z)
        270 -> floatArrayOf(-y, -x, -z)
        else -> floatArrayOf(x, -y, -z)
    }
}

/** Gives the mean of a few gravity readings on the main thread, or null when the phone has none in time. */
fun readGravity(context: Context, done: (FloatArray?) -> Unit) {
    val sensors = context.getSystemService(SensorManager::class.java)
    val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: return done(null)
    val handler = Handler(Looper.getMainLooper())
    val sum = FloatArray(3)
    var count = 0
    var finished = false
    lateinit var listener: SensorEventListener
    fun finish() {
        if (finished) return
        finished = true
        sensors.unregisterListener(listener)
        done(if (count == 0) null else FloatArray(3) { sum[it] / count })
    }
    listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (finished) return
            for (i in 0..2) sum[i] += event.values[i]
            if (++count >= GRAVITY_READINGS) finish()
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    if (!sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME, handler)) return finish()
    handler.postDelayed(::finish, GRAVITY_WAIT_MS)
}

private const val GRAVITY_READINGS = 10
private const val GRAVITY_WAIT_MS = 500L
