package com.freakyfish.crtcamera.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.freakyfish.crtcamera.Look
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Takes the camera's frames and draws them, with the look, on the preview, into videos and into photos.
 *
 * Every method can be called from any thread. Callbacks come on the GL thread or a worker thread, and must not
 * wait for the main thread, because [setPreview] makes the main thread wait for the GL thread.
 */
class VideoPipeline(
    private val context: Context,
    private val timing: (fps: Int) -> FrameTiming,
    private val listener: Listener,
) {
    interface Listener {
        /** The camera has to send its frames to [surface], which stays the same until [release]. */
        fun onInputReady(surface: Surface)

        /** Loudness while recording, from 0 for silence to 1. */
        fun onSoundLevel(level: Float)

        /** Mean brightness of the camera picture before the look, 0 to 1, about once a second. */
        fun onFrameLuma(mean: Float)

        /**
         * A recording ended without [stopRecording], because it failed or because of [release]. The result names
         * the video when there was something to save.
         */
        fun onRecordingFailed(result: RecordResult)
        fun onError(message: String)
    }

    /** Whether the camera's SENSOR_INFO_TIMESTAMP_SOURCE is REALTIME. */
    @Volatile
    var timestampsAreBoottime: Boolean = true

    private val glThread = HandlerThread("video GL", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val gl = Handler(glThread.looper)

    /** Opens and closes files and encoders, which takes too long for the GL thread. */
    private val workerThread = HandlerThread("video files").apply { start() }
    private val worker = Handler(workerThread.looper)

    /** Calls of [stopRecording] that the GL thread has not got to yet. Guarded by itself. */
    private val stops = mutableListOf<(RecordResult) -> Unit>()

    // Everything below is only used on the GL thread.
    private var egl: EglCore? = null
    private var renderer: FrameRenderer? = null
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private var width = 0
    private var height = 0

    /** Where the preview should be. [preview] is null as long as drawing there fails. */
    private var previewTexture: SurfaceTexture? = null
    private var preview: EGLSurface? = null
    private var previewFailures = 0

    /** Camera frames to wait before the next try. */
    private var previewWait = 0
    private var previewWidth = 0
    private var previewHeight = 0
    private var peaking = false

    private var recording: VideoRecording? = null

    /** Recordings that have ended but are still being saved. */
    private val saving = mutableListOf<VideoRecording>()

    private val matrix = FloatArray(16)
    private var lastTimestamp = 0L
    private val gaps = FrameGaps()
    private var hasFrame = false
    private var drawingFailed = false
    private var released = false

    private var lumaPicture: GlPicture? = null
    private var lumaReadback: PixelReadback? = null
    private var lumaTimestamp = 0L

    private class Photo(val picture: GlPicture, val readback: PixelReadback, val done: (Bitmap?) -> Unit)

    private val photos = mutableListOf<Photo>()

    init {
        gl.post {
            try {
                val newEgl = EglCore().also { egl = it }
                val newRenderer = FrameRenderer().also { renderer = it }
                newEgl.makeOffscreenCurrent()
                val newTexture = SurfaceTexture(newRenderer.cameraTexture)
                newTexture.setOnFrameAvailableListener({ onFrame() }, gl)
                texture = newTexture
                input = Surface(newTexture)
            } catch (e: RuntimeException) {
                listener.onError("The phone's graphics could not start: ${e.message}")
            }
        }
    }

    fun setInputSize(width: Int, height: Int) {
        gl.post {
            val input = input ?: return@post
            if (released) return@post
            if (width != this.width || height != this.height) {
                this.width = width
                this.height = height
                texture?.setDefaultBufferSize(width, height)
                renderer?.setInputSize(width, height)
            }
            listener.onInputReady(input)
        }
    }

    /** Sets where the preview goes; null takes it away. When this returns, the old surface is no longer used. */
    fun setPreview(surface: SurfaceTexture?, width: Int, height: Int) = runOnGl {
        previewWidth = width
        previewHeight = height
        previewWait = 0
        if (surface === previewTexture) return@runOnGl
        dropPreview()
        previewFailures = 0
        val egl = egl ?: return@runOnGl
        if (surface == null || released) return@runOnGl
        previewTexture = surface
        openPreview(egl)
    }

    private fun openPreview(egl: EglCore) {
        try {
            preview = egl.createWindow(previewTexture ?: return, waitForRoom = false)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Preview window", e)
            previewFailed()
        }
    }

    /** Tries again later. A recording goes on in the meantime. */
    private fun previewFailed() {
        preview?.let { egl?.destroy(it) }
        preview = null
        previewWait = PREVIEW_RETRY_FRAMES
        if (++previewFailures == 3) listener.onError("The preview can't be shown. Recording still works.")
    }

    fun setLook(look: Look) {
        gl.post { renderer?.setLook(look) }
    }

    /** Corrects the colors before the look, with a 3x3 matrix by column for linear light. Null turns that off. */
    fun setScreenMatrix(matrix: FloatArray?) {
        gl.post { renderer?.screenMatrix = matrix }
    }

    /** Marks sharp edges in green, in the preview only. */
    fun setPeaking(on: Boolean) {
        gl.post { peaking = on }
    }

    /** Starts recording as soon as the encoder is ready. A failure comes through [Listener.onRecordingFailed]. */
    fun startRecording(config: RecordConfig) {
        val accepted = gl.post {
            if (renderer == null || released) return@post listener.onRecordingFailed(RecordResult(null, error = NOT_RUNNING))
            if (recording != null) return@post listener.onError("A recording is already running.")
            val new = VideoRecording(
                context, config, timing(config.fps), worker, listener::onSoundLevel,
                onFailed = { failed, reason -> gl.post { endRecording(failed, reason) } },
                onStuck = ::endStuckRecording,
            )
            recording = new
            worker.post {
                val problem = try {
                    new.prepare()
                    null
                } catch (e: RecordingException) {
                    e.message
                }
                gl.post { attach(new, problem) }
            }
        }
        if (!accepted) listener.onRecordingFailed(RecordResult(null, error = NOT_RUNNING))
    }

    /**
     * Ends the recording and gives its result when the file is complete. When called again before that, both
     * calls get the same result.
     */
    fun stopRecording(done: (RecordResult) -> Unit) {
        synchronized(stops) { stops.add(done) }
        val accepted = gl.post {
            // Without it, endStuckRecording has answered already.
            if (!synchronized(stops) { stops.remove(done) }) return@post
            val current = recording ?: saving.lastOrNull()
                ?: return@post done(RecordResult(null, error = "Nothing was being recorded."))
            current.waiting.add(done)
            endRecording(current, null)
        }
        if (!accepted && synchronized(stops) { stops.remove(done) }) done(RecordResult(null, error = NOT_RUNNING))
    }

    /** Saves the latest frame, turned clockwise by [orientationDegrees]. Gives the file's name or an error. */
    fun takePhoto(orientationDegrees: Int, done: (fileName: String?, error: String?) -> Unit) =
        fetch(orientationDegrees, longest = Int.MAX_VALUE, plain = false) { bitmap ->
            if (bitmap == null) done(null, "The photo could not be taken.") else savePhoto(bitmap, done)
        }

    /** Gives the latest frame without the look, at most [longest] pixels long, or null. Answers on a thread that may be kept busy. */
    fun grab(orientationDegrees: Int, longest: Int, done: (Bitmap?) -> Unit) = fetch(orientationDegrees, longest, plain = true, done)

    private fun fetch(orientationDegrees: Int, longest: Int, plain: Boolean, done: (Bitmap?) -> Unit) {
        val accepted = gl.post {
            val renderer = renderer
            if (renderer == null || !hasFrame || released) return@post done(null)
            var picture: GlPicture? = null
            try {
                val sideways = Math.floorMod(orientationDegrees, 180) != 0
                val shrink = (max(width, height).toFloat() / longest).coerceAtLeast(1f)
                val w = (width / shrink).roundToInt()
                val h = (height / shrink).roundToInt()
                val new = GlPicture(if (sideways) h else w, if (sideways) w else h, precise = false)
                picture = new
                // OpenGL reads pixels from the bottom row up, a bitmap starts at the top.
                val view = TextureMatrix.multiply(TextureMatrix.clockwise(orientationDegrees), TextureMatrix.FLIP_VERTICAL)
                renderer.draw(view, Viewport(0, 0, new.width, new.height), new.framebuffer, plain = plain)
                photos.add(Photo(new, PixelReadback(new), done))
                gl.postDelayed(::fetchPhotos, 5)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Photo", e)
                picture?.delete()
                done(null)
            }
        }
        if (!accepted) done(null)
    }

    /**
     * Closes everything. A running recording is saved first, and its result still arrives. Close the camera
     * before this, because its surface goes away.
     */
    fun release() {
        gl.post {
            if (released) return@post
            released = true
            texture?.setOnFrameAvailableListener(null)
            recording?.let { endRecording(it, null) }
            // Goes behind the recording on the worker thread, so its result is delivered before the threads end.
            worker.post {
                gl.post {
                    tearDown()
                    glThread.quitSafely()
                }
                workerThread.quitSafely()
            }
        }
    }

    private fun tearDown() {
        dropPreview()
        while (photos.isNotEmpty()) finishPhoto(photos.removeAt(0), save = false)
        input?.release()
        texture?.release()
        // The context takes its textures, programs and buffers with it.
        egl?.release()
        input = null
        texture = null
        renderer = null
        egl = null
    }

    private fun onFrame() {
        val egl = egl ?: return
        val renderer = renderer ?: return
        val texture = texture ?: return
        if (released) return
        val startNs = System.nanoTime()
        try {
            // Some surface must be current, and after losing the preview it is the offscreen one.
            texture.updateTexImage()
            val timestamp = texture.timestamp
            if (timestamp == lastTimestamp) return
            lastTimestamp = timestamp
            val lost = gaps.onFrame(timestamp, recording = recording?.attached == true)
            hasFrame = width > 0
            texture.getTransformMatrix(matrix)
            renderer.onFrame(matrix)
            val boottime = isBoottime(
                timestamp, SystemClock.elapsedRealtimeNanos(), System.nanoTime(), timestampsAreBoottime,
            )
            recording?.onCameraFrame(timestamp, boottime, lost, renderer)
            drawPreview(egl, renderer)
            measureLuma(renderer, timestamp)
            fetchPhotos()
            recording?.frameTook(System.nanoTime() - startNs)
        } catch (e: RuntimeException) {
            val current = recording
            if (!drawingFailed) Log.w(TAG, "Drawing", e)
            if (current != null) {
                endRecording(current, GRAPHICS_FAILED)
            } else if (!drawingFailed) {
                listener.onError(GRAPHICS_FAILED)
            }
            drawingFailed = true
        }
    }

    private fun drawPreview(egl: EglCore, renderer: FrameRenderer) {
        if (preview == null && previewTexture != null && --previewWait <= 0) openPreview(egl)
        val window = preview ?: return
        try {
            egl.makeCurrent(window)
        } catch (_: IllegalStateException) {
            return previewFailed()
        }
        val sideways = renderer.sideways
        val viewport = Viewport.fit(
            if (sideways) height else width, if (sideways) width else height, previewWidth, previewHeight,
        )
        renderer.draw(renderer.upright, viewport, peaking = peaking)
        if (egl.swap(window)) previewFailures = 0 else previewFailed()
    }

    private fun dropPreview() {
        preview?.let { egl?.destroy(it) }
        preview = null
        previewTexture = null
    }

    private fun measureLuma(renderer: FrameRenderer, timestamp: Long) {
        val running = lumaReadback
        if (running != null) {
            if (!running.ready) return
            lumaReadback = null
            val mean = running.read { pixels ->
                var sum = 0.0
                for (i in 0 until LUMA_SIZE * LUMA_SIZE) {
                    fun channel(offset: Int) = pixels.get(4 * i + offset).toInt() and 0xff
                    sum += 0.2126 * channel(0) + 0.7152 * channel(1) + 0.0722 * channel(2)
                }
                (sum / (LUMA_SIZE * LUMA_SIZE * 255)).toFloat()
            }
            running.delete()
            mean?.let(listener::onFrameLuma)
        } else if (timestamp - lumaTimestamp !in 0..1_000_000_000L) {
            lumaTimestamp = timestamp
            val picture = lumaPicture ?: GlPicture(LUMA_SIZE, LUMA_SIZE, precise = false).also { lumaPicture = it }
            renderer.draw(TextureMatrix.IDENTITY, Viewport(0, 0, LUMA_SIZE, LUMA_SIZE), picture.framebuffer, plain = true)
            lumaReadback = PixelReadback(picture)
        }
    }

    private fun fetchPhotos() {
        while (photos.isNotEmpty() && photos[0].readback.ready) finishPhoto(photos.removeAt(0), save = true)
        // Frames can stop coming, so this doesn't rely on the next one.
        if (photos.isNotEmpty()) {
            gl.removeCallbacksAndMessages(photos)
            gl.postDelayed(::fetchPhotos, photos, 10)
        }
    }

    private fun finishPhoto(photo: Photo, save: Boolean) {
        val bitmap = try {
            if (save) photo.readback.read { pixels ->
                Bitmap.createBitmap(photo.picture.width, photo.picture.height, Bitmap.Config.ARGB_8888)
                    .also { it.copyPixelsFromBuffer(pixels) }
            } else null
        } catch (_: RuntimeException) {
            null
        }
        photo.readback.delete()
        photo.picture.delete()
        val accepted = bitmap != null && worker.post { photo.done(bitmap) }
        if (!accepted) photo.done(null)
    }

    private fun savePhoto(bitmap: Bitmap, done: (String?, String?) -> Unit) {
        var file: MediaFile? = null
        var name: String? = null
        var error: String? = null
        try {
            val new = MediaFile.photo(context)
            file = new
            FileOutputStream(new.file.fileDescriptor).let { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)) throw IOException("the storage may be full")
            }
            name = new.publish()
        } catch (e: Exception) {
            file?.delete()
            error = "The photo could not be saved: ${e.message}"
        } finally {
            bitmap.recycle()
        }
        done(name, error)
    }

    private fun attach(new: VideoRecording, problem: String?) {
        // It may have been stopped while the encoder was opening.
        if (recording !== new) return
        val egl = egl ?: return
        if (problem != null) return endRecording(new, problem)
        try {
            new.attach(egl)
            drawingFailed = false
        } catch (e: RuntimeException) {
            endRecording(new, "The video encoder could not start: ${e.message}")
        }
    }

    private fun endRecording(ending: VideoRecording, reason: String?) {
        if (recording !== ending) return
        recording = null
        saving.add(ending)
        ending.detach(reason)
        worker.post {
            val told = ending.result
            val result = told ?: ending.finish()
            gl.post {
                saving.remove(ending)
                if (ending.waiting.isNotEmpty()) {
                    ending.waiting.forEach { it(result) }
                } else if (told == null) {
                    listener.onRecordingFailed(result)
                }
            }
            if (told == null) ending.release()
        }
    }

    /**
     * Runs on the worker thread when the encoder blocks the GL thread. The result can't go through the GL thread
     * then, which may never come back.
     */
    private fun endStuckRecording(ending: VideoRecording) {
        val result = ending.finish()
        val callers = synchronized(stops) { stops.toList().also { stops.clear() } }
        if (callers.isEmpty()) listener.onRecordingFailed(result) else callers.forEach { it(result) }
        gl.post { endRecording(ending, null) }
        // This normally makes the GL thread's wait fail, and so frees it.
        ending.release()
    }

    private fun runOnGl(work: () -> Unit) {
        if (Looper.myLooper() === glThread.looper) return work()
        val finished = CountDownLatch(1)
        val accepted = gl.post {
            try {
                work()
            } finally {
                finished.countDown()
            }
        }
        // The limit is for a stuck graphics driver; hanging the main thread would only make that worse.
        if (accepted) finished.await(4, TimeUnit.SECONDS)
    }

    private companion object {
        const val NOT_RUNNING = "The camera is not running."
        const val LUMA_SIZE = 16
        const val PREVIEW_RETRY_FRAMES = 30
        const val TAG = "VideoPipeline"
        const val GRAPHICS_FAILED =
            "The phone's graphics stopped working. If the picture doesn't come back, close the app and open it again."
    }
}
