package com.freakyfish.crtcamera.geometry

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Brightness per pixel, row by row. */
class GrayImage(val width: Int, val height: Int, val pixels: FloatArray) {
    /** Between pixels too; outside it is as at the edge. */
    fun at(x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, width - 1.001f)
        val cy = y.coerceIn(0f, height - 1.001f)
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val fx = cx - x0
        val fy = cy - y0
        val i = y0 * width + x0
        val top = pixels[i] + (pixels[i + 1] - pixels[i]) * fx
        val bottom = pixels[i + width] + (pixels[i + width + 1] - pixels[i + width]) * fx
        return top + (bottom - top) * fy
    }

    fun shrunk(step: Int): GrayImage {
        if (step <= 1) return this
        val w = width / step
        val h = height / step
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            for (dy in 0 until step) {
                val row = (y * step + dy) * width + x * step
                for (dx in 0 until step) sum += pixels[row + dx]
            }
            out[y * w + x] = sum / (step * step)
        }
        return GrayImage(w, h, out)
    }

    fun blurred(): GrayImage {
        val out = FloatArray(pixels.size)
        for (y in 0 until height) for (x in 0 until width) {
            var sum = 0f
            for (dy in -1..1) {
                val row = (y + dy).coerceIn(0, height - 1) * width
                for (dx in -1..1) sum += pixels[row + (x + dx).coerceIn(0, width - 1)]
            }
            out[y * width + x] = sum / 9
        }
        return GrayImage(width, height, out)
    }
}

/** Where a vertical line, counted from the left as [column], crosses a horizontal one, counted from the top as [row]. */
data class Crossing(val column: Int, val row: Int, val x: Float, val y: Float)

class TestGrid(val columns: Int, val rows: Int, val crossings: List<Crossing>)

/** Finds a crosshatch of bright lines on a dark screen in a picture that is upright, give or take ten degrees. */
object GridFinder {
    private const val MIN_COLUMNS = 5
    private const val MIN_ROWS = 4
    /** Picture widths to search at. Lines have to be a few pixels thick and well apart. */
    private val SEARCH_WIDTHS = listOf(960, 1600, 640)

    /** Null when there is no grid, or too little of it. */
    fun find(image: GrayImage): TestGrid? {
        var best: Lattice? = null
        for (width in SEARCH_WIDTHS) {
            val step = max(1, (max(image.width, image.height).toFloat() / width).roundToInt())
            val found = Search(image.shrunk(step).blurred(), step).lattice() ?: continue
            if (found.nodes.size > (best?.nodes?.size ?: 0) * 1.1f) best = found
            if (found.isFull) break
        }
        return best?.let { refined(image, it) }
    }

    private class Node(val x: Float, val y: Float, val right: Step, val down: Step)

    private data class Step(val x: Float, val y: Float) {
        val length get() = hypot(x, y)
        fun towards(other: Step) = Step((x + other.x) / 2, (y + other.y) / 2)
    }

    /** [nodes] by column and row, which can be negative. */
    private class Lattice(val nodes: Map<Pair<Int, Int>, Node>, val scale: Int) {
        val left = nodes.keys.minOf { it.first }
        val right = nodes.keys.maxOf { it.first }
        val top = nodes.keys.minOf { it.second }
        val bottom = nodes.keys.maxOf { it.second }
        val columns get() = right - left + 1
        val rows get() = bottom - top + 1
        val isFull get() = isUsable && nodes.size >= columns * rows * 0.9f
        val isUsable get() = columns >= MIN_COLUMNS && rows >= MIN_ROWS && nodes.size >= columns * rows * 0.7f
    }

    private class Search(private val image: GrayImage, private val scale: Int) {
        private class Spot(val x: Float, val y: Float, val score: Float)

        private var enough = 0f

