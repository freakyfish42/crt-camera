package com.freakyfish.crtcamera.sync

import java.util.Random
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BandHoldTest {
    private fun wrap(x: Double) = x - floor(x + 0.5)

    /** A camera that applies a new frame length some frames later and only in whole sensor lines. */
    private class Camera(
        val hold: BandHold,
        val trueHz: Double,
        var plan: FramePlan,
        val delayFrames: IntRange = 3..10,
        val lineNs: Double = 10_300.0,
        val jitterNs: Double = 3_000.0,
        val dropShare: Double = 0.01,
        seed: Long = 1,
    ) {
        val random = Random(seed)
        var t = 700_000.123e9
        val startNs = t
        private val pending = ArrayDeque<Pair<Int, Long>>()
        private var frame = 0
        val corrections = ArrayList<Long>()
        val seconds get() = (t - startNs) / 1e9

        /** Where the band really is. */
        val band get() = (t * trueHz / 1e9).let { it - floor(it) }

        fun step() {
            if (random.nextDouble() >= dropShare) {
                hold.onFrame((t + random.nextGaussian() * jitterNs).roundToLong(), plan)
                val correction = hold.nextCorrectionNs(plan)
                if (correction != 0L) {
                    corrections += correction
                    val delay = delayFrames.first + random.nextInt(delayFrames.last - delayFrames.first + 1)
                    pending.addLast(frame + delay to correction)
                }
            }
            frame++
            var extra = 0L
            while (pending.isNotEmpty() && pending.first().first <= frame) extra += pending.removeFirst().second
            val length = maxOf(plan.frameDurationNs + extra, plan.exposureNs)
            t += (length / lineNs).roundToLong() * lineNs
        }

        fun run(seconds: Double, each: () -> Unit = {}) {
            val end = t + seconds * 1e9
            while (t < end) {
                step()
                each()
            }
        }
    }

    private fun plan(hz: Double, fps: Int) = FramePlanner.plan(hz, fps, 60.0, 10_000L, 1_000_000_000L)

    @Test
    fun holdsTheBandStill() {
        for (hz in listOf(47.95, 50.0, 54.7, 59.94, 60.0988, 70.09, 100.0)) {
            val camera = Camera(BandHold(hz), hz, FramePlanner.plan(hz, 25, 30.0, 10_000L, 1_000_000_000L))
            camera.run(1.0)
            val parked = camera.band
            var worst = 0.0
            camera.run(120.0) { worst = maxOf(worst, abs(wrap(camera.band - parked))) }
            println("hold $hz: worst %.4f screens, %d corrections in 2 min".format(worst, camera.corrections.size))
            assertTrue("$hz moved $worst", worst < 0.03)
        }
    }

    @Test
    fun withoutHoldingTheSameCameraDrifts() {
        val camera = Camera(BandHold(59.94).apply { enabled = false }, 59.94, plan(59.94, 30))
        val parked = camera.band
        var worst = 0.0
        camera.run(120.0) { worst = maxOf(worst, abs(wrap(camera.band - parked))) }
        assertTrue(camera.corrections.isEmpty())
        assertTrue(worst > 0.4)
    }

    @Test
    fun movesTheBandWhereAsked() {
        for (delta in listOf(0.3, -0.3, 0.45)) {
            val camera = Camera(BandHold(50.0), 50.0, plan(50.0, 25))
            camera.run(1.0)
            val before = camera.band
            camera.hold.moveBand(delta, camera.t.toLong())
            assertEquals(-delta * BandHold.BAND_DOWN_SIGN, camera.hold.phaseError, 0.02)
            camera.run(4.0)
            assertEquals(0.0, wrap(camera.band - before - delta * BandHold.BAND_DOWN_SIGN), 0.02)
            assertEquals(50.0, camera.hold.refreshHz, 0.0)
            assertTrue(camera.corrections.all { abs(it) <= BandHold.MAX_STEP / 50.0 * 1e9 + 1 })
        }
    }

    @Test
    fun waitsForACorrectionToArrive() {
        val hold = BandHold(50.0)
        val plan = plan(50.0, 25)
        var t = 5_000_000_000L
        fun frame(extra: Long = 0): Long {
            t += plan.frameDurationNs + extra
            hold.onFrame(t, plan)
            return hold.nextCorrectionNs(plan)
        }
        repeat(10) { assertEquals(0L, frame()) }
        hold.moveBand(0.1, t)
        val first = hold.nextCorrectionNs(plan)
        assertEquals(2_000_000.0 * BandHold.BAND_DOWN_SIGN, first.toDouble(), 1_000.0)
        repeat(9) { assertEquals(0L, frame()) }
        assertEquals(0L, frame(first))
        repeat(30) { assertEquals(0L, frame()) }
        // One that never arrives is sent again.
        hold.moveBand(0.1, t)
        assertNotEquals(0L, hold.nextCorrectionNs(plan))
        val again = (1..30).firstOrNull { frame() != 0L }
        assertTrue("$again", again != null && again in 15..20)
    }

    @Test
    fun onlyLengthensWhenFramesCannotBeShorter() {
        for (line in listOf(10_300.0, 9_970.0)) {
            val camera = Camera(BandHold(59.94), 59.94, plan(59.94, 60), lineNs = line)
            camera.run(1.0)
            val parked = camera.band
            var worst = 0.0
            camera.run(120.0) { worst = maxOf(worst, abs(wrap(camera.band - parked))) }
            println("60 fps, line $line: worst %.3f screens, %d corrections in 2 min".format(worst, camera.corrections.size))
            assertTrue(camera.corrections.isNotEmpty() && camera.corrections.all { it > 0 })
            assertTrue("moved $worst", worst < 0.2)
        }
    }

    @Test
    fun learnsTheRateFromRepeatedNudges() {
        for (wrong in listOf(0.01, -0.01, 0.03)) {
            val trueHz = 59.94
            val camera = Camera(BandHold(trueHz + wrong), trueHz, plan(trueHz + wrong, 30))
            camera.run(1.0)
            val wanted = camera.band
            val random = Random(8)
            var lastNudge = -10.0
            var nudges = 0
            var lateWorst = 0.0
            camera.run(600.0) {
                val off = wrap(camera.band - wanted)
                // A person who reacts when it bothers them and doesn't hit the spot exactly.
                if (abs(off) > 0.08 && camera.seconds - lastNudge > 4) {
                    val delta = -off * BandHold.BAND_DOWN_SIGN * (1 + random.nextGaussian() * 0.15)
                    repeat(5) { camera.hold.moveBand(delta / 5, camera.t.toLong() + it * 50_000_000L) }
                    lastNudge = camera.seconds
                    nudges++
                }
                if (camera.seconds > 400) lateWorst = maxOf(lateWorst, abs(off))
            }
            println("off by $wrong: $nudges nudges, left %.4f Hz, late worst %.3f".format(camera.hold.refreshHz - trueHz, lateWorst))
            assertEquals(trueHz, camera.hold.refreshHz, 0.003)
            assertTrue("$nudges", nudges <= 14)
        }
    }

    @Test
    fun aimingAroundDoesNotChangeTheRate() {
        val hold = BandHold(50.0)
        val plan = plan(50.0, 25)
        for (i in 1L..10) hold.onFrame(i * 40_000_000, plan)
        val second = 1_000_000_000L
        for ((at, delta) in listOf(1 to 0.2, 4 to 0.1, 7 to 0.02, 12 to -0.03, 30 to 0.01, 34 to 0.2, 60 to 0.01, 90 to 0.2)) {
            hold.moveBand(delta, at * second)
        }
        assertEquals(50.0, hold.refreshHz, 0.0)
    }

    @Test
    fun switchingOnParksTheBandWhereItIs() {
        val camera = Camera(BandHold(50.0), 50.0, plan(50.0, 25))
        camera.run(1.0)
        camera.hold.enabled = false
        camera.run(60.0)
        assertTrue(camera.corrections.size < 5)
        camera.hold.enabled = true
        val there = camera.band
        camera.run(5.0)
        assertEquals(there, camera.band, 0.03)
    }

    @Test
    fun newRateStartsOver() {
        val hold = BandHold(50.0)
        hold.setRefreshHz(60.0)
        assertEquals(60.0, hold.refreshHz, 0.0)
        assertEquals(0.0, hold.phaseError, 0.0)
        assertEquals(0L, hold.nextCorrectionNs(plan(60.0, 30)))
    }
}
