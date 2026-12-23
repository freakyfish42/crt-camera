package com.freakyfish.crtcamera

/** Running figures over what the camera reports for each frame. */
class FrameStats {
    var frames = 0
        private set
    var minExposureNs = Long.MAX_VALUE
        private set
    var maxExposureNs = 0L
        private set
    var longestIntervalNs = 0L
        private set
    private var firstTimestampNs = 0L
    private var lastTimestampNs = 0L

    fun add(exposureNs: Long, timestampNs: Long) {
        if (frames == 0) {
            firstTimestampNs = timestampNs
        } else {
            longestIntervalNs = maxOf(longestIntervalNs, timestampNs - lastTimestampNs)
        }
        lastTimestampNs = timestampNs
        minExposureNs = minOf(minExposureNs, exposureNs)
        maxExposureNs = maxOf(maxExposureNs, exposureNs)
        frames++
    }

    /** Null until there are two frames to measure between. */
    val meanIntervalNs: Double?
        get() = if (frames < 2) null else (lastTimestampNs - firstTimestampNs).toDouble() / (frames - 1)
}
