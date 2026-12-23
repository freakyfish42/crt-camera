package com.freakyfish.crtcamera.video

import kotlin.math.abs

/**
 * Tells when each sound sample was recorded. The samples themselves are an even clock, so the reported times
 * only steer it slowly; this hides their jitter but follows the drift between the microphone and the camera.
 */
internal class SoundClock(private val sampleRate: Int) {
    private var startNs: Double? = null

    /** Time of sample [frame], given that sample [knownFrame] was recorded at [knownNs]. */
    fun timeNs(frame: Long, knownFrame: Long, knownNs: Long): Long {
        val measured = knownNs - length(knownFrame)
        val previous = startNs
        val start = when {
            previous == null -> measured
            // Samples were lost, so the count no longer matches.
            abs(measured - previous) > MAX_JITTER_NS -> measured
            else -> previous + (measured - previous) * STEER
        }
        startNs = start
        return (start + length(frame)).toLong()
    }

    private fun length(frames: Long) = frames * 1e9 / sampleRate

    private companion object {
        const val MAX_JITTER_NS = 60e6
        const val STEER = 0.02
    }
}

/** Finds camera frames that were lost, from the gaps they leave between the timestamps of the others. */
internal class FrameGaps {
    private val recent = ArrayDeque<Long>()
    private var typicalNs = 0L
    private var lastNs = 0L

    /** Frames lost just before this one. While [recording], the camera's rate is taken not to go down. */
    fun onFrame(timestampNs: Long, recording: Boolean): Int {
        val interval = timestampNs - lastNs
        val first = lastNs == 0L
        lastNs = timestampNs
        if (first || interval <= 0) return 0
        recent.add(interval)
        if (recent.size > 9) recent.removeFirst()
        if (recent.size < 3) return 0
        val median = recent.sorted()[recent.size / 2]
        // Losing every second frame all the time would otherwise soon look typical.
        typicalNs = if (recording && typicalNs > 0) minOf(typicalNs, median) else median
        if (interval <= 1.5 * typicalNs) return 0
        return ((interval + typicalNs / 2) / typicalNs - 1).coerceIn(1, 1_000_000).toInt()
    }
}

/**
 * Whether a frame's timestamp is in elapsedRealtimeNanos rather than nanoTime. The camera's own claim wins
 * unless the frame would then be impossibly old or from the future: some phones and Android versions convert
 * the time on its way to the surface. The clocks differ by the time the phone has slept.
 */
internal fun isBoottime(timestampNs: Long, boottimeNs: Long, monotonicNs: Long, claimed: Boolean): Boolean {
    fun plausible(now: Long) = now - timestampNs in -20_000_000L..1_500_000_000L
    val claim = plausible(if (claimed) boottimeNs else monotonicNs)
    val other = plausible(if (claimed) monotonicNs else boottimeNs)
    return if (!claim && other) !claimed else claimed
}
