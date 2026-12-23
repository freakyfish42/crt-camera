package com.freakyfish.crtcamera.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An error whose message can be shown as it is. */
internal class RecordingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Encodes what is drawn on [surface], and hands out the result on its own thread. */
internal class VideoEncoder(config: RecordConfig, private val output: Output) {
    interface Output {
        fun onVideoFormat(format: MediaFormat)
        fun onVideo(data: ByteBuffer, info: MediaCodec.BufferInfo)
        fun onVideoFailed(error: Exception)
    }

    val surface: Surface

    /** Can differ from the wanted one. */
    val codec: Codec

    private val encoder: MediaCodec
    private val thread = HandlerThread("video encoder", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val ended = CountDownLatch(1)

    /** Only written on the encoder thread. */
    @Volatile
    private var delivered = 0

    /** Late messages from an encoder that was tried and rejected must not end the good one. */
    @Volatile
    private var current: MediaCodec? = null

    /** Waits for the frames that are still being encoded. */
    fun finish() {
        try {
            encoder.signalEndOfInputStream()
            // A slow encoder gets the time it needs, as long as frames keep coming out.
            var before: Int
            do {
                before = delivered
            } while (!ended.await(4, TimeUnit.SECONDS) && delivered != before)
        } catch (_: IllegalStateException) {
            // The encoder has failed; what it delivered before is kept.
        }
    }

    /** After this, the output gets nothing more. */
    fun stopOutput() {
        thread.quitSafely()
        thread.join(2000)
    }

    /** Call [stopOutput] first, so that no callback can meet a released encoder. */
    fun release() {
        encoder.release()
        surface.release()
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (codec !== current || ended.count == 0L) return
            try {
                val data = codec.getOutputBuffer(index)
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (data != null && info.size > 0 && !config) {
                    data.position(info.offset).limit(info.offset + info.size)
                    output.onVideo(data, info)
                }
                codec.releaseOutputBuffer(index, false)
                delivered++
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended.countDown()
            } catch (e: Exception) {
                fail(e)
            }
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            if (codec !== current) return
            try {
                output.onVideoFormat(format)
            } catch (e: Exception) {
                fail(e)
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            if (codec === current) fail(e)
        }

        private fun fail(e: Exception) {
            if (ended.count == 0L) return
            ended.countDown()
            output.onVideoFailed(e)
        }
    }

    // After the callback, which it uses.
    init {
        try {
            val opened = open(config, Handler(thread.looper))
            encoder = opened.encoder
            surface = opened.surface
            codec = opened.codec
        } catch (e: Exception) {
            thread.quitSafely()
            throw e
        }
    }

    private class Opened(val encoder: MediaCodec, val surface: Surface, val codec: Codec)

    private fun open(config: RecordConfig, handler: Handler): Opened {
        var problem: Exception? = null
        for (codec in listOf(config.codec, Codec.H264).distinct()) {
            for (info in encoders(codec, config)) {
                // Some encoders refuse the operating rate or the better H.264 profile, but run without them.
                for ((highProfile, rate) in listOf(true to true, true to false, false to false)) {
                    if (highProfile && !rate && codec != Codec.H264) continue
                    var encoder: MediaCodec? = null
                    try {
                        encoder = MediaCodec.createByCodecName(info.name)
                        encoder.setCallback(callback, handler)
                        encoder.configure(format(info, codec, config, highProfile, rate), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        val surface = encoder.createInputSurface()
                        encoder.start()
                        current = encoder
                        return Opened(encoder, surface, codec)
                    } catch (e: Exception) {
                        if (e !is IllegalArgumentException && e !is IllegalStateException && e !is IOException) throw e
                        problem = e
                        encoder?.release()
                    }
                }
            }
        }
        throw RecordingException(
            if (problem == null) unsupportedMessage(config) else "The video encoder could not start. Try again, or a lower resolution.",
            problem,
        )
    }

    private fun unsupportedMessage(config: RecordConfig): String {
        val size = "${config.width} x ${config.height}"
        val anyRate = Codec.entries.any { encoders(it, config.copy(fps = 24)).isNotEmpty() }
        return if (anyRate) {
            "This phone can't record $size at ${config.fps} frames per second. Try a lower frame rate or resolution."
        } else {
            "This phone can't record $size video. Try a lower resolution."
        }
    }

    private fun encoders(codec: Codec, config: RecordConfig): List<MediaCodecInfo> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            info.isEncoder && !info.isAlias && codec.mime in info.supportedTypes.map { it.lowercase() } &&
                info.getCapabilitiesForType(codec.mime).let { able ->
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in able.colorFormats &&
                        able.videoCapabilities?.areSizeAndRateSupported(config.width, config.height, config.fps.toDouble()) == true
                }
        }.sortedBy { !it.isHardwareAccelerated }

    private fun format(info: MediaCodecInfo, codec: Codec, config: RecordConfig, highProfile: Boolean, rate: Boolean): MediaFormat {
        val bitRates = info.getCapabilitiesForType(codec.mime).videoCapabilities?.bitrateRange
        return MediaFormat.createVideoFormat(codec.mime, config.width, config.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRates?.clamp(config.bitRate) ?: config.bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // Real time.
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            if (rate) setInteger(MediaFormat.KEY_OPERATING_RATE, config.fps)
            if (highProfile && codec == Codec.H264) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
        }
    }

    private val Codec.mime: String
        get() = when (this) {
            Codec.HEVC -> MediaFormat.MIMETYPE_VIDEO_HEVC
            Codec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
        }
}
