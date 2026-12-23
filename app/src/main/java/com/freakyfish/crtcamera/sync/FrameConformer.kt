package com.freakyfish.crtcamera.sync

import kotlin.math.ceil

/**
 * Turns irregular camera frames into an exact constant frame rate that stays in step with the clock.
 * Not thread safe.
 */
class FrameConformer(private val fps: Int) {
    private var firstNs = 0L
    private var started = false
    private var next = 0
    private var lastPosition = 0.0

    /** Output frames from one camera frame to the next, smoothed. */
    private var interval = 0.0

    /** Extra copies written so far. */
    var repeated = 0
        private set

    /** Camera frames left out so far. */
    var skipped = 0
        private set

    init {
        require(fps > 0)
    }

    /** The output frames to fill with this camera frame. Empty means leave it out. */
    fun onFrame(timestampNs: Long): IntRange {
        if (!started) {
            started = true
            firstNs = timestampNs
        }
        // In doubles, as nanoseconds times fps would overflow a Long after a few years of uptime.
        val position = (timestampNs - firstNs) / 1e9 * fps
        val ahead = position - next
        if (position != lastPosition) {
            val latest = (position - lastPosition).coerceIn(0.0, 2.0)
            interval = if (interval == 0.0) latest else interval + (latest - interval) * 0.1
            lastPosition = position
        }
        // With camera frames to spare, one that is early by more than half their interval is worse than the next.
        val earliest = if (interval < FAST_INTERVAL) interval / 2 else SLACK_FRAMES
        if (ahead < -earliest) {
            skipped++
            return IntRange.EMPTY
        }
        val first = next
        val last = if (ahead > SLACK_FRAMES) {
            // Stops at the nearest frame, half a frame away from the next decision, so jitter can't undo it.
            ceil(position - 0.5).coerceAtMost(Int.MAX_VALUE - 1.0).toInt().coerceAtLeast(first)
        } else {
            first
        }
        repeated += last - first
        next = last + 1
        return first..last
    }

    fun presentationTimeUs(index: Int): Long = (index * 1_000_000L + fps / 2) / fps

    private companion object {
        /** More than half a frame, so a frame that sits right between two slots doesn't flip back and forth. */
        const val SLACK_FRAMES = 0.75

        /** Closer to 1, choosing the nearest camera frame would flip back and forth between two. */
        const val FAST_INTERVAL = 0.8
    }
}
