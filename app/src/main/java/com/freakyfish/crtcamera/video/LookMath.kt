package com.freakyfish.crtcamera.video

import com.freakyfish.crtcamera.Look
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

private const val RED = 0.2126f
private const val GREEN = 0.7152f
private const val BLUE = 0.0722f

/** The color part of a [Look] as numbers for the shader. */
internal class ColorSettings(look: Look) {
    /** White balance; keeps the brightness of gray. */
    val gain: FloatArray = run {
        val r = 2f.pow(look.warmth * 0.35f + look.tint * 0.12f)
        val g = 2f.pow(-look.tint * 0.2f)
        val b = 2f.pow(-look.warmth * 0.45f + look.tint * 0.12f)
        val luma = r * RED + g * GREEN + b * BLUE
        floatArrayOf(r / luma, g / luma, b / luma)
    }

    /** Brightness as a power, so that the black of the tube stays black and white does not clip. */
    val exponent: Float = 2f.pow(-look.brightness)

    val contrast: Float = look.contrast

    /** Saturation, fade and phosphor together, stored by column. */
    val matrix: FloatArray
    val offset: FloatArray

    val neutral: Boolean = look.copy(sharpness = 0f, scanlineFilter = 0f, soften = 0f) == Look()

    init {
        val s = 1f + look.saturation
        val scale = 1f - 0.25f * look.fade
        val lift = 0.12f * look.fade
        val luma = floatArrayOf(RED, GREEN, BLUE)
        val phosphor = look.phosphor
        if (phosphor == null) {
            matrix = FloatArray(9) { i ->
                val row = i % 3
                val column = i / 3
                scale * ((1f - s) * luma[column] + if (row == column) s else 0f)
            }
            offset = floatArrayOf(lift, lift, lift)
        } else {
            // The phosphor is given in linear light, the picture is gamma coded.
            val color = floatArrayOf(phosphor.red, phosphor.green, phosphor.blue).map { it.pow(1 / 2.2f) }
            matrix = FloatArray(9) { i -> scale * luma[i / 3] * color[i % 3] }
            offset = FloatArray(3) { lift * color[it] }
        }
    }
}

/** The blur and sharpening part of a [Look], for a picture [width] x [height] before turning. */
internal class DetailSettings(look: Look, width: Int, height: Int) {
    /** 1 for HD, 2 for 4K, so that both look alike. */
    private val scale = height / 1080f

    /**
     * Width of the Gaussian blur in input pixels, 0 when off. The filter needs about 2 HD pixels: 240 lines over
     * a full picture are 4.5 pixels apart, and drop to 2 percent. The settings add up as variances, which makes
     * each step of the slider dim a pattern by the same factor.
     */
    val sigma: Float =
        (scale * sqrt(4f * look.scanlineFilter + 2.5f * look.soften)).coerceAtMost(MAX_RADIUS / 3f)

    val blur: Boolean = sigma > 0.05f

    /**
     * Whether the picture is halved before the blur, which then works on a 4K picture as it does on an HD one.
     * Doing it all in 4K takes too long. Weaker blurs stay in 4K to keep its detail, and need fewer taps.
     */
    val reduce: Boolean = scale >= 2f && sigma >= 1.4f
    val sourceWidth: Int = if (reduce) width / 2 else width
    val sourceHeight: Int = if (reduce) height / 2 else height
    private val sourceSigma = if (reduce) sigma / 2 else sigma

    /** A wide blur leaves nothing that needs full resolution, so its result is kept at half size. */
    val halfSize: Boolean = sourceSigma >= 2f
    val blurWidth: Int = if (halfSize) sourceWidth / 2 else sourceWidth
    val blurHeight: Int = if (halfSize) sourceHeight / 2 else sourceHeight

    /** How strongly to add back the difference from the surroundings, and how wide those are in input pixels. */
    val detail: Float = 0.7f * look.scanlineFilter + if (look.sharpness > 0) 1.5f * look.sharpness else 0.8f * look.sharpness
    val detailRadius: Float = maxOf(1.5f * scale, 2.2f * sigma)

    /** In pixels of the picture that is blurred. */
    val taps: Taps = Taps.gaussian(
        when {
            !reduce -> sigma
            // An HD picture is enlarged after the blur too in this case.
            halfSize -> sqrt(sourceSigma * sourceSigma - HALVING)
            else -> sqrt(sourceSigma * sourceSigma - HALVING - ENLARGING)
        },
        halfSize,
    )

    companion object {
        const val MAX_RADIUS = 18

        /** Halving a picture and enlarging it again blur a little too. These are the variances, in small pixels. */
        const val HALVING = 1 / 16f
        const val ENLARGING = 1 / 6f
    }
}

/**
 * One side of a symmetric blur kernel. The middle pixel is read by both sides, so it carries half its weight.
 * Each pixel is read on its own: the usual trick of reading between two pixels averages them before the shader
 * squares them, which turned a shadow mask of about 4 pixels into colored bands in tests.
 */
internal class Taps(val offsets: FloatArray, val weights: FloatArray) {
    companion object {
        /** Highest number of taps on one side, also the loop limit in the shader. */
        const val MAX = DetailSettings.MAX_RADIUS + 1

        /** With [between], the kernel is centered on the edge of two pixels, as when halving the size. */
        fun gaussian(sigma: Float, between: Boolean): Taps {
            val radius = ceil(3 * sigma).toInt().coerceIn(1, DetailSettings.MAX_RADIUS)
            val offsets = if (between) FloatArray(radius) { it + 0.5f } else FloatArray(radius + 1) { it.toFloat() }
            val weights = offsets.map { x ->
                if (x == 0f) 0.5f else if (sigma == 0f) 0f else exp(-x * x / (2 * sigma * sigma))
            }
            val total = 2 * weights.sum()
            return Taps(offsets, FloatArray(weights.size) { weights[it] / total })
        }
    }
}
