package com.freakyfish.crtcamera

import kotlin.math.abs

/** The screens shown while the colors are fitted, in this order. */
enum class ColorStep { WHITE, RED, GREEN, BLUE }

/**
 * Turns the colors of a CRT as the camera sees them into what the CRT was told to show. The camera's own colors are made
 * for daylight on ordinary things. A CRT glows in three narrow colors, and the camera mixes some of one into another.
 *
 * [rows] is a 3x3 matrix for linear light, row by row. White stays white, so each row adds up to 1.
 */
data class ScreenColors(val rows: List<Float>) {
    /** By column, as OpenGL wants it. */
    val columns get() = FloatArray(9) { rows[it % 3 * 3 + it / 3] }

    fun encode() = rows.joinToString(",")

    companion object {
        /**
         * Until the person fits the colors: what a clip from a Pixel 9 Pro XL showed, next to the known colors of the
         * game in it. Red and green were right. Blue came with 12 percent green, so a violet sky looked navy.
         */
        val USUAL = of(listOf(1.0, 0.0, 0.0), listOf(0.0, 1.0, 0.0), listOf(0.0, 0.12, 1.0))!!

        private const val MOST_CHANGE = 0.6

        /**
         * From the light of full red, green and blue screens, each as red, green and blue at any brightness, with the
         * white balance already right. Null when they can't be the screens of a CRT.
         */
        fun of(red: List<Double>, green: List<Double>, blue: List<Double>): ScreenColors? {
            val seen = listOf(red, green, blue)
            if (seen.any { color -> color.size != 3 || color.max() <= 0 }) return null
            val m = Array(3) { row -> DoubleArray(3) { seen[it][row] / seen[it].max() } }
            fun minor(row: Int, column: Int): Double {
                val (a, b) = (0..2).filter { it != row }
                val (c, d) = (0..2).filter { it != column }
                return (m[a][c] * m[b][d] - m[a][d] * m[b][c]) * if ((row + column) % 2 == 0) 1 else -1
            }
            val determinant = (0..2).sumOf { m[0][it] * minor(0, it) }
            if (abs(determinant) < 0.1) return null
            val rows = (0..2).flatMap { row ->
                val line = List(3) { minor(it, row) / determinant }
                // The three together make white. That tells how strong each is, which single screens don't.
                val sum = line.sum()
                if (sum < 0.2) return null
                line.map { it / sum }
            }
            val sane = rows.withIndex().all { (i, value) -> abs(value - if (i % 4 == 0) 1 else 0) <= MOST_CHANGE }
            return if (sane) ScreenColors(rows.map { it.toFloat() }) else null
        }

        fun decode(text: String?): ScreenColors? = text?.split(',')?.mapNotNull { it.toFloatOrNull() }
            ?.takeIf { it.size == 9 && it.all { value -> abs(value) < 3 } }?.let(::ScreenColors)

        /** Whether a spot with this much red, green and blue light is the screen that [step] asks for. */
        fun fits(step: ColorStep, light: List<Double>): Boolean {
            val wanted = step.ordinal - 1
            if (wanted < 0) return true
            return light.withIndex().all { (i, value) -> i == wanted || value < 0.6 * light[wanted] }
        }
    }
}
