package com.freakyfish.crtcamera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import com.freakyfish.crtcamera.geometry.Advice
import com.freakyfish.crtcamera.geometry.Advisor
import com.freakyfish.crtcamera.geometry.CameraView
import com.freakyfish.crtcamera.geometry.CrtModel
import com.freakyfish.crtcamera.geometry.GeometryReading
import com.freakyfish.crtcamera.geometry.readGeometry
import com.freakyfish.crtcamera.geometry.readGravity
import com.freakyfish.crtcamera.geometry.upInPicture
import com.freakyfish.crtcamera.sync.Detection
import com.freakyfish.crtcamera.sync.FrameConformer
import com.freakyfish.crtcamera.sync.RefreshDetector
import com.freakyfish.crtcamera.ui.Blocker
import com.freakyfish.crtcamera.ui.CameraScreen
import com.freakyfish.crtcamera.ui.FocusPoint
import com.freakyfish.crtcamera.ui.FocusState
import com.freakyfish.crtcamera.ui.GeometryState
import com.freakyfish.crtcamera.ui.UiActions
import com.freakyfish.crtcamera.ui.UiState
import com.freakyfish.crtcamera.video.Codec
import com.freakyfish.crtcamera.video.FrameTiming
import com.freakyfish.crtcamera.video.RecordConfig
import com.freakyfish.crtcamera.video.RecordResult
import com.freakyfish.crtcamera.video.VideoPipeline
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** Connects the screen, the camera and the video pipeline. Everything here runs on the main thread. */
class MainActivity : Activity(), UiActions {
    private lateinit var screen: CameraScreen
    private lateinit var pipeline: VideoPipeline
    private lateinit var orientation: OrientationEventListener
    private lateinit var saved: SharedPreferences
    private lateinit var setups: SavedSetups
    private lateinit var lastCapture: LastCapture
    private var info: CameraInfo? = null
    private var camera: CameraController? = null

    private var state = UiState()
    private var microphones = emptyList<AudioDeviceInfo>()
    private var deviceDegrees = 0
    private var resumed = false
    private var askedForPermission = false
    private var autoIso: AutoIso? = null
    private var isoFigures = 0
    private var isoPending = false
    private var focusTaps = 0
    /** The tap that the soft focus is being matched for. */
    private var tuning: Int? = null
    private var matcher: WhiteMatcher? = null
    private val colorsSeen = mutableListOf<List<Double>>()
    private var recordingSinceMs = 0L
    private var figures: CameraFigures? = null
    private var advisor: Advisor? = null
    private var lastDetection = "not measured"
    private val finishedTests = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        screen = CameraScreen(this, this)
        setContentView(screen)

