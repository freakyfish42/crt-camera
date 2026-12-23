package com.freakyfish.crtcamera.ui

import kotlin.math.min

/** A rectangle in pixels of the portrait screen. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

/** Wanted sizes in pixels. */
data class Sizes(
    val bar: Int,
    val zoom: Int,
    /** Most the panel may take of the phone's length, held upright and sideways. */
    val panelUpright: Int,
    val panelSideways: Int,
)

data class ScreenBoxes(
    val preview: Box,
    val bar: Box,
    val zoom: Box,
    val panel: Box,
    /** The part of the picture that no control covers, apart from the status lines. */
    val free: Box,
)

fun isSideways(rotation: Int): Boolean = rotation % 180 != 0

/**
 * The window is always portrait. The shutter bar stays at the phone's bottom edge, and the panel lies
 * against it, so sideways the panel becomes a column next to the shutter.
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
        if (isSideways(rotation)) min(sizes.panelSideways, room * 62 / 100) else min(sizes.panelUpright, room * 55 / 100)
    val panelTop = barTop - panelSize
    val freeBottom = if (panelOpen) panelTop else if (zoomShown) zoomTop else barTop
    val right = width - insets.right
    return ScreenBoxes(
        preview = previewBox(width, height, insets.top, barTop),
        bar = Box(0, barTop, width, height),
        zoom = Box(insets.left, zoomTop, right, barTop),
        panel = Box(insets.left, panelTop, right, barTop),
        free = Box(insets.left, insets.top, right, freeBottom),
    )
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
