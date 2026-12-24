package com.freakyfish.crtcamera.sync

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sign

/**
 * Keeps the leftover band parked by now and then making one camera frame a little longer or shorter.
 *
 * The band's place on the screen follows the phase frac(refreshHz * t) of the frame start.
 * Phases and errors are in screen heights. Safe to call from several threads.
 */
class BandHold(refreshHz: Double) {
    /** The current rate, including what was learned from [moveBand]. */
    @get:Synchronized
    var refreshHz = refreshHz
        private set

    @get:Synchronized
    @set:Synchronized
    var enabled = true
        set(value) {
            // Park the band where it is now, not where it was when holding was last on.
            if (value && !field) {
                clearSamples()
                target = null
            }
            field = value
        }

    /** How far the band is from where it should be, -0.5 to 0.5 screens. 0 until a few frames are in. */
    @get:Synchronized
    val phaseError: Double
        get() = target?.let { wrap(smoothedPhase() - it) } ?: 0.0

    private var target: Double? = null

    // Added up frame by frame, so that a trim changes only what comes after it. Computing
    // refreshHz * timestamp instead would throw the phase off by thousands of turns on each trim.
    private var phase = 0.0
    private var lastNs: Long? = null
    private val samples = DoubleArray(SMOOTH_FRAMES)
    private var sampleCount = 0

    private var pendingTurns = 0.0
    private var phaseAtIssue = 0.0
    private var framesSinceIssue = 0
    private var framesMoved = 0
    private var lastHopNs: Long? = null
    private var lastPlan: FramePlan? = null

    private val moves = ArrayList<Move>()

    private class Move(val startNs: Long, var endNs: Long, var screens: Double)

    @Synchronized
    fun setRefreshHz(hz: Double) {
        refreshHz = hz
        phase = 0.0
        lastNs = null
        target = null
        lastHopNs = null
        moves.clear()
        clearSamples()
    }

    @Synchronized
    fun onFrame(timestampNs: Long, plan: FramePlan) {
        val last = lastNs
        if (last != null && timestampNs <= last) return
        if (last != null) phase += (timestampNs - last) / 1e9 * refreshHz
        lastNs = timestampNs
        if (plan != lastPlan) {
            lastPlan = plan
            clearSamples()
        }

        if (pendingTurns != 0.0) {
            framesSinceIssue++
            // A hop of nearly a whole turn wraps to a small step the other way.
            val expected = wrap(pendingTurns)
            val miss = wrap(phase - phaseAtIssue - expected)
            framesMoved = if (abs(miss) <= EFFECT_MISS * abs(expected)) framesMoved + 1 else 0
            if (framesMoved < 2 && framesSinceIssue < EFFECT_TIMEOUT_FRAMES) return
            clearSamples()
        }

        samples[sampleCount % SMOOTH_FRAMES] = phase
        sampleCount++
        if (target == null && sampleCount >= SMOOTH_FRAMES) target = frac(smoothedPhase())
    }

    /**
     * Nanoseconds to add to the length of one coming frame, once; 0 for nothing to do.
     * A non-zero answer counts as sent, so the caller must apply it.
     */
    @Synchronized
    fun nextCorrectionNs(plan: FramePlan): Long {
        if (!enabled || target == null || pendingTurns != 0.0 || sampleCount < SMOOTH_FRAMES) return 0
        if (plan != lastPlan) return 0
        val error = phaseError
        if (abs(error) <= DEAD_ZONE) return 0

        val turns = if (plan.refreshesPerFrame > 1) {
            val room = (plan.frameDurationNs - plan.exposureNs) / 1e9 * refreshHz * MAX_SHORTEN_SHARE
            (-error).coerceIn(-min(MAX_STEP, room), MAX_STEP)
        } else if (error < 0) {
            min(-error, MAX_STEP)
        } else {
            // The frame can't get shorter, so the only way back is almost a whole turn forward.
            // One hop hides that better than a slow roll, but it costs a frame, so it is kept rare.
            if (error <= HOP_ZONE) return 0
            val now = lastNs ?: return 0
            lastHopNs?.let { if (now - it < MIN_HOP_GAP_NS) return 0 }
            lastHopNs = now
            1 - error
        }
        val correctionNs = (turns / refreshHz * 1e9).roundToLong()
        if (correctionNs == 0L) return 0
        pendingTurns = turns
        phaseAtIssue = smoothedPhase()
        framesSinceIssue = 0
        framesMoved = 0
        return correctionNs
    }

