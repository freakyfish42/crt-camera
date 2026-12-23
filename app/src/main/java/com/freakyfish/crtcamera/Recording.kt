package com.freakyfish.crtcamera

import android.content.ContentValues
import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.Surface
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** One silent test video, written straight to Movies/CRT Camera. */
class Recording(context: Context, fps: Double, orientationDegrees: Int) {
    private val resolver = context.contentResolver
    private val uri: Uri
    private val file: ParcelFileDescriptor
    private val recorder: MediaRecorder

    val surface: Surface

    init {
        val name = "CRT_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CRT Camera")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create the video file")
        var opened: ParcelFileDescriptor? = null
        val newRecorder = createRecorder(context)
        try {
            opened = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Could not open the video file")
            newRecorder.apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.HEVC)
                setVideoSize(CameraController.VIDEO_WIDTH, CameraController.VIDEO_HEIGHT)
                setVideoFrameRate(fps.roundToInt())
                setVideoEncodingBitRate(BIT_RATE)
                setOrientationHint(orientationDegrees)
                setOutputFile(opened.fileDescriptor)
                prepare()
            }
        } catch (e: Exception) {
            newRecorder.release()
            opened?.close()
            resolver.delete(uri, null, null)
            throw e
        }
        file = opened
        recorder = newRecorder
        surface = newRecorder.surface
    }

    fun start() = recorder.start()

    /** Closes the file. Returns false, and removes it, when there is nothing worth keeping. */
    fun finish(keep: Boolean): Boolean {
        val saved = keep && try {
            recorder.stop()
            true
        } catch (_: RuntimeException) {
            false // MediaRecorder throws when no frame arrived before the stop.
        }
        recorder.release()
        file.close()
        if (saved) {
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } else {
            resolver.delete(uri, null, null)
        }
        return saved
    }

    @Suppress("DEPRECATION")
    private fun createRecorder(context: Context): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()

    private companion object {
        const val BIT_RATE = 50_000_000
    }
}
