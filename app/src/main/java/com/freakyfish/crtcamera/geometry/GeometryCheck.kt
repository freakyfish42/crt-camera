package com.freakyfish.crtcamera.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * What can be wrong with a CRT's geometry. Below [enough] it is hard to see and not worth chasing; the units are
 * percent of the picture's width or height, or degrees.
 */
enum class Fault(
    val enough: Double,
    val degrees: Boolean = false,
    /** Best left until the simpler faults are gone, because their controls move this too. */
    val fine: Boolean = false,
) {
    /** Turned clockwise when positive. */
    TILT(1.0, degrees = true),
    /** The top leans to the right when positive. */
    PARALLELOGRAM(0.5, degrees = true),
    /** The top is wider than the bottom when positive. */
    TRAPEZOID(1.0),
    /** The middle of both sides is drawn in when positive, bulges out when negative. */
    SIDE_PINCUSHION(0.5),
    /** The middle of both sides is moved to the right when positive. */
    SIDE_BOW(0.5),
    /** Beyond an even curve, both sides turn outward at the top corners when positive. */
    UPPER_CORNERS(0.4, fine = true),
    /** The same at the bottom corners. */
    LOWER_CORNERS(0.4, fine = true),
    /** Both sides have an S shape, with the bottom end to the right when positive. */
    S_SHAPE(0.4, fine = true),
    /** The middle of the top and bottom lines is drawn in when positive. */
    TOP_PINCUSHION(0.5),
    /** The middle of the top and bottom lines is moved down when positive. */
    TOP_BOW(0.5),
    /** Cells on the right are wider than on the left when positive. */
    SIDE_LINEARITY(4.0),
    /** Cells at both sides are wider than in the middle when positive. */
    MIDDLE_WIDTH(4.0),
    /** Cells at the bottom are taller than at the top when positive. */
    TOP_LINEARITY(4.0),
    /** Cells at the top and bottom are taller than in the middle when positive. */
    MIDDLE_HEIGHT(4.0, fine = true),
}

class GeometryResult(
    val columns: Int,
    val rows: Int,
    /** What each fault amounts to. */
    val amounts: Map<Fault, Double>,
    /** How much wider than tall a cell is, in percent. Only means something if the pattern's cells are square. */
    val cellShape: Double,
    /** What is left at the worst spots after all of [Fault] is taken out, in percent of the width. */
    val leftover: Double,
    /** Where every crossing should be in the picture. */
    val wanted: List<Crossing>,
) {
    /** 1 is just good enough; larger is worse. */
    fun weight(fault: Fault): Double = abs(amounts.getValue(fault)) / fault.enough

    /** One number for the whole picture. */
    val score: Double get() = sqrt(Fault.entries.sumOf { weight(it) * weight(it) } / Fault.entries.size)
    val isGood: Boolean get() = Fault.entries.all { weight(it) <= 1 }
}

/** How the camera looks at the screen: the focal length in pixels, and which way is up when known, as x right, y down, z ahead. */
class CameraView(val focal: Float, val up: FloatArray? = null)

/** Works out a CRT's geometry errors from the crossings of a test grid. */
object GeometryCheck {
    private const val LEAST = 24
    /** With fewer rows there is no telling a bent corner from a bent side. */
    private const val ROWS_FOR_CORNERS = 6

    fun analyze(grid: TestGrid, width: Int, height: Int, view: CameraView): GeometryResult? {
        if (grid.crossings.size < LEAST) return null
        val level = leveled(view.up)
        // A camera beside the middle makes one side look taller. CRTs hardly do that, so it tells where the camera is.
        var yaw = 0.0
        var shape = shape(grid, width, height, view.focal, level, yaw) ?: return null
        var before = yaw to shape.sidesDiffer
        yaw = 0.02
        repeat(6) {
            shape = shape(grid, width, height, view.focal, level, yaw) ?: return null
            val slope = (shape.sidesDiffer - before.second) / (yaw - before.first)
            if (abs(slope) < 1e-6 || abs(shape.sidesDiffer) < 1e-6) return@repeat
            before = yaw to shape.sidesDiffer
            yaw = (yaw - shape.sidesDiffer / slope).coerceIn(-0.6, 0.6)
        }
        return shape(grid, width, height, view.focal, level, yaw)?.result(grid)
    }

