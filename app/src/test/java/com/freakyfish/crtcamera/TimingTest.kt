package com.freakyfish.crtcamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimingTest {
    private fun request(hz: Double, rate: FrameRate) = Timing.request(hz, rate, 10_000L, 1_000_000_000L)

    @Test
    fun shutterIsOneRefreshLong() {
        assertEquals(20_000_000L, request(50.0, FrameRate.FPS_25).exposureNs)
        assertEquals(16_683_350L, request(59.94, FrameRate.FPS_30).exposureNs)
    }

    @Test
    fun matchUsesWholeRefreshesPerFrame() {
        assertEquals(40_000_000L, request(50.0, FrameRate.MATCH).frameDurationNs)
        assertEquals(33_366_700L, request(59.94, FrameRate.MATCH).frameDurationNs)
        assertEquals(40_000_000L, request(75.0, FrameRate.MATCH).frameDurationNs)
    }

    @Test
    fun shutterNeverOutlastsTheFrame() {
        val r = request(59.94, FrameRate.FPS_60)
        assertEquals(16_666_667L, r.exposureNs)
        assertTrue(Timing.mismatchPercent(r.exposureNs, 59.94) < 0)
        assertEquals(16_666_667L, request(50.0, FrameRate.FPS_60).exposureNs)
    }

    @Test
    fun shutterStaysInsideTheCameraLimits() {
        assertEquals(15_000_000L, Timing.request(50.0, FrameRate.FPS_25, 10_000L, 15_000_000L).exposureNs)
    }

    @Test
    fun mismatchIsZeroForAnExactShutter() {
        assertEquals(0.0, Timing.mismatchPercent(20_000_000L, 50.0), 1e-9)
        assertEquals(1.0, Timing.mismatchPercent(20_200_000L, 50.0), 1e-9)
    }

    @Test
    fun bandDriftComesFromTheRealFrameRate() {
        assertEquals(0.0, Timing.bandDriftPerSecond(40_000_000.0, 50.0), 1e-9)
        assertEquals(0.06, Timing.bandDriftPerSecond(1e9 / 30, 59.94), 1e-6)
        assertEquals(10.0, Timing.bandDriftPerSecond(1e9 / 30, 50.0), 1e-6)
    }

    @Test
    fun statsAverageOverAllFrames() {
        val stats = FrameStats()
        assertNull(stats.meanIntervalNs)
        stats.add(100, 1_000)
        assertNull(stats.meanIntervalNs)
        stats.add(120, 2_000)
        stats.add(110, 4_000)
        assertEquals(1_500.0, stats.meanIntervalNs!!, 1e-9)
        assertEquals(2_000L, stats.longestIntervalNs)
        assertEquals(100L, stats.minExposureNs)
        assertEquals(120L, stats.maxExposureNs)
    }
}
