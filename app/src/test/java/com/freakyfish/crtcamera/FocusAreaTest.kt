package com.freakyfish.crtcamera

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusAreaTest {
    private fun center(box: SensorBox) = box.left + box.width / 2 to box.top + box.height / 2

    @Test
    fun middleStaysInTheMiddle() {
        for (turn in listOf(0, 90, 180, 270)) {
            assertEquals(2000 to 1500, center(focusBox(0.5f, 0.5f, turn, 4000, 3000)))
        }
    }

    @Test
    fun turnsWithTheSensor() {
        // With the usual quarter turn, the top of the upright picture is the left side of the sensor,
        // and its right side is the top.
        assertEquals(1000 to 1500, center(focusBox(0.5f, 0.25f, 90, 4000, 3000)))
        assertEquals(2000 to 938, center(focusBox(0.75f, 0.5f, 90, 4000, 3000)))
        assertEquals(3000 to 1500, center(focusBox(0.5f, 0.25f, 270, 4000, 3000)))
    }

    @Test
    fun staysOnTheSensor() {
        val box = focusBox(1f, 0f, 90, 4000, 2250)
        assertEquals(SensorBox(0, 0, 400, 400), box)
    }
}
