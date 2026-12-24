package com.freakyfish.crtcamera.geometry

import com.freakyfish.crtcamera.R
import kotlin.math.abs
import kotlin.math.sign

/** The CRTs whose controls are known, with the names as they stand in the set's own menus. */
enum class CrtModel(
    val label: Int,
    /** How to open the menus. */
    val access: Int,
    /** Everything the set has for its geometry, also what the app can't measure. Null when unknown. */
    val everything: Int?,
    val controls: Map<Fault, String>,
    /** Controls whose effect is open to doubt, with what to try instead. */
    val unsure: Map<Fault, String> = emptyMap(),
    /** Faults that can only be helped with the back off, beside high voltage. Nobody is sent there. */
    val inside: Set<Fault> = emptySet(),
    val width: String? = null,
    val height: String? = null,
) {
    /**
     * The codes are from an owner's list for the 3-32. What they do is from B&O's guide for the Avant 32 DVD, which
     * has the same codes.
     */
    BEOVISION_3_28(
        R.string.crt_beovision, R.string.access_beovision, R.string.everything_beovision,
        mapOf(
            Fault.PARALLELOGRAM to "EW-PG",
            Fault.TRAPEZOID to "EW-TZ",
            Fault.SIDE_PINCUSHION to "EW-PA",
            Fault.SIDE_BOW to "BOW",
            Fault.UPPER_CORNERS to "EW-UC",
            Fault.LOWER_CORNERS to "EW-LC",
            Fault.TOP_LINEARITY to "V-SL",
            Fault.MIDDLE_HEIGHT to "V-PS",
        ),
        width = "H-AM", height = "V-AM",
    ),
    /** From Sony's maintenance manual, section 3-1, step 5. */
    BVM_D14H5(
        R.string.crt_bvm, R.string.access_bvm, R.string.everything_bvm,
        mapOf(
            Fault.PARALLELOGRAM to "H KEY BAL",
            Fault.TRAPEZOID to "H KEY",
            Fault.SIDE_PINCUSHION to "H PIN",
            Fault.SIDE_BOW to "H PIN BAL",
            Fault.UPPER_CORNERS to "H COR PIN",
            Fault.LOWER_CORNERS to "H COR PIN",
            Fault.S_SHAPE to "H COR S",
            Fault.TOP_LINEARITY to "V LIN BAL",
            Fault.MIDDLE_HEIGHT to "V LIN AMP",
        ),
        inside = setOf(Fault.TILT, Fault.TOP_PINCUSHION),
        width = "H SIZE", height = "V SIZE",
    ),
    /** An Olympus version of the Sony PVM-20M2MD, so from that service manual, section 5-1. */
    OEV203(
        R.string.crt_oev, R.string.access_oev, R.string.everything_oev,
        mapOf(
            Fault.PARALLELOGRAM to "V ANGLE",
            Fault.TRAPEZOID to "PIN PHASE",
            Fault.SIDE_PINCUSHION to "PIN AMP",
            Fault.SIDE_BOW to "V BOW",
            Fault.UPPER_CORNERS to "UPPER PIN AMP",
            Fault.LOWER_CORNERS to "LOWER PIN AMP",
            Fault.S_SHAPE to "LOWER V BOW",
            Fault.TOP_LINEARITY to "V LINEARITY",
        ),
        unsure = mapOf(Fault.TRAPEZOID to "UPPER PIN AMP and LOWER PIN AMP", Fault.S_SHAPE to "V ANGLE"),
        width = "H SIZE", height = "V SIZE",
    ),
    /** Any other set may have a control for anything. */
    OTHER(R.string.crt_other, R.string.access_other, null, emptyMap());

    fun canAdjust(fault: Fault) = this == OTHER || fault in controls
}

enum class Trend { FIRST, BETTER, SAME, WORSE, TOO_FAR }

