package com.freakyfish.crtcamera.ui

import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle in pixels of the portrait screen. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    /** The part of this that lies in [other]. */
    fun within(other: Box) =
        Box(maxOf(left, other.left), maxOf(top, other.top), min(right, other.right), min(bottom, other.bottom))
}

/** The box [part] of the way from [a] to [b]. */
fun between(a: Box, b: Box, part: Float): Box {
    fun mix(from: Int, to: Int) = (from + (to - from) * part).roundToInt()
    return Box(mix(a.left, b.left), mix(a.top, b.top), mix(a.right, b.right), mix(a.bottom, b.bottom))
}

data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

/** Wanted sizes in pixels. */
data class Sizes(
    val bar: Int,
    val zoom: Int,
    /** Most the panel may take of the phone's length, held upright and sideways. */
    val panelUpright: Int,
    val panelSideways: Int,
    /** Thickness of the quick controls: a row when upright, a column when sideways. */
    val stripUpright: Int,
    val stripSideways: Int,
)

data class ScreenBoxes(
    /** Where the preview view is laid out. This never changes, so the camera keeps drawing at one size. */
    val preview: Box,
    /** Where the preview is shown, moved clear of an open panel. */
    val picture: Box,
    val bar: Box,
    val zoom: Box,
    val panel: Box,
    /** Quick controls, used while the panel is closed. */
    val strip: Box,
    /** Where the status lines may go. */
    val top: Box,
    /** The part of the screen that no control covers, apart from the status lines. */
    val free: Box,
)

fun isSideways(rotation: Int): Boolean = rotation % 180 != 0

/**
 * The window is always portrait. The shutter bar stays at the phone's bottom edge, and the panel lies
 * against it, so sideways the panel becomes a column next to the shutter. The quick controls lie next to
 * the zoom steps when upright. Sideways they are a column at the far end, beside a 4:3 screen.
 */
fun layoutScreen(
    width: Int,
    height: Int,
    insets: Edges,
    sizes: Sizes,
    rotation: Int,
    panelOpen: Boolean,
    zoomShown: Boolean,
): ScreenBoxes {
    val barTop = height - insets.bottom - sizes.bar
    val zoomTop = barTop - sizes.zoom
    val room = barTop - insets.top
    val panelSize =
        if (isSideways(rotation)) min(sizes.panelSideways, room * 58 / 100) else min(sizes.panelUpright, room * 55 / 100)
    val panelTop = barTop - panelSize
    val right = width - insets.right
    val preview = previewBox(width, height, insets.top, barTop)
    val above = Box(insets.left, insets.top, right, if (panelOpen) panelTop else if (zoomShown) zoomTop else barTop)
    val strip =
        if (isSideways(rotation)) above.copy(bottom = above.top + sizes.stripSideways)
        else above.copy(top = above.bottom - sizes.stripUpright)
    val free = when {
        panelOpen -> above
        isSideways(rotation) -> above.copy(top = strip.bottom)
        else -> above.copy(bottom = strip.top)
    }
    return ScreenBoxes(
        preview = preview,
        picture = if (panelOpen) pictureBesidePanel(preview, free, isSideways(rotation)) else preview,
        bar = Box(0, barTop, width, height),
        zoom = Box(insets.left, zoomTop, right, barTop),
        panel = Box(insets.left, panelTop, right, barTop),
        strip = strip,
        top = if (isSideways(rotation)) above else free,
        free = free,
    )
}

/**
 * Sideways the whole picture shrinks into the free part. Upright that would leave a tiny picture, so it
 * keeps its size and moves up until its middle, where the screen is, is in sight.
 */
fun pictureBesidePanel(preview: Box, free: Box, sideways: Boolean): Box {
    val scale = if (sideways) {
        min(1f, min(free.width.toFloat() / preview.width, free.height.toFloat() / preview.height)).coerceAtLeast(0f)
    } else {
        1f
    }
    val w = (preview.width * scale).roundToInt()
    val h = (preview.height * scale).roundToInt()
    val left = if (sideways) free.left + (free.width - w) / 2 else preview.left
    val top = min(preview.top, free.top + (free.height - h) / 2)
    return Box(left, top, left + w, top + h)
}

/**
 * A 4:3 screen that fills the picture, standing the way the phone is held. A [wide] one is 16:9 and just as
 * long, because at full size it would lie on the picture's edges and under the buttons.
 */
fun screenGuide(picture: Box, sideways: Boolean, wide: Boolean = false): Box {
    val full = if (sideways) min(picture.width, picture.height * 3 / 4) else min(picture.width, picture.height * 4 / 3)
    val length = if (sideways) full * 4 / 3 else full
    val across = if (wide) length * 9 / 16 else length * 3 / 4
    val w = if (sideways) across else length
    val h = if (sideways) length else across
    val left = picture.left + (picture.width - w) / 2
    val top = picture.top + (picture.height - h) / 2
    return Box(left, top, left + w, top + h)
}

/** A touch at [x], [y] as parts of the picture's width and height, or null outside of it. */
fun touchInPicture(picture: Box, x: Float, y: Float): Pair<Float, Float>? {
    if (picture.width <= 0 || picture.height <= 0) return null
    val across = (x - picture.left) / picture.width
    val down = (y - picture.top) / picture.height
    return if (across in 0f..1f && down in 0f..1f) across to down else null
}

/**
 * The largest 9:16 picture, centered. On a long phone it moves up a little when that gets it clear of
 * the shutter bar.
 */
fun previewBox(width: Int, height: Int, topInset: Int, barTop: Int): Box {
    val w = min(width, height * 9 / 16)
    val h = min(height, w * 16 / 9)
    val left = (width - w) / 2
    val centered = (height - h) / 2
    val top = min(centered, maxOf(barTop - h, min(topInset, centered)))
    return Box(left, top, left + w, top + h)
}

/** Status lines go along the edge that is up; upside down they stay where they were. */
fun statusBox(free: Box, thickness: Int, rotation: Int): Box = when (rotation) {
    90 -> free.copy(right = free.left + thickness)
    270 -> free.copy(left = free.right - thickness)
    else -> free.copy(bottom = free.top + thickness)
}

/** Messages keep clear of the status lines. */
fun messageBox(free: Box, statusThickness: Int, rotation: Int): Box = when (rotation) {
    90 -> free.copy(left = free.left + statusThickness)
    270 -> free.copy(right = free.right - statusThickness)
    else -> free.copy(top = free.top + statusThickness)
}

/** The screen's edges as the person sees them; turned 90 the phone's left edge is up. */
fun edgesAsHeld(edges: Edges, rotation: Int): Edges = when (rotation) {
    90 -> Edges(left = edges.bottom, top = edges.left, right = edges.top, bottom = edges.right)
    180 -> Edges(left = edges.right, top = edges.bottom, right = edges.left, bottom = edges.top)
    270 -> Edges(left = edges.top, top = edges.right, right = edges.bottom, bottom = edges.left)
    else -> edges
}
