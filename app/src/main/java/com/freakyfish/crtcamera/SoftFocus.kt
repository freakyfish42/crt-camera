package com.freakyfish.crtcamera

/**
 * How far to move the lens off the sharpest point so that the colored stripes of a CRT blend together, while its
 * wider scanlines stay visible. A camera whose pixels are about as small as the stripes gets them wrong, which shows
 * as moiré and false colors. Blurring the finished picture can't undo that, so it has to happen in the lens.
 */
object SoftFocus {
    /** The blur is in pixels of a picture this wide, whatever size is filmed, because the sensor sees the same. */
    private const val PICTURE_WIDTH = 3840

    /** Removes stripes up to about 3.5 pixels wide per color group. Wider ones hardly cause moiré. */
    const val USUAL_BLUR = 4f
    const val MAX_BLUR = 8f

    /**
     * The lens position in diopters for a [blur] in pixels, starting at the sharp one.
     * [focal] is the focal length as a part of the picture's width, zoom included. [opening] is the width of the
     * lens opening in millimeters.
     */
    fun position(sharp: Float, blur: Float, focal: Float, opening: Float, nearest: Float): Float {
        if (blur <= 0 || focal <= 0 || opening <= 0) return sharp
        // A point that is off by one diopter spreads over an angle of the opening in meters.
        val shift = blur / (focal * PICTURE_WIDTH) / (opening / 1000)
        // The near side always has room, unless the screen is about as near as the lens can focus.
        return if (sharp + shift <= nearest) sharp + shift else (sharp - shift).coerceAtLeast(0f)
    }
}
