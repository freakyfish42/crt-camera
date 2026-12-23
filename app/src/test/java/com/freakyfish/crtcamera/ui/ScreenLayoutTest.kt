package com.freakyfish.crtcamera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sizes are in dp here; the math is the same in pixels. */
class ScreenLayoutTest {
    private val sizes = Sizes(bar = 100, zoom = 56, panelUpright = 340, panelSideways = 320)
    private val pixelInsets = Edges(top = 52, bottom = 24)

    private fun pixel(rotation: Int, open: Boolean = true) =
        layoutScreen(412, 923, pixelInsets, sizes, rotation, open, zoomShown = !open)

    @Test
    fun previewIsNineBySixteenAndClearOfTheBarOnALongPhone() {
        val boxes = pixel(0)
        assertEquals(412, boxes.preview.width)
        assertEquals(732, boxes.preview.height)
        assertTrue(boxes.preview.bottom <= boxes.bar.top)
        assertTrue(boxes.preview.top >= pixelInsets.top)
        assertEquals(boxes.bar.top, boxes.panel.bottom)
    }

    @Test
    fun previewFillsAShortPhone() {
        val boxes = layoutScreen(360, 640, Edges(top = 24, bottom = 48), sizes, 0, panelOpen = true, zoomShown = false)
        assertEquals(Box(0, 0, 360, 640), boxes.preview)
        assertTrue("the picture stays in sight", boxes.free.height >= 200)
    }

    @Test
    fun previewIsNarrowerOnASquarishScreen() {
        val box = previewBox(800, 1000, 0, 900)
        assertEquals(Box(119, 0, 681, 999), box)
    }

    @Test
    fun sidewaysThePanelIsAColumnNextToTheShutter() {
        val boxes = pixel(270)
        assertEquals(320, boxes.panel.height)
        assertEquals(412, boxes.panel.width)
        assertEquals(boxes.panel.top, boxes.free.bottom)
        assertTrue(boxes.free.height > boxes.panel.height)
    }

    @Test
    fun statusLinesFollowTheEdgeThatIsUp() {
        val free = Box(0, 52, 412, 479)
        assertEquals(Box(0, 52, 412, 92), statusBox(free, 40, 0))
        assertEquals(Box(0, 52, 40, 479), statusBox(free, 40, 90))
        assertEquals(Box(372, 52, 412, 479), statusBox(free, 40, 270))
        assertEquals(Box(0, 52, 372, 479), messageBox(free, 40, 270))
    }

    @Test
    fun edgesTurnWithThePhone() {
        val edges = Edges(left = 1, top = 2, right = 3, bottom = 4)
        assertEquals(Edges(left = 4, top = 1, right = 2, bottom = 3), edgesAsHeld(edges, 90))
        assertEquals(Edges(left = 2, top = 3, right = 4, bottom = 1), edgesAsHeld(edges, 270))
        assertEquals(Edges(left = 3, top = 4, right = 1, bottom = 2), edgesAsHeld(edges, 180))
    }
}
