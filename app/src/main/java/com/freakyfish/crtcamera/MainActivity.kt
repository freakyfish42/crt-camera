package com.freakyfish.crtcamera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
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
import com.freakyfish.crtcamera.sync.Detection
import com.freakyfish.crtcamera.sync.FrameConformer
import com.freakyfish.crtcamera.sync.RefreshDetector
import com.freakyfish.crtcamera.ui.Blocker
import com.freakyfish.crtcamera.ui.CameraScreen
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

/** Connects the screen, the camera and the video pipeline. Everything here runs on the main thread. */
class MainActivity : Activity(), UiActions {
    private lateinit var screen: CameraScreen
    private lateinit var pipeline: VideoPipeline
    private lateinit var orientation: OrientationEventListener
    private lateinit var saved: SharedPreferences
    private var info: CameraInfo? = null
    private var camera: CameraController? = null

    private var state = UiState()
    private var microphones = emptyList<AudioDeviceInfo>()
    private var deviceDegrees = 0
    private var resumed = false
    private var askedForPermission = false
    private var needsMetering = true
    private var metering = false
    private var recordingSinceMs = 0L
    private var figures: CameraFigures? = null
    private var lastDetection = "not measured"
    private val finishedTests = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        screen = CameraScreen(this, this)
        setContentView(screen)

