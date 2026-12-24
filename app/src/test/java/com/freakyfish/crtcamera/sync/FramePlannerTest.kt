package com.freakyfish.crtcamera.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePlannerTest {
    private fun plan(hz: Double, fps: Int, maxFps: Double = 60.0) = FramePlanner.plan(hz, fps, maxFps, 10_000L, 1_000_000_000L)

    @Test
    fun usesTheMostFramesTheOutputNeeds() {
        assertEquals(2, plan(59.94, 30).refreshesPerFrame)
        assertEquals(1, plan(59.94, 60).refreshesPerFrame)
        assertEquals(2, plan(47.95, 24).refreshesPerFrame)
        assertEquals(2, plan(50.0, 25).refreshesPerFrame)
        assertEquals(1, plan(50.0, 30).refreshesPerFrame)
        assertEquals(1, plan(50.0, 60).refreshesPerFrame)
        assertEquals(2, plan(120.0, 60).refreshesPerFrame)
    }

    @Test
    fun staysWithinTheCameraFrameRate() {
        assertEquals(2, plan(50.0, 30, 30.0).refreshesPerFrame)
        assertEquals(3, plan(75.0, 30, 30.0).refreshesPerFrame)
        assertEquals(2, plan(60.0988, 30, 30.0).refreshesPerFrame)
        assertEquals(2, plan(100.0, 60).refreshesPerFrame)
    }

    @Test
    fun shutterIsOneRefreshAndTheFrameIsWholeRefreshes() {
        assertEquals(FramePlan(2, 20_000_000L, 40_000_000L), plan(50.0, 25))
        assertEquals(FramePlan(2, 16_683_350L, 33_366_700L), plan(59.94, 30))
    }

    @Test
    fun shutterStaysInRange() {
        assertEquals(FramePlan(2, 15_000_000L, 40_000_000L), FramePlanner.plan(50.0, 25, 30.0, 10_000L, 15_000_000L))
    }

    @Test
    fun mismatch() {
        assertEquals(0.0, FramePlanner.mismatchPercent(20_000_000L, 50.0), 1e-9)
        assertEquals(1.0, FramePlanner.mismatchPercent(20_200_000L, 50.0), 1e-9)
        assertEquals(-25.0, FramePlanner.mismatchPercent(15_000_000L, 50.0), 1e-9)
    }
}
