package com.freakyfish.crtcamera

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CaptureResult
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Toast
import com.freakyfish.crtcamera.databinding.ActivityMainBinding
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var views: ActivityMainBinding
    private lateinit var camera: CameraController
    private lateinit var orientation: OrientationEventListener

    // Kept in hundredths of a hertz so that repeated small steps never drift.
    private var refreshCentiHz = 5000
    private var settings = CameraSettings()
    private var stats = FrameStats()
    private var lastSkewNs: Long? = null
    private var lastFrameDurationNs: Long? = null
    private var lastIso: Int? = null
    private var lastReadoutMs = 0L
    private var isRecording = false
    private var deviceDegrees = 0
    private var resumed = false
    private var askedForPermission = false
    private val finishedTests = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        views.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        camera = CameraController(
            this,
            onResult = { result -> runOnUiThread { showResult(result) } },
            onError = { message -> runOnUiThread { showError(message) } },
        )
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) deviceDegrees = (degrees + 45) / 90 * 90 % 360
            }
        }

        setUpPreview()
        setUpControls()
        updateSettings()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        orientation.enable()
        if (hasPermission()) {
            startCamera()
        } else if (!askedForPermission) {
            // Closing the permission dialog resumes the activity, so asking every time would loop.
            askedForPermission = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 0)
        }
    }

    override fun onPause() {
        resumed = false
        orientation.disable()
        val wasRecording = isRecording
        camera.close { saved -> if (wasRecording) runOnUiThread { recordingEnded(saved) } }
        super.onPause()
    }

    override fun onDestroy() {
        camera.release()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        if (hasPermission()) {
            if (resumed) startCamera()
            return
        }
        views.readout.setText(R.string.permission_needed)
        views.readout.setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun hasPermission() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        views.readout.setOnClickListener(null)
        views.preview.surfaceTexture?.let { camera.open(it) }
    }

    private fun setUpPreview() {
        views.preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                if (resumed && hasPermission()) startCamera()
            }

            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                // TextureView resets the buffer size to the view size on every resize.
                texture.setDefaultBufferSize(CameraController.VIDEO_WIDTH, CameraController.VIDEO_HEIGHT)
            }

            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true

            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
        }
        // Fit the upright 9:16 picture inside the space left above the controls.
        views.previewFrame.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val aspect = CameraController.VIDEO_WIDTH.toFloat() / CameraController.VIDEO_HEIGHT
            val width = minOf((right - left).toFloat(), (bottom - top) / aspect).roundToInt()
            val height = (width * aspect).roundToInt()
            val params = views.preview.layoutParams
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                views.preview.post { views.preview.layoutParams = params }
            }
        }
    }

    private fun setUpControls() = with(views) {
        fun step(button: View, centiHz: Int) = button.setOnClickListener { setRefresh(refreshCentiHz + centiHz) }
        fun preset(button: View, centiHz: Int) = button.setOnClickListener { setRefresh(centiHz) }
        step(minusCoarse, -10)
        step(minusFine, -1)
        step(plusFine, 1)
        step(plusCoarse, 10)
        preset(presetPal, 5000)
        preset(presetNtsc, 5994)
        preset(presetSixty, 6000)
        preset(presetConsole, 6010)

        frameRate.setOnClickListener {
            settings = settings.copy(frameRate = settings.frameRate.next())
            updateSettings()
        }
        sync.setOnClickListener {
            settings = settings.copy(sync = !settings.sync)
            updateSettings()
        }
        lock.setOnClickListener {
            settings = settings.copy(lock = !settings.lock)
            updateSettings()
        }

        val range = camera.info?.isoRange
        val low = (range?.lower ?: 100).coerceAtLeast(1).toDouble()
        val high = (range?.upper ?: 1600).toDouble().coerceAtLeast(low)
        settings = settings.copy(iso = settings.iso.coerceIn(low.toInt(), high.toInt()))
        iso.max = ISO_STEPS
        iso.progress = if (high > low) (ln(settings.iso / low) / ln(high / low) * ISO_STEPS).roundToInt() else 0
        iso.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val value = low * exp(ln(high / low) * progress / ISO_STEPS)
                settings = settings.copy(iso = value.roundToInt())
                updateSettings()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

        record.setOnClickListener { if (isRecording) stopRecording() else startRecording() }
        copyReport.setOnClickListener {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), report()))
            toast(getString(R.string.report_copied))
        }
    }

    private fun setRefresh(centiHz: Int) {
        refreshCentiHz = centiHz.coerceIn(MIN_CENTI_HZ, MAX_CENTI_HZ)
        updateSettings()
    }

    private fun updateSettings() {
        showNewRun()
        camera.apply(settings)
    }

    private fun showNewRun() {
        settings = settings.copy(refreshHz = refreshCentiHz / 100.0, run = settings.run + 1)
        // Averages are only meaningful for one set of settings.
        stats = FrameStats()
        with(views) {
            refresh.text = getString(R.string.hz, settings.refreshHz)
            frameRate.text = settings.frameRate.label
            frameRate.isEnabled = !isRecording
            sync.setText(if (settings.sync) R.string.sync_on else R.string.sync_off)
            lock.setText(if (settings.lock) R.string.lock_on else R.string.lock_off)
            isoLabel.text = getString(R.string.iso, settings.iso)
        }
    }

    private fun startRecording() {
        val info = camera.info ?: return
        val fps = NANOS_PER_SECOND / CameraController.shutterRequest(settings, info).frameDurationNs
        val recording = try {
            Recording(this, fps, (info.sensorOrientation + deviceDegrees) % 360)
        } catch (e: Exception) {
            return toast("Could not start recording: ${e.message}")
        }
        isRecording = true
        views.record.setText(R.string.stop)
        showNewRun()
        camera.startRecording(recording, settings)
    }

    private fun stopRecording() {
        views.record.isEnabled = false
        camera.stopRecording { saved -> runOnUiThread { recordingEnded(saved) } }
    }

    private fun recordingEnded(saved: Boolean) {
        if (!isRecording) return
        if (saved) finishedTests += "Recording ${finishedTests.size + 1}\n${figures()}"
        isRecording = false
        views.record.isEnabled = true
        views.record.setText(R.string.record)
        updateSettings()
        if (saved) toast(getString(R.string.saved))
    }

    private fun showResult(result: CaptureResult) {
        val exposure = result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: return
        val timestamp = result[CaptureResult.SENSOR_TIMESTAMP] ?: return
        // Frames already in flight still belong to the previous settings.
        if (result.request.tag != settings.run) return
        stats.add(exposure, timestamp)
        lastSkewNs = result[CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW]
        lastFrameDurationNs = result[CaptureResult.SENSOR_FRAME_DURATION]
        lastIso = result[CaptureResult.SENSOR_SENSITIVITY]
        val now = SystemClock.uptimeMillis()
        if (now - lastReadoutMs >= READOUT_INTERVAL_MS) {
            lastReadoutMs = now
            views.readout.text = figures()
        }
    }

    private fun figures(): String {
        val info = camera.info ?: return "No back camera found"
        val asked = CameraController.shutterRequest(settings, info)
        val interval = stats.meanIntervalNs
        val exposure = if (stats.frames == 0) "no frames yet" else "${ms(stats.minExposureNs)} to ${ms(stats.maxExposureNs)} ms"
        val mismatch = if (stats.frames == 0) "?" else "%+.3f%%".format(Locale.US, Timing.mismatchPercent(stats.maxExposureNs, settings.refreshHz))
        val fps = if (interval == null) "?" else "%.3f".format(Locale.US, NANOS_PER_SECOND / interval)
        val drift = if (interval == null) "?" else "%.3f".format(Locale.US, Timing.bandDriftPerSecond(interval, settings.refreshHz))
        val askedShutter = if (settings.sync) "${ms(asked.exposureNs)} ms" else "auto"
        return """
            Shutter asked $askedShutter  got $exposure
            Off from ${"%.2f".format(Locale.US, settings.refreshHz)} Hz refresh: $mismatch
            Frame rate asked ${"%.3f".format(Locale.US, NANOS_PER_SECOND / asked.frameDurationNs)}  got $fps
            Band drift $drift screens/s  longest frame ${ms(stats.longestIntervalNs)} ms
            ISO ${lastIso ?: "?"}  readout ${lastSkewNs?.let(::ms) ?: "?"} ms  frames ${stats.frames}
        """.trimIndent()
    }

    private fun report(): String {
        val info = camera.info
        return buildString {
            appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, app ${packageManager.getPackageInfo(packageName, 0).versionName}")
            if (info != null) {
                appendLine("Camera ${info.id}: ${info.hardwareLevel}, manual sensor ${info.manualSensor}")
                appendLine("Shutter range ${info.exposureRange} ns, ISO range ${info.isoRange}, max frame ${info.maxFrameDurationNs} ns")
                appendLine("Frame rate ranges ${info.fpsRanges.joinToString()}")
            }
            finishedTests.forEach { appendLine().appendLine(it) }
            appendLine().appendLine("Now: ${settings.frameRate.label}, frame duration reported ${lastFrameDurationNs ?: "?"} ns")
            append(figures())
        }
    }

    private fun showError(message: String) {
        toast(message)
        // A failed start leaves no recording behind, so put the button back.
        if (isRecording) recordingEnded(saved = false)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun ms(ns: Long) = "%.4f".format(Locale.US, ns / 1e6)

    private companion object {
        const val MIN_CENTI_HZ = 4500
        const val MAX_CENTI_HZ = 13000
        const val ISO_STEPS = 200
        const val READOUT_INTERVAL_MS = 250L
    }
}
