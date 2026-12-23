package com.freakyfish.crtcamera.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ClocksTest {
    private val rate = 48_000
    private val chunk = 1024L

    /** A microphone that starts at 5 s and runs [ppm] fast; reported times are off by up to [jitterNs]. */
    private fun trueTime(frame: Long, ppm: Double) = 5e9 + frame * 1e9 / (rate * (1 + ppm / 1e6))

    @Test
    fun followsDriftAndHidesJitter() {
        val clock = SoundClock(rate)
        var previous = 0L
        for (i in 0 until 60_000) { // About 21 minutes.
            val frame = i * chunk
            val jitter = if (i % 2 == 0) 2e6 else -2e6
            val known = frame + 700
            val time = clock.timeNs(frame, known, (trueTime(known, 50.0) + jitter).toLong())
            if (i > 200) {
                assertTrue(abs(time - trueTime(frame, 50.0)) < 1e6)
                assertTrue(abs(time - previous - chunk * 1e9 / rate) < 0.2e6)
            }
            previous = time
        }
    }

    @Test
    fun lostSamplesMoveTheTimeAtOnce() {
        val clock = SoundClock(rate)
        clock.timeNs(0, 0, 1_000_000_000)
        val time = clock.timeNs(chunk, chunk, 1_500_000_000)
        assertEquals(1_500_000_000.0, time.toDouble(), 1000.0)
    }

    private val gaps = FrameGaps()
    private val frameNs = 1_000_000_000L / 60
    private fun lost(frames: Iterable<Int>, recording: Boolean) =
        frames.sumOf { gaps.onFrame(1_000_000_000_000L + it * frameNs + it % 3 * 500_000L, recording) }

    @Test
    fun gapsBetweenFramesAreCounted() {
        assertEquals(0, lost(0..30, recording = false))
        assertEquals(1, lost(32..40, recording = true))
        assertEquals(5, lost(46..50, recording = true))
    }

    @Test
    fun losingEverySecondFrameStaysALoss() {
        lost(0..30, recording = false)
        assertEquals(50, lost(32..130 step 2, recording = true))
    }

    @Test
    fun slowerCameraIsNotALossOnceKnown() {
        lost(0..30, recording = false)
        lost(32..60 step 2, recording = false)
        assertEquals(0, lost(62..90 step 2, recording = true))
    }

    @Test
    fun stallsAreFilledUpToALimit() {
        assertEquals(7..7, limitRepeats(7..7))
        assertEquals(7..12, limitRepeats(7..12))
        assertEquals(95..100, limitRepeats(7..100))
    }

    @Test
    fun cameraClockIsBelievedWhenPossible() {
        val hour = 3_600_000_000_000L
        val mono = 10 * hour
        val boot = 12 * hour
        assertTrue(isBoottime(boot - 50_000_000, boot, mono, claimed = true))
        assertFalse(isBoottime(mono - 50_000_000, boot, mono, claimed = false))
        // The camera's claim does not fit the frame.
        assertFalse(isBoottime(mono - 50_000_000, boot, mono, claimed = true))
        assertTrue(isBoottime(boot - 50_000_000, boot, mono, claimed = false))
        // Neither clock fits, or both do.
        assertTrue(isBoottime(0, boot, mono, claimed = true))
        assertFalse(isBoottime(mono - 50_000_000, mono, mono, claimed = false))
    }
}
