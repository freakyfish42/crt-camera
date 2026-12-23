package com.freakyfish.crtcamera.sync

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Measures a CRT's refresh rate from the brightness of the sensor rows over time.
 *
 * Each row on its own sees brightness that repeats at the refresh rate, whatever the rolling shutter
 * speed or the way the CRT is turned; those only change the phase from row to row. The camera is far
 * too slow to follow it, but frames taken at several frame rates fit only one true rate.
 *
 * [add] and [result] may be called from different threads.
 */
class RefreshDetector {
    private val times = ArrayList<Long>()
    private val rows = ArrayList<FloatArray>()
    private var groups = 0

    /**
     * Takes the mean brightness, 0..255, of each group of sensor rows. The number of groups must stay
     * the same, and exposure, gain and focus must be locked for the whole measurement.
     */
    @Synchronized
    fun add(timestampNs: Long, rowLuma: FloatArray) {
        if (rowLuma.isEmpty() || rowLuma.any { !it.isFinite() }) return
        if (groups == 0) groups = rowLuma.size
        if (rowLuma.size != groups) return
        if (times.isNotEmpty() && timestampNs <= times.last()) return
        times += timestampNs
        rows += decimate(rowLuma)
    }

    /** Null when there is too little to go on or nothing changes. Takes a while; don't call on the UI thread. */
    fun result(): Detection? {
        val t: DoubleArray
        val y: Array<DoubleArray>
        synchronized(this) {
            if (times.size < MIN_FRAMES || times.last() - times.first() < MIN_SPAN_NS) return null
            t = DoubleArray(times.size) { (times[it] - times[0]) / 1e9 }
            y = Array(rows[0].size) { row -> DoubleArray(times.size) { rows[it][row].toDouble() } }
        }
        val all = Fit(t, y)
        // Without several frame rates, wrong answers can fit as well as the right one.
        val limit = if (frameLengthsSeen(t) >= MIN_FRAME_LENGTHS) 1.0 else UNRELIABLE
        if (all.total < MIN_VARIANCE * t.size * y.size) return null
        val allPeaks = all.peaks()

        val lamp = allPeaks.firstOrNull { all.isLamp(it) }
            ?: return best(all, allPeaks, all.total)?.capped(limit)
        // Fit the lamp and take it out, then look for a CRT in what is left.
        val lampHz = all.refine(lamp.hz, LAMP_ORDERS)
        val rest = all.without(orders(lampHz, LAMP_ORDERS))
        val crt = best(rest, rest.peaks().filter { abs(it.hz - lampHz) > LAMP_WIDTH_HZ }, all.total, lampHz)
        if (crt != null && crt.confidence >= Detection.RELIABLE) return crt.capped(limit)
        return Detection(lampHz, UNRELIABLE)
    }

    private fun Detection.capped(limit: Double) = copy(confidence = min(confidence, limit))

    private fun frameLengthsSeen(t: DoubleArray): Int {
        val gaps = DoubleArray(t.size - 1) { t[it + 1] - t[it] }.apply { sort() }
        var seen = 0
        var from = 0
        for (i in 1..gaps.size) {
            if (i < gaps.size && gaps[i] - gaps[i - 1] < SAME_FRAME_LENGTH) continue
            if (i - from >= MIN_STEP_FRAMES) seen++
            from = i
        }
        return seen
    }

    private fun isNear(hz: Double, lampHz: Double?) = lampHz != null && abs(hz - lampHz) <= LAMP_WIDTH_HZ

