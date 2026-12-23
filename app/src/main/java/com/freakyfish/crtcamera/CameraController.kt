package com.freakyfish.crtcamera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface

data class CameraSettings(
    val refreshHz: Double = 50.0,
    val frameRate: FrameRate = FrameRate.MATCH,
    val iso: Int = 200,
    val sync: Boolean = true,
    val lock: Boolean = false,
    /** Goes up on every change, and tags each frame with the settings it was taken with. */
    val run: Int = 0,
)

/** What the phone's main back camera says it can do. */
class CameraInfo(val id: String, characteristics: CameraCharacteristics) {
    val exposureRange: Range<Long> =
        characteristics[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE] ?: Range(100_000L, 100_000_000L)
    val isoRange: Range<Int> =
        characteristics[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE] ?: Range(100, 1600)
    val sensorOrientation: Int = characteristics[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90
    val fpsRanges: List<Range<Int>> =
        characteristics[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty().toList()
    val maxFrameDurationNs: Long? = characteristics[CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION]
    val hardwareLevel: String = when (characteristics[CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL]) {
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "unknown"
    }
    val manualSensor: Boolean = characteristics[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
        ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
}

/**
 * Runs the camera with a hand-set shutter. All camera work and every callback happen on one
 * background thread, so the fields below need no locking.
 */
class CameraController(
    context: Context,
    private val onResult: (CaptureResult) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)

    val info: CameraInfo? = manager.cameraIdList
        .map { it to manager.getCameraCharacteristics(it) }
        .firstOrNull { (_, c) -> c[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_BACK }
        ?.let { (id, c) -> CameraInfo(id, c) }

    private var settings = CameraSettings()
    private var wanted = false
    private var opening = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var recording: Recording? = null
    private var recorderStarted = false
    private var lastFocusDistance: Float? = null
    private var lockedFocusDistance: Float? = null

    fun open(texture: SurfaceTexture) = handler.post {
        wanted = true
        if (previewTexture !== texture) {
            previewSurface?.release()
            texture.setDefaultBufferSize(VIDEO_WIDTH, VIDEO_HEIGHT)
            previewTexture = texture
            previewSurface = Surface(texture)
        }
        openDevice()
    }

    /** Stops everything; [onClosed] runs on the camera thread and says whether a video was saved. */
    fun close(onClosed: (saved: Boolean) -> Unit) = handler.post {
        wanted = false
        val saved = finishRecording()
        closeDevice()
        onClosed(saved)
    }

    fun release() {
        handler.post {
            wanted = false
            finishRecording()
            closeDevice()
            previewSurface?.release()
            previewSurface = null
        }
        thread.quitSafely()
    }

    fun apply(new: CameraSettings) = handler.post {
        val fpsRangeChanged = fpsRange(new) != fpsRange(settings)
        if (new.lock && !settings.lock) lockedFocusDistance = lastFocusDistance
        settings = new
        // The frame rate range is fixed when a session starts, so changing it needs a new session.
        if (fpsRangeChanged && recording == null) startSession() else sendRequest()
    }

    /** Switches to [new] settings in the same step, so their run holds only recorded frames. */
    fun startRecording(new: Recording, newSettings: CameraSettings) = handler.post {
        if (device == null || recording != null) {
            new.finish(keep = false)
            onError("The camera is not ready to record")
            return@post
        }
        settings = newSettings
        recording = new
        recorderStarted = false
        startSession()
    }

    fun stopRecording(onStopped: (saved: Boolean) -> Unit) = handler.post {
        val saved = finishRecording()
        startSession()
        onStopped(saved)
    }

    @SuppressLint("MissingPermission") // MainActivity asks for the permission before it calls open.
    private fun openDevice() {
        val id = info?.id ?: return onError("No back camera found")
        if (device != null || opening) return
        opening = true
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    if (!wanted) return camera.close()
                    device = camera
                    startSession()
                }

                override fun onDisconnected(camera: CameraDevice) = lost(camera, "Another app took the camera")

                override fun onError(camera: CameraDevice, error: Int) = lost(camera, "Camera error $error")

                private fun lost(camera: CameraDevice, message: String) {
                    opening = false
                    if (device === camera) {
                        finishRecording()
                        closeDevice()
                    } else {
                        camera.close()
                    }
                    onError(message)
                }
            }, handler)
        } catch (e: Exception) {
            opening = false
            onError("Could not open the camera: ${e.message}")
        }
    }

    private fun closeDevice() {
        session = null
        device?.close()
        device = null
    }

    private fun finishRecording(): Boolean {
        val current = recording ?: return false
        recording = null
        try {
            session?.stopRepeating()
        } catch (_: Exception) {
            // The camera is already gone; the file can still be finished.
        }
        return current.finish(keep = recorderStarted)
    }

    private fun startSession() {
        val camera = device ?: return
        val preview = previewSurface ?: return
        session = null
        previewTexture?.setDefaultBufferSize(VIDEO_WIDTH, VIDEO_HEIGHT)
        val outputs = listOfNotNull(preview, recording?.surface).map { OutputConfiguration(it) }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(newSession: CameraCaptureSession) {
                if (device !== camera) return
                session = newSession
                sendRequest()
                val current = recording ?: return
                try {
                    current.start()
                    recorderStarted = true
                } catch (e: Exception) {
                    recording = null
                    current.finish(keep = false)
                    onError("Could not start recording: ${e.message}")
                    startSession()
                }
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) {
                val wasRecording = recording != null
                finishRecording()
                onError("The camera refused this setup")
                if (wasRecording) startSession()
            }
        }
        try {
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR, outputs, { handler.post(it) }, callback,
            )
            config.sessionParameters = buildRequest(camera)
            camera.createCaptureSession(config)
        } catch (e: Exception) {
            onError("Could not start the camera: ${e.message}")
        }
    }

    private fun sendRequest() {
        val camera = device ?: return
        val current = session ?: return
        try {
            current.setRepeatingRequest(buildRequest(camera), captureCallback, handler)
        } catch (e: Exception) {
            onError("The camera refused these settings: ${e.message}")
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            result[CaptureResult.LENS_FOCUS_DISTANCE]?.let { lastFocusDistance = it }
            onResult(result)
        }
    }

    private fun buildRequest(camera: CameraDevice): CaptureRequest {
        val s = settings
        return camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            setTag(s.run)
            previewSurface?.let { addTarget(it) }
            recording?.let { addTarget(it.surface) }
            fpsRange(s)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            val limits = info
            if (s.sync && limits != null) {
                val shutter = shutterRequest(s, limits)
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter.exposureNs)
                set(CaptureRequest.SENSOR_FRAME_DURATION, shutter.frameDurationNs)
                set(CaptureRequest.SENSOR_SENSITIVITY, s.iso)
            } else {
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            }
            set(CaptureRequest.CONTROL_AWB_LOCK, s.lock)
            val focus = lockedFocusDistance
            if (s.lock && focus != null) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
            } else {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
        }.build()
    }

    /** The narrowest supported range that reaches the wanted rate, which steers the sensor mode. */
    private fun fpsRange(s: CameraSettings): Range<Int>? {
        val fps = s.frameRate.fps?.toInt() ?: 30
        return info?.fpsRanges
            ?.filter { it.upper >= fps }
            ?.minWithOrNull(compareBy({ it.upper }, { -it.lower }))
    }

    companion object {
        const val VIDEO_WIDTH = 1920
        const val VIDEO_HEIGHT = 1080

        fun shutterRequest(s: CameraSettings, info: CameraInfo): ShutterRequest =
            Timing.request(s.refreshHz, s.frameRate, info.exposureRange.lower, info.exposureRange.upper)
    }
}
