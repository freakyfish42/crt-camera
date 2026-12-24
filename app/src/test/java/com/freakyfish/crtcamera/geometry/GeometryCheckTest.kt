package com.freakyfish.crtcamera.geometry

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryCheckTest {
    /** Reads the picture of [screen] and compares each fault with what is [expected]; the rest has to be good. */
    private fun check(name: String, screen: FakeScreen, vararg expected: Pair<Fault, Double>, picture: GrayImage = screen.picture()): GeometryResult {
        val grid = GridFinder.find(picture)!!
        val result = GeometryCheck.analyze(grid, screen.width, screen.height, CameraView(screen.focal, screen.up()))!!
        println("$name: " + result.amounts.entries.joinToString { "${it.key} %.2f".format(it.value) } + ", cells %.2f, leftover %.2f, score %.2f".format(result.cellShape, result.leftover, result.score))
        for (fault in Fault.entries) {
            val wanted = expected.toMap()[fault] ?: 0.0
            assertEquals("$name $fault", wanted, result.amounts.getValue(fault), fault.enough * 0.5 + abs(wanted) * 0.1)
        }
        return result
    }

    private val a = 4f / 3

    @Test
    fun aGoodScreenIsGoodFromAnywhereNearby() {
        assertTrue(check("straight on", FakeScreen()).isGood)
        assertTrue(check("from below and beside", FakeScreen(size = 0.18f, pitch = 7f, yaw = -9f, roll = 3f)).isGood)
        assertTrue(check("from above", FakeScreen(pitch = -5f, yaw = 6f)).isGood)
    }

    @Test
    fun namesEachFault() {
        check("side pincushion", FakeScreen(bend = { u, v -> a * 0.03f * u * v * v to 0f }), Fault.SIDE_PINCUSHION to 1.5)
        check("barrel", FakeScreen(bend = { u, v -> -a * 0.03f * u * v * v to -0.03f * v * u * u }), Fault.SIDE_PINCUSHION to -1.5, Fault.TOP_PINCUSHION to -1.5)
        check("trapezoid", FakeScreen(bend = { u, v -> -a * 0.02f * u * v to 0f }), Fault.TRAPEZOID to 4.0)
        // The top (negative v) goes right by 3 % of half the height.
        check("parallelogram", FakeScreen(bend = { _, v -> -0.03f * v to 0f }), Fault.PARALLELOGRAM to 1.72)
        check("bow", FakeScreen(bend = { _, v -> -a * 0.02f * v * v to 0f }), Fault.SIDE_BOW to 1.0)
        check("sagging lines", FakeScreen(bend = { u, _ -> 0f to -0.02f * u * u }), Fault.TOP_BOW to 1.0)
        check("vertical linearity", FakeScreen(bend = { _, v -> 0f to 0.02f * v * v }), Fault.TOP_LINEARITY to 8.0)
        check("horizontal linearity", FakeScreen(bend = { u, _ -> a * 0.02f * u * u to 0f }), Fault.SIDE_LINEARITY to 8.0)
        fun third(v: Float) = (5 * v * v * v - 3 * v) / 2
        fun fourth(v: Float) = (35 * v * v * v * v - 30 * v * v + 3) / 8
        check("top corners", FakeScreen(bend = { u, v -> a * u * 0.01f * (fourth(v) - third(v)) to 0f }), Fault.UPPER_CORNERS to 1.0)
        check("bottom corners", FakeScreen(bend = { u, v -> -a * u * 0.01f * (fourth(v) + third(v)) to 0f }), Fault.LOWER_CORNERS to -1.0)
        check("s shape", FakeScreen(bend = { _, v -> a * 0.02f * third(v) to 0f }), Fault.S_SHAPE to 1.0)
        check("tilt", FakeScreen(bend = { u, v -> -0.035f * v to 0.035f * a * u }), Fault.TILT to 2.0)
    }

    @Test
    fun aFaultLooksTheSameFromBelow() {
        check(
            "from below", FakeScreen(size = 0.17f, pitch = 8f, yaw = 5f, roll = -2f, bend = { u, v -> a * (0.03f * u * v * v - 0.015f * u * v) to 0f }),
            Fault.SIDE_PINCUSHION to 1.5, Fault.TRAPEZOID to 3.0,
        )
    }

    @Test
    fun fewRowsAreEnough() {
        check("few rows", FakeScreen(columns = 7, rows = 5, bend = { u, v -> a * 0.03f * u * v * v to 0f }), Fault.SIDE_PINCUSHION to 1.5)
    }

    @Test
    fun aCircleAndScanlinesDoNotDisturb() {
        val screen = FakeScreen(bend = { u, v -> a * (0.02f * u * v * v - 0.01f * u * v) to 0f })
        check("busy", screen, Fault.SIDE_PINCUSHION to 1.0, Fault.TRAPEZOID to 2.0, picture = screen.picture(circle = true, scanlines = true, noise = 0.05f))
    }

    @Test
    fun knowsWhichWayIsUp() {
        fun up(degrees: Int, vararg gravity: Float) = upInPicture(gravity, degrees).map { it + 0f }
        // Up is against y in the picture for each hold: upright, left edge up, upside down and right edge up.
        assertEquals(listOf(0f, -9f, 0f), up(0, 0f, 9f, 0f))
        assertEquals(listOf(0f, -9f, 0f), up(90, -9f, 0f, 0f))
        assertEquals(listOf(0f, -9f, 0f), up(180, 0f, -9f, 0f))
        assertEquals(listOf(0f, -9f, 0f), up(270, 9f, 0f, 0f))
        // The camera is at the back, so with the screen facing up it looks away from up.
        assertEquals(-1f, up(0, 0f, 9f, 1f)[2])
    }

    @Test
    fun theWantedGridLiesOverAGoodScreen() {
        val screen = FakeScreen(size = 0.2f, pitch = 6f, yaw = 7f)
        val result = check("overlay", screen)
        assertEquals(130, result.wanted.size)
        for (it in result.wanted) {
            val (x, y) = screen.seen(it.column / 6f - 1, it.row * 2 / 9f - 1)
            assertEquals(x, it.x, 0.5f)
            assertEquals(y, it.y, 0.5f)
        }
    }
}
