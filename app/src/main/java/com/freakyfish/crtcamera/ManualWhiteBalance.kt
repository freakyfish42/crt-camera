package com.freakyfish.crtcamera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.Build
import android.util.Rational
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/** Sets the white balance by the color temperature of the light that should come out white. */
class ManualWhiteBalance private constructor(
    /** Color temperatures in kelvin. */
    val range: IntRange,
    /** Null when the camera takes a color temperature itself. */
    private val sensor: SensorColors?,
) {
    /** For the report. */
    val method: String = if (sensor == null) "color temperature" else "gains and matrix"

    /**
     * Higher [kelvin] makes the picture warmer. Turns the automatic white balance off, which only
     * works while CONTROL_MODE is AUTO, as it is in the templates. [tint] is how much greener than daylight
     * the light is.
     */
    fun apply(request: CaptureRequest.Builder, kelvin: Int, tint: Int) {
        val wanted = kelvin.coerceIn(range)
        request.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
        if (sensor != null) {
            val correction = sensor.correction(wanted.toDouble(), whiteXy(wanted.toDouble(), tint))
            val (red, green, blue) = correction.gains.map { it.toFloat() }
            request.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            request.set(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(red, green, green, blue))
            request.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, ColorSpaceTransform(toRationals(correction.transform)))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            request.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_CCT)
            request.set(CaptureRequest.COLOR_CORRECTION_COLOR_TEMPERATURE, wanted)
            // Left out, the camera would pick a tint of its own.
            request.set(CaptureRequest.COLOR_CORRECTION_COLOR_TINT, (daylightTint(wanted.toDouble()) + tint).coerceIn(-50, 50))
        }
    }

    companion object {
        private val MATRIX_RANGE = 2500..10_000

        /** The bluest white that CRTs are commonly set to. */
        private const val CRT_WHITE = 9300

        /**
         * Null when the camera can't do it. Android leaves the calibration out as long as the app
         * has no camera permission, so ask again once it has.
         */
        fun of(characteristics: CameraCharacteristics): ManualWhiteBalance? {
            val awbModes = characteristics[CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES]
            if (awbModes?.contains(CameraMetadata.CONTROL_AWB_MODE_OFF) != true) return null
            val direct = temperatureRange(characteristics)
            // Cameras may stop at 6500 K, which is too low for many CRTs.
            if (direct != null && direct.last >= CRT_WHITE) return ManualWhiteBalance(direct, null)
            val sensor = sensorColors(characteristics)
            return when {
                sensor != null -> ManualWhiteBalance(MATRIX_RANGE, sensor)
                direct != null -> ManualWhiteBalance(direct, null)
                else -> null
            }
        }

        private fun temperatureRange(characteristics: CameraCharacteristics): IntRange? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
            val modes = characteristics[CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES]
            if (modes?.contains(CameraMetadata.COLOR_CORRECTION_MODE_CCT) != true) return null
            return characteristics[CameraCharacteristics.COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE]
                ?.let { it.lower..it.upper }
        }

        private fun sensorColors(characteristics: CameraCharacteristics): SensorColors? {
            val capabilities = characteristics[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
            if (capabilities?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING) != true) {
                return null
            }
            val first = SensorCalibration.of(
                characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1],
                characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1]?.toDoubles(),
                characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1]?.toDoubles(),
                characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX1]?.toDoubles(),
            ) ?: return null
            val second = SensorCalibration.of(
                characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]?.toInt(),
                characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2]?.toDoubles(),
                characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2]?.toDoubles(),
                characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX2]?.toDoubles(),
            )
            return SensorColors.of(first, second, MATRIX_RANGE)
        }

        private fun ColorSpaceTransform.toDoubles() =
            DoubleArray(9) { getElement(it % 3, it / 3).toDouble() }

        private fun toRationals(matrix: DoubleArray): Array<Rational> =
            wholeParts(matrix, RATIONAL_PARTS).map { Rational(it, RATIONAL_PARTS) }.toTypedArray()

        private const val RATIONAL_PARTS = 10_000
    }
}

// All 3x3 matrices below are row by row.

/** What the maker measured under one kind of light. */
internal class SensorCalibration(
    val kelvin: Double,
    /** From XYZ to a typical camera of this model, without adapting the white. */
    val color: DoubleArray,
    /** From the typical camera to this one. */
    val unit: DoubleArray,
    /** From the typical camera, already white balanced, to XYZ with a D50 white. */
    val forward: DoubleArray,
) {
    companion object {
        /** Null when something is missing. */
        fun of(illuminant: Int?, color: DoubleArray?, unit: DoubleArray?, forward: DoubleArray?): SensorCalibration? {
            if (illuminant == null || color == null || forward == null) return null
            return SensorCalibration(illuminantKelvin(illuminant) ?: return null, color, unit ?: IDENTITY, forward)
        }
    }
}