        fun lattice(): Lattice? {
            val spots = crosses()
            if (spots.size < MIN_COLUMNS * MIN_ROWS / 2) return null
            val middleX = spots.map { it.x }.sorted()[spots.size / 2]
            val middleY = spots.map { it.y }.sorted()[spots.size / 2]
            val best = spots.sortedBy { hypot(it.x - middleX, it.y - middleY) }.take(SEEDS)
                .mapNotNull { grow(it, spots) }
                .maxByOrNull { it.size } ?: return null
            val whole = Lattice(withEdges(trimmed(best) ?: return null), scale).takeIf { it.isUsable } ?: return null
            return whole.takeIf { hasLines(it.nodes) }?.let { Lattice(withoutHoles(it), scale) }
        }

        /** Brightness along the arms of a cross, without the corners between them, which are bright in any filled area. */
        private fun score(x: Float, y: Float, up: Boolean, down: Boolean, left: Boolean, right: Boolean): Float {
            var least = Float.MAX_VALUE
            if (up) least = min(least, arm(x, y, 0f, -1f))
            if (down) least = min(least, arm(x, y, 0f, 1f))
            if (left) least = min(least, arm(x, y, -1f, 0f))
            if (right) least = min(least, arm(x, y, 1f, 0f))
            var most = 0f
            if (up && left) most = max(most, image.at(x - CORNER, y - CORNER))
            if (up && right) most = max(most, image.at(x + CORNER, y - CORNER))
            if (down && left) most = max(most, image.at(x - CORNER, y + CORNER))
            if (down && right) most = max(most, image.at(x + CORNER, y + CORNER))
            return least - most
        }

        /** Lets the line lean a little, more so further out. */
        private fun arm(x: Float, y: Float, dx: Float, dy: Float): Float {
            var best = 0f
            for (lean in LEANS) {
                var sum = 0f
                for (t in ARM) sum += image.at(x + (dx - dy * lean) * t, y + (dy + dx * lean) * t)
                best = max(best, sum)
            }
            return best / ARM.size
        }

        private fun crosses(): List<Spot> {
            val w = image.width
            val h = image.height
            val scores = FloatArray(w * h)
            val brightEnough = image.pixels.average().toFloat() * 1.1f
            for (y in EDGE until h - EDGE) for (x in EDGE until w - EDGE) {
                if (image.pixels[y * w + x] < brightEnough) continue
                scores[y * w + x] = score(x.toFloat(), y.toFloat(), up = true, down = true, left = true, right = true)
            }
            val spots = ArrayList<Spot>()
            for (y in EDGE until h - EDGE) for (x in EDGE until w - EDGE) {
                val own = scores[y * w + x]
                if (own > 0 && isPeak(scores, w, x, y, own)) spots += Spot(x.toFloat(), y.toFloat(), own)
            }
            if (spots.isEmpty()) return spots
            spots.sortByDescending { it.score }
            // The strongest few can be something else, such as a reflection.
            enough = spots[min(spots.size - 1, MIN_COLUMNS * MIN_ROWS / 2)].score * 0.35f
            return spots.filter { it.score >= enough }.take(MOST_SPOTS)
        }

        private fun isPeak(scores: FloatArray, w: Int, x: Int, y: Int, own: Float): Boolean {
            for (dy in -NEAR..NEAR) for (dx in -NEAR..NEAR) {
                val other = scores[(y + dy) * w + x + dx]
                if (other > own || other == own && (dy < 0 || dy == 0 && dx < 0)) return false
            }
            return true
        }

