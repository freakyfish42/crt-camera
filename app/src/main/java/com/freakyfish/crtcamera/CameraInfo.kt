package com.freakyfish.crtcamera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.MeteringRectangle
import android.util.Range
import android.util.Size

/** What the phone's main back camera says it can do. */
class CameraInfo private constructor(val id: String, characteristics: CameraCharacteristics) {
    val exposureRange: Range<Long> =
        characteristics[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE] ?: Range(100_000L, 100_000_000L)
    val isoRange: Range<Int> =
        characteristics[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE] ?: Range(100, 1600)
    val sensorOrientation: Int = characteristics[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90
    val fpsRanges: List<Range<Int>> =
        characteristics[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty().toList()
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
    val timestampsAreBoottime: Boolean =
        characteristics[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE] ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME

    /** In diopters; 0 when the lens can't be focused by hand. */
    val nearestFocus: Float = characteristics[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f
    /** Null when the phone can't do it, and before the camera permission, as Android hides the calibration then. */
    val manualWhiteBalance: ManualWhiteBalance? = ManualWhiteBalance.of(characteristics)
    private val activeArea = characteristics[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]
    private val focusAreas: Int = characteristics[CameraCharacteristics.CONTROL_MAX_REGIONS_AF] ?: 0
    val canLockWhiteBalance: Boolean = characteristics[CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE] == true
    private val afModes: Set<Int> =
        characteristics[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.toSet().orEmpty()

    /** The focal length without zoom, as a part of the picture's longer side. */
    val focal: Float

    val zooms: List<Float>
    val resolutions: List<Resolution>

    /** The size used for measuring brightness per row. */
    val analysisSize: Size?

    private val maxFps: Map<Resolution, Double>

    init {
        val lens = characteristics[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull()
        val sensor = characteristics[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]
        // Without these, the usual 24 mm of a phone's main camera.
        focal = if (lens != null && sensor != null && sensor.width > 0) lens / sensor.width else 0.68f
        val zoomRange = characteristics[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE] ?: Range(1f, 1f)
        zooms = buildList {
            if (zoomRange.lower < 0.95f) add(maxOf(zoomRange.lower, 0.5f))
            add(1f)
            listOf(2f, 5f).filterTo(this) { it <= zoomRange.upper }
        }

        val map = characteristics[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        val fastest = fpsRanges.maxOfOrNull { it.upper } ?: 30
        maxFps = Resolution.entries.mapNotNull { resolution ->
            val size = Size(resolution.width, resolution.height)
            if (size !in sizes) return@mapNotNull null
            val shortest = map?.getOutputMinFrameDuration(SurfaceTexture::class.java, size) ?: 0L
            val sizeFps = if (shortest > 0) 1e9 / shortest else fastest.toDouble()
            resolution to minOf(sizeFps, fastest.toDouble())
        }.toMap()
        resolutions = Resolution.entries.filter { it in maxFps }

        analysisSize = map?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            .filter { it.height in 240..1088 }
            .minWithOrNull(compareBy({ if (it.width * 9 == it.height * 16) 0 else 1 }, { it.height }))
    }

    fun maxFps(resolution: Resolution): Double = maxFps[resolution] ?: 30.0

    fun rates(resolution: Resolution): Set<OutputRate> =
        OutputRate.entries.filter { it.fps <= maxFps(resolution) + 0.5 }.toSet()

    /** The sensor area to focus on for a tap on the upright preview, or null when that isn't possible. */
    fun focusArea(x: Float, y: Float): MeteringRectangle? {
        val area = activeArea ?: return null
        if (focusAreas < 1 || !hasAfMode(CameraMetadata.CONTROL_AF_MODE_AUTO)) return null
        val box = focusBox(x, y, sensorOrientation, area.width(), area.height())
        return MeteringRectangle(box.left, box.top, box.width, box.height, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    fun hasAfMode(mode: Int) = mode in afModes

    /** The narrowest supported range that reaches [fps], which steers the choice of sensor mode. */
    fun fpsRange(fps: Double): Range<Int>? {
        val wanted = fps - 0.6 // 60.1 fps still belongs to the 60 fps mode.
        return fpsRanges.filter { it.upper >= wanted }.minWithOrNull(compareBy({ it.upper }, { -it.lower }))
            ?: fpsRanges.maxByOrNull { it.upper }
    }

    /** Measuring uses frames of 33 to 48 ms, so a range that covers those is best. */
    fun detectFpsRange(): Range<Int>? =
        fpsRanges.filter { it.upper >= 30 && it.lower <= 20 }.minByOrNull { it.upper } ?: fpsRange(30.0)

    companion object {
        /** Null when the phone has no usable back camera. */
        fun find(context: Context): CameraInfo? = try {
            val manager = context.getSystemService(CameraManager::class.java)
            manager.cameraIdList
                .map { it to manager.getCameraCharacteristics(it) }
                .firstOrNull { (_, c) -> c[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_BACK }
                ?.let { (id, c) -> CameraInfo(id, c) }
        } catch (_: Exception) {
            null
        }
    }
}
