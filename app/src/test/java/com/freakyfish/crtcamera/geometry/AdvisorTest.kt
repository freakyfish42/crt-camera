package com.freakyfish.crtcamera.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvisorTest {
    private fun result(vararg faults: Pair<Fault, Double>) =
        GeometryResult(13, 10, Fault.entries.associateWith { faults.toMap()[it] ?: 0.0 }, 0.0, 0.0, emptyList())

    @Test
    fun stopsAtOnceWhenAllIsGood() {
        assertEquals(Advice.GoodEnough, Advisor(CrtModel.OTHER).next(result(Fault.SIDE_BOW to 0.4)))
    }

    @Test
    fun onlySuggestsWhatTheSetCanDo() {
        val bent = result(Fault.TOP_BOW to 5.0, Fault.SIDE_PINCUSHION to 1.0)
        assertEquals(Fault.SIDE_PINCUSHION, (Advisor(CrtModel.BVM_D14H5).next(bent) as Advice.Adjust).fault)
        assertEquals(Fault.TOP_BOW, (Advisor(CrtModel.OTHER).next(bent) as Advice.Adjust).fault)
        assertEquals(Advice.GoodEnough, Advisor(CrtModel.BVM_D14H5).next(result(Fault.TOP_BOW to 5.0)))
    }

    @Test
    fun followsOneControlUntilItIsDone() {
        val advisor = Advisor(CrtModel.OEV203)
        val both = Fault.TRAPEZOID to 2.0
        fun next(pin: Double) = advisor.next(result(Fault.SIDE_PINCUSHION to pin, both))
        assertEquals(Advice.Adjust(Fault.SIDE_PINCUSHION, 2.0, null, Trend.FIRST), next(2.0))
        assertEquals(Advice.Adjust(Fault.SIDE_PINCUSHION, 2.6, 2.0, Trend.WORSE), next(2.6))
        assertEquals(Advice.Adjust(Fault.SIDE_PINCUSHION, 0.9, 2.6, Trend.BETTER), next(0.9))
        assertEquals(Advice.Adjust(Fault.SIDE_PINCUSHION, -0.7, 0.9, Trend.TOO_FAR), next(-0.7))
        assertEquals(Advice.Adjust(Fault.TRAPEZOID, 2.0, null, Trend.FIRST), next(0.2))
        assertEquals(Advice.GoodEnough, advisor.next(result(Fault.SIDE_PINCUSHION to 0.6, Fault.TRAPEZOID to 0.8)))
    }

    @Test
    fun leavesCornersForLast() {
        val advice = Advisor(CrtModel.BEOVISION_3_28).next(result(Fault.UPPER_CORNERS to 4.0, Fault.TRAPEZOID to 1.5))
        assertEquals(Fault.TRAPEZOID, (advice as Advice.Adjust).fault)
    }

    @Test
    fun goesOnWithoutSkippedControls() {
        val advisor = Advisor(CrtModel.BVM_D14H5)
        val both = result(Fault.PARALLELOGRAM to 3.0, Fault.SIDE_PINCUSHION to 1.0)
        assertEquals(Fault.PARALLELOGRAM, (advisor.next(both) as Advice.Adjust).fault)
        assertEquals(Fault.SIDE_PINCUSHION, (advisor.skip(both) as Advice.Adjust).fault)
        assertEquals(Advice.OnlySkipped, advisor.next(result(Fault.PARALLELOGRAM to 3.0)))
    }

    @Test
    fun givesUpOnWhatDoesNotGetBetter() {
        val advisor = Advisor(CrtModel.BVM_D14H5)
        val stuck = result(Fault.SIDE_PINCUSHION to 1.0)
        repeat(Advisor.TRIES) { assertTrue(advisor.next(stuck) is Advice.Adjust) }
        assertEquals(Advice.AsGoodAsItGets(Fault.SIDE_PINCUSHION, 1.0), advisor.next(stuck))
    }

    @Test
    fun alwaysComesToAnEnd() {
        val advisor = Advisor(CrtModel.OTHER)
        val random = java.util.Random(3)
        var checks = 0
        while (advisor.next(result(*Fault.entries.map { it to random.nextGaussian() * 9 }.toTypedArray())) is Advice.Adjust) checks++
        assertTrue(checks < Advisor.MOST_CHECKS)
    }
}