    private fun best(fit: Fit, peaks: List<Peak>, fullTotal: Double, lampHz: Double? = null): Detection? {
        // Taking out a lamp at twice the rate has also spoiled the CRT's even harmonics.
        fun ordersFor(hz: Double) = if (isNear(2 * hz, lampHz)) ODD_ORDERS else ALL_ORDERS

        val scored = peaks
            // Half of a peak is tried too, as the fundamental itself may be the weaker one.
            .flatMap { listOf(it.hz, it.hz / 2) }
            .filter { it in MIN_HZ..MAX_HZ }
            .map { fit.refine(it, ordersFor(it)) }
            .map { it to fit.explained(orders(it, ordersFor(it))) }
        var (hz, power) = scored.maxByOrNull { it.second } ?: return null

        // A rate of f explains everything that 2f does, so f must earn its place through its odd harmonics.
        while (2 * hz <= MAX_HZ && !isNear(2 * hz, lampHz)) {
            val double = fit.refine(2 * hz, HALF_ORDERS)
            val doublePower = fit.explained(orders(double, HALF_ORDERS))
            if (power - doublePower > MIN_ODD_SHARE * power) break
            hz = double
            power = doublePower
        }

        // Scrolling content and lamps make soft waves. The CRT's flash, or the gap between two pictures, is sharp.
        val near = nearestRival(fit, hz, ordersFor(hz))
        val chance = 2.0 * SHARP_ORDERS.size / fit.frames * fit.total
        val own = max(0.0, fit.explained(orders(hz, SHARP_ORDERS)) - chance)
        val other = max(0.0, fit.explained(orders(near, SHARP_ORDERS)) - chance)
        val sharpness = max(own, other) / max(fit.linePower(hz), 1e-9)
        val clear = if (own == other) 0.0 else 1 - min(own, other) / max(own, other)
        // Counts for both, as the scrolling is also the CRT's doing.
        power = fit.explained(orders(hz, ordersFor(hz)) + near)
        hz = if (other > own) {
            fit.without(doubleArrayOf(hz)).refine(near, ordersFor(near))
        } else {
            fit.without(doubleArrayOf(near)).refine(hz, ordersFor(hz))
        }

        val used = ordersFor(hz)
        val share = power / fit.total
        // Fitting this many curves to pure noise also explains some of it.
        val byChance = 2.0 * used.size / fit.frames
        val confidence = ramp((share - byChance) / (1 - byChance), 0.15, 0.50) *
            ramp(sharpness, 0.04, 0.12) *
            ramp(clear, 0.2, 0.6) *
            ramp(power / fullTotal, 0.005, 0.03)
        // The slowest check, only needed when it can change the answer.
        val unique = if (share > NO_ROOM_FOR_OTHERS || confidence < Detection.RELIABLE) 1.0 else uniqueness(fit, hz, used)
        return Detection(hz, confidence * ramp(unique, 0.3, 0.7))
    }

    /**
     * How much of [hz] is left when the strongest unrelated rate is taken out first. A slow shake or a
     * camera that ignored the frame lengths makes one flicker look like several, and little is left then.
     */
    private fun uniqueness(fit: Fit, hz: Double, used: IntArray): Double {
        val rival = fit.strongest { distanceToMultiple(it, hz / 2) > RELATED_HZ } ?: return 1.0
        if (rival.power < MIN_RIVAL * fit.linePower(hz)) return 1.0
        return fit.without(doubleArrayOf(rival.hz)).explained(orders(hz, used)) /
            fit.explained(orders(hz, used))
    }

    /**
     * A picture that scrolls the way the beam runs flickers at a slightly different rate than the CRT,
     * at times more strongly than the CRT itself. This is the strongest other rate close to [hz].
     */
    private fun nearestRival(fit: Fit, hz: Double, used: IntArray): Double {
        val rest = fit.without(orders(hz, used))
        val rival = rest.spectrum(hz - SCROLL_HZ, hz + SCROLL_HZ)
            .filter { abs(it.hz - hz) > MIN_SCROLL_HZ }
            .maxBy { it.power }
        return rest.refine(rival.hz, used)
    }

    private class Peak(val hz: Double, val power: Double)

    private class Fit(private val t: DoubleArray, y: Array<DoubleArray>) {
        val frames = t.size
        private val blocks = (frames + BLOCK_FRAMES / 2) / BLOCK_FRAMES
        /** Without the slow changes from moving content. The fitted waves lose the same part. */
        private val y = y.map { it.copyOf().also(::removeBlockMeans) }
        val total = this.y.sumOf { row -> row.sumOf { it * it } }

        private val slow by lazy { spectrum(LOW_MIN_HZ, LOW_MAX_HZ) }
        private val fast by lazy { spectrum(MIN_HZ - 2 * GRID_HZ, MAX_HZ + 2 * GRID_HZ) }
        /** Dimmed lamps and flat screens can flicker up here. All rows see those alike, so a few rows will do. */
        private val beyond by lazy { spectrum(MAX_HZ, BEYOND_MAX_HZ, 2 * GRID_HZ, BEYOND_ROWS) }

        private fun blockStart(b: Int) = (b.toLong() * frames / blocks).toInt()

        private fun removeBlockMeans(x: DoubleArray) {
            for (b in 0 until blocks) {
                val from = blockStart(b)
                val to = blockStart(b + 1)
                var sum = 0.0
                for (i in from until to) sum += x[i]
                val mean = sum / (to - from)
                for (i in from until to) x[i] -= mean
            }
        }

        fun peaks(): List<Peak> {
            val p = fast
            return (1 until p.size - 1)
                .filter { p[it].power >= p[it - 1].power && p[it].power > p[it + 1].power }
                .map { p[it] }
                .sortedByDescending { it.power }
                .take(MAX_PEAKS)
        }

