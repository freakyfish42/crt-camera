package com.freakyfish.crtcamera.sync

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameConformerTest {
    private val start = 900_000_000_000_000L

    /** Feeds steady frames and checks that every output frame is written once, in order and in step. */
    private fun run(inFps: Double, outFps: Int, seconds: Double, jitterNs: Double = 0.0, maxOffFrames: Double = 0.8): Pair<FrameConformer, List<Double>> {
        val conformer = FrameConformer(outFps)
        val random = Random(4)
        val changes = ArrayList<Double>()
        var next = 0
        for (i in 0 until (seconds * inFps).toInt()) {
            val t = i / inFps
            val range = conformer.onFrame(start + (t * 1e9 + random.nextGaussian() * jitterNs).toLong())
            if (range.count() != 1) changes += t
            for (index in range) assertEquals(next++, index)
            assertTrue("at $t", abs(next - 1 - t * outFps) < maxOffFrames + jitterNs * 5 / 1e9 * outFps)
        }
        return conformer to changes
    }

    @Test
    fun nearlyEqualRatesRepeatOneFrameNowAndThen() {
        for (jitter in listOf(0.0, 1e6)) {
            val (conformer, changes) = run(30 / 1.001, 30, 300.0, jitter)
            assertEquals(0, conformer.skipped)
            assertTrue("${conformer.repeated}", conformer.repeated in 8..9)
            for ((a, b) in changes.zipWithNext()) assertEquals(33.4, b - a, 3.0)
        }
    }

    @Test
    fun slightlyTooManyFramesSkipOneNowAndThen() {
        val (conformer, changes) = run(30.05, 30, 200.0, 1e6)
        assertEquals(0, conformer.repeated)
        for ((a, b) in changes.zipWithNext()) assertEquals(20.0, b - a, 3.0)
    }

    @Test
    fun otherRates() {
        assertEquals(500.0, run(25.0, 30, 100.0).first.repeated.toDouble(), 2.0)
        assertEquals(2000.0, run(50.0, 30, 100.0).first.skipped.toDouble(), 2.0)
        assertEquals(3000.0, run(60.0, 30, 100.0, 1e5).first.skipped.toDouble(), 2.0)
        assertEquals(3000.0, run(30.0, 60, 100.0, maxOffFrames = 1.3).first.repeated.toDouble(), 2.0)
    }

    @Test
    fun exactRatePassesEveryFrame() {
        val (conformer, _) = run(30.0, 30, 100.0, 2e6)
        assertEquals(0, conformer.repeated + conformer.skipped)
    }

    @Test
    fun picksTheNearestOfTwiceAsManyFrames() {
        for (jitter in listOf(0.0, 1e6)) {
            val conformer = FrameConformer(30)
            val random = Random(4)
            for (i in 0 until 6000) {
                val range = conformer.onFrame(start + (i * 1e9 / 60 + if (i == 0) 0.0 else random.nextGaussian() * jitter).toLong())
                if (i % 2 == 0) assertEquals(i / 2..i / 2, range) else assertTrue("$i", range.isEmpty())
            }
            assertEquals(0, conformer.repeated)
        }
    }

    @Test
    fun aLostFrameAtTwiceTheRateLeavesNoOffset() {
        val conformer = FrameConformer(30)
        val taken = (0 until 40).filter { it != 10 && it != 21 }.associateWith { conformer.onFrame(start + it * 1_000_000_000L / 60) }
        for (i in 24 until 40) assertEquals(if (i % 2 == 0) i / 2..i / 2 else IntRange.EMPTY, taken[i])
        assertEquals(0, conformer.repeated)
    }

    @Test
    fun fillsALongStall() {
        val conformer = FrameConformer(60)
        assertEquals(0..0, conformer.onFrame(start))
        val day = 86_400L
        assertEquals(1..(day * 60).toInt(), conformer.onFrame(start + day * 1_000_000_000))
        assertEquals((day * 60).toInt() - 1, conformer.repeated)
        // Even an absurd clock jump must not wrap around.
        val rest = conformer.onFrame(Long.MAX_VALUE)
        assertTrue(rest.first > 0 && rest.last > rest.first)
    }

    @Test
    fun ignoresFramesOutOfOrder() {
        val conformer = FrameConformer(30)
        for (i in 0 until 10) conformer.onFrame(start + i * 33_333_333L)
        assertTrue(conformer.onFrame(start).isEmpty())
        assertEquals(10..10, conformer.onFrame(start + 10 * 33_333_333L))
    }

    @Test
    fun presentationTimesDoNotDrift() {
        val conformer = FrameConformer(30)
        assertEquals(0L, conformer.presentationTimeUs(0))
        assertEquals(33_333L, conformer.presentationTimeUs(1))
        assertEquals(66_667L, conformer.presentationTimeUs(2))
        assertEquals(3_600_000_000L, conformer.presentationTimeUs(108_000))
        assertEquals(71_582_788_233_333L, conformer.presentationTimeUs(Int.MAX_VALUE))
    }
}
