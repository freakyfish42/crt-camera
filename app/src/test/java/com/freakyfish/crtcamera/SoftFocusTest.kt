package com.freakyfish.crtcamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftFocusTest {
    /** A phone's main camera: 24 mm, 6.9 mm at f/1.68. */
    private fun main(sharp: Float, blur: Float, zoom: Float = 1f) =
        SoftFocus.position(sharp, blur, 0.68f * zoom, 6.9f / 1.68f, 10f)

    @Test
    fun movesALittleNearer() {
        // 4 pixels of 0.383 milliradians, through an opening of 4.107 mm.
        assertEquals(1f + 0.373f, main(1f, 4f), 0.002f)
        assertEquals(1f + 0.187f, main(1f, 4f, zoom = 2f), 0.002f)
        assertTrue(main(1f, 8f) > main(1f, 4f))
    }

    @Test
    fun turnsAroundAtTheNearEnd() = assertEquals(9.9f - 0.373f, main(9.9f, 4f), 0.002f)

    @Test
    fun staysSharpWhenOffOrUnknown() {
        assertEquals(1f, main(1f, 0f), 0f)
        assertEquals(1f, SoftFocus.position(1f, 4f, 0.68f, 0f, 10f), 0f)
    }
}
