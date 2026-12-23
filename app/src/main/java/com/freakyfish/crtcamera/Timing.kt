package com.freakyfish.crtcamera

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

const val NANOS_PER_SECOND = 1_000_000_000.0

/** How often the camera should start a new frame. */
enum class FrameRate(val label: String, val fps: Double?) {
    /** A whole number of CRT refreshes per frame, so any leftover band stands still. */
    MATCH("Match CRT", null),
    FPS_25("25 fps", 25.0),
    FPS_30("30 fps", 30.0),
    FPS_50("50 fps", 50.0),
    FPS_60("60 fps", 60.0);

    fun next(): FrameRate = entries[(ordinal + 1) % entries.size]
}

data class ShutterRequest(val exposureNs: Long, val frameDurationNs: Long)

object Timing {
    /** Frames shorter than this are not used for [FrameRate.MATCH]; it allows up to about 31 fps. */
    private const val MATCH_MIN_FRAME_NS = 32_000_000.0

    fun refreshPeriodNs(refreshHz: Double): Long = (NANOS_PER_SECOND / refreshHz).roundToLong()

    /**
     * A shutter open for exactly one refresh lets every sensor row see the beam pass once, which is
     * what removes the bands. When the frame is shorter than the refresh, the exposure stops at the
     * frame length and the readout shows the mismatch.
     */
    fun request(refreshHz: Double, frameRate: FrameRate, minExposureNs: Long, maxExposureNs: Long): ShutterRequest {
        val period = NANOS_PER_SECOND / refreshHz
        val frame = frameRate.fps
            ?.let { NANOS_PER_SECOND / it }
            ?: (ceil(MATCH_MIN_FRAME_NS / period) * period)
        val frameNs = frame.roundToLong()
        val exposure = period.roundToLong().coerceAtMost(frameNs).coerceIn(minExposureNs, maxExposureNs)
        return ShutterRequest(exposure, frameNs)
    }

    /** How far the real shutter is from one refresh, in percent. Zero means no band. */
    fun mismatchPercent(exposureNs: Long, refreshHz: Double): Double {
        val period = NANOS_PER_SECOND / refreshHz
        return (exposureNs - period) / period * 100
    }

    /** How many screen heights a leftover band moves per second, given the real frame interval. */
    fun bandDriftPerSecond(frameIntervalNs: Double, refreshHz: Double): Double {
        val refreshesPerFrame = frameIntervalNs * refreshHz / NANOS_PER_SECOND
        val slip = abs(refreshesPerFrame - refreshesPerFrame.roundToLong())
        return slip * NANOS_PER_SECOND / frameIntervalNs
    }
}

/** Running figures over what the camera reports for each frame. */
class FrameStats {
    var frames = 0
        private set
    var minExposureNs = Long.MAX_VALUE
        private set
    var maxExposureNs = 0L
        private set
    var longestIntervalNs = 0L
        private set
    private var firstTimestampNs = 0L
    private var lastTimestampNs = 0L

    fun add(exposureNs: Long, timestampNs: Long) {
        if (frames == 0) {
            firstTimestampNs = timestampNs
        } else {
            longestIntervalNs = maxOf(longestIntervalNs, timestampNs - lastTimestampNs)
        }
        lastTimestampNs = timestampNs
        minExposureNs = minOf(minExposureNs, exposureNs)
        maxExposureNs = maxOf(maxExposureNs, exposureNs)
        frames++
    }

    /** Null until there are two frames to measure between. */
    val meanIntervalNs: Double?
        get() = if (frames < 2) null else (lastTimestampNs - firstTimestampNs).toDouble() / (frames - 1)
}
