package com.freakyfish.crtcamera

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoireScoreTest {
    /** A gray CRT picture with colored blocks in it, and false color waves of [strength] every [period] pixels. */
    private fun score(strength: Double, period: Double, base: Int = 120): Float? {
        val random = Random(1)
        val meter = MoireScore(800)
        repeat(40) {
            meter.add(IntArray(800) { x ->
                fun color(phase: Double) = when {
                    x !in 100..700 -> 5
                    x / 60 % 4 == 0 && phase > 0 -> base / 2
                    else -> (base * (1 + strength * sin(2 * PI * (x / period + phase))) + random.nextInt(-2, 3)).toInt()
                }
                (color(0.0) shl 16) or (color(0.33) shl 8) or color(0.67)
            })
        }
        return meter.result()
    }

    @Test
    fun strongerWavesScoreHigher() {
        for (period in listOf(5.5, 25.0, 70.0)) {
            val scores = listOf(0.0, 0.05, 0.1, 0.3).map { score(it, period)!! }
            assertEquals("$period: $scores", scores.sorted(), scores)
            assertTrue("$period: $scores", scores[2] > 2 * scores[0])
        }
    }

    @Test
    fun aDarkPictureHasNoScore() = assertNull(score(0.3, 25.0, base = 10))

    @Test
    fun picksTheLeastMoireWithoutNeedlessBlur() {
        assertEquals(4.5f, MoireScore.best(mapOf(2.5f to 0.083f, 4f to 0.123f, 4.5f to 0.052f, 6f to 0.069f)))
        assertEquals(3f, MoireScore.best(mapOf(2.5f to 0.1f, 3f to 0.06f, 6f to 0.055f)))
        assertNull(MoireScore.best(emptyMap()))
    }
}
