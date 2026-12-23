package com.freakyfish.crtcamera.sync

import kotlin.math.floor
import kotlin.math.roundToLong

object FramePlanner {
    private const val NANOS = 1e9

    /** A 59.94 Hz screen should still count as one refresh per frame at 60 fps, and two at 30. */
    private const val NEAR_WHOLE = 0.1
    private const val CAPTURE_FPS_SLACK = 1.01

    fun plan(
        refreshHz: Double,
        outputFps: Int,
        maxCaptureFps: Double,
        minExposureNs: Long,
        maxExposureNs: Long,
    ): FramePlan {
        require(refreshHz > 0 && outputFps > 0 && maxCaptureFps > 0)
        var refreshes = floor(refreshHz / outputFps + NEAR_WHOLE).toInt().coerceAtLeast(1)
        while (refreshHz / refreshes > maxCaptureFps * CAPTURE_FPS_SLACK) refreshes++
        val frameNs = (refreshes * NANOS / refreshHz).roundToLong()
        val exposureNs = (NANOS / refreshHz).roundToLong()
            .coerceIn(minExposureNs, maxExposureNs)
            .coerceAtMost(frameNs)
        return FramePlan(refreshes, exposureNs, frameNs)
    }

    /** How far the real shutter is from one refresh. Zero means no band. */
    fun mismatchPercent(exposureNs: Long, refreshHz: Double): Double =
        (exposureNs * refreshHz / NANOS - 1) * 100
}
