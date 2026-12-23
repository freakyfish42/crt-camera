package com.freakyfish.crtcamera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import com.freakyfish.crtcamera.sync.BandHold
import com.freakyfish.crtcamera.sync.Detection
import com.freakyfish.crtcamera.sync.FramePlan
import com.freakyfish.crtcamera.sync.FramePlanner
import com.freakyfish.crtcamera.sync.RefreshDetector
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class CameraSettings(
    val sync: Boolean = true,
    val outputRate: OutputRate = OutputRate.FPS_30,
    val resolution: Resolution = Resolution.HD,
    val iso: Int = 200,
    val zoom: Float = 1f,
    val manualFocus: Boolean = false,
    /** 0 is far away, 1 is as near as the lens goes. */
    val focus: Float = 0f,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
    val kelvin: Int = 6500,
)

/** What the camera did with the current settings. */
class CameraFigures(
    val plan: FramePlan?,
    val refreshHz: Double,
    val frames: Int,
    val minExposureNs: Long,
    val maxExposureNs: Long,
    val meanIntervalNs: Double?,
    val longestIntervalNs: Long,
    val skewNs: Long?,
    val iso: Int?,
    val corrections: Int,
    val bandError: Double,
    val whiteBalanceGains: String?,
)

/**
 * Runs the camera with a hand-set shutter. All camera work and every callback happen on one
 * background thread, so the fields below need no locking.
 */
