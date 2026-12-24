package com.freakyfish.crtcamera

import com.freakyfish.crtcamera.sync.FramePlanner
import com.freakyfish.crtcamera.video.Codec
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class StatusKind { AUTO, EXACT, SHUTTER_OFF, TOO_SLOW, ROLLING }

class StatusLine(val kind: StatusKind, val exposureMs: Double, val mismatchPercent: Double, val fps: Double)

/** A shutter this far from one refresh, in percent, leaves a band that is easy to see. */
private const val VISIBLE_MISMATCH = 0.5

/** In screens per second. The band hold keeps up with slower drifts. */
private const val FAST_DRIFT = 0.1

/** Sums up in one line whether the camera does what a clean picture needs. */
fun describe(figures: CameraFigures, meanIntervalNs: Double, outputFps: Int): StatusLine {
    val fps = 1e9 / meanIntervalNs
    val worst = listOf(figures.minExposureNs, figures.maxExposureNs)
        .maxByOrNull { abs(FramePlanner.mismatchPercent(it, figures.refreshHz)) } ?: 0L
    val mismatch = FramePlanner.mismatchPercent(worst, figures.refreshHz)
    val kind = when {
        figures.plan == null -> StatusKind.AUTO
        abs(mismatch) > VISIBLE_MISMATCH -> StatusKind.SHUTTER_OFF
        fps < outputFps * 0.98 && fps < 0.98e9 / figures.plan.frameDurationNs -> StatusKind.TOO_SLOW
        abs(meanIntervalNs * figures.refreshHz / 1e9 - figures.plan.refreshesPerFrame) * fps > FAST_DRIFT -> StatusKind.ROLLING
        else -> StatusKind.EXACT
    }
    return StatusLine(kind, worst / 1e6, mismatch, fps)
}

fun figuresText(f: CameraFigures): String {
    fun ms(ns: Long) = "%.4f".format(Locale.US, ns / 1e6)
    val got = if (f.frames == 0) "no frames" else "${ms(f.minExposureNs)} to ${ms(f.maxExposureNs)} ms"
    val off = if (f.frames == 0) "?" else "%+.3f%%".format(Locale.US, FramePlanner.mismatchPercent(f.maxExposureNs, f.refreshHz))
    val fps = f.meanIntervalNs?.let { "%.4f".format(Locale.US, 1e9 / it) } ?: "?"
    val asked = f.plan?.let { "${ms(it.exposureNs)} ms, frame ${ms(it.frameDurationNs)} ms (${it.refreshesPerFrame} refreshes)" } ?: "auto"
    return listOf(
        "Refresh ${"%.4f".format(Locale.US, f.refreshHz)} Hz",
        "Shutter asked $asked, got $got, off by $off",
        "Camera rate $fps fps, longest frame ${ms(f.longestIntervalNs)} ms, frames ${f.frames}",
        "Band error ${"%+.4f".format(Locale.US, f.bandError)} screens, corrections ${f.corrections}",
        "ISO ${f.iso ?: "?"}, sensor readout ${f.skewNs?.let(::ms) ?: "?"} ms, color gains ${f.whiteBalanceGains ?: "?"}",
        "Lens ${f.focus ?: "?"}",
    ).joinToString("\n")
}

/**
 * The frame rate in the same class as [current] (film, normal or fast) that divides [hz] best. A 50 Hz screen filmed
 * at 30 fps has to leave out frames unevenly, which looks jerky.
 */
fun bestRate(hz: Double, current: OutputRate, available: Set<OutputRate>): OutputRate {
    val group = when (current) {
        OutputRate.FPS_24 -> return current
        OutputRate.FPS_25, OutputRate.FPS_30 -> listOf(OutputRate.FPS_25, OutputRate.FPS_30)
        OutputRate.FPS_50, OutputRate.FPS_60 -> listOf(OutputRate.FPS_50, OutputRate.FPS_60)
    }
    return group.filter { it in available }.minByOrNull { abs(hz / it.fps - (hz / it.fps).roundToInt()) } ?: current
}

/** Bits per second. Scanlines are hard to compress, but much of the picture is often black. */
fun bitRate(resolution: Resolution, rate: OutputRate, codec: Codec, size: FileSize): Int {
    val base = if (resolution == Resolution.UHD) size.uhdMegabits else size.hdMegabits
    val forRate = if (rate.fps > 30) base * 1_500_000 else base * 1_000_000
    return if (codec == Codec.H264) forRate / 4 * 5 else forRate
}

/** What a minute of video takes at most, in megabytes, without sound. */
fun megabytesPerMinute(bitRate: Int): Int = (bitRate * 60.0 / 8 / 1e6).roundToInt()
