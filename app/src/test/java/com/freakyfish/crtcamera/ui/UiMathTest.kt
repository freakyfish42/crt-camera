package com.freakyfish.crtcamera.ui

import com.freakyfish.crtcamera.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiMathTest {
    @Test
    fun isoSliderGivesEachStopTheSameWidth() {
        val range = 100..1600
        assertEquals(0f, isoToFraction(100, range), 1e-6f)
        assertEquals(0.25f, isoToFraction(200, range), 1e-6f)
        assertEquals(0.5f, isoToFraction(400, range), 1e-6f)
        assertEquals(1f, isoToFraction(1600, range), 1e-6f)
        assertEquals(400, fractionToIso(0.5f, range))
        assertEquals(1600, fractionToIso(2f, range))
    }

    @Test
    fun isoSurvivesTheRoundTripAndOddRanges() {
        for (iso in listOf(50, 77, 1234, 12800)) assertEquals(iso, fractionToIso(isoToFraction(iso, 50..12800), 50..12800))
        assertEquals(0f, isoToFraction(100, 100..100), 0f)
        assertEquals(100, fractionToIso(0.7f, 100..100))
        assertEquals(0f, isoToFraction(5, 0..100), 0f)
    }

    @Test
    fun twoSidedSlidersStickToZero() {
        assertEquals(0f, fractionToValue(0.51f, -1f, 1f), 0f)
        assertEquals(0.1f, fractionToValue(0.55f, -1f, 1f), 1e-5f)
        assertEquals(0.01f, fractionToValue(0.01f, 0f, 1f), 1e-6f)
        assertEquals(0.5f, valueToFraction(0f, -1f, 1f), 0f)
    }

    @Test
    fun formatsValues() {
        assertEquals("+35", formatAmount(0.35f, signed = true))
        assertEquals("-20", formatAmount(-0.2f, signed = true))
        assertEquals("0", formatAmount(-0.001f, signed = true))
        assertEquals("35", formatAmount(0.35f, signed = false))
        assertEquals("0:07", formatDuration(7))
        assertEquals("12:30", formatDuration(750))
        assertEquals("1:02:03", formatDuration(3723))
        assertEquals("0.5×", formatZoom(0.5f))
        assertEquals("1×", formatZoom(1f))
        assertEquals("59.940", formatHz(60_000.0 / 1001, 3))
    }

    @Test
    fun refreshStepsStayCleanAndInRange() {
        var hz = 50.0
        repeat(100) { hz = stepRefresh(hz, 0.01) }
        assertEquals(51.0, hz, 0.0)
        assertEquals(60.0888, stepRefresh(60.0988, -0.01), 0.0)
        assertEquals(MAX_REFRESH_HZ, stepRefresh(MAX_REFRESH_HZ, 0.1), 0.0)
    }

    @Test
    fun recordingLocksWhatTheCameraCannotChange() {
        val idle = enabledFor(UiState())
        assertTrue(idle.setup && idle.detect && idle.refresh && idle.shutter)
        val recording = enabledFor(UiState(recording = true))
        assertFalse(recording.setup || recording.detect)
        assertTrue(recording.refresh && recording.shutter)
        assertFalse(enabledFor(UiState(busy = true)).shutter)
        val detecting = enabledFor(UiState(detectProgress = 0f))
        assertFalse(detecting.setup || detecting.refresh || detecting.shutter)
        val blocked = enabledFor(UiState(blocker = Blocker("", null)))
        assertFalse(blocked.setup || blocked.detect || blocked.shutter)
    }

    @Test
    fun soundLevelAloneIsASmallUpdate() {
        val state = UiState(soundLevel = 0.1f)
        assertTrue(onlySoundLevelChanged(state, state.copy(soundLevel = 0.2f)))
        assertFalse(onlySoundLevelChanged(state, state.copy(soundLevel = null)))
        assertFalse(onlySoundLevelChanged(state, state.copy(soundLevel = 0.2f, mode = CaptureMode.PHOTO)))
        assertFalse(onlySoundLevelChanged(null, state))
    }

    @Test
    fun turnsTheShortWay() {
        assertEquals(0, quarterTurn(350))
        assertEquals(270, quarterTurn(-90))
        assertEquals(90, quarterTurn(60))
        assertEquals(-90f, nearestAngle(0f, -90f), 0f)
        assertEquals(90f, nearestAngle(0f, -270f), 0f)
        assertEquals(-360f, nearestAngle(-270f, 0f), 0f)
    }
}
