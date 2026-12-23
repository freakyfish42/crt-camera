package com.freakyfish.crtcamera.ui

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import com.freakyfish.crtcamera.CaptureMode
import com.freakyfish.crtcamera.Look
import com.freakyfish.crtcamera.LookPreset
import com.freakyfish.crtcamera.OutputRate
import com.freakyfish.crtcamera.Resolution
import com.freakyfish.crtcamera.video.Codec
import kotlin.math.abs
import kotlin.math.sin

/**
 * Shows the interface without a camera. For example:
 *
 *     adb shell am start -S -n com.freakyfish.crtcamera/.ui.PreviewActivity \
 *         --ei tab 1 --ei rotation 270 --es state recording
 *
 * tab: 0 CRT, 1 Camera, 2 Look, -1 closed. rotation: 0, 90, 180, 270.
 * state: idle, detecting, recording, blocked. --ez presets true opens the list of refresh rates.
 * --ez still true stops the moving sound level, for tools that wait until the screen is idle.
 */
class PreviewActivity : Activity(), UiActions {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var screen: CameraScreen
    private var ticks = 0
    private var state = UiState(
        resolutions = Resolution.entries,
        availableRates = OutputRate.entries.toSet() - OutputRate.FPS_60,
        zooms = listOf(0.5f, 1f, 5f),
        microphones = listOf("Phone", "USB microphone"),
        status = "Shutter 20.000 ms, exact",
        bandPosition = 0.3f,
        soundLevel = 0.5f,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        screen = CameraScreen(this, this)
        screen.preview.surfaceTextureListener = testPicture
        setContentView(screen)
        screen.setDeviceRotation(intent.getIntExtra("rotation", 0))
        val tab = intent.getIntExtra("tab", 0)
        screen.openTab(if (tab < 0) null else tab)
        when (intent.getStringExtra("state")) {
            "detecting" -> detect()
            "recording" -> update { copy(recording = true, recordedSeconds = 83, warning = true, status = "Phone is warm. Recording may stop soon.") }
            "blocked" -> update { copy(blocker = Blocker("CRT Camera needs the camera to show and film your screen.", "Allow camera")) }
            else -> update { this }
        }
        if (intent.getBooleanExtra("presets", false)) screen.openRefreshList()
        if (!intent.getBooleanExtra("still", false)) handler.post(tick)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun update(change: UiState.() -> UiState) {
        state = state.change()
        screen.render(state)
    }

    private val tick = object : Runnable {
        override fun run() {
            ticks++
            update {
                val progress = detectProgress?.plus(0.01f)
                copy(
                    soundLevel = if (sound) abs(sin(ticks / 5f)) else null,
                    recordedSeconds = if (recording && ticks % 10 == 0) recordedSeconds + 1 else recordedSeconds,
                    detectProgress = progress?.takeIf { it < 1f },
                    refreshHz = if (progress != null && progress >= 1f) 50.012 else refreshHz,
                )
            }
            handler.postDelayed(this, 100)
        }
    }

    override fun detect() = update { copy(detectProgress = 0.35f, status = "Measuring. Hold the phone still.") }
    override fun cancelDetect() = update { copy(detectProgress = null) }
    override fun setRefresh(hz: Double) =
        update { copy(refreshHz = hz, status = "Shutter ${formatHz(1000 / hz, 3)} ms, exact") }
    override fun setSync(on: Boolean) = update { copy(sync = on) }
    override fun moveBand(delta: Float) = update { copy(bandPosition = (bandPosition + delta).mod(1f)) }
    override fun setBandHold(on: Boolean) = update { copy(bandHold = on) }
    override fun setOutputRate(rate: OutputRate) = update { copy(outputRate = rate) }
    override fun setResolution(resolution: Resolution) = update { copy(resolution = resolution) }
    override fun setCodec(codec: Codec) = update { copy(codec = codec) }
    override fun setMode(mode: CaptureMode) = update { copy(mode = mode) }
    override fun setIso(iso: Int) = update { copy(iso = iso) }
    override fun autoIso() = update { copy(iso = 400) }
    override fun setZoom(zoom: Float) = update { copy(zoom = zoom) }
    override fun setManualFocus(on: Boolean) = update { copy(manualFocus = on) }
    override fun setFocus(focus: Float) = update { copy(focus = focus) }
    override fun setPeaking(on: Boolean) = update { copy(peaking = on) }
    override fun setWhiteBalanceLocked(on: Boolean) = update { copy(whiteBalanceLocked = on) }
    override fun setSound(on: Boolean) = update { copy(sound = on, soundLevel = if (on) 0f else null) }
    override fun setMicrophone(index: Int) = update { copy(microphone = index) }
    override fun setLook(look: Look, preset: LookPreset?) = update { copy(look = look, preset = preset) }
    override fun copyReport() = screen.showMessage("Report copied")
    override fun blockerButton() = update { copy(blocker = null) }
    override fun shutter() {
        if (state.mode == CaptureMode.PHOTO) screen.showMessage("Photo saved")
        else update { copy(recording = !recording, recordedSeconds = 0) }
    }

    /** Color bars on a CRT, drawn lying on the side as the camera sees it when the phone is turned. */
    private val testPicture = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            val canvas = screen.preview.lockCanvas() ?: return
            draw(canvas, width.toFloat(), height.toFloat())
            screen.preview.unlockCanvasAndPost(canvas)
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
            onSurfaceTextureAvailable(surface, width, height)

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = true
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    private fun draw(canvas: Canvas, width: Float, height: Float) {
        val paint = Paint()
        canvas.drawColor(Color.rgb(58, 52, 48))
        // The CRT is 4:3 and turned the same way as the phone.
        val across = width * 0.8f
        val along = across * 4 / 3
        val left = (width - across) / 2
        val top = (height - along) / 2
        val colors = intArrayOf(
            Color.LTGRAY, Color.YELLOW, Color.CYAN, Color.GREEN, Color.MAGENTA, Color.RED, Color.BLUE, Color.BLACK,
        )
        colors.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(left, top + along * i / 8, left + across, top + along * (i + 1) / 8, paint)
        }
        paint.color = 0x50000000
        var x = left
        while (x < left + across) {
            canvas.drawRect(x, top, x + 3, top + along, paint)
            x += 8
        }
    }
}