        fun strongest(allowed: (Double) -> Boolean): Peak? =
            (slow.asSequence() + fast.asSequence() + beyond.asSequence()).filter { allowed(it.hz) }.maxByOrNull { it.power }

        /** Mains lamps flicker at 100 or 120 Hz in a soft wave, while a CRT's short flash is rich in harmonics. */
        fun isLamp(peak: Peak): Boolean {
            if (LAMP_HZ.none { abs(it - peak.hz) <= LAMP_WIDTH_HZ } || peak.power < MIN_LAMP_SHARE * total) return false
            return linePower(peak.hz) > LAMP_PURITY * explained(orders(peak.hz, LAMP_ORDERS))
        }

        fun linePower(hz: Double) = explained(doubleArrayOf(hz))

        /** Narrows down one rate, adding the harmonics as it gets close enough for them to be in step. */
        fun refine(hz: Double, used: IntArray): Double {
            var best = search(hz, 0.03) { linePower(it) }
            best = search(best, 0.012) { explained(orders(it, used.copyOf(2))) }
            return search(best, 0.005) { explained(orders(it, used)) }
        }

        private fun search(center: Double, width: Double, power: (Double) -> Double): Double {
            var low = center - width
            var high = center + width
            var a = high - GOLDEN * (high - low)
            var b = low + GOLDEN * (high - low)
            var pa = power(a)
            var pb = power(b)
            while (high - low > 1e-4) {
                if (pa > pb) {
                    high = b
                    b = a
                    pb = pa
                    a = high - GOLDEN * (high - low)
                    pa = power(a)
                } else {
                    low = a
                    a = b
                    pa = pb
                    b = low + GOLDEN * (high - low)
                    pb = power(b)
                }
            }
            return (low + high) / 2
        }

        /** Fitted power of a single wave at each rate, stepping all the waves along instead of calling sin and cos. */
        fun spectrum(fromHz: Double, toHz: Double, stepHz: Double = GRID_HZ, maxRows: Int = MAX_ROWS): List<Peak> {
            val every = (y.size + maxRows - 1) / maxRows
            val used = y.filterIndexed { i, _ -> i % every == 0 }
            val scale = y.size.toDouble() / used.size
            val c = DoubleArray(frames) { cos(2 * PI * fromHz * t[it]) }
            val s = DoubleArray(frames) { sin(2 * PI * fromHz * t[it]) }
            val stepC = DoubleArray(frames) { cos(2 * PI * stepHz * t[it]) }
            val stepS = DoubleArray(frames) { sin(2 * PI * stepHz * t[it]) }
            return List(((toHz - fromHz) / stepHz).toInt() + 1) { step ->
                var cc = RIDGE * frames
                var ss = cc
                var cs = 0.0
                for (b in 0 until blocks) {
                    val from = blockStart(b)
                    val to = blockStart(b + 1)
                    var sumC = 0.0
                    var sumS = 0.0
                    for (i in from until to) {
                        sumC += c[i]
                        sumS += s[i]
                        cc += c[i] * c[i]
                        ss += s[i] * s[i]
                        cs += c[i] * s[i]
                    }
                    cc -= sumC * sumC / (to - from)
                    ss -= sumS * sumS / (to - from)
                    cs -= sumC * sumS / (to - from)
                }
                val det = cc * ss - cs * cs
                var power = 0.0
                for (row in used) {
                    var yc = 0.0
                    var ys = 0.0
                    for (i in row.indices) {
                        yc += row[i] * c[i]
                        ys += row[i] * s[i]
                    }
                    power += (yc * yc * ss - 2 * yc * ys * cs + ys * ys * cc) / det
                }
                for (i in c.indices) {
                    val next = c[i] * stepC[i] - s[i] * stepS[i]
                    s[i] = s[i] * stepC[i] + c[i] * stepS[i]
                    c[i] = next
                }
                Peak(fromHz + step * stepHz, power * scale)
            }
        }

        private fun waves(rates: DoubleArray): Array<DoubleArray> = Array(rates.size * 2) { k ->
            val w = 2 * PI * rates[k / 2]
            DoubleArray(frames) { if (k % 2 == 0) cos(w * t[it]) else sin(w * t[it]) }.also(::removeBlockMeans)
        }

        /** Lower triangular Cholesky factor of the waves' products with each other. */
        private fun factor(waves: Array<DoubleArray>): Array<DoubleArray> {
            val l = Array(waves.size) { DoubleArray(it + 1) }
            for (i in waves.indices) {
                for (j in 0..i) {
                    var sum = dot(waves[i], waves[j])
                    if (i == j) sum += RIDGE * frames
                    for (k in 0 until j) sum -= l[i][k] * l[j][k]
                    l[i][j] = if (i == j) sqrt(max(sum, 1e-9)) else sum / l[j][j]
                }
            }
            return l
        }