/** [gains] for red, green and blue come first, then [transform] makes linear sRGB from the result. */
internal class ColorCorrection(val gains: DoubleArray, val transform: DoubleArray)

/** Works out color corrections the way the DNG specification does, in "Mapping Camera Color Space to CIE XYZ Space". */
internal class SensorColors private constructor(private val low: SensorCalibration, private val high: SensorCalibration) {
    /** [white] is the light's CIE x and y. */
    fun correction(kelvin: Double, white: Pair<Double, Double> = whiteXy(kelvin)): ColorCorrection {
        val unit = between(low.unit, high.unit, kelvin)
        val neutral = unit * between(low.color, high.color, kelvin) on xyz(white)
        val brightest = neutral.max()
        val gains = DoubleArray(3) { brightest / neutral[it] }

        val toTypical = inverse(unit) ?: IDENTITY
        val typicalNeutral = toTypical on neutral
        val toXyz = between(low.forward, high.forward, kelvin) * diagonal(DoubleArray(3) { 1 / typicalNeutral[it] })
        val transform = SRGB_FROM_XYZ_D50 * toXyz * toTypical * diagonal(neutral)
        // Rounded calibration values leave white slightly off.
        for (row in 0..2) {
            val sum = transform[row * 3] + transform[row * 3 + 1] + transform[row * 3 + 2]
            for (column in 0..2) transform[row * 3 + column] /= sum
        }
        return ColorCorrection(gains, transform)
    }

    private fun between(a: DoubleArray, b: DoubleArray, kelvin: Double): DoubleArray {
        if (low.kelvin == high.kelvin) return a
        val share = ((1 / kelvin - 1 / low.kelvin) / (1 / high.kelvin - 1 / low.kelvin)).coerceIn(0.0, 1.0)
        return DoubleArray(9) { a[it] + share * (b[it] - a[it]) }
    }

    /** Whether the results over [range] are what a real camera could need. */
    private fun makesSense(range: IntRange): Boolean {
        for (c in listOf(low, high)) {
            if (inverse(c.color) == null || inverse(c.unit) == null || inverse(c.forward) == null) return false
            val white = c.forward on doubleArrayOf(1.0, 1.0, 1.0)
            if (white.indices.any { abs(white[it] / D50[it] - 1) > 0.1 }) return false
        }
        return (range step 500).all { kelvin ->
            val correction = correction(kelvin.toDouble())
            correction.gains.all { it in 1.0..8.0 } && correction.transform.all { abs(it) < 5 }
        }
    }

    companion object {
        /** Null when the calibration is nonsense. */
        fun of(first: SensorCalibration, second: SensorCalibration?, range: IntRange): SensorColors? {
            val (low, high) = listOf(first, second ?: first).sortedBy { it.kelvin }
            return SensorColors(low, high).takeIf { it.makesSense(range) }
        }
    }
}

/** The numbers are those of EXIF light sources. */
internal fun illuminantKelvin(illuminant: Int): Double? = when (illuminant) {
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2850.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN -> 3200.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_WHITE_FLUORESCENT -> 3450.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLUORESCENT,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT -> 4150.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5000.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAY_WHITE_FLUORESCENT -> 5050.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_B,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FINE_WEATHER,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLASH -> 5500.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT_FLUORESCENT -> 6400.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_C,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_CLOUDY_WEATHER -> 6500.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75,
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_SHADE -> 7500.0
    else -> null
}

/**
 * The white of a light in CIE x and y. Lamps glow like a black body, while screens are set to
 * daylight whites such as D65, which are a little greener. The two meet between 4000 and 5000 K.
 */
internal fun whiteXy(kelvin: Double): Pair<Double, Double> {
    val daylight = ((1 / 4000.0 - 1 / kelvin) / (1 / 4000.0 - 1 / 5000.0)).coerceIn(0.0, 1.0)
    val (x1, y1) = blackBodyXy(kelvin.coerceAtMost(5000.0))
    val (x2, y2) = daylightXy(kelvin.coerceAtLeast(4000.0))
    return Pair(x1 + daylight * (x2 - x1), y1 + daylight * (y2 - y1))
}

/**
 * How far daylight, which screens aim for, lies on the green side of a glowing black body, in the unit of
 * COLOR_CORRECTION_COLOR_TINT: 50 is 0.01 in the CIE 1960 diagram.
 */
internal fun daylightTint(kelvin: Double): Int {
    fun uv(xy: Pair<Double, Double>) = (-2 * xy.first + 12 * xy.second + 3).let { Pair(4 * xy.first / it, 6 * xy.second / it) }
    val (u, v) = uv(whiteXy(kelvin))
    val nearest = (-100..100).minOf { step ->
        val (u0, v0) = uv(blackBodyXy(kelvin * (1 + step / 1000.0)))
        hypot(u - u0, v - v0)
    }
    return (nearest / 0.01 * 50).roundToInt().coerceIn(0, 50)
}

