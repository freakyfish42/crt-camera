package com.freakyfish.crtcamera.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGLSurface
import android.os.Handler
import java.nio.ByteBuffer

/**
 * One video from start to finished file. [prepare] and [finish] run on the worker thread in that order, each
 * once, and [release] after them; [attach], [onCameraFrame], [frameTook] and [detach] on the GL thread. [finish]
 * works after any failure, and without [detach] when the GL thread is stuck.
 */
internal class VideoRecording(
    private val context: Context,
    private val config: RecordConfig,
    private val timing: FrameTiming,
    private val worker: Handler,
    private val onSoundLevel: (Float) -> Unit,
    /** Called when the recording can't go on, with the reason. It may be called more than once, from any thread. */
    private val onFailed: (VideoRecording, String) -> Unit,
    /** Called on the worker thread, at most once, when the encoder has blocked the GL thread for good. */
    private val onStuck: (VideoRecording) -> Unit,
) {
    /** Who asked for the result. Only used on the GL thread. */
    val waiting = mutableListOf<(RecordResult) -> Unit>()

    /** Set by [finish]. Only used on the worker thread. */
    var result: RecordResult? = null
        private set

    private class Sample(val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private var file: MediaFile? = null
    private var muxer: MediaMuxer? = null
    private var encoder: VideoEncoder? = null
    private var sound: SoundRecorder? = null
    private var queue: SampleQueue<MediaFormat, Sample>? = null

    private var window: EGLSurface? = null
    private var egl: EglCore? = null

    @Volatile
    private var ended = false

    @Volatile
    private var endUs = 0L

    @Volatile
    private var frames = 0

    @Volatile
    private var lost = 0

    /** Repeats that were left out after a stall. */
    @Volatile
    private var unfilled = 0

    @Volatile
    private var slowestNs = 0L

    /** When the GL thread went into the encoder, or 0 when it isn't there. */
    @Volatile
    private var drawingSinceNs = 0L

    @Volatile
    private var encoderFailed = false

    @Volatile
    private var videoStart: SoundRecorder.VideoStart? = null

    @Volatile
    private var error: String? = null

    @Volatile
    private var warning: String? = null

    fun prepare() {
        if (ended) return
        try {
            val newFile = MediaFile.video(context)
            file = newFile
            if (newFile.isFull(SPACE_TO_START)) throw RecordingException("There is not enough free storage to record.")
            val newMuxer = MediaMuxer(newFile.file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = newMuxer
            newMuxer.setOrientationHint(config.orientationDegrees)
            // The microphone may only report to a finished queue, and the queue has to know if there is one.
            queue = SampleQueue(config.sound, MuxerSink(newMuxer))
            if (config.sound) openSound()
            val newEncoder = VideoEncoder(config, videoOutput)
            encoder = newEncoder
            if (newEncoder.codec != config.codec) {
                addWarning("This phone can't use ${config.codec.label} here, so the video is in ${newEncoder.codec.label}.")
            }
        } catch (e: RecordingException) {
            throw e
        } catch (e: Exception) {
            throw RecordingException("The video could not be started: ${e.message}", e)
        }
        worker.postDelayed(watch, 1000)
    }

    private fun openSound() {
        try {
            sound = SoundRecorder(context, config.microphone, soundOutput)
        } catch (_: SecurityException) {
            addWarning("The microphone is not allowed, so this video has no sound.")
            queue?.leaveOutSound()
        } catch (_: Exception) {
            addWarning("The microphone could not be used, so this video has no sound.")
            queue?.leaveOutSound()
        }
    }

    val attached: Boolean get() = window != null

    /** From here on, camera frames are recorded. */
    fun attach(egl: EglCore) {
        this.egl = egl
        window = egl.createWindow(checkNotNull(encoder).surface, waitForRoom = true)
    }

    /** [lostBefore] is the number of camera frames lost since the last one. */
    fun onCameraFrame(timestampNs: Long, boottime: Boolean, lostBefore: Int, renderer: FrameRenderer) {
        val window = window ?: return
        val egl = egl ?: return
        if (ended) return
        if (videoStart != null) lost += lostBefore
        val indexes = timing.onFrame(timestampNs)
        if (indexes.isEmpty()) return
        if (videoStart == null) {
            videoStart = SoundRecorder.VideoStart(timestampNs - timing.presentationTimeUs(indexes.first) * 1000, boottime)
        }
        val filled = limitRepeats(indexes)
        unfilled += filled.first - indexes.first
        try {
            drawingSinceNs = System.nanoTime()
            egl.makeCurrent(window)
            for (index in filled) {
                drawingSinceNs = System.nanoTime()
                renderer.draw(TextureMatrix.IDENTITY, Viewport(0, 0, config.width, config.height))
                egl.setPresentationTime(window, timing.presentationTimeUs(index) * 1000)
                if (!egl.swap(window)) return onFailed(this, ENCODER_STOPPED)
                if (ended) return
                frames++
                endUs = timing.presentationTimeUs(index + 1)
            }
        } finally {
            drawingSinceNs = 0
        }
    }

    /** Tells how long all work on a camera frame took. */
    fun frameTook(ns: Long) {
        if (videoStart != null) slowestNs = maxOf(slowestNs, ns)
    }

    /** Ends the recording. [reason] is null when someone asked for it. */
    fun detach(reason: String?) {
        if (error == null) error = reason
        ended = true
        window?.let { egl?.destroy(it) }
        window = null
        egl = null
    }

    fun finish(): RecordResult = save().also { result = it }

    /** Frees the encoder. This is apart from [finish] because it can hang with a broken encoder. */
    fun release() {
        encoder?.release()
    }

    private fun save(): RecordResult {
        worker.removeCallbacks(watch)
        queue?.setSoundEnd(endUs)
        sound?.requestStop()
        if (frames > 0 && !encoderFailed) encoder?.finish()
        sound?.awaitEnd()
        encoder?.stopOutput()
        val saved = close()
        val count = queue?.videoSamples ?: 0
        var name: String? = null
        try {
            if (saved) name = file?.publish() else file?.delete()
        } catch (e: MediaFile.HiddenException) {
            name = e.fileName
            error = listOfNotNull(error, e.message).joinToString(" ")
        } catch (e: Exception) {
            if (error == null) error = "The video could not be saved: ${e.message}"
        }
        if (name == null && error == null) error = "The video was stopped before the first frame, so nothing was saved."
        if (sound != null && queue?.soundLeftOut == true) {
            addWarning("The microphone gave nothing, so this video has no sound.")
        }
        return if (name == null) {
            RecordResult(null, error = error)
        } else {
            RecordResult(
                name, count, timing.repeated - unfilled, timing.skipped, error, warning, lost, slowestNs / 1e6,
            )
        }
    }

    /** Completes the file. Returns whether it holds a playable video. */
    private fun close(): Boolean {
        val muxer = muxer ?: return false
        try {
            queue?.leaveOutSound()
        } catch (e: Exception) {
            if (error == null) error = "The end of the video could not be saved: ${e.message}"
        }
        // What was written before a failure can still make a good file, so closing it is always tried.
        var complete = queue?.started == true
        try {
            if (complete) muxer.stop()
        } catch (e: IllegalStateException) {
            complete = false
            if (error == null) error = "The video could not be saved: ${e.message}"
        }
        try {
            muxer.release()
        } catch (_: IllegalStateException) {
            // It stops once more while releasing, which fails after a failed stop.
        }
        return complete
    }

    /** Looks every second for a full storage and a stuck encoder. */
    private val watch = object : Runnable {
        override fun run() {
            if (ended) return
            val since = drawingSinceNs
            if (since != 0L && System.nanoTime() - since > STUCK_NS) {
                error = ENCODER_STOPPED
                // Nothing more is asked of the encoder.
                encoderFailed = true
                ended = true
                return onStuck(this@VideoRecording)
            }
            if (file?.isFull(SPACE_TO_CLOSE) == true) return onFailed(this@VideoRecording, STORAGE_FULL)
            worker.postDelayed(this, 1000)
        }
    }

    private fun MediaFile.isFull(needed: Long) = freeBytes()?.let { it < needed } == true

    @Synchronized
    private fun addWarning(text: String) {
        warning = listOfNotNull(warning, text).joinToString(" ")
    }

    private fun writeFailed(): String = if (file?.isFull(SPACE_TO_CLOSE) == true) STORAGE_FULL else ENCODER_STOPPED

    private val videoOutput = object : VideoEncoder.Output {
        override fun onVideoFormat(format: MediaFormat) {
            queue?.format(Track.VIDEO, format)
        }

        override fun onVideo(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            queue?.sample(Track.VIDEO, info.presentationTimeUs, Sample(data, info), ::copy)
        }

        override fun onVideoFailed(error: Exception) {
            encoderFailed = true
            onFailed(this@VideoRecording, writeFailed())
        }
    }

    private val soundOutput = object : SoundRecorder.Output {
        override val videoStart get() = this@VideoRecording.videoStart

        override fun onSoundFormat(format: MediaFormat) {
            queue?.format(Track.SOUND, format)
        }

        override fun onSound(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            try {
                queue?.sample(Track.SOUND, info.presentationTimeUs, Sample(data, info), ::copy)
            } catch (_: IllegalStateException) {
                // The file itself failed, so the video can't go on either.
                onFailed(this@VideoRecording, writeFailed())
            }
        }

        override fun onSoundLevel(level: Float) {
            if (!ended) onSoundLevel.invoke(level)
        }

        override fun onSoundFailed() {
            if (queue?.started == true) addWarning("The microphone stopped, so the sound ends early.")
            try {
                // This can write the video that was waiting for the sound.
                queue?.leaveOutSound()
            } catch (_: RuntimeException) {
                onFailed(this@VideoRecording, writeFailed())
            }
        }
    }

    private fun copy(sample: Sample): Sample {
        val data = ByteBuffer.allocateDirect(sample.info.size)
        data.put(sample.data.duplicate().apply {
            position(sample.info.offset).limit(sample.info.offset + sample.info.size)
        })
        val info = MediaCodec.BufferInfo().apply {
            set(0, sample.info.size, sample.info.presentationTimeUs, sample.info.flags)
        }
        return Sample(data, info)
    }

    private class MuxerSink(private val muxer: MediaMuxer) : SampleQueue.Sink<MediaFormat, Sample> {
        private val tracks = mutableMapOf<Track, Int>()
        private val info = MediaCodec.BufferInfo()

        override fun start(formats: Map<Track, MediaFormat>) {
            for (track in Track.entries) formats[track]?.let { tracks[track] = muxer.addTrack(it) }
            muxer.start()
        }

        override fun write(track: Track, timeUs: Long, sample: Sample) {
            // The encoder still needs its own info, with the mark for the end of the stream.
            val flags = sample.info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME
            info.set(sample.info.offset, sample.info.size, timeUs, flags)
            muxer.writeSampleData(tracks.getValue(track), sample.data, info)
        }
    }

    private companion object {
        const val STUCK_NS = 3_000_000_000L
        const val SPACE_TO_START = 200_000_000L

        /** Leaves room for what is on its way and for the index at the end, without which no player opens the file. */
        const val SPACE_TO_CLOSE = 80_000_000L
        const val STORAGE_FULL = "The phone's storage is full, so the recording stopped."
        const val ENCODER_STOPPED = "The video encoder stopped working, so the recording ended early."
    }
}

/** Each repeat waits for the encoder, so catching up after a long stall would cause the next one. */
private const val MAX_REPEATS = 5

/**
 * The output frames to really write out of [indexes]. The newest ones are kept, because that is when the camera
 * frame was taken; players show the frame before the gap until then.
 */
internal fun limitRepeats(indexes: IntRange): IntRange = maxOf(indexes.first, indexes.last - MAX_REPEATS)..indexes.last