        saved = getSharedPreferences("settings", MODE_PRIVATE)
        info = CameraInfo.find(this)
        state = startState()
        pipeline = VideoPipeline(this, ::ConformedTiming, pipelineListener)
        info?.let {
            pipeline.timestampsAreBoottime = it.timestampsAreBoottime
            camera = CameraController(this, it, cameraListener)
        }
        pipeline.setLook(state.look)
        camera?.setRefresh(state.refreshHz)
        applyToCamera()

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
        camera?.close()
        save()
        super.onPause()
    }

    override fun onDestroy() {
        camera?.release()
        pipeline.release()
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
            outputRate = pick(saved.getString("rate", null), rates) ?: OutputRate.FPS_25,
            availableRates = rates,
            resolution = resolution,
            resolutions = info.resolutions,
            codec = pick(saved.getString("codec", null), Codec.entries) ?: Codec.HEVC,
            sound = saved.getBoolean("sound", true),
            isoRange = info.isoRange.lower..info.isoRange.upper,
            iso = 200.coerceIn(info.isoRange.lower, info.isoRange.upper),
            zooms = info.zooms,
            blocker = if (info.manualSensor) null else Blocker(getString(R.string.no_manual_shutter), getString(R.string.try_anyway)),
        )
    }

    private fun <T : Enum<T>> pick(name: String?, choices: Collection<T>): T? = choices.firstOrNull { it.name == name }

    private fun save() = saved.edit()
        .putString("refresh", state.refreshHz.toString())
        .putString("rate", state.outputRate.name)
        .putString("resolution", state.resolution.name)
        .putString("codec", state.codec.name)
        .putBoolean("sound", state.sound)
        .apply()

    // endregion

    // region Camera

    private fun startCamera() {
        if (camera == null) return
        if (state.blocker?.button == getString(R.string.open_settings)) update { copy(blocker = null) }
        // The pipeline answers with onInputReady, which opens the camera.
        pipeline.setInputSize(state.resolution.width, state.resolution.height)
    }

    private fun applyToCamera() {
        camera?.apply(
            CameraSettings(
                sync = state.sync,
                outputRate = state.outputRate,
                resolution = state.resolution,
                iso = state.iso,
                zoom = state.zoom,
                manualFocus = state.manualFocus,
                focus = state.focus,
                whiteBalanceLocked = state.whiteBalanceLocked,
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
            if (needsMetering && state.sync) meterIso()
        }

        override fun onRefreshLearned(hz: Double) = runOnUiThread { update { copy(refreshHz = hz) } }

        override fun onIsoMetered(iso: Int?) = runOnUiThread {
            if (metering) {
                metering = false
                update { copy(busy = false) }
            }
            if (iso != null) {
                needsMetering = false
                change { copy(iso = iso) }
            }
        }

        override fun onFocusTaken(focus: Float) = runOnUiThread { update { copy(focus = focus) } }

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

    /** The shutter button waits, as the picture has bands while the exposure is automatic. */
    private fun meterIso() {
        if (state.recording || state.busy) return
        metering = true
        update { copy(busy = true) }
        camera?.meterIso()
    }

    private fun showDetection(detection: Detection?, cancelled: Boolean) {
        update { copy(detectProgress = null) }
        if (cancelled) return
        if (detection == null || detection.confidence < Detection.RELIABLE) {
            lastDetection = detection?.let { "unsure, %.4f Hz at confidence %.2f".format(Locale.US, it.refreshHz, it.confidence) } ?: "nothing found"
            screen.showMessage(getString(R.string.not_detected))
            return
        }
        lastDetection = "%.4f Hz at confidence %.2f".format(Locale.US, detection.refreshHz, detection.confidence)
        screen.showMessage(getString(R.string.detected, detection.refreshHz))
        update { copy(sync = true) }
        setRefresh(detection.refreshHz)
        applyToCamera()
    }

    private fun showFigures(new: CameraFigures) {
        figures = new
        val interval = new.meanIntervalNs
        if (interval == null || new.frames < 10) return
        val line = describe(new, interval, state.outputRate.fps)
        val text = when (line.kind) {
            StatusKind.AUTO -> getString(R.string.status_auto)
            StatusKind.EXACT -> getString(R.string.status_exact, line.exposureMs, line.fps)
            StatusKind.SHUTTER_OFF -> getString(R.string.status_shutter_off, line.exposureMs, line.mismatchPercent)
            StatusKind.TOO_SLOW -> getString(R.string.status_too_slow, line.fps)
            StatusKind.ROLLING -> getString(R.string.status_rolling, line.fps)
        }
        val seconds = ((SystemClock.elapsedRealtime() - recordingSinceMs) / 1000).toInt()
        update {
            copy(
                status = text,
                warning = line.kind != StatusKind.EXACT && line.kind != StatusKind.AUTO,
                recordedSeconds = if (recording) seconds else 0,
            )
        }
    }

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
                bitRate = bitRate(size, state.outputRate, state.codec),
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
        finishedTests += buildString {
            appendLine("Recording ${finishedTests.size + 1}: ${state.resolution.label} ${state.outputRate.fps} fps ${state.codec.label}")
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
                screen.showMessage(if (name != null) getString(R.string.photo_saved) else error ?: getString(R.string.photo_not_saved))
            }
        }
    }

    private fun findMicrophones() {
        val types = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
        )
        microphones = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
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
        update { copy(refreshHz = hz, bandPosition = 0f) }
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
    override fun setMode(mode: CaptureMode) = update { copy(mode = mode) }
    override fun setIso(iso: Int) = change { copy(iso = iso) }

    override fun autoIso() {
        if (state.recording) screen.showMessage(getString(R.string.not_while_recording)) else meterIso()
    }

    override fun setZoom(zoom: Float) = change { copy(zoom = zoom) }
    override fun setManualFocus(on: Boolean) = change { copy(manualFocus = on) }
    override fun setFocus(focus: Float) = change { copy(focus = focus) }

    override fun setPeaking(on: Boolean) {
        update { copy(peaking = on) }
        pipeline.setPeaking(on)
    }

    override fun setWhiteBalanceLocked(on: Boolean) = change { copy(whiteBalanceLocked = on) }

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
            appendLine("Shutter range ${it.exposureRange} ns, ISO range ${it.isoRange}, zoom ${it.zooms}")
            appendLine("Fastest: " + it.resolutions.joinToString { r -> "%s %.1f fps".format(Locale.US, r.label, it.maxFps(r)) })
            appendLine("Frame rate ranges ${it.fpsRanges.joinToString()}")
        }
        appendLine("Detection (${RefreshDetector.STEPS.size} steps): $lastDetection")
        finishedTests.forEach { appendLine().appendLine(it) }
        appendLine().appendLine("Now: ${state.resolution.label} ${state.outputRate.fps} fps, zoom ${state.zoom}")
        append(figures?.let(::figuresText) ?: "no figures")
    }

    private class ConformedTiming(fps: Int) : FrameTiming {
        private val conformer = FrameConformer(fps)
        override fun onFrame(timestampNs: Long) = conformer.onFrame(timestampNs)
        override fun presentationTimeUs(index: Int) = conformer.presentationTimeUs(index)
        override val repeated get() = conformer.repeated
        override val skipped get() = conformer.skipped
    }
}