        private fun forward(l: Array<DoubleArray>, waves: Array<DoubleArray>, row: DoubleArray): DoubleArray {
            val z = DoubleArray(waves.size)
            for (i in z.indices) {
                var sum = dot(waves[i], row)
                for (k in 0 until i) sum -= l[i][k] * z[k]
                z[i] = sum / l[i][i]
            }
            return z
        }

        /** How much of [total] waves at these rates explain together. */
        fun explained(rates: DoubleArray): Double {
            val waves = waves(rates)
            val l = factor(waves)
            return y.sumOf { row -> forward(l, waves, row).sumOf { it * it } }
        }

        fun without(rates: DoubleArray): Fit {
            val waves = waves(rates)
            val l = factor(waves)
            return Fit(t, Array(y.size) { r ->
                val z = forward(l, waves, y[r])
                for (i in z.indices.reversed()) {
                    for (k in i + 1 until z.size) z[i] -= l[k][i] * z[k]
                    z[i] /= l[i][i]
                }
                DoubleArray(frames) { n -> y[r][n] - z.indices.sumOf { z[it] * waves[it][n] } }
            })
        }

        private fun dot(a: DoubleArray, b: DoubleArray): Double {
            var sum = 0.0
            for (i in a.indices) sum += a[i] * b[i]
            return sum
        }
    }

    companion object {
        const val MIN_HZ = 45.0
        const val MAX_HZ = 130.0

        /**
         * No two of these frame lengths are near a simple ratio, so a wrong rate that fits one step fits
         * no other. Every rate from 45 to 130 Hz also moves visibly between frames in most of the steps.
         */
        val STEPS: List<DetectStep> =
            listOf(33_600_000L, 37_600_000L, 40_600_000L, 44_300_000L, 47_600_000L)
                .map { DetectStep(exposureNs = 2_000_000L, frameDurationNs = it, lengthNs = 2_000_000_000L) }

        private const val MIN_FRAMES = 90
        private const val MIN_SPAN_NS = 5_000_000_000L
        private const val MAX_ROWS = 32
        private const val MIN_VARIANCE = 1e-3

        private const val BLOCK_FRAMES = 16
        private const val GRID_HZ = 0.025
        private const val LOW_MIN_HZ = 0.5
        private const val LOW_MAX_HZ = 21.0
        private const val MAX_PEAKS = 8
        private const val BEYOND_MAX_HZ = 3000.0
        private const val BEYOND_ROWS = 8

        /** Which multiples of a rate are fitted with it. */
        private val ALL_ORDERS = intArrayOf(1, 2, 3, 4, 5, 6)
        private val HALF_ORDERS = intArrayOf(1, 2, 3)
        private val ODD_ORDERS = intArrayOf(1, 3, 5)
        private val SHARP_ORDERS = intArrayOf(2, 3, 4, 5)
        private val LAMP_ORDERS = intArrayOf(1, 2, 3)

        private const val RIDGE = 1e-3
        private const val GOLDEN = 0.6180339887498949

        private const val MIN_ODD_SHARE = 0.2
        private const val NO_ROOM_FOR_OTHERS = 0.75
        private const val RELATED_HZ = 0.6
        private const val SCROLL_HZ = 2.5
        private const val MIN_SCROLL_HZ = 0.2
        private const val MIN_RIVAL = 0.4

        private val LAMP_HZ = doubleArrayOf(100.0, 120.0)
        private const val LAMP_WIDTH_HZ = 0.25
        private const val LAMP_PURITY = 0.9
        private const val MIN_LAMP_SHARE = 0.05

        private const val MIN_FRAME_LENGTHS = 3
        private const val MIN_STEP_FRAMES = 20
        private const val SAME_FRAME_LENGTH = 0.0005
        private const val UNRELIABLE = 0.2

        private fun orders(hz: Double, used: IntArray) = DoubleArray(used.size) { hz * used[it] }

        private fun distanceToMultiple(x: Double, of: Double) = abs(x - (x / of).roundToInt() * of)

        private fun ramp(x: Double, zero: Double, one: Double) = min(1.0, max(0.0, (x - zero) / (one - zero)))

        private fun decimate(luma: FloatArray): FloatArray {
            if (luma.size <= MAX_ROWS) return luma.copyOf()
            return FloatArray(MAX_ROWS) { i ->
                val from = i * luma.size / MAX_ROWS
                val to = (i + 1) * luma.size / MAX_ROWS
                var sum = 0f
                for (k in from until to) sum += luma[k]
                sum / (to - from)
            }
        }
    }
}
