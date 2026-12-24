package com.freakyfish.crtcamera

import com.freakyfish.crtcamera.sync.FramePlan
import com.freakyfish.crtcamera.video.Codec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FiguresTest {
    private val all = OutputRate.entries.toSet()

    private fun kind(exposureNs: Long, intervalNs: Double, plan: FramePlan? = FramePlan(2, 20_000_000, 40_000_000), out: Int = 25) =
        describe(
            CameraFigures(plan, 50.0, 100, exposureNs, exposureNs, intervalNs, 0, null, null, 0, 0.0, null, null),
            intervalNs,
            out,
        ).kind

    @Test
    fun saysWhatTheCameraReallyDoes() {
        assertEquals(StatusKind.EXACT, kind(20_000_000, 40_000_000.0))
        assertEquals(StatusKind.SHUTTER_OFF, kind(19_000_000, 40_000_000.0))
        assertEquals(StatusKind.TOO_SLOW, kind(20_000_000, 60_000_000.0))
        assertEquals(StatusKind.ROLLING, kind(20_000_000, 40_200_000.0))
        assertEquals(StatusKind.AUTO, kind(5_000_000, 33_000_000.0, plan = null))
    }

    @Test
    fun picksTheRateThatDividesTheRefresh() {
        assertEquals(OutputRate.FPS_25, bestRate(50.0, OutputRate.FPS_30, all))
        assertEquals(OutputRate.FPS_30, bestRate(59.94, OutputRate.FPS_25, all))
        assertEquals(OutputRate.FPS_50, bestRate(50.0, OutputRate.FPS_60, all))
        assertEquals(OutputRate.FPS_24, bestRate(50.0, OutputRate.FPS_24, all))
        assertEquals(OutputRate.FPS_30, bestRate(50.0, OutputRate.FPS_30, setOf(OutputRate.FPS_30)))
    }

    @Test
    fun statsAverageOverAllFrames() {
        val stats = FrameStats()
        stats.add(100, 1_000)
        assertNull(stats.meanIntervalNs)
        stats.add(120, 2_000)
        stats.add(110, 4_000)
        assertEquals(1_500.0, stats.meanIntervalNs!!, 1e-9)
        assertEquals(2_000L, stats.longestIntervalNs)
        assertEquals(100L, stats.minExposureNs)
        assertEquals(120L, stats.maxExposureNs)
    }

    @Test
    fun fileSizesAreAsPromised() {
        assertEquals(150_000_000, bitRate(Resolution.UHD, OutputRate.FPS_60, Codec.H264, FileSize.LARGE))
        fun perMinute(resolution: Resolution, rate: OutputRate, size: FileSize) =
            megabytesPerMinute(bitRate(resolution, rate, Codec.HEVC, size))
        assertEquals(315, perMinute(Resolution.UHD, OutputRate.FPS_60, FileSize.MEDIUM))
        assertEquals(75, perMinute(Resolution.HD, OutputRate.FPS_30, FileSize.MEDIUM))
        assertEquals(38, perMinute(Resolution.HD, OutputRate.FPS_25, FileSize.SMALL))
    }
}
