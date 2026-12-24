package com.freakyfish.crtcamera.ui

import com.freakyfish.crtcamera.Look
import org.junit.Assert.assertEquals
import org.junit.Test

class LookFieldTest {
    @Test
    fun eachSliderChangesItsOwnField() {
        for (field in LookField.entries) {
            val look = field.set(Look(), 0.4f)
            for (other in LookField.entries) {
                assertEquals("$field on $other", if (other == field) 0.4f else 0f, other.get(look), 0f)
            }
        }
        assertEquals(LookField.SCANLINE_FILTER, LookField.entries.first())
    }
}