        private fun grow(seed: Spot, spots: List<Spot>): Map<Pair<Int, Int>, Node>? {
            val right = spots.filter { it.x - seed.x > SHORTEST && abs(it.y - seed.y) < (it.x - seed.x) * LEAN }.minByOrNull { it.x } ?: return null
            val down = spots.filter { it.y - seed.y > SHORTEST && abs(it.x - seed.x) < (it.y - seed.y) * LEAN }.minByOrNull { it.y } ?: return null
            val stepRight = Step(right.x - seed.x, right.y - seed.y)
            val stepDown = Step(down.x - seed.x, down.y - seed.y)
            if (stepRight.length / stepDown.length !in 0.4f..2.5f) return null
            val nodes = HashMap<Pair<Int, Int>, Node>()
            val taken = HashSet<Spot>()
            val waiting = ArrayDeque<Pair<Int, Int>>()
            nodes[0 to 0] = Node(seed.x, seed.y, stepRight, stepDown)
            taken += seed
            waiting += 0 to 0
            while (waiting.isNotEmpty()) {
                val at = waiting.removeFirst()
                val node = nodes.getValue(at)
                for ((column, row) in SIDES) {
                    val next = at.first + column to at.second + row
                    if (next in nodes) continue
                    val step = if (row == 0) node.right else node.down
                    val sign = column + row
                    val x = node.x + step.x * sign
                    val y = node.y + step.y * sign
                    val found = spots.minBy { hypot(it.x - x, it.y - y) }
                    if (found in taken || hypot(found.x - x, found.y - y) > step.length * REACH) continue
                    val real = Step((found.x - node.x) * sign, (found.y - node.y) * sign)
                    nodes[next] = Node(
                        found.x, found.y,
                        if (row == 0) node.right.towards(real) else node.right,
                        if (row == 0) node.down else node.down.towards(real),
                    )
                    taken += found
                    waiting += next
                }
            }
            return nodes
        }

        /** Without outer columns and rows that hardly have any crossings, which are something beside the grid. */
        private fun trimmed(nodes: Map<Pair<Int, Int>, Node>): Map<Pair<Int, Int>, Node>? {
            var left = nodes
            while (left.isNotEmpty()) {
                val columns = left.keys.groupBy { it.first }
                val rows = left.keys.groupBy { it.second }
                val thin = listOf(
                    columns.getValue(columns.keys.min()) to rows.size, columns.getValue(columns.keys.max()) to rows.size,
                    rows.getValue(rows.keys.min()) to columns.size, rows.getValue(rows.keys.max()) to columns.size,
                ).firstOrNull { (line, full) -> line.size < full * 0.5f } ?: return left
                left = left - thin.first.toSet()
            }
            return null
        }

        /** The grid's own edge lines have nothing on their outer side, so they are looked for apart. */
        private fun withEdges(found: Map<Pair<Int, Int>, Node>): Map<Pair<Int, Int>, Node> {
            val inner = Lattice(found, scale)
            val nodes = HashMap(found)
            for ((column, row) in SIDES) {
                val edge = found.filterKeys {
                    if (row == 0) it.first == (if (column < 0) inner.left else inner.right)
                    else it.second == (if (row < 0) inner.top else inner.bottom)
                }
                val new = edge.mapNotNull { (at, node) ->
                    outer(node, column, row)?.let { (at.first + column to at.second + row) to it }
                }
                if (new.size >= edge.size * 0.6f) nodes += new
            }
            // A corner has two neighbors by now, and is where they meet.
            for (column in listOf(-1, 1)) for (row in listOf(-1, 1)) {
                val at = (if (column < 0) inner.left - 1 else inner.right + 1) to (if (row < 0) inner.top - 1 else inner.bottom + 1)
                val beside = nodes[at.first - column to at.second] ?: continue
                val below = nodes[at.first to at.second - row] ?: continue
                val inside = nodes[at.first - column to at.second - row] ?: continue
                val x = beside.x + below.x - inside.x
                val y = beside.y + below.y - inside.y
                strongest(x, y, beside.right.length, up = row > 0, down = row < 0, left = column > 0, right = column < 0)
                    ?.let { nodes[at] = Node(it.x, it.y, beside.right, below.down) }
            }
            return nodes
        }

