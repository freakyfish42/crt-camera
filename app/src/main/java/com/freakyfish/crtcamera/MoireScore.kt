package com.freakyfish.crtcamera

import kotlin.math.abs

/**
 * Tells how strong the false colors and fine stripes of moiré are in a picture of a CRT, from 0 for none. It compares
 * spots a little apart in the same row and takes the median, so the edges of what the CRT shows hardly count.
 */
class MoireScore(private val width: Int) {
    private val stripes = IntArray(1024)
    private val waves = List(WAVE_STEPS.size * 2) { IntArray(1024) }
    private val red = IntArray(width + 1)
    private val green = IntArray(width + 1)
    private val blue = IntArray(width + 1)
    private var lit = 0
    private var light = 0L

    /** Adds one row of the upright picture, in ARGB colors. */
    fun add(row: IntArray) {
        for (x in 0 until width) {
            red[x + 1] = red[x] + (row[x] shr 16 and 0xff)
            green[x + 1] = green[x] + (row[x] shr 8 and 0xff)
            blue[x + 1] = blue[x] + (row[x] and 0xff)
        }
        fun mean(sums: IntArray, x: Int, size: Int) = (sums[x + size] - sums[x]).toFloat() / size
        fun isLit(x: Int) = mean(green, x, BOX) + mean(red, x, BOX) + mean(blue, x, BOX) > LIT
        for (x in 0 until width - BOX - WAVE_STEPS.last() step 2) {
            if (!isLit(x)) continue
            lit++
            light += (mean(green, x, BOX) * SCALE).toLong()
            count(stripes, mean(green, x, 1) - mean(green, x + STRIPE_STEP, 1))
            for ((i, step) in WAVE_STEPS.withIndex()) {
                if (!isLit(x + step)) continue
                val change = mean(green, x, BOX) - mean(green, x + step, BOX)
                count(waves[2 * i], mean(red, x, BOX) - mean(red, x + step, BOX) - change)
                count(waves[2 * i + 1], mean(blue, x, BOX) - mean(blue, x + step, BOX) - change)
            }
        }
    }

    /** Null when hardly anything is lit. */
    fun result(): Float? {
        if (lit < ENOUGH || light == 0L) return null
        val sum = median(stripes) + waves.sumOf { median(it).toDouble() }.toFloat()
        return sum / (light.toFloat() / lit)
    }

    private fun count(counts: IntArray, difference: Float) {
        counts[(abs(difference) * SCALE).toInt().coerceAtMost(counts.size - 1)]++
    }

    /** In sub-steps of a color value, like [light]. */
    private fun median(counts: IntArray): Float {
        val half = counts.sum() / 2
        var below = 0
        for ((i, n) in counts.withIndex()) {
            if (below + n > half) return i + (half - below).toFloat() / n
            below += n
        }
        return 0f
    }

    companion object {
        private const val SCALE = 16
        /** Long enough to even out the CRT's own stripes and the noise. */
        private const val BOX = 8
        private const val STRIPE_STEP = 3
        private val WAVE_STEPS = listOf(12, 30)
        private const val LIT = 90
        private const val ENOUGH = 2000

        /** The blurs to try. Less than the first never blends the stripes. */
        val BLURS = listOf(2.5f, 3f, 3.5f, 4f, 4.5f, 5f, 5.5f, 6f)
        /** What a pixel of extra blur has to gain. */
        private const val BLUR_COST = 0.008f

        /** The blur with the least moiré, but not much softer for a tiny gain. Null when nothing could be measured. */
        fun best(scores: Map<Float, Float>): Float? = scores.minByOrNull { (blur, score) -> score + BLUR_COST * blur }?.key
    }
}
