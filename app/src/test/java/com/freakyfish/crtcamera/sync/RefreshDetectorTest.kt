package com.freakyfish.crtcamera.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshDetectorTest {
    private val rates =
        listOf(47.95, 50.0, 50.01, 54.7, 56.2, 59.94, 60.0, 60.0988, 66.67, 70.09, 75.0, 85.0, 100.0, 120.0)
    private val someRates = listOf(47.95, 50.0, 59.94, 60.0988, 75.0, 100.0)

    private fun measure(simulator: CrtSimulator) = RefreshDetector().also { simulator.runInto(it) }.result()

    private fun check(name: String, rates: List<Double>, toleranceHz: Double, make: (Double, Long) -> CrtSimulator) {
        var worst = 0.0
        var lowest = 1.0
        for ((i, hz) in rates.withIndex()) {
            val found = measure(make(hz, i + 1L))
            assertNotNull("$name $hz", found)
            assertEquals("$name $hz: $found", hz, found!!.refreshHz, toleranceHz)
            assertTrue("$name $hz: $found", found.confidence >= Detection.RELIABLE)
            worst = maxOf(worst, kotlin.math.abs(found.refreshHz - hz))
            lowest = minOf(lowest, found.confidence)
        }
        println("$name: worst error %.4f Hz, lowest confidence %.2f".format(worst, lowest))
    }

    private fun checkUnreliable(name: String, make: (Long) -> CrtSimulator) {
        var highest = 0.0
        for (seed in 1L..5) {
            val found = measure(make(seed)) ?: continue
            assertTrue("$name: $found", found.confidence < Detection.RELIABLE)
            highest = maxOf(highest, found.confidence)
        }
        println("$name: highest confidence %.2f".format(highest))
    }

    @Test
    fun stepsSuitEveryPhone() {
        val steps = RefreshDetector.STEPS
        assertTrue(steps.sumOf { it.lengthNs } in 8_000_000_000L..12_000_000_000L)
        assertTrue(steps.all { it.frameDurationNs >= 33_000_000L && it.exposureNs in 1_000_000L..3_000_000L })
    }

    @Test
    fun cleanCrt() = check("clean", rates, 0.003) { hz, seed -> CrtSimulator(hz, seed = seed) }

    @Test
    fun smallCrtWithMovingPictureAndLostFrames() = check("small, moving, lossy", rates, 0.005) { hz, seed ->
        CrtSimulator(
            hz, size = 0.4, centerRow = 0.3, moving = true, noise = 1.0,
            dropShare = 0.05, timestampJitterNs = 20_000.0, seed = seed,
        )
    }

    @Test
    fun dimCrt() = check("dim", rates, 0.005) { hz, seed -> CrtSimulator(hz, gain = 15.0, size = 0.4, moving = true, seed = seed) }

    @Test
    fun upsideDownWithSlowReadout() =
        check("upside down", rates, 0.005) { hz, seed -> CrtSimulator(hz, rotationDegrees = 180.0, skewNs = 30e6, moving = true, seed = seed) }

    @Test
    fun sideways() = check("sideways", rates, 0.003) { hz, seed -> CrtSimulator(hz, rotationDegrees = 90.0, skewNs = 28e6, seed = seed) }

    @Test
    fun sidewaysWithScrollingPicture() =
        check("sideways, scrolling", someRates - 100.0, 0.007) { hz, seed -> CrtSimulator(hz, rotationDegrees = 90.0, skewNs = 6e6, moving = true, seed = seed) }

    @Test
    fun tilted() = check("tilted", someRates, 0.007) { hz, seed -> CrtSimulator(hz, rotationDegrees = 40.0, moving = true, seed = seed) }

    @Test
    fun interlaced() = check("interlaced", rates, 0.005) { hz, seed -> CrtSimulator(hz, fieldFlicker = 0.3, seed = seed) }

    @Test
    fun handHeld() =
        check("hand held", rates, 0.005) { hz, seed -> CrtSimulator(hz, shake = 0.01, roomLevel = 20.0, size = 0.6, seed = seed) }

    @Test
    fun roomLights() {
        check("100 Hz lamp", rates - 100.0, 0.005) { hz, seed ->
            CrtSimulator(hz, lampHz = 100.02, lampLevel = 60.0, size = 0.5, seed = seed)
        }
        check("120 Hz lamp", rates - 120.0, 0.005) { hz, seed ->
            CrtSimulator(hz, lampHz = 119.98, lampLevel = 60.0, size = 0.5, seed = seed)
        }
    }

    @Test
    fun scenesWithoutACrtAreNotReliable() {
        checkUnreliable("still room") { CrtSimulator(null, seed = it) }
        for (hz in listOf(3.0, 5.3, 8.0, 11.0)) {
            checkUnreliable("shaking at $hz Hz") { CrtSimulator(null, roomLevel = 60.0, shake = 0.02, shakeHz = hz, seed = it) }
        }
        checkUnreliable("flat screen") {
            CrtSimulator(null, flatPanel = true, moving = true, shake = 0.01, roomLevel = 30.0, seed = it)
        }
        checkUnreliable("flat screen sideways") { CrtSimulator(null, flatPanel = true, moving = true, rotationDegrees = 90.0, seed = it) }
        for (hz in listOf(100.0, 120.03, 200.0, 240.0, 300.0, 333.0, 480.0, 1000.0, 1237.0, 2110.0)) {
            checkUnreliable("lamp at $hz Hz") { CrtSimulator(null, lampHz = hz, lampLevel = 60.0, seed = it) }
        }
    }

    @Test
    fun fasterPictureScrollsAreCorrectOrNotReliable() {
        for (hz in listOf(85.0, 100.0, 120.0)) {
            val found = measure(CrtSimulator(hz, rotationDegrees = 270.0, moving = true, seed = 5))!!
            assertTrue("$hz: $found", found.confidence < Detection.RELIABLE || kotlin.math.abs(found.refreshHz - hz) < 0.007)
        }
    }

    @Test
    fun cameraThatIgnoresTheFrameLengthsIsNotReliable() {
        for (hz in someRates) {
            val found = measure(CrtSimulator(hz, stepOverride = 33_333_333, seed = 3))
            assertTrue("$hz: $found", found == null || found.confidence < Detection.RELIABLE)
        }
    }

    @Test
    fun needsEnoughFrames() {
        assertNull(RefreshDetector().result())
        val detector = RefreshDetector()
        CrtSimulator(50.0).runInto(detector, RefreshDetector.STEPS.take(1))
        assertNull(detector.result())
    }

    @Test
    fun blackPictureGivesNoResult() {
        val detector = RefreshDetector()
        for (i in 0L until 300) detector.add(i * 34_000_000, FloatArray(80))
        assertNull(detector.result())
    }

    @Test
    fun ignoresBadInput() {
        val detector = RefreshDetector()
        CrtSimulator(50.0).runInto(detector)
        detector.add(0, FloatArray(80))
        detector.add(Long.MAX_VALUE, FloatArray(3))
        detector.add(Long.MAX_VALUE, FloatArray(80) { Float.NaN })
        assertEquals(50.0, detector.result()!!.refreshHz, 0.003)
    }
}