class CameraController(
    context: Context,
    private val info: CameraInfo,
    private val listener: Listener,
) {
    interface Listener {
        /** About four times a second while frames arrive. */
        fun onFigures(figures: CameraFigures)
        /** The rate was corrected after the person kept moving the band the same way. */
        fun onRefreshLearned(hz: Double)
        /** Metering is over; [iso] is null when it was broken off. */
        fun onIsoMetered(iso: Int?)
        /** Where the automatic focus stands, 0..1, when switching to manual focus. */
        fun onFocusTaken(focus: Float)
        /** [number] is the one given to [focusAt]. */
        fun onTapFocus(number: Int, sharp: Boolean)
        fun onDetectProgress(progress: Float)
        /**
         * [detection] is null when there was nothing to measure or when measuring was cancelled.
         * [frameLengthsMs] are the frame lengths the camera really used, one for each step.
         */
        fun onDetected(detection: Detection?, cancelled: Boolean, frameLengthsMs: List<Double>)
        /** The camera is closed; opening it again may help. */
        fun onCameraLost(message: String)
        fun onError(message: String)
    }

    private enum class Phase { NORMAL, METERING, DETECTING }

    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var settings = CameraSettings()
    private val hold = BandHold(50.0)
    private var plan = makePlan()

    private var target: Surface? = null
    private var opening = false
    private var released = false
    private var recording = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    /** Only the newest session counts; an older one can still report in late. */
    private var pendingSession: CameraCaptureSession.StateCallback? = null

    private var phase = Phase.NORMAL
    /** What metering leads to: measuring the refresh rate, or only setting the ISO. */
    private var detectAfterMetering = false
    /** Exposure time times ISO that the automatic exposure settled on. */
    private var meteredProduct: Double? = null
    private val meterReadings = ArrayDeque<Double>()
    private var detectStep = 0
    private var detectStartNs: Long? = null
    private val frameLengthsMs = mutableListOf<Double>()
    private var detector: RefreshDetector? = null
    private var reader: ImageReader? = null

    /** Goes up when counting starts afresh and is sent along with each request, to tell which frames to count. */
    private var run = 0
    private var sessionFpsRange: Range<Int>? = null

    /** Band moves in screens that wait to be sent while holding is off, and whether one is on its way. */
    private var looseTurns = 0.0
    private var looseFrame: CaptureRequest? = null
    private var stats = FrameStats()
    private var corrections = 0
    private var skewNs: Long? = null
    private var reportedIso: Int? = null
    private var lastFocus: Float? = null
    private var gains: String? = null

    /** Where a tap asked to focus. The lens then stays there until a zoom step or a focus mode change. */
    private var tapArea: MeteringRectangle? = null
    private var tapTrigger: CaptureRequest? = null
    /** Counts the frames since the focus search began; null when none is going on. */
    private var tapFrames: Int? = null
    private var tapNumber = 0

    /** Locking the automatic white balance before it has measured anything would keep a random color. */
    private var whiteMeasured = false
    private var whiteFrames = 0
    private var lastFiguresNs = 0L

    /** Opens the camera, or moves it over to a new [surface] or size. */
    fun open(surface: Surface) = onCamera {
        target = surface
        if (device == null) openDevice() else startSession()
    }

    fun close() = onCamera {
        target = null
        endMeasuring(cancelled = true)
        closeDevice()
    }

    fun release() = onCamera {
        target = null
        released = true
        endMeasuring(cancelled = true)
        closeDevice()
        // While the camera is still opening, the thread has to stay to receive and close it.
        if (!opening) thread.quitSafely()
    }

    fun apply(new: CameraSettings) = onCamera {
        val old = settings
        if (new.manualFocus || new.zoom != old.zoom) endTapFocus()
        settings = if (new.manualFocus && !old.manualFocus) {
            new.copy(focus = lastFocus ?: new.focus).also { listener.onFocusTaken(it.focus) }
        } else {
            new
        }
        replan()
    }

    /** [x] and [y] are parts of the upright preview's width and height. [number] tells one tap from the next. */
    fun focusAt(x: Float, y: Float, number: Int) = onCamera {
        val area = info.focusArea(x, y)
        if (area == null || settings.manualFocus || detector != null || session == null) {
            listener.onTapFocus(number, false)
            return@onCamera
        }
        tapArea = area
        tapNumber = number
        tapTrigger = null
        tapFrames = 0
        sendRepeating(countAfresh = false)
        send { camera, current ->
            val request = buildRequest(camera).apply {
                set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            }.build()
            tapTrigger = request
            current.capture(request, captureCallback, handler)
        }
    }

    /** Back to focusing by itself. */
    fun autoFocus() = onCamera {
        if (tapArea == null) return@onCamera
        endTapFocus()
        if (detector == null) sendRepeating(countAfresh = false)
    }

    private fun endTapFocus() {
        if (tapFrames != null) listener.onTapFocus(tapNumber, false)
        tapArea = null
        tapTrigger = null
        tapFrames = null
    }

    private fun followTapFocus(request: CaptureRequest, result: TotalCaptureResult) {
        val frames = tapFrames ?: return
        // Up to and including the frame that starts the search, the state can still be that of an earlier one.
        val started = tapTrigger == null
        if (request === tapTrigger) tapTrigger = null
        val state = result[CaptureResult.CONTROL_AF_STATE]
        val sharp = started && state == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED
        val done = sharp || started && state == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
        if (!done && frames < TAP_FOCUS_MAX_FRAMES) {
            tapFrames = frames + 1
            return
        }
        tapFrames = null
        listener.onTapFocus(tapNumber, sharp)
    }

    private fun followWhiteBalance(request: CaptureRequest, result: TotalCaptureResult) {
        if (whiteMeasured || request[CaptureRequest.CONTROL_AWB_MODE] != CameraMetadata.CONTROL_AWB_MODE_AUTO) return
        val state = result[CaptureResult.CONTROL_AWB_STATE]
        if (state != CameraMetadata.CONTROL_AWB_STATE_CONVERGED && ++whiteFrames < WHITE_MAX_FRAMES) return
        whiteMeasured = true
        if (settings.whiteBalance == WhiteBalance.LOCKED) sendRepeating(countAfresh = false)
    }

    private fun forgetWhiteBalance() {
        whiteMeasured = false
        whiteFrames = 0
    }

    fun setRefresh(hz: Double) = onCamera {
        hold.setRefreshHz(hz)
        replan()
    }

    fun setBandHold(on: Boolean) = onCamera { hold.enabled = on }

    fun moveBand(delta: Double, atNs: Long) = onCamera {
        if (!settings.sync || phase != Phase.NORMAL) return@onCamera
        if (!hold.enabled) {
            // Nothing holds the band, so shift it once by making a single frame longer or shorter.
            looseTurns += BandHold.BAND_DOWN_SIGN * delta
            sendLooseMove()
            return@onCamera
        }
        val before = hold.refreshHz
        hold.moveBand(delta, atNs)
        if (abs(hold.refreshHz - before) > 1e-6) {
            replan()
            listener.onRefreshLearned(hold.refreshHz)
        }
    }

    /** While recording, the figures cover the whole video and nothing may restart the session. */
    fun setRecording(on: Boolean) = onCamera {
        recording = on
        if (on) sendRepeating(countAfresh = true) else replan()
    }

    fun figures(done: (CameraFigures) -> Unit) = onCamera { done(currentFigures()) }

    /** Lets the automatic exposure look at the scene for a moment and takes the ISO from that. */
    fun meterIso() = onCamera {
        if (phase != Phase.NORMAL || session == null || recording) {
            listener.onIsoMetered(null)
            return@onCamera
        }
        startMetering(thenDetect = false)
    }

    /** Keeps the ISO as it is. [Listener.onIsoMetered] still answers, unless metering was over already. */
    fun cancelMetering() = onCamera {
        if (phase != Phase.METERING || detector != null) return@onCamera
        endMeasuring(cancelled = true)
        sendOrRestart(countAfresh = true)
    }

    fun detect() = onCamera {
        if (phase != Phase.NORMAL) endMeasuring(cancelled = true)
        if (device == null || info.analysisSize == null) {
            listener.onDetected(null, cancelled = false, emptyList())
            return@onCamera
        }
        detector = RefreshDetector()
        detectAfterMetering = true
        phase = Phase.METERING
        listener.onDetectProgress(0f)
        startSession()
    }

    fun cancelDetect() = onCamera {
        if (detector == null) return@onCamera
        endMeasuring(cancelled = true)
        startSession()
    }

    private fun onCamera(block: () -> Unit) {
        handler.post(block)
    }

    private fun makePlan() = FramePlanner.plan(
        hold.refreshHz,
        settings.outputRate.fps,
        info.maxFps(settings.resolution),
        info.exposureRange.lower,
        info.exposureRange.upper,
    )

    private fun replan() {
        val old = plan
        val new = makePlan()
        plan = if (recording) {
            // Going to another number of refreshes per frame would change the pace in the middle of the video.
            new.copy(
                refreshesPerFrame = old.refreshesPerFrame,
                frameDurationNs = (old.refreshesPerFrame * 1e9 / hold.refreshHz).roundToLong(),
            )
        } else {
            new
        }
        if (phase == Phase.NORMAL) sendOrRestart(countAfresh = !recording && plan != old)
    }

    /** The frame rate range is fixed when a session starts, so changing it needs a new session. */
    private fun sendOrRestart(countAfresh: Boolean) {
        if (!recording && wantedFpsRange() != sessionFpsRange) startSession() else sendRepeating(countAfresh)
    }

    private fun sendLooseMove() {
        if (looseFrame != null || phase != Phase.NORMAL) return
        var turns = looseTurns % 1.0
        looseTurns = 0.0
        if (abs(turns) < BandHold.DEAD_ZONE / 2) return
        // A frame that is as short as the shutter can only get longer, so go the other way round.
        if (turns < 0 && plan.refreshesPerFrame == 1) turns += 1
        looseFrame = sendOnce((turns * 1e9 / hold.refreshHz).roundToLong())
    }

    // region Device and session

    @SuppressLint("MissingPermission") // MainActivity asks for the permission before it calls open.
    private fun openDevice() {
        if (device != null || opening) return
        opening = true
        try {
            manager.openCamera(info.id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    if (target == null) camera.close()
                    if (released) thread.quitSafely()
                    if (target == null) return
                    device = camera
                    startSession()
                }

                override fun onDisconnected(camera: CameraDevice) = lost(camera, "Another app is using the camera.")

                override fun onError(camera: CameraDevice, error: Int) =
                    lost(camera, "The camera stopped working (error $error).")

                private fun lost(camera: CameraDevice, message: String) {
                    val wasOpening = opening
                    opening = false
                    camera.close()
                    if (released) thread.quitSafely()
                    if (device !== camera && !(wasOpening && target != null)) return
                    endMeasuring(cancelled = true)
                    closeDevice()
                    listener.onCameraLost(message)
                }
            }, handler)
        } catch (e: Exception) {
            opening = false
            listener.onCameraLost("Could not open the camera: ${e.message}")
        }
    }

    private fun closeDevice() {
        session = null
        looseFrame = null
        // The lens and the colors start anew the next time.
        endTapFocus()
        forgetWhiteBalance()
        device?.close()
        device = null
        reader?.close()
        reader = null
    }

    private fun startSession() {
        val camera = device ?: return
        val main = target ?: return
        session = null
        looseFrame = null
        sessionFpsRange = wantedFpsRange()
        val analysis = if (detector != null) openReader()?.surface else null
        val outputs = listOfNotNull(main, analysis).map { surface ->
            OutputConfiguration(surface).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    timestampBase = OutputConfiguration.TIMESTAMP_BASE_SENSOR
                }
            }
        }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(newSession: CameraCaptureSession) {
                if (device !== camera || pendingSession !== this) return
                session = newSession
                if (phase == Phase.METERING) startMetering(detectAfterMetering) else sendRepeating(countAfresh = true)
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) {
                if (pendingSession !== this) return
                setupFailed("The camera refused this setup.")
            }
        }
        pendingSession = callback
        try {
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, ::runOnCamera, callback)
            config.sessionParameters = buildRequest(camera).build()
            camera.createCaptureSession(config)
        } catch (e: Exception) {
            setupFailed("Could not start the camera: ${e.message}")
        }
    }

    private fun setupFailed(message: String) {
        val wasDetecting = detector != null
        endMeasuring(cancelled = false)
        if (wasDetecting) return startSession() // Without the extra pictures it may well work.
        closeDevice()
        listener.onCameraLost(message)
    }

    private fun runOnCamera(task: Runnable) {
        handler.post(task)
    }

    private fun openReader(): ImageReader? {
        reader?.close()
        val size = info.analysisSize ?: return null
        return ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4).also {
            it.setOnImageAvailableListener(::onImage, handler)
            reader = it
        }
    }

    // endregion

    // region Requests

    private fun sendRepeating(countAfresh: Boolean) {
        if (countAfresh) {
            run++
            stats = FrameStats()
            corrections = 0
        }
        send { camera, current -> current.setRepeatingRequest(buildRequest(camera).build(), captureCallback, handler) }
    }

    /** Sends one frame that is [extraNs] longer than the others. */
    private fun sendOnce(extraNs: Long): CaptureRequest? {
        corrections++
        var sent: CaptureRequest? = null
        send { camera, current ->
            val request = buildRequest(camera)
            val length = (plan.frameDurationNs + extraNs).coerceAtLeast(plan.exposureNs)
            request.set(CaptureRequest.SENSOR_FRAME_DURATION, length)
            val built = request.build()
            current.capture(built, captureCallback, handler)
            sent = built
        }
        return sent
    }

    private fun send(block: (CameraDevice, CameraCaptureSession) -> Unit) {
        val camera = device ?: return
        val current = session ?: return
        try {
            block(camera, current)
        } catch (e: Exception) {
            if (phase == Phase.METERING) endMeasuring(cancelled = false)
            listener.onError("The camera refused these settings: ${e.message}")
        }
    }

    private fun buildRequest(camera: CameraDevice): CaptureRequest.Builder {
        val s = settings
        return camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            setTag(run)
            target?.let { addTarget(it) }
            sessionFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            set(CaptureRequest.CONTROL_ZOOM_RATIO, s.zoom)
            when {
                phase == Phase.DETECTING -> {
                    val step = RefreshDetector.STEPS[detectStep]
                    reader?.let { addTarget(it.surface) }
                    // The beam lights a spot for a moment only, so a short shutter needs the ISO raised to match.
                    setShutter(step.exposureNs, step.frameDurationNs, isoFor(step.exposureNs) ?: s.iso)
                }
                phase == Phase.METERING || !s.sync ->
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                else -> setShutter(plan.exposureNs, plan.frameDurationNs, s.iso)
            }
            val manual = info.manualWhiteBalance
            if (s.whiteBalance == WhiteBalance.MANUAL && manual != null) {
                manual.apply(this, s.kelvin)
                forgetWhiteBalance()
            } else if (info.canLockWhiteBalance) {
                val hold = s.whiteBalance == WhiteBalance.LOCKED || phase == Phase.DETECTING
                set(CaptureRequest.CONTROL_AWB_LOCK, hold && whiteMeasured)
            }
            val fixedFocus = when {
                s.manualFocus -> s.focus * info.nearestFocus
                phase == Phase.DETECTING -> lastFocus?.times(info.nearestFocus)
                else -> null
            }
            if (fixedFocus != null && info.nearestFocus > 0) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, fixedFocus)
            } else if (tapArea != null) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(tapArea))
            } else if (info.hasAfMode(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
        }
    }

    private fun CaptureRequest.Builder.setShutter(exposureNs: Long, frameDurationNs: Long, iso: Int) {
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        set(CaptureRequest.SENSOR_FRAME_DURATION, frameDurationNs)
        set(CaptureRequest.SENSOR_SENSITIVITY, iso)
    }

    private fun wantedFpsRange(): Range<Int>? = when {
        detector != null -> info.detectFpsRange()
        settings.sync -> info.fpsRange(1e9 / plan.frameDurationNs)
        else -> info.fpsRange(settings.outputRate.fps.toDouble())
    }

    private fun isoFor(exposureNs: Long): Int? =
        meteredProduct?.let { (it / exposureNs).roundToInt().coerceIn(info.isoRange.lower, info.isoRange.upper) }

    // endregion

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            if (request === looseFrame) {
                looseFrame = null
                sendLooseMove()
            }
            followTapFocus(request, result)
            followWhiteBalance(request, result)
            // Frames already on their way still belong to the previous settings.
            if (request.tag != run) return
            if (info.nearestFocus > 0) {
                result[CaptureResult.LENS_FOCUS_DISTANCE]?.let { lastFocus = (it / info.nearestFocus).coerceIn(0f, 1f) }
            }
            when (phase) {
                Phase.METERING -> readMeter(result)
                Phase.DETECTING -> result[CaptureResult.SENSOR_TIMESTAMP]?.let { stats.add(0, it) }
                Phase.NORMAL -> readFrame(result)
            }
        }

        override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
            if (request === looseFrame) looseFrame = null
            // Without the frame that starts it, the search never ends; followTapFocus then gives up.
        }
    }

    private fun readFrame(result: TotalCaptureResult) {
        val timestamp = result[CaptureResult.SENSOR_TIMESTAMP] ?: return
        stats.add(result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: 0, timestamp)
        skewNs = result[CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW]
        reportedIso = result[CaptureResult.SENSOR_SENSITIVITY]
        gains = result[CaptureResult.COLOR_CORRECTION_GAINS]?.let { "%.2f %.2f %.2f".format(Locale.US, it.red, it.greenEven, it.blue) }
        if (settings.sync) {
            hold.onFrame(timestamp, plan)
            val correction = hold.nextCorrectionNs(plan)
            if (correction != 0L) sendOnce(correction)
        }
        if (timestamp - lastFiguresNs !in 0 until FIGURES_INTERVAL_NS) {
            lastFiguresNs = timestamp
            listener.onFigures(currentFigures())
        }
    }

    private fun currentFigures() = CameraFigures(
        plan = plan.takeIf { settings.sync },
        refreshHz = hold.refreshHz,
        frames = stats.frames,
        minExposureNs = stats.minExposureNs,
        maxExposureNs = stats.maxExposureNs,
        meanIntervalNs = stats.meanIntervalNs,
        longestIntervalNs = stats.longestIntervalNs,
        skewNs = skewNs,
        iso = reportedIso,
        corrections = corrections,
        bandError = hold.phaseError,
        whiteBalanceGains = gains,
    )

    // region Metering and measuring

    private fun startMetering(thenDetect: Boolean) {
        phase = Phase.METERING
        detectAfterMetering = thenDetect
        meterReadings.clear()
        sendRepeating(countAfresh = true)
    }

    private fun readMeter(result: TotalCaptureResult) {
        val exposure = result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: 0
        val iso = result[CaptureResult.SENSOR_SENSITIVITY] ?: 0
        stats.add(exposure, result[CaptureResult.SENSOR_TIMESTAMP] ?: return)
        if (exposure > 0 && iso > 0) {
            val boost = result[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST] ?: 100
            meterReadings += exposure.toDouble() * iso * boost / 100
            if (meterReadings.size > METER_READINGS) meterReadings.removeFirst()
        }
        val settled = result[CaptureResult.CONTROL_AE_STATE] == CameraMetadata.CONTROL_AE_STATE_CONVERGED
        if (stats.frames < METER_MAX_FRAMES && !(settled && stats.frames >= METER_MIN_FRAMES)) return
        // A CRT makes the exposure flicker, so a single frame isn't to be trusted.
        if (meterReadings.isNotEmpty()) meteredProduct = meterReadings.sorted()[meterReadings.size / 2]
        val metered = isoFor(plan.exposureNs)
        if (metered != null) settings = settings.copy(iso = metered)
        if (detectAfterMetering) {
            phase = Phase.DETECTING
            detectStartNs = null
            frameLengthsMs.clear()
            startDetectStep(0)
        } else {
            phase = Phase.NORMAL
            // Settings may have changed in the meantime.
            sendOrRestart(countAfresh = true)
        }
        listener.onIsoMetered(metered)
    }

    private fun startDetectStep(index: Int) {
        val current = detector ?: return
        if (index > 0) frameLengthsMs += (stats.meanIntervalNs ?: 0.0) / 1e6
        if (index == RefreshDetector.STEPS.size) return finishDetecting(current)
        detectStep = index
        sendRepeating(countAfresh = true)
        val length = RefreshDetector.STEPS[index].lengthNs / 1_000_000
        handler.postDelayed({
            if (detector === current && phase == Phase.DETECTING) startDetectStep(index + 1)
        }, length)
    }

    private fun onImage(source: ImageReader) {
        val image = try {
            source.acquireNextImage() ?: return
        } catch (_: IllegalStateException) {
            return // The reader was closed in the meantime.
        }
        image.use {
            val current = detector ?: return
            if (phase != Phase.DETECTING) return
            current.add(it.timestamp, rowBrightness(it))
            val first = detectStartNs ?: it.timestamp.also { time -> detectStartNs = time }
            val total = RefreshDetector.STEPS.sumOf { step -> step.lengthNs }
            listener.onDetectProgress(((it.timestamp - first).toFloat() / total).coerceIn(0f, 0.99f))
        }
    }

    private fun finishDetecting(finished: RefreshDetector) {
        listener.onDetectProgress(1f)
        // The sums take a moment; the preview goes on meanwhile.
        Thread({
            val detection = finished.result()
            onCamera {
                if (detector !== finished) return@onCamera
                detector = null
                phase = Phase.NORMAL
                listener.onDetected(detection, cancelled = false, frameLengthsMs.toList())
                startSession()
            }
        }, "detect").start()
    }

    private fun endMeasuring(cancelled: Boolean) {
        val wasDetecting = detector != null
        val wasMetering = phase == Phase.METERING
        detector = null
        phase = Phase.NORMAL
        detectAfterMetering = false
        if (wasMetering) listener.onIsoMetered(null)
        if (wasDetecting) listener.onDetected(null, cancelled, emptyList())
    }

    // endregion

    companion object {
        private const val FIGURES_INTERVAL_NS = 250_000_000L
        private const val METER_MIN_FRAMES = 15
        private const val METER_MAX_FRAMES = 45
        private const val METER_READINGS = 11
        private const val TAP_FOCUS_MAX_FRAMES = 90
        private const val WHITE_MAX_FRAMES = 60
        private const val ROW_GROUPS = 90
        private const val COLUMN_STEP = 4

        /** Mean brightness of each group of sensor rows. */
        private fun rowBrightness(image: Image): FloatArray {
            val plane = image.planes[0]
            val row = ByteArray(minOf(plane.rowStride, image.width * plane.pixelStride))
            val step = COLUMN_STEP * plane.pixelStride
            return FloatArray(ROW_GROUPS) { group ->
                val from = group * image.height / ROW_GROUPS
                val to = (group + 1) * image.height / ROW_GROUPS
                var sum = 0L
                var count = 0
                for (y in from until to) {
                    plane.buffer.position(y * plane.rowStride)
                    plane.buffer.get(row, 0, minOf(row.size, plane.buffer.remaining()))
                    for (x in row.indices step step) {
                        sum += row[x].toInt() and 0xff
                        count++
                    }
                }
                sum.toFloat() / count
            }
        }
    }
}
