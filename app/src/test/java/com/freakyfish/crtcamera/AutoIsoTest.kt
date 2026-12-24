package com.freakyfish.crtcamera

import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoIsoTest {
    private val range = 25..6400

    /** A CRT that fills a quarter of a dark room, as filmed at [iso]. White just reaches the limit at [limit]. */
    private fun scene(iso: Int, limit: Double, brightness: Double = 1.0): IntArray {
        fun value(light: Double) = (255 * (light * iso / limit).coerceAtMost(1.0).pow(1 / 2.2)).roundToInt()
        return IntArray(1000) {
            when {
                it >= 250 -> value(0.001) * 0x010101
                it % 3 == 0 -> value(brightness) * 0x010101
                it % 3 == 1 -> value(brightness * 0.9)
                else -> value(brightness * 0.3) shl 8
            }
        }
    }

    private fun settle(auto: AutoIso, start: Int, limit: Double): List<Int> =
        generateSequence(start) { auto.next(it, scene(it, limit)) }.take(80).toList()

    @Test
    fun settlesJustBelowTheLimitAndStaysThere() {
        for (limit in listOf(40.0, 90.0, 400.0)) for (start in listOf(25, 100, 1600)) {
            val isos = settle(AutoIso(range), start, limit)
            assertTrue("$limit from $start: $isos", isos.last() / limit in 0.6..0.9)
            assertEquals(1, isos.takeLast(10).distinct().size)
        }
    }

    @Test
    fun saysWhenOnlyTheScreenCanBeTurnedDown() {
        val auto = AutoIso(range)
        assertEquals(25, settle(auto, 200, 15.0).last())
        assertTrue(auto.tooBright)
        assertEquals(25, auto.next(25, scene(25, 35.0)))
        assertFalse(auto.tooBright)
    }

    @Test
    fun aShortDarkMomentChangesNothing() {
        val auto = AutoIso(range)
        repeat(5) { assertEquals(75, auto.next(75, scene(75, 100.0, 0.2))) }
        assertEquals(75, auto.next(75, scene(75, 100.0)))
        repeat(5) { assertEquals(75, auto.next(75, scene(75, 100.0, 0.2))) }
        assertTrue(auto.next(75, scene(75, 100.0, 0.2)) > 75)
    }

    @Test
    fun aDarkRoomOrALampIsNotThePicture() {
        assertNull(AutoIso.highlight(IntArray(1000)))
        assertNull(AutoIso.highlight(IntArray(0)))
        assertNull(AutoIso.highlight(IntArray(1000) { if (it < 5) 0xffffff else 0 }))
        assertEquals(200, AutoIso.highlight(IntArray(1000) { if (it < 5) 0xffffff else 200 }))
        val dim = AutoIso(range)
        assertEquals(800, generateSequence(100) { dim.next(it, scene(it, 10_000.0, 5.0)) }.take(90).last())
    }
}