        /** Noise and textures have crossings enough, but not bright lines from one to the next with dark cells between. */
        private fun hasLines(nodes: Map<Pair<Int, Int>, Node>): Boolean {
            var lines = 0
            var bright = 0
            for ((at, node) in nodes) {
                val right = nodes[at.first + 1 to at.second] ?: continue
                val below = nodes[at.first to at.second + 1] ?: continue
                val across = nodes[at.first + 1 to at.second + 1] ?: continue
                val cell = image.at((node.x + across.x) / 2, (node.y + across.y) / 2)
                for (end in listOf(right, below)) {
                    lines++
                    val dimmest = ALONG.minOf { image.at(node.x + (end.x - node.x) * it, node.y + (end.y - node.y) * it) }
                    if (dimmest > cell) bright++
                }
            }
            return lines > 0 && bright >= lines * 0.85f
        }

        /** Puts crossings that were missed, such as where a circle runs through them, between their neighbors. */
        private fun withoutHoles(lattice: Lattice): Map<Pair<Int, Int>, Node> {
            val nodes = HashMap(lattice.nodes)
            for (column in lattice.left..lattice.right) for (row in lattice.top..lattice.bottom) {
                if (column to row in nodes) continue
                val pairs = listOf((column - 1 to row) to (column + 1 to row), (column to row - 1) to (column to row + 1))
                    .mapNotNull { (a, b) -> Pair(nodes[a] ?: return@mapNotNull null, nodes[b] ?: return@mapNotNull null) }
                if (pairs.isEmpty()) continue
                val ends = pairs.flatMap { it.toList() }
                nodes[column to row] = Node(ends.map { it.x }.average().toFloat(), ends.map { it.y }.average().toFloat(), ends[0].right, ends[0].down)
            }
            return nodes
        }

        private fun outer(node: Node, column: Int, row: Int): Node? {
            val step = if (row == 0) node.right else node.down
            val x = node.x + step.x * (column + row)
            val y = node.y + step.y * (column + row)
            return strongest(x, y, step.length, up = row >= 0, down = row <= 0, left = column >= 0, right = column <= 0)
                ?.let { Node(it.x, it.y, node.right, node.down) }
        }

