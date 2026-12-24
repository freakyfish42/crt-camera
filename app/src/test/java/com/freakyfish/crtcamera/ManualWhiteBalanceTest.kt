package com.freakyfish.crtcamera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualWhiteBalanceTest {
    private val white = doubleArrayOf(1.0, 1.0, 1.0)
    private val identity = m(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

    private fun SensorColors.picture(kelvin: Int, light: DoubleArray): DoubleArray {
        return picture(correction(kelvin.toDouble()), light)
    }

    @Test
    fun daylightIsGreenerThanABlackBody() {
        assertEquals(0, daylightTint(3000.0))
        // D65 is known to lie 0.0032 above the black body curve.
        assertEquals(16.0, daylightTint(6504.0).toDouble(), 2.0)
    }

    @Test
    fun matchesPublishedCanonExample() {
        // Canon EOS 5D Mark II with the results from the documentation of colour-hdri's dng.py.
        val forward = m(0.8924, -0.1041, 0.1760, 0.4351, 0.6621, -0.0972, 0.0505, -0.1562, 0.9308)
        val color1 = m(0.5309, -0.0229, -0.0336, -0.6241, 1.3265, 0.3337, -0.0817, 0.1215, 0.6664)
        val color2 = m(0.4716, 0.0603, -0.0830, -0.7798, 1.5474, 0.2480, -0.1496, 0.1937, 0.6651)
        val first = SensorCalibration.of(tungsten, color1, null, forward)!!
        val second = SensorCalibration.of(d65, color2, null, forward)!!
        // The order of the two lights must not matter.
        for (canon in listOf(SensorColors.of(first, second, range)!!, SensorColors.of(second, first, range)!!)) {
            val correction = canon.correction(5685.0, 0.32816244 to 0.34698169)
            val g = correction.gains
            assertArrayEquals(m(1 / 0.4130699, 1.0, 1 / 0.646465), m(g[0] / g[1], 1.0, g[2] / g[1]), 2e-3)

            val toXyz = m(2.1604087, -0.1041, 0.2722498, 1.0533324, 0.6621, -0.1503561, 0.1222553, -0.1562, 1.4398304)
            val expected = invert(SRGB_TO_XYZ_D50) * toXyz
            assertArrayEquals(expected, correction.transform * scale(m(g[0] / g[1], 1.0, g[2] / g[1])), 6e-3)

            val halfway = canon.correction(5000.0, 0.34510414 to 0.35162252).gains
            val camera = m(0.4854908, 0.0408106, -0.0714282, -0.7433278, 1.4956549, 0.2680749, -0.1336946, 0.1767874, 0.6654045)
            val neutral = camera * xyz(0.34510414, 0.35162252)
            assertEquals(neutral[1] / neutral[0], halfway[0] / halfway[1], 1e-5)
            assertEquals(neutral[1] / neutral[2], halfway[2] / halfway[1], 1e-5)
        }
    }

    @Test
    fun grayUnderTheChosenLightComesOutGray() {
        for ((kelvin, xy) in lights) {
            val picture = phone.picture(kelvin, xyz(xy.first, xy.second))
            for (value in picture) assertEquals("$kelvin K", 1.0, value / picture[1], 0.01)
        }
    }

    @Test
    fun colorsComeOutRight() {
        // Linear sRGB colors on a D65 screen.
        for (color in listOf(m(1.0, 0.0, 0.0), m(0.0, 1.0, 0.0), m(0.0, 0.0, 1.0), m(0.8, 0.4, 0.2))) {
            val picture = phone.picture(6504, SRGB_TO_XYZ_D65 * color)
            val brightness = phone.picture(6504, SRGB_TO_XYZ_D65 * white)[1]
            assertArrayEquals(color, DoubleArray(3) { picture[it] / brightness }, 0.01)
        }
    }

    @Test
    fun higherTemperatureIsWarmer() {
        val light = xyz(0.31271, 0.32902)
        val warm = phone.picture(9300, light)
        val cold = phone.picture(4000, light)
        assertTrue(warm[0] > 1.1 * warm[2])
        assertTrue(cold[2] > 1.1 * cold[0])

        val gains = (range step 50).map { phone.correction(it.toDouble()).gains }
        for ((a, b) in gains.zipWithNext()) {
            assertTrue(b[0] / b[1] > a[0] / a[1])
            assertTrue(b[2] / b[1] < a[2] / a[1])
        }
        for (g in gains) assertEquals(1.0, g.min(), 1e-12)
    }

    @Test
    fun whiteStaysWhite() {
        for (kelvin in range step 100) {
            val transform = phone.correction(kelvin.toDouble()).transform
            assertArrayEquals(white, transform * white, 1e-12)
            val parts = wholeParts(transform, 10_000)
            for (row in 0..2) assertEquals(10_000, parts[row * 3] + parts[row * 3 + 1] + parts[row * 3 + 2])
            for (i in 0..8) assertEquals(transform[i], parts[i] / 1e4, 2e-4)
        }
    }

    @Test
    fun oneLightIsEnough() {
        // The calibration of Android's emulated back camera, which sees in sRGB.
        val color = m(3209.0, -1655.0, -502.0, -1002.0, 1962.0, 34.0, 73.0, -234.0, 1438.0).map { it / 1024 }.toDoubleArray()
        val forward = m(446.0, 394.0, 146.0, 227.0, 734.0, 62.0, 14.0, 99.0, 731.0).map { it / 1024 }.toDoubleArray()
        val camera = SensorColors.of(SensorCalibration.of(23, color, identity, forward)!!, null, 4000..10_000)!!
        val correction = camera.correction(5003.0)
        assertArrayEquals(white, correction.gains, 0.03)
        assertArrayEquals(identity, correction.transform, 0.01)
    }

    @Test
    fun followsTheCieWhites() {
        for ((kelvin, xy) in lights) {
            val (x, y) = whiteXy(kelvin.toDouble())
            assertEquals("$kelvin K", xy.first, x, 0.0005)
            assertEquals("$kelvin K", xy.second, y, 0.0005)
        }
    }

    @Test
    fun turnsDownNonsense() {
        val good = phone(d65)
        fun with(color: DoubleArray = phoneColor, unit: DoubleArray = phoneUnit, forward: DoubleArray = good.forward) =
            SensorColors.of(SensorCalibration.of(d65, color, unit, forward)!!, null, range)
        assertNotNull(with())
        assertNull(with(color = DoubleArray(9)))
        assertNull(with(color = DoubleArray(9) { -phoneColor[it] }))
        assertNull(with(color = DoubleArray(9) { Double.NaN }))
        assertNull(with(unit = DoubleArray(9)))
        assertNull(with(forward = DoubleArray(9)))
        assertNull(with(forward = identity))
        assertNull(SensorColors.of(good, SensorCalibration.of(tungsten, DoubleArray(9), null, good.forward), range))
        assertNull(SensorCalibration.of(d65, null, identity, good.forward))
        assertNull(SensorCalibration.of(null, phoneColor, identity, good.forward))
        assertNull(SensorCalibration.of(0, phoneColor, identity, good.forward))
    }

    companion object {
        val BRADFORD = m(0.8951, 0.2664, -0.1614, -0.7502, 1.7135, 0.0367, 0.0389, -0.0685, 1.0296)
        val SRGB_TO_XYZ_D65 =
            m(0.4124564, 0.3575761, 0.1804375, 0.2126729, 0.7151522, 0.0721750, 0.0193339, 0.1191920, 0.9503041)
        val SRGB_TO_XYZ_D50 =
            m(0.4360747, 0.3850649, 0.1430804, 0.2225045, 0.7168786, 0.0606169, 0.0139322, 0.0971045, 0.7141733)

        fun m(vararg values: Double) = values

        fun xyz(x: Double, y: Double) = m(x / y, 1.0, (1 - x - y) / y)

        fun ratio(a: DoubleArray, b: DoubleArray) = DoubleArray(3) { a[it] / b[it] }

        fun scale(v: DoubleArray) = m(v[0], 0.0, 0.0, 0.0, v[1], 0.0, 0.0, 0.0, v[2])

        /** Matrix times a matrix or a vector. */
        operator fun DoubleArray.times(other: DoubleArray): DoubleArray {
            val columns = other.size / 3
            return DoubleArray(other.size) { i ->
                (0..2).sumOf { this[i / columns * 3 + it] * other[it * columns + i % columns] }
            }
        }

        /** Column by column with Cramer's rule. */
        fun invert(a: DoubleArray): DoubleArray {
            fun det(q: DoubleArray) = q[0] * (q[4] * q[8] - q[5] * q[7]) - q[1] * (q[3] * q[8] - q[5] * q[6]) +
                q[2] * (q[3] * q[7] - q[4] * q[6])
            return DoubleArray(9) { i ->
                det(DoubleArray(9) { if (it % 3 != i / 3) a[it] else if (it / 3 == i % 3) 1.0 else 0.0 }) / det(a)
            }
        }

        private val d65 = 21
        private val tungsten = 17
        private val range = 2500..10_000
        /** CIE values of standard lights. */
        private val lights = mapOf(
            2856 to (0.44757 to 0.40745),
            5003 to (0.34567 to 0.35850),
            6504 to (0.31271 to 0.32902),
            7504 to (0.29902 to 0.31485),
            9305 to (0.28315 to 0.29711),
        )

        /** The Sony IMX219, a phone sensor, from LibRaw. */
        private val phoneColor = m(0.5302, 0.1083, -0.0728, -0.5320, 1.4112, 0.1699, -0.0863, 0.2371, 0.5136)
        private val phoneUnit = m(1.03, 0.01, 0.0, 0.0, 1.0, 0.0, 0.0, -0.02, 0.96)

        /** A camera that sees colors exactly, so its pictures have a known right answer. */
        private fun phone(illuminant: Int): SensorCalibration {
            val (x, y) = lights.getValue(if (illuminant == tungsten) 2856 else 6504)
            val source = xyz(x, y)
            val adapt = invert(BRADFORD) * scale(ratio(BRADFORD * xyz(0.34567, 0.35850), BRADFORD * source)) * BRADFORD
            val forward = adapt * invert(phoneColor) * scale(phoneColor * source)
            return SensorCalibration.of(illuminant, phoneColor, phoneUnit, forward)!!
        }

        internal val phone = SensorColors.of(phone(tungsten), phone(d65), range)!!

        internal fun picture(correction: ColorCorrection, light: DoubleArray): DoubleArray {
            val raw = phoneUnit * phoneColor * light
            return correction.transform * DoubleArray(3) { raw[it] * correction.gains[it] }
        }
    }
}
