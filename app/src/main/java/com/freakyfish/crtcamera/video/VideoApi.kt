package com.freakyfish.crtcamera.video

import android.media.AudioDeviceInfo

enum class Codec(val label: String) { HEVC("HEVC"), H264("H.264") }

data class RecordConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val codec: Codec,
    val bitRate: Int,
    /** Clockwise turn a player must apply; 0, 90, 180 or 270. */
    val orientationDegrees: Int,
    /** False when the person turned sound off or did not allow the microphone. */
    val sound: Boolean,
    val microphone: AudioDeviceInfo? = null,
)

data class RecordResult(
    /** Name of the finished video, or null when nothing was saved. */
    val fileName: String?,
    val frames: Int = 0,
    /** Output frames that repeat the one before, or camera frames left out, to hold the exact rate. */
    val repeated: Int = 0,
    val skipped: Int = 0,
    /** What went wrong. The video can still be there, holding everything up to that moment. */
    val error: String? = null,
    /** Something to mention about a video that is otherwise fine, such as missing sound. */
    val warning: String? = null,
    /** Camera frames that never got this far, because the phone was too slow for them. */
    val lost: Int = 0,
    /** The longest time spent on one camera frame. */
    val slowestFrameMs: Double = 0.0,
)

/** Decides which frames of the finished video each camera frame fills. One instance per recording. */
interface FrameTiming {
    /** Output frames to write this camera frame to: empty to skip it, several to repeat it. */
    fun onFrame(timestampNs: Long): IntRange
    fun presentationTimeUs(index: Int): Long
    val repeated: Int
    val skipped: Int
}
