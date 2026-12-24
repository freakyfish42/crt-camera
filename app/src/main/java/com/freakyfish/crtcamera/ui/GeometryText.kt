package com.freakyfish.crtcamera.ui

import android.content.Context
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.geometry.Advice
import com.freakyfish.crtcamera.geometry.CrtModel
import com.freakyfish.crtcamera.geometry.Fault
import com.freakyfish.crtcamera.geometry.GeometryResult
import com.freakyfish.crtcamera.geometry.Trend
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Puts the geometry check's findings into words. */
internal class GeometryText(private val context: Context) {
    private class Words(val name: Int, val plus: Int, val minus: Int, val control: Int)

    private fun words(fault: Fault) = when (fault) {
        Fault.TILT -> Words(R.string.fault_tilt, R.string.tilt_plus, R.string.tilt_minus, R.string.control_tilt)
        Fault.PARALLELOGRAM -> Words(R.string.fault_parallelogram, R.string.parallelogram_plus, R.string.parallelogram_minus, R.string.control_parallelogram)
        Fault.TRAPEZOID -> Words(R.string.fault_trapezoid, R.string.trapezoid_plus, R.string.trapezoid_minus, R.string.control_trapezoid)
        Fault.SIDE_PINCUSHION -> Words(R.string.fault_side_pin, R.string.side_pin_plus, R.string.side_pin_minus, R.string.control_side_pin)
        Fault.SIDE_BOW -> Words(R.string.fault_side_bow, R.string.side_bow_plus, R.string.side_bow_minus, R.string.control_side_bow)
        Fault.UPPER_CORNERS -> Words(R.string.fault_upper_corners, R.string.upper_corners_plus, R.string.upper_corners_minus, R.string.control_upper_corners)
        Fault.LOWER_CORNERS -> Words(R.string.fault_lower_corners, R.string.lower_corners_plus, R.string.lower_corners_minus, R.string.control_lower_corners)
        Fault.S_SHAPE -> Words(R.string.fault_s_shape, R.string.s_shape_plus, R.string.s_shape_minus, R.string.control_s_shape)
        Fault.TOP_PINCUSHION -> Words(R.string.fault_top_pin, R.string.top_pin_plus, R.string.top_pin_minus, R.string.control_top_pin)
        Fault.TOP_BOW -> Words(R.string.fault_top_bow, R.string.top_bow_plus, R.string.top_bow_minus, R.string.control_top_bow)
        Fault.SIDE_LINEARITY -> Words(R.string.fault_side_linearity, R.string.side_linearity_plus, R.string.side_linearity_minus, R.string.control_side_linearity)
        Fault.MIDDLE_WIDTH -> Words(R.string.fault_middle_width, R.string.middle_width_plus, R.string.middle_width_minus, R.string.control_middle_width)
        Fault.TOP_LINEARITY -> Words(R.string.fault_top_linearity, R.string.top_linearity_plus, R.string.top_linearity_minus, R.string.control_top_linearity)
        Fault.MIDDLE_HEIGHT -> Words(R.string.fault_middle_height, R.string.middle_height_plus, R.string.middle_height_minus, R.string.control_middle_height)
    }

    fun name(fault: Fault): String = context.getString(words(fault).name)

    fun amount(fault: Fault, value: Double): String =
        String.format(Locale.US, if (fault.degrees) "%.1f°" else "%.1f %%", abs(value))

    fun headline(advice: Advice, model: CrtModel): String = when (advice) {
        is Advice.Adjust -> {
            val control = model.controls[advice.fault] ?: context.getString(words(advice.fault).control)
            context.getString(R.string.advice_change, control)
        }
        Advice.GoodEnough -> context.getString(R.string.advice_good)
        Advice.OnlySkipped -> context.getString(R.string.advice_skipped)
        is Advice.AsGoodAsItGets -> context.getString(R.string.advice_stuck)
    }

    fun details(advice: Advice, model: CrtModel, result: GeometryResult): String = when (advice) {
        is Advice.Adjust -> listOfNotNull(
            seen(advice),
            step(advice),
            model.unsure[advice.fault]?.let { context.getString(R.string.advice_unsure, it) },
        ).joinToString(" ")
        Advice.GoodEnough ->
            if (result.isGood) context.getString(R.string.advice_good_all) else context.getString(R.string.advice_good_rest)
        Advice.OnlySkipped -> context.getString(R.string.advice_skipped_rest)
        is Advice.AsGoodAsItGets ->
            context.getString(R.string.advice_stuck_at, name(advice.fault), amount(advice.fault, advice.best))
    }

    private fun seen(advice: Advice.Adjust): String {
        val words = words(advice.fault)
        return context.getString(if (advice.amount > 0) words.plus else words.minus, amount(advice.fault, advice.amount))
    }

    private fun step(advice: Advice.Adjust): String {
        val before = advice.before?.let { amount(advice.fault, it) }
        val share = advice.nextStep?.let { abs(it * 100).roundToInt() / 10 * 10 }
        return when (advice.trend) {
            Trend.FIRST -> context.getString(R.string.trend_first)
            Trend.SAME -> context.getString(R.string.trend_same)
            Trend.BETTER ->
                if (share == null || share > 300) context.getString(R.string.trend_better_far, before)
                else context.getString(R.string.trend_better, before, share.coerceAtLeast(10))
            Trend.WORSE -> context.getString(R.string.trend_worse, before)
            Trend.TOO_FAR -> context.getString(R.string.trend_too_far, (share ?: 50).coerceIn(10, 100))
        }
    }

    /** Only a hint, as not every pattern has square cells. */
    fun cells(result: GeometryResult, model: CrtModel): String? {
        val percent = abs(result.cellShape).roundToInt()
        if (percent < 2) return null
        val hint = context.getString(if (result.cellShape > 0) R.string.cells_wide else R.string.cells_tall, percent)
        return if (model.width == null) hint else hint + " " + context.getString(R.string.cells_controls, model.width, model.height)
    }
}