        private fun strongest(x: Float, y: Float, step: Float, up: Boolean, down: Boolean, left: Boolean, right: Boolean): Spot? {
            val reach = ceil(step * REACH).toInt()
            var best: Spot? = null
            for (dy in -reach..reach) for (dx in -reach..reach) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 2 || ny < 2 || nx > image.width - 3 || ny > image.height - 3) continue
                // The arms fit anywhere along a line, so the middle has to be bright and near the expected spot as well.
                val score = min(score(nx, ny, up, down, left, right), image.at(nx, ny) * 1.5f) * (1 - 0.3f * hypot(dx.toFloat(), dy.toFloat()) / reach)
                if (score > enough * 0.7f && score > (best?.score ?: 0f)) best = Spot(nx, ny, score)
            }
            return best
        }
    }

    // region Exact positions

    private fun refined(image: GrayImage, lattice: Lattice): TestGrid {
        fun full(value: Float) = (value + 0.5f) * lattice.scale - 0.5f
        var spots = lattice.nodes.mapValues { (_, node) -> Step(full(node.x), full(node.y)) }
        // Each spot is measured along the way to its neighbors, so it gets better as they do.
        repeat(PASSES) { spots = closer(image, spots) }
        spots = withoutStrays(spots)
        return TestGrid(lattice.columns, lattice.rows, spots.map { (at, spot) -> Crossing(at.first - lattice.left, at.second - lattice.top, spot.x, spot.y) })
    }

    private fun closer(image: GrayImage, spots: Map<Pair<Int, Int>, Step>): Map<Pair<Int, Int>, Step> {
        val result = HashMap<Pair<Int, Int>, Step>()
        for ((at, spot) in spots) {
            val (column, row) = at
            fun beside(to: Pair<Int, Int>, vertical: Boolean): Float? = spots[to]?.let {
                besideLine(image, spot.x, spot.y, Step(it.x - spot.x, it.y - spot.y), vertical)
            }
            // How far the vertical line is beside the spot, seen above and below it, and the same for the horizontal one.
            val dx = middle(beside(column to row - 1, true), beside(column to row + 1, true)) ?: continue
            val dy = middle(beside(column - 1 to row, false), beside(column + 1 to row, false)) ?: continue
            result[at] = Step(spot.x + dx, spot.y + dy)
        }
        return result
    }

    /** Something else that crosses the grid, such as a circle, can pull a spot away from the line its neighbors are on. */
    private fun withoutStrays(spots: Map<Pair<Int, Int>, Step>): Map<Pair<Int, Int>, Step> {
        fun off(at: Pair<Int, Int>, spot: Step): Float? {
            val pairs = listOf(1 to 0, 0 to 1).mapNotNull { (column, row) ->
                val a = spots[at.first - column to at.second - row]
                val b = spots[at.first + column to at.second + row]
                if (a == null || b == null) null else hypot(a.x + b.x - 2 * spot.x, a.y + b.y - 2 * spot.y) / 2
            }
            // A stray's neighbors look off in one direction only.
            return pairs.minOrNull()
        }
        val offs = spots.mapNotNull { (at, spot) -> off(at, spot)?.let { at to it } }.toMap()
        val limit = (offs.values.sorted().getOrNull(offs.size / 2) ?: return spots) * 4 + 1.5f
        return spots.filterKeys { (offs[it] ?: 0f) <= limit }
    }

    private fun middle(a: Float?, b: Float?): Float? = if (a != null && b != null) (a + b) / 2 else a ?: b

    /** The brightness centre across a line, over the stretch between a fifth and two fifths of the [way] to the next crossing. */
    private fun besideLine(image: GrayImage, x: Float, y: Float, way: Step, vertical: Boolean): Float? {
        val reach = (way.length * 0.17f).coerceAtLeast(3f)
        val stretch = max(4, (way.length * 0.2f).roundToInt())
        val profile = FloatArray((reach * 2 * FINE).roundToInt() + 1)
        for (s in 0 until stretch) {
            val t = 0.2f + 0.2f * s / (stretch - 1)
            for (k in profile.indices) {
                val beside = k / FINE.toFloat() - reach
                profile[k] += image.at(x + way.x * t + (if (vertical) beside else 0f), y + way.y * t + (if (vertical) 0f else beside))
            }
        }
        var centre = 0f
        // Again around the centre, so that a line off the middle isn't cut on one side.
        repeat(3) {
            val half = reach * 0.75f
            val from = ((centre - half + reach) * FINE).roundToInt().coerceAtLeast(0)
            val to = ((centre + half + reach) * FINE).roundToInt().coerceAtMost(profile.size - 1)
            var high = 0f
            var low = Float.MAX_VALUE
            for (k in from..to) {
                high = max(high, profile[k])
                low = min(low, profile[k])
            }
            if (high <= low) return null
            val floor = low + (high - low) * 0.25f
            var sum = 0f
            var weighted = 0f
            for (k in from..to) {
                val value = max(0f, profile[k] - floor)
                sum += value
                weighted += value * (k / FINE.toFloat() - reach)
            }
            centre = weighted / sum
        }
        return centre
    }

    // endregion

    private const val PASSES = 4
    private const val FINE = 4
    private val ALONG = floatArrayOf(0.3f, 0.5f, 0.7f)
    private const val EDGE = 12
    private const val NEAR = 4
    private const val CORNER = 6f
    private const val SHORTEST = 9f
    private const val LEAN = 0.25f
    private const val REACH = 0.25f
    private const val SEEDS = 12
    private const val MOST_SPOTS = 1500
    private val ARM = floatArrayOf(4f, 5.5f, 7f, 8.5f, 10f)
    private val LEANS = floatArrayOf(-0.15f, 0f, 0.15f)
    private val SIDES = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
