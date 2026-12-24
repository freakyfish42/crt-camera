package com.freakyfish.crtcamera.geometry

import com.freakyfish.crtcamera.R
import kotlin.math.abs
import kotlin.math.sign

/**
 * The CRTs whose controls are known. [controls] has the names as they stand in the set's own menu. A fault that isn't
 * in there can't be adjusted from the outside, so nobody is sent after it.
 */
enum class CrtModel(
    val label: Int,
    val access: Int,
    val controls: Map<Fault, String>,
    /** Controls whose names are open to doubt, with what to try instead. */
    val unsure: Map<Fault, String> = emptyMap(),
) {
    /**
     * From an owner's list for the 3-32 and B&O's service guide for the BeoVision 1. The guide says to leave the
     * vertical slope and S-correction alone, so linearity is not in here.
     */
    BEOVISION_3_28(
        R.string.crt_beovision, R.string.access_beovision,
        mapOf(
            Fault.PARALLELOGRAM to "EW-PG",
            Fault.TRAPEZOID to "EW-TZ",
            Fault.SIDE_PINCUSHION to "EW-PA",
            Fault.SIDE_BOW to "BOW",
        ),
        unsure = mapOf(Fault.PARALLELOGRAM to "EW-PA", Fault.SIDE_PINCUSHION to "EW-PG"),
    ),
    /** From Sony's operation manual. */
    BVM_D14H5(
        R.string.crt_bvm, R.string.access_bvm,
        mapOf(Fault.TRAPEZOID to "H KEY", Fault.SIDE_PINCUSHION to "H PIN"),
    ),
    /** An Olympus version of the Sony PVM-20M2MD, so from that service manual. */
    OEV203(
        R.string.crt_oev, R.string.access_oev,
        mapOf(
            Fault.PARALLELOGRAM to "V ANGLE",
            Fault.TRAPEZOID to "PIN PHASE",
            Fault.SIDE_PINCUSHION to "PIN AMP",
            Fault.SIDE_BOW to "V BOW",
            Fault.TOP_LINEARITY to "V LIN",
        ),
        unsure = mapOf(Fault.TRAPEZOID to "UPPER PIN and LOWER PIN"),
    ),
    /** Any other set may have a control for anything. */
    OTHER(R.string.crt_other, R.string.access_other, emptyMap());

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
    private var suggested: Fault? = null
    var checks = 0
        private set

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
        val left = Fault.entries.filter { model.canAdjust(it) && it !in done }
        if (left.isEmpty()) {
            suggested = null
            checks = 0
            return Advice.GoodEnough
        }
        val open = left.filter { it !in givenUp }
        if (open.isEmpty() || checks >= MOST_CHECKS) {
            val worst = left.maxBy(result::weight)
            suggested = null
            return Advice.AsGoodAsItGets(worst, records[worst]?.best ?: abs(result.amounts.getValue(worst)))
        }
        // Stays with one control until it is done, instead of jumping between them.
        val fault = if (last != null && last in open) last else open.maxBy(result::weight)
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
