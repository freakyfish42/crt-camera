package com.freakyfish.crtcamera.ui

import android.graphics.Bitmap
import com.freakyfish.crtcamera.ColorStep
import com.freakyfish.crtcamera.ScreenColors
import com.freakyfish.crtcamera.FileSize
import com.freakyfish.crtcamera.CaptureMode
import com.freakyfish.crtcamera.Guide
import com.freakyfish.crtcamera.Look
import com.freakyfish.crtcamera.LookPreset
import com.freakyfish.crtcamera.OutputRate
import com.freakyfish.crtcamera.Resolution
import com.freakyfish.crtcamera.SavedSetup
import com.freakyfish.crtcamera.SoftFocus
import com.freakyfish.crtcamera.WhiteBalance
import com.freakyfish.crtcamera.geometry.Advice
import com.freakyfish.crtcamera.geometry.CrtModel
import com.freakyfish.crtcamera.geometry.GeometryReading
import com.freakyfish.crtcamera.video.Codec

/** Everything the screen shows. The screen holds no camera state of its own. */
data class UiState(
    val refreshHz: Double = 50.0,
    /** False until the rate was measured or picked; until then it is only a guess. */
    val refreshKnown: Boolean = true,
    val sync: Boolean = true,
    /** Null when not measuring, else 0..1. */
    val detectProgress: Float? = null,
    /** Where the person has parked the band, 0..1 of a screen height. */
    val bandPosition: Float = 0f,
    val bandHold: Boolean = true,
    val outputRate: OutputRate = OutputRate.FPS_30,
    /** Rates this camera and resolution can reach; others are shown disabled. */
    val availableRates: Set<OutputRate> = OutputRate.entries.toSet(),
    val resolution: Resolution = Resolution.HD,
    val resolutions: List<Resolution> = listOf(Resolution.HD),
    val codec: Codec = Codec.HEVC,
    val fileSize: FileSize = FileSize.MEDIUM,
    val mode: CaptureMode = CaptureMode.VIDEO,
    val iso: Int = 200,
    val isoAuto: Boolean = true,
    val isoRange: IntRange = 100..1600,
    /** Zoom steps such as 0.5, 1 and 5. */
    val zooms: List<Float> = listOf(1f),
    val zoom: Float = 1f,
    val manualFocus: Boolean = false,
    /** 0 is far away, 1 is as near as the lens goes. */
    val focus: Float = 0f,
    val peaking: Boolean = false,
    /** Where the person tapped to focus and the lens is held, as parts of the upright preview's width and height. */
    val focusPoint: FocusPoint? = null,
    /** How much a tap leaves the picture out of focus against moiré, in pixels. See [SoftFocus]. */
    val softAuto: Boolean = true,
    val softBlur: Float = SoftFocus.USUAL_BLUR,
    val guide: Guide = Guide.NONE,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
    /** Used with manual white balance. Higher makes the picture warmer. */
    val kelvin: Int = 6500,
    /** Set by matching the white; see [com.freakyfish.crtcamera.White]. */
    val whiteTint: Int = 0,
    val kelvinRange: IntRange = 2500..10000,
    val manualWhiteBalance: Boolean = true,
    /** Whether [screenColors] are used. */
    val fixColors: Boolean = true,
    val screenColors: ScreenColors = ScreenColors.USUAL,
    /** The screen to show next while the colors are fitted, or null. */
    val colorStep: ColorStep? = null,
    val sound: Boolean = true,
    val microphones: List<String> = listOf("Phone"),
    val microphone: Int = 0,
    /** 0..1 loudness, or null when sound is off. */
    val soundLevel: Float? = null,
    val look: Look = Look(),
    val preset: LookPreset? = LookPreset.NATURAL,
    val setups: List<SavedSetup> = emptyList(),
    /** Small picture of the newest video or photo, for the button that opens it. */
    val lastCapture: Bitmap? = null,
    val recording: Boolean = false,
    /** True while a video is being closed or a photo saved; the shutter button is disabled. */
    val busy: Boolean = false,
    val recordedSeconds: Int = 0,
    val crtModel: CrtModel = CrtModel.BEOVISION_3_28,
    /** The geometry check, or null when it isn't open. */
    val geometry: GeometryState? = null,
    /** One line on what the camera really does, e.g. "Shutter 16.683 ms, exact". */
    val status: String = "",
    /** True when [status] is a warning. */
    val warning: Boolean = false,
    /** Set when the camera can't run; covers the preview with this text and a button. */
    val blocker: Blocker? = null,
)

/** [reading] and [advice] are null when no grid was found, and before the first check is done. */
data class GeometryState(
    val model: CrtModel,
    val checking: Boolean,
    val reading: GeometryReading? = null,
    val advice: Advice? = null,
)

data class FocusPoint(val x: Float, val y: Float, val state: FocusState)

enum class FocusState { SEARCHING, FOCUSED, FAILED }

data class Blocker(val message: String, val button: String?)

interface UiActions {
    fun detect()
    fun cancelDetect()
    fun setRefresh(hz: Double)
    fun setSync(on: Boolean)
    /** Moves the leftover band by a part of the screen height; positive is down. Called while dragging. */
    fun moveBand(delta: Float)
    fun setBandHold(on: Boolean)
    fun setOutputRate(rate: OutputRate)
    fun setResolution(resolution: Resolution)
    fun setCodec(codec: Codec)
    fun setFileSize(size: FileSize)
    fun setMode(mode: CaptureMode)
    fun setIso(iso: Int)
    /** Turns the automatic ISO on or off. */
    fun autoIso()
    fun setZoom(zoom: Float)
    fun setManualFocus(on: Boolean)
    fun setSoftBlur(blur: Float)
    /** Turns matching the soft focus to the screen on or off. */
    fun autoSoft()
    fun setFocus(focus: Float)
    fun setPeaking(on: Boolean)
    fun setWhiteBalance(mode: WhiteBalance)
    fun setKelvin(kelvin: Int)
    /** Finds the white balance from a white or gray spot in the middle of the picture. */
    fun matchWhite()
    fun setFixColors(on: Boolean)
    /** Starts fitting the colors to the CRT, or reads the screen that is asked for. */
    fun nextColor()
    /** Focuses on a spot, given as parts of the upright preview's width and height, and stays there. */
    fun focusAt(x: Float, y: Float)
    fun setGuide(guide: Guide)
    /** Reads the test grid in the picture and opens the result. */
    fun checkGeometry()
    fun setCrtModel(model: CrtModel)
    /** Goes on without the control that was suggested. */
    fun skipGeometryStep()
    fun closeGeometry()
    /** Keeps the current settings under [name], replacing a setup with the same name. */
    fun saveSetup(name: String)
    fun useSetup(setup: SavedSetup)
    fun deleteSetup(setup: SavedSetup)
    fun openLastCapture()
    fun setSound(on: Boolean)
    fun setMicrophone(index: Int)
    /** [preset] is null when the person moved a slider. */
    fun setLook(look: Look, preset: LookPreset?)
    /** Starts or stops a video, or takes a photo, depending on the mode. */
    fun shutter()
    fun copyReport()
    fun blockerButton()
}