    /** Shifts where the band is parked. Positive moves it down. [atNs] may be from any steady clock. */
    @Synchronized
    fun moveBand(deltaScreens: Double, atNs: Long) {
        if (deltaScreens == 0.0) return
        val old = target ?: return
        target = frac(old + BAND_DOWN_SIGN * deltaScreens)

        val current = moves.lastOrNull()
        if (current != null && atNs - current.endNs < SAME_MOVE_GAP_NS && atNs - current.startNs < LONGEST_MOVE_NS) {
            current.endNs = max(current.endNs, atNs)
            current.screens += deltaScreens
        } else {
            // Only now is the previous drag known to be over.
            learnFromMoves()
            moves += Move(atNs, atNs, deltaScreens)
        }
    }

    /**
     * With the phase held still, a band that creeps up needs pushing down again and again. The creep
     * is the true rate minus [refreshHz]. The first move only picks a place, so it isn't counted.
     */
    private fun learnFromMoves() {
        val last = moves.lastOrNull() ?: return
        if (moves.any { sign(it.screens) != sign(last.screens) }) {
            moves.clear()
            moves += last
            return
        }
        if (moves.size < MIN_MOVES) return
        val seconds = (last.endNs - moves.first().endNs) / 1e9
        if (seconds < MIN_LEARN_SECONDS) return
        val speeds = moves.zipWithNext { a, b -> abs(b.screens) / max((b.endNs - a.endNs) / 1e9, 0.1) }
        // A real rate error creeps evenly. Uneven moves are someone looking for a place they like.
        if (speeds.max() > MAX_SPEED_SPREAD * speeds.min()) {
            moves.removeAt(0)
            return
        }
        val creep = moves.drop(1).sumOf { it.screens } / seconds
        refreshHz -= BAND_DOWN_SIGN * creep.coerceIn(-MAX_TRIM_HZ, MAX_TRIM_HZ)
        // Starting over keeps the drags just used from being counted twice.
        moves.clear()
    }

    private fun clearSamples() {
        sampleCount = 0
        pendingTurns = 0.0
        framesMoved = 0
    }

    private fun smoothedPhase(): Double {
        val n = min(sampleCount, SMOOTH_FRAMES)
        if (n == 0) return phase
        // Averages distances from the newest one, as phases on both sides of a whole turn can't be averaged.
        var sum = 0.0
        for (i in 0 until n) sum += wrap(samples[i] - phase)
        return phase + sum / n
    }

    companion object {
        /**
         * +1 if a later frame start moves the band down the CRT picture, -1 if it moves it up.
         * Later means that the beam has got further down, so it should be +1. Check on a real phone.
         */
        const val BAND_DOWN_SIGN = 1.0

        /** Errors up to this many screen heights are left alone. */
        const val DEAD_ZONE = 0.008
        /** The most one correction moves the band, except for the hop when frames can't be shortened. */
        const val MAX_STEP = 0.15

        private const val HOP_ZONE = 0.12
        private const val MIN_HOP_GAP_NS = 3_000_000_000L
        /** Sensors need a little time between the end of an exposure and the next frame. */
        private const val MAX_SHORTEN_SHARE = 0.8
        private const val SMOOTH_FRAMES = 5
        private const val EFFECT_MISS = 0.5
        private const val EFFECT_TIMEOUT_FRAMES = 15

        private const val SAME_MOVE_GAP_NS = 1_500_000_000L
        private const val LONGEST_MOVE_NS = 4_000_000_000L
        private const val MIN_MOVES = 3
        private const val MIN_LEARN_SECONDS = 8.0
        private const val MAX_SPEED_SPREAD = 4.0
        private const val MAX_TRIM_HZ = 0.2

        private fun frac(x: Double) = x - floor(x)

        private fun wrap(x: Double) = x - floor(x + 0.5)
    }
}