sealed interface Advice {
    /** Change this one, then check again. */
    data class Adjust(val fault: Fault, val amount: Double, val before: Double?, val trend: Trend) : Advice {
        /** How far to go as a part of the last change, or null when that didn't do anything. */
        val nextStep: Double? get() = before?.takeIf { it != amount }?.let { amount / (it - amount) }
    }
    /** Everything that can be adjusted is as good as anyone can see. */
    data object GoodEnough : Advice
    /** Only what the person has skipped is left. */
    data object OnlySkipped : Advice
    /** What is left doesn't get better any more. */
    data class AsGoodAsItGets(val fault: Fault, val best: Double) : Advice
}

/**
 * Leads through the adjustment one control at a time, and makes sure that it comes to an end: a fault that has been
 * tried [TRIES] times without getting better is left alone, and there are never more than [MOST_CHECKS] checks.
 */
class Advisor(val model: CrtModel) {
    private class Record(var best: Double, var amount: Double, var tries: Int = 0)

    private val records = HashMap<Fault, Record>()
    private val done = HashSet<Fault>()
    private val givenUp = HashSet<Fault>()
    private val skipped = HashSet<Fault>()
    private var suggested: Fault? = null
    var checks = 0
        private set

    /** Leaves out the control that was suggested last, such as when it can't be found, and goes on with the same [result]. */
    fun skip(result: GeometryResult): Advice {
        suggested?.let { skipped += it }
        suggested = null
        return next(result)
    }

    fun next(result: GeometryResult): Advice {
        checks++
        val last = suggested
        var trend = Trend.FIRST
        var before: Double? = null
        if (last != null) {
            val record = records.getValue(last)
            val amount = result.amounts.getValue(last)
            before = record.amount
            trend = trend(record.amount, amount, last)
            if (abs(amount) < record.best - last.enough * NOTICEABLE) {
                record.best = abs(amount)
                record.tries = 0
            } else if (++record.tries >= TRIES) {
                givenUp += last
            }
            record.amount = amount
        }
        for (fault in Fault.entries) {
            // One that was good may drift a little while another control is turned.
            if (result.weight(fault) <= 1) done += fault else if (result.weight(fault) > AGAIN) done -= fault
        }
        val all = Fault.entries.filter { model.canAdjust(it) && it !in done }
        val left = all - skipped
        if (left.isEmpty()) {
            suggested = null
            checks = 0
            return if (all.isEmpty()) Advice.GoodEnough else Advice.OnlySkipped
        }
        val open = left.filter { it !in givenUp }
        if (open.isEmpty() || checks >= MOST_CHECKS) {
            val worst = left.maxBy(result::weight)
            suggested = null
            return Advice.AsGoodAsItGets(worst, records[worst]?.best ?: abs(result.amounts.getValue(worst)))
        }
        // Stays with one control until it is done, instead of jumping between them.
        val fault = if (last != null && last in open) last else open.filter { !it.fine }.ifEmpty { open }.maxBy(result::weight)
        val amount = result.amounts.getValue(fault)
        if (fault != last) {
            trend = Trend.FIRST
            before = null
            records.getOrPut(fault) { Record(abs(amount), amount) }.amount = amount
        }
        suggested = fault
        return Advice.Adjust(fault, amount, before, trend)
    }

    private fun trend(before: Double, now: Double, fault: Fault): Trend = when {
        sign(before) != sign(now) && abs(now) > fault.enough -> Trend.TOO_FAR
        abs(now) < abs(before) - fault.enough * NOTICEABLE -> Trend.BETTER
        abs(now) > abs(before) + fault.enough * NOTICEABLE -> Trend.WORSE
        else -> Trend.SAME
    }

    companion object {
        const val TRIES = 3
        const val MOST_CHECKS = 20
        /** Smaller changes than this part of [Fault.enough] can come from the measurement. */
        private const val NOTICEABLE = 0.25
        private const val AGAIN = 1.3
    }
}
