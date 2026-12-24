package com.freakyfish.crtcamera

/** Frame rate of the finished video file. */
enum class OutputRate(val fps: Int) { FPS_24(24), FPS_25(25), FPS_30(30), FPS_50(50), FPS_60(60) }

enum class Resolution(val label: String, val width: Int, val height: Int) {
    HD("HD", 1920, 1080),
    UHD("4K", 3840, 2160),
}

enum class CaptureMode { VIDEO, PHOTO }

/**
 * Picture adjustments, applied to the preview, videos and photos alike.
 * Values run from -1 to 1 with 0 meaning unchanged,
 * except [fade], [scanlineFilter] and [soften], which run from 0 (off) to 1.
 */
data class Look(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val fade: Float = 0f,
    /** Turns the picture into one phosphor color when set, as linear 0..1 red, green, blue. */
    val phosphor: Phosphor? = null,
    /** Suppresses scanlines and mask patterns that cause moiré. */
    val scanlineFilter: Float = 0f,
    /** Small overall blur, like defocusing the lens slightly. */
    val soften: Float = 0f,
)

enum class Phosphor(val red: Float, val green: Float, val blue: Float) {
    GREEN(0.20f, 1.00f, 0.30f),
    AMBER(1.00f, 0.69f, 0.05f),
}

enum class LookPreset(val label: String, val look: Look) {
    NATURAL("Natural", Look()),
    VIVID("Vivid", Look(contrast = 0.15f, saturation = 0.35f, sharpness = 0.2f)),
    ARCADE("Arcade", Look(contrast = 0.3f, saturation = 0.5f, brightness = 0.05f)),
    WARM("Warm glow", Look(warmth = 0.35f, contrast = 0.05f, soften = 0.15f)),
    VHS("Faded tape", Look(fade = 0.4f, saturation = -0.3f, warmth = 0.1f, soften = 0.35f)),
    GREEN("Green", Look(phosphor = Phosphor.GREEN, contrast = 0.1f)),
    AMBER("Amber", Look(phosphor = Phosphor.AMBER, contrast = 0.1f)),
}

/** A refresh rate that is known in advance. */
data class RefreshPreset(val label: String, val hz: Double)

/** How much space videos take, with the megabits per second for up to 30 fps. */
enum class FileSize(val hdMegabits: Int, val uhdMegabits: Int) { SMALL(5, 14), MEDIUM(10, 28), LARGE(30, 80) }

enum class WhiteBalance { AUTO, LOCKED, MANUAL }

/** Lines drawn over the preview only, to help frame the screen. */
enum class Guide { NONE, GRID, SCREEN_4_3, SCREEN_16_9 }

/** Everything worth keeping for filming one particular screen again. */
data class SavedSetup(
    val name: String,
    val refreshHz: Double,
    val outputRate: OutputRate,
    val iso: Int,
    val whiteBalance: WhiteBalance,
    val kelvin: Int,
    val look: Look,
    val preset: LookPreset?,
    /** Whether [iso] is only where the automatic ISO starts. */
    val isoAuto: Boolean = true,
    /** See [White]. */
    val whiteTint: Int = 0,
    val screenColors: ScreenColors = ScreenColors.USUAL,
)