    /** The camera's axes when turned so that the world's up is up in the picture. */
    private fun leveled(up: FloatArray?): Array<DoubleArray> {
        val length = up?.let { sqrt((it[0] * it[0] + it[1] * it[1] + it[2] * it[2]).toDouble()) } ?: 0.0
        // Someone who films a screen that lies on its back or side can't use gravity.
        if (up == null || length < 1e-3 || -up[1] / length < 0.7) {
            return arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(0.0, 0.0, 1.0))
        }
        val down = DoubleArray(3) { -up[it] / length }
        val ahead = doubleArrayOf(-down[2] * down[0], -down[2] * down[1], 1 - down[2] * down[2])
        val size = sqrt(ahead.sumOf { it * it })
        for (i in 0..2) ahead[i] /= size
        val right = doubleArrayOf(
            down[1] * ahead[2] - down[2] * ahead[1], down[2] * ahead[0] - down[0] * ahead[2], down[0] * ahead[1] - down[1] * ahead[0],
        )
        return arrayOf(right, down, ahead)
    }

    /** The turned camera's picture as smooth functions of the place on the grid, with -1 to 1 across and down. */
    private class Shape(val x: DoubleArray, val y: DoubleArray, val back: (Double, Double) -> Pair<Float, Float>, val leftover: Double, val aspect: Double) {
        val halfWidth = x[1]
        val halfHeight = y[2]
        val sidesDiffer = y[4] / halfHeight

        fun result(grid: TestGrid): GeometryResult {
            val degrees = 180 / PI
            val leanAcross = atan(y[1] / halfWidth) * degrees
            val leanDown = atan(x[2] / halfHeight) * degrees
            val difference = x.getOrElse(10) { 0.0 }
            val both = x.getOrElse(11) { 0.0 }
            val amounts = mapOf(
                Fault.TILT to leanAcross,
                // A turned but square picture has the same lean both ways, with opposite signs.
                Fault.PARALLELOGRAM to -(leanDown + leanAcross),
                Fault.TRAPEZOID to -200 * x[4] / halfWidth,
                Fault.SIDE_PINCUSHION to 50 * x[8] / halfWidth,
                Fault.SIDE_BOW to -50 * x[5] / halfWidth,
                Fault.UPPER_CORNERS to 50 * (both - difference) / halfWidth,
                Fault.LOWER_CORNERS to 50 * (both + difference) / halfWidth,
                Fault.S_SHAPE to 50 * x[9] / halfWidth,
                Fault.TOP_PINCUSHION to 50 * y[7] / halfHeight,
                Fault.TOP_BOW to -50 * y[3] / halfHeight,
                Fault.SIDE_LINEARITY to 400 * x[3] / halfWidth,
                Fault.MIDDLE_WIDTH to 300 * x[6] / halfWidth,
                Fault.TOP_LINEARITY to 400 * y[5] / halfHeight,
                Fault.MIDDLE_HEIGHT to 300 * y[9] / halfHeight,
            )
            // The right shape has the size and middle of the real one, and is level if the picture was leveled.
            val meanHalfWidth = halfWidth + x[8] / 3 + x[6] * 0.6
            val meanHalfHeight = halfHeight + y[7] / 3 + y[9] * 0.6
            val middleX = x[0] + (x[3] + x[5]) / 3
            val middleY = y[0] + (y[3] + y[5]) / 3
            val wanted = (0 until grid.columns).flatMap { column ->
                (0 until grid.rows).map { row ->
                    val (u, v) = place(column, row, grid)
                    val (wantedX, wantedY) = back(middleX + u * meanHalfWidth, middleY + v * meanHalfHeight)
                    Crossing(column, row, wantedX, wantedY)
                }
            }
            return GeometryResult(grid.columns, grid.rows, amounts, (aspect - 1) * 100, leftover, wanted)
        }
    }

    private fun place(column: Int, row: Int, grid: TestGrid) =
        Pair(column * 2.0 / (grid.columns - 1) - 1, row * 2.0 / (grid.rows - 1) - 1)

    private fun shape(grid: TestGrid, width: Int, height: Int, focal: Float, level: Array<DoubleArray>, yaw: Double): Shape? {
        val cx = (width - 1) / 2.0
        val cy = (height - 1) / 2.0
        val cos = kotlin.math.cos(yaw)
        val sin = kotlin.math.sin(yaw)
        val xs = DoubleArray(grid.crossings.size)
        val ys = DoubleArray(grid.crossings.size)
        grid.crossings.forEachIndexed { i, it ->
            val ray = doubleArrayOf(it.x - cx, it.y - cy, focal.toDouble())
            val (x, y, z) = level.map { axis -> axis[0] * ray[0] + axis[1] * ray[1] + axis[2] * ray[2] }
            val ahead = z * cos - x * sin
            if (ahead <= 0) return null
            xs[i] = focal * (x * cos + z * sin) / ahead
            ys[i] = focal * y / ahead
        }
        val terms = grid.crossings.map { val (u, v) = place(it.column, it.row, grid); terms(u, v) }
        val acrossTerms = grid.crossings.map { val (u, v) = place(it.column, it.row, grid); acrossTerms(u, v, grid.rows) }
        val x = fitted(acrossTerms, xs) ?: return null
        val y = fitted(terms, ys) ?: return null
        if (x[1] <= 0 || y[2] <= 0) return null
        val far = terms.indices.map { hypot(xs[it] - sum(x, acrossTerms[it]), ys[it] - sum(y, terms[it])) }.sorted()
        val leftover = far[(far.size * 0.95).toInt()]
        val aspect = (x[1] / (grid.columns - 1)) / (y[2] / (grid.rows - 1))
        val back = { px: Double, py: Double ->
            val a = px * cos - focal * sin
            val c = px * sin + focal * cos
            val ray = DoubleArray(3) { level[0][it] * a + level[1][it] * py + level[2][it] * c }
            Pair((focal * ray[0] / ray[2] + cx).toFloat(), (focal * ray[1] / ray[2] + cy).toFloat())
        }
        return Shape(x, y, back, 100 * leftover / (2 * x[1]), aspect)
    }

    private fun terms(u: Double, v: Double) =
        doubleArrayOf(1.0, u, v, u * u, u * v, v * v, u * u * u, u * u * v, u * v * v, v * v * v)

    /**
     * The sides can have more shapes, because sets have more controls for them. The higher ones are Legendre
     * polynomials, which leave the slant and curve that the simpler controls take care of as they are.
     */
    private fun acrossTerms(u: Double, v: Double, rows: Int): DoubleArray {
        val third = (5 * v * v * v - 3 * v) / 2
        val fourth = (35 * v * v * v * v - 30 * v * v + 3) / 8
        val terms = terms(u, v).also { it[9] = third }
        return if (rows < ROWS_FOR_CORNERS) terms else terms + doubleArrayOf(u * third, u * fourth)
    }

    private fun sum(factors: DoubleArray, terms: DoubleArray): Double {
        var sum = 0.0
        for (i in factors.indices) sum += factors[i] * terms[i]
        return sum
    }

    /** Least squares, then once more without the crossings that are far off. */
    private fun fitted(terms: List<DoubleArray>, values: DoubleArray): DoubleArray? {
        val first = solved(terms, values, terms.indices.toList()) ?: return null
        val errors = terms.indices.map { abs(values[it] - sum(first, terms[it])) }
        val limit = max(errors.sorted()[errors.size / 2] * 5, 0.3)
        val close = terms.indices.filter { errors[it] <= limit }
        return if (close.size == terms.size || close.size < LEAST) first else solved(terms, values, close) ?: first
    }

    private fun solved(terms: List<DoubleArray>, values: DoubleArray, used: List<Int>): DoubleArray? {
        val size = terms[0].size
        val m = Array(size) { DoubleArray(size + 1) }
        for (i in used) for (r in 0 until size) {
            for (c in 0 until size) m[r][c] += terms[i][r] * terms[i][c]
            m[r][size] += terms[i][r] * values[i]
        }
        for (p in 0 until size) {
            val pivot = (p until size).maxBy { abs(m[it][p]) }
            if (abs(m[pivot][p]) < 1e-9) return null
            m[p] = m[pivot].also { m[pivot] = m[p] }
            for (r in 0 until size) if (r != p) {
                val factor = m[r][p] / m[p][p]
                for (c in p..size) m[r][c] -= factor * m[p][c]
            }
        }
        return DoubleArray(size) { m[it][size] / m[it][it] }
    }
}