        saved = getSharedPreferences("settings", MODE_PRIVATE)
        setups = SavedSetups(getSharedPreferences("setups", MODE_PRIVATE))
        info = CameraInfo.find(this)
        state = startState()
        lastCapture = LastCapture(this) { picture -> runOnUiThread { update { copy(lastCapture = picture) } } }
        pipeline = VideoPipeline(this, ::ConformedTiming, pipelineListener)
        pipeline.setLook(state.look)
        showColors()

        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                // Only turn once the phone is well past the halfway point, so the screen doesn't flip to and fro.
                val away = abs((degrees - deviceDegrees + 540) % 360 - 180)
                if (away < 55) return
                deviceDegrees = (degrees + 45) / 90 * 90 % 360
                screen.setDeviceRotation(deviceDegrees)
            }
        }
        screen.preview.surfaceTextureListener = previewListener
        screen.render(state)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        orientation.enable()
        findMicrophones()
        audio().registerAudioDeviceCallback(microphoneWatcher, null)
        lastCapture.refresh()
        val wanted = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filterNot(::isAllowed)
        if (isAllowed(Manifest.permission.CAMERA)) startCamera()
        if (wanted.isNotEmpty() && !askedForPermission) {
            // Closing the permission dialog resumes the activity, so asking every time would loop.
            askedForPermission = true
            requestPermissions(wanted.toTypedArray(), 0)
        } else if (!isAllowed(Manifest.permission.CAMERA)) {
            update { copy(blocker = Blocker(getString(R.string.permission_needed), getString(R.string.open_settings))) }
        }
    }

    override fun onPause() {
        resumed = false
        orientation.disable()
        if (state.recording) stopRecording()
        audio().unregisterAudioDeviceCallback(microphoneWatcher)
        camera?.close()
        endTuning()
        endMatching()
        endColors()
        update { copy(focusPoint = null) }
        save()
        super.onPause()
    }

    override fun onDestroy() {
        camera?.release()
        pipeline.release()
        lastCapture.release()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        // The activity resumes after this and picks the result up there.
        if (!isAllowed(Manifest.permission.RECORD_AUDIO)) update { copy(sound = false) }
    }

    // Only for older Android versions; on newer ones the screen registers for the back gesture itself.
    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!screen.back()) super.onBackPressed()
    }

    private fun isAllowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun update(change: UiState.() -> UiState) {
        val new = state.change()
        if (new == state) return
        state = new
        screen.render(new)
    }

    // region Saved settings

    private fun startState(): UiState {
        val info = info ?: return UiState(blocker = Blocker(getString(R.string.no_camera), null))
        val resolution = pick(saved.getString("resolution", null), info.resolutions) ?: info.resolutions.firstOrNull() ?: Resolution.HD
        val rates = info.rates(resolution)
        return UiState(
            refreshHz = saved.getString("refresh", null)?.toDoubleOrNull() ?: 50.0,
            refreshKnown = saved.getBoolean("refresh_known", false),
            outputRate = pick(saved.getString("rate", null), rates) ?: OutputRate.FPS_25,
            availableRates = rates,
            resolution = resolution,
            resolutions = info.resolutions,
            mode = pick(saved.getString("mode", null), CaptureMode.entries) ?: CaptureMode.VIDEO,
            codec = pick(saved.getString("codec", null), Codec.entries) ?: Codec.HEVC,
            fileSize = pick(saved.getString("file_size", null), FileSize.entries) ?: FileSize.MEDIUM,
            sound = saved.getBoolean("sound", true),
            guide = pick(saved.getString("guide", null), Guide.entries) ?: Guide.NONE,
            crtModel = pick(saved.getString("crt", null), CrtModel.entries) ?: CrtModel.BEOVISION_3_28,
            whiteBalance = pick(saved.getString("white_balance", null), WhiteBalance.entries) ?: WhiteBalance.MANUAL,
            kelvin = saved.getInt("kelvin", 6500),
            whiteTint = saved.getInt("white_tint", 0),
            fixColors = saved.getBoolean("fix_colors", true),
            screenColors = ScreenColors.decode(saved.getString("screen_colors", null)) ?: ScreenColors.USUAL,
            softAuto = saved.getBoolean("soft_auto", true),
            softBlur = saved.getFloat("soft_blur", SoftFocus.USUAL_BLUR).coerceIn(0f, SoftFocus.MAX_BLUR),
            setups = setups.all(),
            isoRange = info.isoRange.lower..info.isoRange.upper,
            iso = saved.getInt("iso", FIRST_ISO).coerceIn(info.isoRange.lower, info.isoRange.upper),
            zooms = info.zooms,
            blocker = if (info.manualSensor) null else Blocker(getString(R.string.no_manual_shutter), getString(R.string.try_anyway)),
        )
    }

    private fun <T : Enum<T>> pick(name: String?, choices: Collection<T>): T? = choices.firstOrNull { it.name == name }

    private fun save() = saved.edit()
        .putString("refresh", state.refreshHz.toString())
        .putBoolean("refresh_known", state.refreshKnown)
        .putString("rate", state.outputRate.name)
        .putString("resolution", state.resolution.name)
        .putString("mode", state.mode.name)
        .putString("codec", state.codec.name)
        .putString("file_size", state.fileSize.name)
        .putBoolean("sound", state.sound)
        .putString("guide", state.guide.name)
        .putString("crt", state.crtModel.name)
        .putString("white_balance", state.whiteBalance.name)
        .putInt("kelvin", state.kelvin)
        .putInt("white_tint", state.whiteTint)
        .putBoolean("fix_colors", state.fixColors)
        .putString("screen_colors", state.screenColors.encode())
        .putInt("iso", state.iso)
        .putFloat("soft_blur", state.softBlur)
        .putBoolean("soft_auto", state.softAuto)
        .apply()

    // endregion

    // region Camera

    private fun startCamera() {
        if (camera == null) createCamera()
        if (camera == null) {
            update { copy(blocker = Blocker(getString(R.string.no_camera), getString(R.string.try_again))) }
            return
        }
        if (state.blocker?.button == getString(R.string.open_settings)) update { copy(blocker = null) }
        // The pipeline answers with onInputReady, which opens the camera.
        val size = inputSize()
        pipeline.setInputSize(size.width, size.height)
    }

    /** Only once the camera is allowed, because Android hides some of its properties before. */
    private fun createCamera() {
        val found = CameraInfo.find(this) ?: return
        val late = info == null
        info = found
        if (late) update { startState().copy(microphones = microphones, microphone = microphone, lastCapture = lastCapture) }
        val range = found.manualWhiteBalance?.range
        val kelvins = range?.let { maxOf(it.first, MIN_KELVIN)..minOf(it.last, MAX_KELVIN) }?.takeUnless { it.isEmpty() }
        update {
            copy(
                manualWhiteBalance = kelvins != null,
                whiteBalance = whiteBalance.takeIf { it != WhiteBalance.MANUAL || kelvins != null } ?: WhiteBalance.AUTO,
                kelvinRange = kelvins ?: kelvinRange,
                kelvin = if (kelvins != null) kelvin.coerceIn(kelvins) else kelvin,
            )
        }
        autoIso = AutoIso(found.isoRange.lower..found.isoRange.upper)
        pipeline.timestampsAreBoottime = found.timestampsAreBoottime
        camera = CameraController(this, found, cameraListener).also { it.setRefresh(state.refreshHz) }
        applyToCamera()
    }

    /** Photos always get the most the camera gives; the chosen size is for videos. */
    private fun inputSize(): Resolution =
        if (state.mode == CaptureMode.PHOTO) state.resolutions.maxByOrNull { it.width } ?: state.resolution else state.resolution

    private fun applyToCamera() {
        camera?.apply(
            CameraSettings(
                sync = state.sync,
                outputRate = state.outputRate,
                resolution = inputSize(),
                iso = state.iso,
                zoom = state.zoom,
                manualFocus = state.manualFocus,
                focus = state.focus,
                whiteBalance = state.whiteBalance,
                kelvin = state.kelvin,
                whiteTint = state.whiteTint,
                softBlur = state.softBlur,
            ),
        )
    }

    private fun change(change: UiState.() -> UiState) {
        update(change)
        applyToCamera()
    }

    private val previewListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) =
            pipeline.setPreview(texture, width, height)

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) =
            pipeline.setPreview(texture, width, height)

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            pipeline.setPreview(null, 0, 0)
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    private val cameraListener = object : CameraController.Listener {
        override fun onFigures(figures: CameraFigures) = runOnUiThread {
            if (state.blocker?.button == getString(R.string.try_again)) update { copy(blocker = null) }
            showFigures(figures)
            followIso()
        }

        override fun onRefreshLearned(hz: Double) = runOnUiThread { update { copy(refreshHz = hz) } }

        override fun onFocusTaken(focus: Float) = runOnUiThread { update { copy(focus = focus) } }

        override fun onTapFocus(number: Int, sharp: Boolean) = runOnUiThread {
            if (number != focusTaps) return@runOnUiThread
            if (sharp && state.softAuto && !state.recording && !state.busy && state.detectProgress == null) return@runOnUiThread tuneFocus(number)
            showFocus(sharp)
        }

        override fun onDetectProgress(progress: Float) = runOnUiThread {
            if (state.detectProgress != null) update { copy(detectProgress = progress) }
        }

        override fun onDetected(detection: Detection?, cancelled: Boolean, frameLengthsMs: List<Double>) = runOnUiThread {
            showDetection(detection, cancelled)
            lastDetection += frameLengthsMs.joinToString(prefix = ", frames ", postfix = " ms") { "%.2f".format(Locale.US, it) }
        }

        override fun onCameraLost(message: String) = runOnUiThread {
            if (state.recording) stopRecording()
            if (resumed) update { copy(blocker = Blocker(message, getString(R.string.try_again))) }
        }

        override fun onError(message: String) = runOnUiThread { screen.showMessage(message) }
    }

    /** The camera gives figures about four times a second, and a new ISO takes a moment to reach the picture. */
    private fun followIso() {
        val auto = autoIso ?: return
        if (!state.isoAuto || !state.sync || state.recording || state.busy || state.detectProgress != null || isoPending) return
        if (++isoFigures < 2) return
        isoPending = true
        pipeline.grab(0, ISO_PICTURE) { picture ->
            val pixels = picture?.let { bitmap ->
                IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
            }
            runOnUiThread {
                isoPending = false
                // The person may have set the ISO or started recording in the meantime.
                if (pixels == null || !state.isoAuto || state.recording || state.busy) return@runOnUiThread
                val iso = auto.next(state.iso, pixels)
                if (iso != state.iso) {
                    isoFigures = 0
                    change { copy(iso = iso) }
                }
            }
        }
    }

    private fun showFocus(sharp: Boolean) =
        update { copy(focusPoint = focusPoint?.copy(state = if (sharp) FocusState.FOCUSED else FocusState.FAILED)) }

    /**
     * Tries a few amounts of soft focus and keeps the one with the least moiré. How much is best depends on how large
     * the CRT's stripes are in the picture, and a little too much can be worse than less. Takes about four seconds.
     */
    private fun tuneFocus(tap: Int) {
        tuning = tap
        update { copy(busy = true) }
        tryBlur(tap, 0, emptyMap())
    }

    private fun tryBlur(tap: Int, index: Int, scores: Map<Float, Float>) {
        if (tuning != tap) return
        val blur = MoireScore.BLURS.getOrNull(index)
        if (blur == null) {
            change { copy(softBlur = MoireScore.best(scores) ?: SoftFocus.USUAL_BLUR) }
            showFocus(true)
            return endTuning()
        }
        change { copy(softBlur = blur) }
        // The lens has to move, and frames already on their way still show the last step.
        screen.postDelayed({
            if (tuning != tap) return@postDelayed
            pipeline.grab(videoOrientation(), Resolution.UHD.width) { picture ->
                val score = picture?.let(::moireScore)
                runOnUiThread { tryBlur(tap, index + 1, if (score == null) scores else scores + (blur to score)) }
            }
        }, LENS_MS)
    }

    private fun moireScore(picture: Bitmap): Float? {
        val meter = MoireScore(picture.width)
        val row = IntArray(picture.width)
        for (y in 0 until picture.height step SCORE_ROWS) {
            picture.getPixels(row, 0, row.size, 0, y, row.size, 1)
            meter.add(row)
        }
        return meter.result()
    }

    private fun endTuning() {
        if (tuning == null) return
        tuning = null
        update { copy(busy = false) }
    }

    /** Looks at the middle of the picture until it is neutral. [before] is what to go back to when that fails. */
    private fun readWhite(current: WhiteMatcher, before: White) {
        // A new white balance takes a moment to reach the picture.
        screen.postDelayed({
            if (matcher !== current) return@postDelayed
            pipeline.grab(videoOrientation(), WHITE_PICTURE) { picture ->
                val spot = picture?.let(::middle)
                runOnUiThread { useWhite(current, before, spot) }
            }
        }, WHITE_MS)
    }

    private fun useWhite(current: WhiteMatcher, before: White, spot: DoubleArray?) {
        if (matcher !== current) return
        if (spot != null && spot.max() > WHITE_BRIGHTEST && state.sync && state.iso > state.isoRange.first) {
            // Burnt out colors look neutral when they are not.
            change { copy(iso = (iso * 0.7).toInt().coerceAtLeast(isoRange.first)) }
            return readWhite(current, before)
        }
        val next = if (spot == null || spot.max() < WHITE_DARKEST) null else current.next(spot[0], spot[1], spot[2])
        if (next != null) {
            change { copy(kelvin = next.kelvin, whiteTint = next.tint) }
            return readWhite(current, before)
        }
        val end = if (current.matched) current.best else before
        change { copy(kelvin = end.kelvin, whiteTint = end.tint) }
        endMatching()
        if (current.matched && state.colorStep == ColorStep.WHITE) return update { copy(colorStep = ColorStep.RED) }
        screen.showMessage(if (current.matched) formatted(R.string.white_matched, end.kelvin) else getString(R.string.white_not_matched))
    }

    /** The light of red, green and blue in the middle of the picture, from 0 to 1. */
    private fun middle(picture: Bitmap): DoubleArray {
        val width = picture.width / 6
        val height = picture.height / 6
        val pixels = IntArray(width * height)
        picture.getPixels(pixels, 0, width, (picture.width - width) / 2, (picture.height - height) / 2, width, height)
        return DoubleArray(3) { i -> pixels.sumOf { ((it shr (16 - 8 * i) and 0xff) / 255.0).pow(2.2) } / pixels.size }
    }

    private fun readColor(step: ColorStep) {
        screen.postDelayed({
            if (state.colorStep != step) return@postDelayed
            pipeline.grab(videoOrientation(), WHITE_PICTURE) { picture ->
                val spot = picture?.let(::middle)?.toList()
                runOnUiThread { useColor(step, spot) }
            }
        }, WHITE_MS)
    }

    private fun useColor(step: ColorStep, spot: List<Double>?) {
        if (state.colorStep != step) return
        if (spot != null && spot.max() > WHITE_BRIGHTEST && state.sync && state.iso > state.isoRange.first) {
            change { copy(iso = (iso * 0.7).toInt().coerceAtLeast(isoRange.first)) }
            return readColor(step)
        }
        update { copy(busy = false) }
        if (spot == null || spot.max() < WHITE_DARKEST || !ScreenColors.fits(step, spot)) {
            return screen.showMessage(getString(R.string.colors_wrong_screen))
        }
        colorsSeen += spot
        if (step != ColorStep.BLUE) return update { copy(colorStep = ColorStep.entries[step.ordinal + 1]) }
        val (red, green, blue) = colorsSeen
        val colors = ScreenColors.of(red, green, blue)
        update { copy(colorStep = null, screenColors = colors ?: screenColors) }
        showColors()
        screen.showMessage(getString(if (colors != null) R.string.colors_done else R.string.colors_failed))
    }

    private fun endColors() {
        val step = state.colorStep ?: return
        endMatching()
        update { copy(colorStep = null, busy = if (step == ColorStep.WHITE) busy else false) }
    }

    private fun showColors() = pipeline.setScreenMatrix(state.screenColors.columns.takeIf { state.fixColors })

    private fun endMatching() {
        if (matcher == null) return
        matcher = null
        update { copy(busy = false) }
    }

    private fun showDetection(detection: Detection?, cancelled: Boolean) {
        update { copy(detectProgress = null) }
        if (cancelled) return
        if (detection == null || detection.confidence < Detection.RELIABLE) {
            lastDetection = detection?.let { "unsure, %.4f Hz at confidence %.2f".format(Locale.US, it.refreshHz, it.confidence) } ?: "nothing found"
            screen.showDetected(null)
            return
        }
        lastDetection = "%.4f Hz at confidence %.2f".format(Locale.US, detection.refreshHz, detection.confidence)
        screen.showDetected(detection.refreshHz)
        update { copy(sync = true) }
        setRefresh(detection.refreshHz)
        applyToCamera()
    }

    private fun showFigures(new: CameraFigures) {
        figures = new
        val interval = new.meanIntervalNs
        if (interval == null || new.frames < 10) return
        val line = describe(new, interval, state.outputRate.fps)
        val tooBright = line.kind == StatusKind.EXACT && state.isoAuto && autoIso?.tooBright == true
        val text = when (line.kind) {
            StatusKind.AUTO -> getString(R.string.status_auto)
            StatusKind.EXACT ->
                if (tooBright) getString(R.string.status_too_bright)
                else if (state.refreshKnown) formatted(R.string.status_exact, line.exposureMs, line.fps)
                else formatted(R.string.status_unmeasured, state.refreshHz)
            StatusKind.SHUTTER_OFF -> formatted(R.string.status_shutter_off, line.exposureMs, line.mismatchPercent)
            StatusKind.TOO_SLOW -> formatted(R.string.status_too_slow, line.fps)
            StatusKind.ROLLING -> formatted(R.string.status_rolling, line.fps)
        }
        val seconds = ((SystemClock.elapsedRealtime() - recordingSinceMs) / 1000).toInt()
        update {
            copy(
                status = text,
                warning = tooBright || line.kind != StatusKind.EXACT && line.kind != StatusKind.AUTO,
                recordedSeconds = if (recording) seconds else 0,
            )
        }
    }

    /** With a point in numbers, like everywhere else in the app, whatever the phone's region. */
    private fun formatted(text: Int, vararg values: Any) = getString(text).format(Locale.US, *values)

    // endregion

    // region Recording

    private val pipelineListener = object : VideoPipeline.Listener {
        override fun onInputReady(surface: Surface) = runOnUiThread {
            if (resumed && isAllowed(Manifest.permission.CAMERA)) camera?.open(surface)
        }

        override fun onSoundLevel(level: Float) = runOnUiThread {
            if (state.recording && state.sound) update { copy(soundLevel = level) }
        }

        override fun onFrameLuma(mean: Float) = Unit

        override fun onRecordingFailed(result: RecordResult) = runOnUiThread { recordingEnded(result) }

        override fun onError(message: String) = runOnUiThread { screen.showMessage(message) }
    }

    private fun videoOrientation() = ((info?.sensorOrientation ?: 90) + deviceDegrees) % 360

    private fun startRecording() {
        val size = state.resolution
        recordingSinceMs = SystemClock.elapsedRealtime()
        update { copy(recording = true, recordedSeconds = 0) }
        camera?.setRecording(true)
        pipeline.startRecording(
            RecordConfig(
                width = size.width,
                height = size.height,
                fps = state.outputRate.fps,
                codec = state.codec,
                bitRate = bitRate(size, state.outputRate, state.codec, state.fileSize),
                orientationDegrees = videoOrientation(),
                sound = state.sound,
                // Android picks the best of the phone's own microphones when none is named.
                microphone = microphones.getOrNull(state.microphone)?.takeIf { it.type != AudioDeviceInfo.TYPE_BUILTIN_MIC },
            ),
        )
    }

    private fun stopRecording() {
        if (state.busy) return
        update { copy(busy = true) }
        camera?.figures { latest -> runOnUiThread { figures = latest } }
        pipeline.stopRecording { result -> runOnUiThread { recordingEnded(result) } }
    }

    private fun recordingEnded(result: RecordResult) {
        if (!state.recording) return
        camera?.setRecording(false)
        update { copy(recording = false, busy = false, soundLevel = null, recordedSeconds = 0) }
        lastCapture.refresh()
        finishedTests += buildString {
            appendLine("Recording ${finishedTests.size + 1}: ${state.resolution.label} ${state.outputRate.fps} fps ${state.codec.label} ${state.fileSize.name.lowercase()}")
            appendLine("Frames ${result.frames}, repeated ${result.repeated}, skipped ${result.skipped}, lost ${result.lost}, slowest ${"%.1f".format(Locale.US, result.slowestFrameMs)} ms, problem ${result.error ?: result.warning ?: "none"}")
            append(figures?.let(::figuresText) ?: "no figures")
        }
        screen.showMessage(
            listOfNotNull(
                result.error ?: result.warning,
                getString(if (result.fileName != null) R.string.video_saved else R.string.video_not_saved),
            ).joinToString("\n"),
        )
    }

    private fun takePhoto() {
        update { copy(busy = true) }
        pipeline.takePhoto(videoOrientation()) { name, error ->
            runOnUiThread {
                update { copy(busy = false) }
                lastCapture.refresh()
                screen.showMessage(if (name != null) getString(R.string.photo_saved) else error ?: getString(R.string.photo_not_saved))
            }
        }
    }

    // endregion

    // region Geometry

    override fun checkGeometry() {
        if (state.busy || state.recording || state.blocker != null || state.detectProgress != null) return
        update { copy(busy = true, geometry = (geometry ?: GeometryState(crtModel, checking = true)).copy(checking = true)) }
        val degrees = deviceDegrees
        readGravity(this) { gravity ->
            val up = gravity?.let { upInPicture(it, degrees) }
            val focal = (info?.focal ?: 0.68f) * state.zoom
            pipeline.grab(((info?.sensorOrientation ?: 90) + degrees) % 360, GRID_PICTURE) { picture ->
                val reading = picture?.let { readGeometry(it, CameraView(focal * maxOf(it.width, it.height), up)) }
                runOnUiThread { showGeometry(reading) }
            }
        }
    }

    private fun showGeometry(reading: GeometryReading?) {
        val advice = reading?.let { advisor().next(it.result) }
        // It ends here, so whoever checks once more starts anew.
        if (advice is Advice.AsGoodAsItGets) advisor = null
        update { copy(busy = false, geometry = geometry?.copy(checking = false, reading = reading, advice = advice)) }
    }

    private fun advisor() = advisor?.takeIf { it.model == state.crtModel } ?: Advisor(state.crtModel).also { advisor = it }

    override fun setCrtModel(model: CrtModel) {
        update { copy(crtModel = model, geometry = geometry?.copy(model = model)) }
        val reading = state.geometry?.reading ?: return
        showGeometry(reading)
    }

    override fun skipGeometryStep() {
        val reading = state.geometry?.reading ?: return
        if (state.busy) return
        val advice = advisor().skip(reading.result)
        update { copy(geometry = geometry?.copy(advice = advice)) }
    }

    override fun closeGeometry() = update { copy(geometry = null) }

    // endregion

    // region Microphones

    private fun audio() = getSystemService(AudioManager::class.java)

    private val microphoneWatcher = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = findMicrophones()
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = findMicrophones()
    }

    private fun findMicrophones() {
        val types = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
        )
        microphones = audio().getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in types }
            .distinctBy { it.type }
        val names = microphones.map {
            if (it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) getString(R.string.phone_microphone) else it.productName.toString()
        }
        update {
            copy(
                microphones = names,
                microphone = microphone.takeIf { it in names.indices } ?: 0,
                sound = sound && (isAllowed(Manifest.permission.RECORD_AUDIO) || !askedForPermission),
            )
        }
    }

    // endregion

    // region UiActions

    override fun detect() {
        if (state.recording) return
        update { copy(detectProgress = 0f) }
        camera?.detect()
    }

    override fun cancelDetect() {
        camera?.cancelDetect()
    }

    override fun setRefresh(hz: Double) {
        val jump = abs(hz - state.refreshHz) > 1
        if (jump && state.recording) return screen.showMessage(getString(R.string.not_while_recording))
        update { copy(refreshHz = hz, refreshKnown = true, bandPosition = 0f) }
        if (jump) change { copy(outputRate = bestRate(hz, outputRate, availableRates)) }
        camera?.setRefresh(hz)
    }

    override fun setSync(on: Boolean) {
        if (state.recording) {
            screen.render(state)
            return screen.showMessage(getString(R.string.not_while_recording))
        }
        change { copy(sync = on) }
    }

    override fun moveBand(delta: Float) {
        update { copy(bandPosition = (bandPosition + delta).let { it - floor(it) }) }
        camera?.moveBand(delta.toDouble(), SystemClock.elapsedRealtimeNanos())
    }

    override fun setBandHold(on: Boolean) {
        update { copy(bandHold = on) }
        camera?.setBandHold(on)
    }

    override fun setOutputRate(rate: OutputRate) = change { copy(outputRate = rate) }

    override fun setResolution(resolution: Resolution) {
        val rates = info?.rates(resolution) ?: return
        change {
            copy(
                resolution = resolution,
                availableRates = rates,
                outputRate = outputRate.takeIf { it in rates } ?: OutputRate.FPS_30,
            )
        }
        startCamera()
    }

    override fun setCodec(codec: Codec) = update { copy(codec = codec) }
    override fun setFileSize(size: FileSize) = update { copy(fileSize = size) }
    override fun setMode(mode: CaptureMode) {
        val before = inputSize()
        change { copy(mode = mode) }
        if (inputSize() != before) startCamera()
    }
    override fun setIso(iso: Int) {
        autoIso?.reset()
        change { copy(iso = iso, isoAuto = false) }
    }

    override fun autoIso() {
        when {
            state.recording -> screen.showMessage(getString(R.string.not_while_recording))
            else -> update { copy(isoAuto = !isoAuto) }
        }
    }

    override fun setZoom(zoom: Float) {
        endTuning()
        change { copy(zoom = zoom, focusPoint = null) }
    }
    override fun setManualFocus(on: Boolean) {
        endTuning()
        change { copy(manualFocus = on, focusPoint = null) }
        if (on) return
        setPeaking(false)
        camera?.autoFocus()
    }
    override fun setFocus(focus: Float) = change { copy(focus = focus) }

    override fun setSoftBlur(blur: Float) {
        endTuning()
        change { copy(softBlur = blur, softAuto = false, focusPoint = focusPoint?.let(::settled)) }
    }

    override fun autoSoft() {
        endTuning()
        update { copy(softAuto = !softAuto, focusPoint = focusPoint?.let(::settled)) }
        if (state.softAuto && state.focusPoint?.state == FocusState.FOCUSED && !state.busy && !state.recording) tuneFocus(focusTaps)
    }

    /** The lens found its place before the soft focus was matched. */
    private fun settled(point: FocusPoint) =
        if (point.state == FocusState.SEARCHING) point.copy(state = FocusState.FOCUSED) else point

    override fun setPeaking(on: Boolean) {
        update { copy(peaking = on) }
        pipeline.setPeaking(on)
    }

    override fun setWhiteBalance(mode: WhiteBalance) {
        endMatching()
        change { copy(whiteBalance = mode) }
    }
    override fun setKelvin(kelvin: Int) {
        endMatching()
        change { copy(kelvin = kelvin) }
    }

    override fun setFixColors(on: Boolean) {
        endColors()
        update { copy(fixColors = on) }
        showColors()
    }

    override fun nextColor() {
        if (state.busy || state.recording || state.blocker != null || state.detectProgress != null) return
        when (val step = state.colorStep) {
            null -> {
                colorsSeen.clear()
                if (state.manualWhiteBalance) {
                    change { copy(whiteBalance = WhiteBalance.MANUAL, colorStep = ColorStep.WHITE) }
                } else {
                    // Keep the white that the camera has found, as colored screens would change it.
                    change { copy(whiteBalance = WhiteBalance.LOCKED, colorStep = ColorStep.RED) }
                }
            }
            ColorStep.WHITE -> matchWhite()
            else -> {
                update { copy(busy = true) }
                readColor(step)
            }
        }
    }

    override fun matchWhite() {
        if (state.busy || state.recording || state.blocker != null || state.detectProgress != null) return
        val new = WhiteMatcher(state.kelvinRange, White(state.kelvin, state.whiteTint))
        matcher = new
        update { copy(busy = true) }
        readWhite(new, White(state.kelvin, state.whiteTint))
    }
    override fun focusAt(x: Float, y: Float) {
        if (state.detectProgress != null) return
        if (state.manualFocus) return screen.showMessage(getString(R.string.manual_focus_is_on))
        endTuning()
        update { copy(focusPoint = FocusPoint(x, y, FocusState.SEARCHING)) }
        camera?.focusAt(x, y, ++focusTaps)
    }
    override fun setGuide(guide: Guide) = update { copy(guide = guide) }
    override fun saveSetup(name: String) {
        val setup = SavedSetup(
            name, state.refreshHz, state.outputRate, state.iso, state.whiteBalance, state.kelvin, state.look, state.preset,
            state.isoAuto, state.whiteTint, state.screenColors,
        )
        val all = setups.save(setup)
        update { copy(setups = all) }
        screen.showMessage(getString(R.string.setup_saved, name))
    }

    override fun useSetup(setup: SavedSetup) {
        if (state.recording) return screen.showMessage(getString(R.string.not_while_recording))
        setRefresh(setup.refreshHz)
        change {
            copy(
                sync = true,
                outputRate = setup.outputRate.takeIf { it in availableRates } ?: outputRate,
                iso = setup.iso.coerceIn(isoRange),
                isoAuto = setup.isoAuto,
                whiteBalance = setup.whiteBalance.takeIf { it != WhiteBalance.MANUAL || manualWhiteBalance } ?: WhiteBalance.AUTO,
                kelvin = setup.kelvin.coerceIn(kelvinRange),
                whiteTint = setup.whiteTint,
                screenColors = setup.screenColors,
                colorStep = null,
            )
        }
        showColors()
        setLook(setup.look, setup.preset)
        screen.showMessage(getString(R.string.setup_used, setup.name))
    }

    override fun deleteSetup(setup: SavedSetup) {
        val left = setups.delete(setup)
        update { copy(setups = left) }
    }

    override fun openLastCapture() {
        val intent = lastCapture.openIntent() ?: return
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            screen.showMessage(getString(R.string.no_viewer))
        }
    }

    override fun setSound(on: Boolean) {
        if (on && !isAllowed(Manifest.permission.RECORD_AUDIO)) {
            screen.render(state)
            screen.showMessage(getString(R.string.microphone_needed))
            return
        }
        update { copy(sound = on) }
    }

    override fun setMicrophone(index: Int) = update { copy(microphone = index) }

    override fun setLook(look: Look, preset: LookPreset?) {
        update { copy(look = look, preset = preset) }
        pipeline.setLook(look)
    }

    override fun shutter() {
        when {
            state.busy || state.blocker != null || state.detectProgress != null -> return
            state.mode == CaptureMode.PHOTO -> takePhoto()
            state.recording -> stopRecording()
            else -> startRecording()
        }
    }

    override fun blockerButton() {
        when (state.blocker?.button) {
            getString(R.string.open_settings) -> startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
            else -> {
                update { copy(blocker = null) }
                if (resumed && isAllowed(Manifest.permission.CAMERA)) startCamera()
            }
        }
    }

    override fun copyReport() {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), report()))
        screen.showMessage(getString(R.string.report_copied))
    }

    // endregion

    private fun report() = buildString {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, app $version")
        info?.let {
            appendLine("Camera ${it.id}: ${it.hardwareLevel}, manual sensor ${it.manualSensor}, sensor turned ${it.sensorOrientation}")
            appendLine("Shutter range ${it.exposureRange} ns, ISO range ${it.isoRange}, zoom ${it.zooms}, white balance ${it.manualWhiteBalance?.method ?: "automatic only"}")
            appendLine("Fastest: " + it.resolutions.joinToString { r -> "%s %.1f fps".format(Locale.US, r.label, it.maxFps(r)) })
            appendLine("Frame rate ranges ${it.fpsRanges.joinToString()}")
        }
        appendLine("Colors ${if (state.fixColors) state.screenColors.encode() else "off"}, white ${state.whiteBalance} ${state.kelvin} K tint ${state.whiteTint}")
        appendLine("Detection (${RefreshDetector.STEPS.size} steps): $lastDetection")
        finishedTests.forEach { appendLine().appendLine(it) }
        appendLine().appendLine("Now: ${state.mode.name.lowercase()}, ${inputSize().label} ${state.outputRate.fps} fps, zoom ${state.zoom}")
        append(figures?.let(::figuresText) ?: "no figures")
    }

    private companion object {
        /** Plenty for lines a few pixels wide, and still quick to read. */
        const val GRID_PICTURE = 1920
        const val ISO_PICTURE = 320
        const val FIRST_ISO = 100
        const val LENS_MS = 350L
        const val SCORE_ROWS = 7
        const val WHITE_PICTURE = 960
        const val WHITE_MS = 400L
        const val WHITE_BRIGHTEST = 0.75
        const val WHITE_DARKEST = 0.01
        const val MIN_KELVIN = 2500
        const val MAX_KELVIN = 10_000
    }

    private class ConformedTiming(fps: Int) : FrameTiming {
        private val conformer = FrameConformer(fps)
        override fun onFrame(timestampNs: Long) = conformer.onFrame(timestampNs)
        override fun presentationTimeUs(index: Int) = conformer.presentationTimeUs(index)
        override val repeated get() = conformer.repeated
        override val skipped get() = conformer.skipped
    }
}
