package com.freakyfish.crtcamera.sync

/** What to ask the camera for so that a CRT films cleanly. */
data class FramePlan(
    /** Whole CRT refreshes from the start of one camera frame to the start of the next. */
    val refreshesPerFrame: Int,
    val exposureNs: Long,
    val frameDurationNs: Long,
)

/** One stretch of measuring, run with a short fixed shutter so the beam shows as a clear band. */
data class DetectStep(val exposureNs: Long, val frameDurationNs: Long, val lengthNs: Long)

data class Detection(
    val refreshHz: Double,
    /** 0 to 1; results below [RELIABLE] should be shown as "couldn't measure". */
    val confidence: Double,
) {
    companion object {
        const val RELIABLE = 0.5
    }
}
