package com.freakyfish.crtcamera.sync

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin

/** A CRT in a room, seen through a rolling shutter. Row brightness comes out as the app would measure it. */
class CrtSimulator(
    private val refreshHz: Double?,
    private val skewNs: Double = 15e6,
    /** 0 is upright; 90 puts the beam's path along the sensor rows. */
    rotationDegrees: Double = 0.0,
    /** CRT size as a share of the frame height. */
    private val size: Double = 0.9,
    private val centerRow: Double = 0.5,
    private val noise: Double = 0.4,
    private val moving: Boolean = false,
    /** Brightness difference between every other refresh, for interlaced pictures. */
    private val fieldFlicker: Double = 0.0,
    private val lampHz: Double? = null,
    private val lampLevel: Double = 0.0,
    private val lampSoftness: Double = 0.0,
    private val roomLevel: Double = 4.0,
    /** Hand shake as a share of the frame height. */
    private val shake: Double = 0.0,
    private val shakeHz: Double = 6.0,
    private val timestampJitterNs: Double = 0.0,
    private val dropShare: Double = 0.0,
    private val lineTimeNs: Double = 10_300.0,
    private val stepOverride: Long? = null,
    private val gain: Double = 160.0,
    /** A screen that lights evenly all the time. */
    private val flatPanel: Boolean = false,
    seed: Long = 1,
) {
    private val random = Random(seed)
    // Turned, a row crosses the beam's path, and too few samples would look like several flashes.
    private val columns = if (rotationDegrees % 180 == 0.0) 4 else 32
    private val cosTurn = cos(rotationDegrees * PI / 180)
    private val sinTurn = sin(rotationDegrees * PI / 180)
    private val phases = DoubleArray(6) { random.nextDouble() }

    fun runInto(detector: RefreshDetector, steps: List<DetectStep> = RefreshDetector.STEPS) {
        var t = 81_234.567 * 1e9 + random.nextDouble() * 1e8
        for (step in steps) {
            val frameNs = (((stepOverride ?: step.frameDurationNs) / lineTimeNs).roundToLong()) * lineTimeNs
            val end = t + step.lengthNs
            while (t < end) {
                if (random.nextDouble() >= dropShare) {
                    val stamp = (t + random.nextGaussian() * timestampJitterNs).roundToLong()
                    detector.add(stamp, frame(t / 1e9, step.exposureNs / 1e9))
                }
                t += frameNs
            }
            t += 3 * frameNs + random.nextDouble() * 2e7
        }
    }

    private fun frame(t: Double, exposure: Double): FloatArray {
        val shiftRow = shake * (sin(2 * PI * shakeHz * t) + 0.5 * sin(2 * PI * shakeHz * 0.37 * t + 1))
        return FloatArray(GROUPS) { group ->
            var sum = 0.0
            for (sub in 0 until ROWS_PER_GROUP) {
                val v = (group + (sub + 0.5) / ROWS_PER_GROUP) / GROUPS
                val start = t + v * skewNs / 1e9
                for (column in 0 until columns) {
                    sum += light(((column + 0.5) / columns - 0.5) * 16 / 9, v - centerRow + shiftRow, start, exposure)
                }
            }
            val mean = sum / (ROWS_PER_GROUP * columns)
            (mean + random.nextGaussian() * noise).coerceIn(0.0, 255.0).toFloat()
        }
    }

    private fun light(u: Double, v: Double, start: Double, exposure: Double): Double {
        // Things in the room: a few brighter and darker stripes.
        var level = roomLevel * (1 + 0.6 * sin(9 * v + 4 * u) + 0.3 * sin(23 * v))
        if (lampHz != null) level += lampLevel * (1 + 0.5 * sin(5 * v)) * lamp(start, exposure)
        if (refreshHz == null && !flatPanel) return level
        val x = (u * cosTurn + v * sinTurn) / size
        val y = (v * cosTurn - u * sinTurn) / size + 0.5
        if (abs(x) > 0.5 * 4 / 3 || y < 0 || y > 1) return level
        return level + gain * content(x, y, start) * if (flatPanel) 0.12 else beam(y * ACTIVE, start, exposure)
    }

    private fun content(x: Double, y: Double, t: Double): Double {
        if (!moving) return 0.55 + 0.25 * sin(5 * x + 7 * y) + 0.1 * sin(31 * y)
        // Scrolling, a pulsing scene, a bouncing light and a cut every 1.7 s.
        val scene = floor(t / 1.7).toLong()
        val cut = Random(scene).nextDouble()
        return 0.1 + 0.5 * cut + 0.2 * sin(6 * y + 5 * t + 9 * cut) + 0.15 * sin(9 * x + 11 * t) * sin(2 * PI * phases[0] * t)
    }

    /** Light caught from one spot, relative to a shutter one refresh long. */
    private fun beam(y: Double, start: Double, exposure: Double): Double {
        val hz = refreshHz!!
        var sum = 0.0
        for ((share, decay) in PHOSPHOR) sum += share * (caught((start + exposure) * hz - y, decay) - caught(start * hz - y, decay))
        return sum
    }

    /** Total light given off by a spot up to [turns] refreshes, one unit per flash. */
    private fun caught(turns: Double, decay: Double): Double {
        val period = 1 / refreshHz!!
        val n = floor(turns)
        val since = (turns - n) * period
        val tail = 1 / (1 - exp(-period / decay))
        val odd = if (n.toLong() % 2 == 0L) 1 else -1
        return n + 1 - exp(-since / decay) * tail + fieldFlicker * odd * (0.5 - exp(-since / decay))
    }

    private fun lamp(start: Double, exposure: Double): Double {
        var sum = 0.0
        for (i in 0 until 4) sum += abs(sin(PI * lampHz!! * (start + exposure * (i + 0.5) / 4)))
        return lampSoftness + (1 - lampSoftness) * sum / 4
    }

    private companion object {
        const val GROUPS = 80
        const val ROWS_PER_GROUP = 2
        const val ACTIVE = 0.92
        val PHOSPHOR = listOf(0.7 to 0.00015, 0.3 to 0.001)
    }
}