/** The daylight white, moved to the green side by [tint], or to the pink side when that is negative. */
internal fun whiteXy(kelvin: Double, tint: Int): Pair<Double, Double> {
    if (tint == 0) return whiteXy(kelvin)
    fun uv(k: Double) = whiteXy(k).let { (x, y) -> (-2 * x + 12 * y + 3).let { Pair(4 * x / it, 6 * y / it) } }
    val (u, v) = uv(kelvin)
    val (u1, v1) = uv(kelvin * 0.99)
    val (u2, v2) = uv(kelvin * 1.01)
    // At a right angle to the line of whites, towards green.
    val step = tint / 50.0 * 0.01 / hypot(u1 - u2, v1 - v2)
    val greenU = u - (v1 - v2) * step
    val greenV = v + (u1 - u2) * step
    val sum = 2 * greenU - 8 * greenV + 4
    return Pair(3 * greenU / sum, 2 * greenV / sum)
}

/** The approximation of Kim et al., for 1667 K and more. */
private fun blackBodyXy(kelvin: Double): Pair<Double, Double> {
    val t = 1000 / kelvin
    val x = if (kelvin <= 4000) {
        -0.2661239 * t.pow(3) - 0.2343589 * t.pow(2) + 0.8776956 * t + 0.179910
    } else {
        -3.0258469 * t.pow(3) + 2.1070379 * t.pow(2) + 0.2226347 * t + 0.240390
    }
    val y = when {
        kelvin <= 2222 -> -1.1063814 * x.pow(3) - 1.34811020 * x.pow(2) + 2.18555832 * x - 0.20219683
        kelvin <= 4000 -> -0.9549476 * x.pow(3) - 1.37418593 * x.pow(2) + 2.09137015 * x - 0.16748867
        else -> 3.0817580 * x.pow(3) - 5.87338670 * x.pow(2) + 3.75112997 * x - 0.37001483
    }
    return Pair(x, y)
}

/** The CIE daylight formula, for 4000 to 25000 K. */
private fun daylightXy(kelvin: Double): Pair<Double, Double> {
    val t = 1000 / kelvin
    val x = if (kelvin <= 7000) {
        -4.6070 * t.pow(3) + 2.9678 * t.pow(2) + 0.09911 * t + 0.244063
    } else {
        -2.0064 * t.pow(3) + 1.9018 * t.pow(2) + 0.24748 * t + 0.237040
    }
    return Pair(x, -3 * x * x + 2.870 * x - 0.275)
}

private fun xyz(xy: Pair<Double, Double>): DoubleArray {
    val (x, y) = xy
    return doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
}

/** Rounds to fractions with [parts] as the denominator, so that rows that add up to 1 still do exactly. */
internal fun wholeParts(matrix: DoubleArray, parts: Int): IntArray {
    val rounded = IntArray(9) { (matrix[it] * parts).roundToInt() }
    for (row in 0..2) {
        rounded[row * 4] += parts - (rounded[row * 3] + rounded[row * 3 + 1] + rounded[row * 3 + 2])
    }
    return rounded
}

private val IDENTITY = diagonal(doubleArrayOf(1.0, 1.0, 1.0))
private val D50 = doubleArrayOf(0.9642, 1.0, 0.8249)

/** Includes the Bradford adaptation from D50 to the D65 of sRGB. */
private val SRGB_FROM_XYZ_D50 = doubleArrayOf(
    3.1338561, -1.6168667, -0.4906146,
    -0.9787684, 1.9161415, 0.0334540,
    0.0719453, -0.2289914, 1.4052427,
)

private fun diagonal(v: DoubleArray) = DoubleArray(9) { if (it % 4 == 0) v[it / 4] else 0.0 }

private operator fun DoubleArray.times(other: DoubleArray) = DoubleArray(9) { i ->
    (0..2).sumOf { this[i / 3 * 3 + it] * other[it * 3 + i % 3] }
}

private infix fun DoubleArray.on(v: DoubleArray) = DoubleArray(3) { row ->
    (0..2).sumOf { this[row * 3 + it] * v[it] }
}

/** Null when there is none, also for values that are not numbers. */
private fun inverse(m: DoubleArray): DoubleArray? {
    fun minor(a: Int, b: Int, c: Int, d: Int) = m[a] * m[d] - m[b] * m[c]
    val adjugate = doubleArrayOf(
        minor(4, 5, 7, 8), -minor(1, 2, 7, 8), minor(1, 2, 4, 5),
        -minor(3, 5, 6, 8), minor(0, 2, 6, 8), -minor(0, 2, 3, 5),
        minor(3, 4, 6, 7), -minor(0, 1, 6, 7), minor(0, 1, 3, 4),
    )
    val determinant = m[0] * adjugate[0] + m[1] * adjugate[3] + m[2] * adjugate[6]
    if (!determinant.isFinite() || abs(determinant) < 1e-4) return null
    return DoubleArray(9) { adjugate[it] / determinant }
}
