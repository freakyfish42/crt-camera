package com.freakyfish.crtcamera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sizes are in dp here; the math is the same in pixels. */
class ScreenLayoutTest {
    private val sizes = Sizes(bar = 88, zoom = 56, panelUpright = 340, panelSideways = 296, stripUpright = 56, stripSideways = 92)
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
        assertEquals(296, boxes.panel.height)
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
    fun anOpenPanelNeverCoversThePictureSideways() {
        for (rotation in listOf(90, 270)) {
            val boxes = pixel(rotation)
            assertTrue(boxes.picture.bottom <= boxes.panel.top)
            assertTrue(boxes.picture.top >= pixelInsets.top)
            assertTrue("still large", boxes.picture.height > boxes.preview.height * 6 / 10)
            assertEquals(16f / 9, boxes.picture.height.toFloat() / boxes.picture.width, 0.02f)
        }
    }

    @Test
    fun uprightThePictureMovesUpUntilTheScreenIsInSight() {
        val boxes = pixel(0)
        assertEquals(boxes.preview.width, boxes.picture.width)
        val screen = screenGuide(boxes.picture, sideways = false)
        assertTrue(screen.top >= boxes.free.top && screen.bottom <= boxes.free.bottom)
        assertEquals(boxes.preview, pixel(0, open = false).picture)
    }

    @Test
    fun quickControlsStayBesideTheScreenSideways() {
        val boxes = pixel(270, open = false)
        val screen = screenGuide(boxes.picture, sideways = true)
        assertTrue(boxes.strip.bottom <= screen.top)
        assertTrue(boxes.zoom.top >= screen.bottom)
        assertEquals(boxes.strip.bottom, boxes.free.top)
        val upright = pixel(0, open = false)
        assertEquals(upright.zoom.top, upright.strip.bottom)
        assertEquals(upright.strip.top, upright.free.bottom)
    }

    @Test
    fun screenGuideIsFourByThreeInTheMiddle() {
        val picture = Box(0, 0, 900, 1600)
        assertEquals(Box(0, 200, 900, 1400), screenGuide(picture, sideways = true))
        assertEquals(Box(0, 462, 900, 1137), screenGuide(picture, sideways = false))
    }

    @Test
    fun wideScreenGuideIsAsLongAsTheOtherOne() {
        val picture = Box(0, 0, 900, 1600)
        assertEquals(Box(112, 200, 787, 1400), screenGuide(picture, sideways = true, wide = true))
        assertEquals(Box(0, 547, 900, 1053), screenGuide(picture, sideways = false, wide = true))
    }

    @Test
    fun touchesBecomePartsOfThePicture() {
        val picture = Box(100, -50, 300, 350)
        assertEquals(0.5f to 0.25f, touchInPicture(picture, 200f, 50f))
        assertEquals(null, touchInPicture(picture, 99f, 50f))
        assertEquals(null, touchInPicture(Box(0, 0, 0, 0), 0f, 0f))
    }

    @Test
    fun boxesMoveAndOverlap() {
        val a = Box(0, 0, 100, 200)
        val b = Box(10, -40, 50, 100)
        assertEquals(a, between(a, b, 0f))
        assertEquals(b, between(a, b, 1f))
        assertEquals(Box(5, -20, 75, 150), between(a, b, 0.5f))
        assertEquals(Box(10, 0, 50, 100), b.within(a))
    }

    @Test
    fun edgesTurnWithThePhone() {
        val edges = Edges(left = 1, top = 2, right = 3, bottom = 4)
        assertEquals(Edges(left = 4, top = 1, right = 2, bottom = 3), edgesAsHeld(edges, 90))
        assertEquals(Edges(left = 2, top = 3, right = 4, bottom = 1), edgesAsHeld(edges, 270))
        assertEquals(Edges(left = 3, top = 4, right = 1, bottom = 2), edgesAsHeld(edges, 180))
    }
}
