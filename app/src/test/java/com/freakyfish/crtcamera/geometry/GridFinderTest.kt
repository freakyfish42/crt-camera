package com.freakyfish.crtcamera.geometry

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridFinderTest {
    private val barrel: (Float, Float) -> Pair<Float, Float> = { u, v -> -0.04f * u * v * v to -0.03f * v * u * u }

    /** Checks every crossing against where it was drawn. */
    private fun check(name: String, screen: FakeScreen, image: GrayImage, within: Float = 0.35f, most: Float = 0.95f) {
        val grid = GridFinder.find(image)
        assertNotNull(name, grid)
        assertEquals("$name columns", screen.columns, grid!!.columns)
        assertEquals("$name rows", screen.rows, grid.rows)
        assertTrue("$name has ${grid.crossings.size}", grid.crossings.size >= screen.columns * screen.rows * most)
        val errors = grid.crossings.map {
            val (x, y) = screen.seen(it.column * 2f / (screen.columns - 1) - 1, it.row * 2f / (screen.rows - 1) - 1)
            hypot(it.x - x, it.y - y)
        }.sorted()
        println("$name: middle error %.3f, largest %.3f".format(errors[errors.size / 2], errors.last()))
        assertTrue("$name middle error ${errors[errors.size / 2]}", errors[errors.size / 2] < within)
        assertTrue("$name largest error ${errors.last()}", errors.last() < within * 5)
    }

    @Test
    fun findsEveryCrossing() {
        val plain = FakeScreen(bend = barrel)
        check("plain", plain, plain.picture())
        // Crossings that the circle runs through can't be measured well, and are left out.
        check("scanlines and circle", plain, plain.picture(circle = true, scanlines = true, noise = 0.05f), most = 0.8f)
        val leaning = FakeScreen(size = 0.2f, roll = 4f, yaw = 8f, pitch = -6f, bend = barrel)
        check("leaning", leaning, leaning.picture(noise = 0.05f))
    }

    @Test
    fun copesWithOtherSizes() {
        val small = FakeScreen(size = 0.14f)
        check("small", small, small.picture(thickness = 1.5f))
        val wide = FakeScreen(columns = 17, aspect = 16f / 9, size = 0.3f)
        check("wide", wide, wide.picture(thickness = 3f))
        val dense = FakeScreen(columns = 21, rows = 16, size = 0.3f)
        check("dense", dense, dense.picture())
        val large = FakeScreen(width = 3840, height = 2160, focal = 3000f, bend = barrel)
        check("4K", large, large.picture(thickness = 4.5f), within = 0.6f)
        val upright = FakeScreen(width = 1080, height = 1920, focal = 1500f, size = 0.24f)
        check("upright", upright, upright.picture())
    }

    @Test
    fun saysSoWhenThereIsNoGrid() {
        assertNull(GridFinder.find(GrayImage(960, 540, FloatArray(960 * 540) { 0.2f })))
        val random = java.util.Random(1)
        assertNull(GridFinder.find(GrayImage(960, 540, FloatArray(960 * 540) { random.nextFloat() })))
    }
}
