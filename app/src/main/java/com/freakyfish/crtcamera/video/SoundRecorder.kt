package com.freakyfish.crtcamera.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/** Records the microphone to AAC on its own thread. The constructor throws when there is no usable microphone. */
internal class SoundRecorder(context: Context, microphone: AudioDeviceInfo?, private val output: Output) {
    interface Output {
        fun onSoundFormat(format: MediaFormat)

        /** Times count from [videoStart]. */
        fun onSound(data: ByteBuffer, info: MediaCodec.BufferInfo)
        fun onSoundLevel(level: Float)

        /** The microphone or encoder gave up; no more sound follows. */
        fun onSoundFailed()

        /** When the first frame was recorded, or null until then. Sound from before it is left out. */
        val videoStart: VideoStart?
    }

    /** @property boottime whether [timeNs] is on the elapsedRealtimeNanos clock rather than nanoTime. */
    class VideoStart(val timeNs: Long, val boottime: Boolean)

    private class Chunk(val data: ByteArray, val boottimeNs: Long, val monotonicNs: Long)

    private val record: AudioRecord
    private val codec: MediaCodec
    private val channels: Int

    @Volatile
    private var stopping = false
    private var lastTimeUs = 0L
    private val info = MediaCodec.BufferInfo()
    private val worker: Thread

    init {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("The microphone is not allowed")
        }
        record = openMicrophone(microphone)
        channels = record.channelCount
        var newCodec: MediaCodec? = null
        try {
            newCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000 * channels)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2 * channels)
            }
            newCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            newCodec.start()
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "The microphone did not start" }
        } catch (e: Exception) {
            newCodec?.release()
            record.release()
            throw e
        }
        codec = newCodec
        worker = thread(name = "sound") { run() }
    }

    fun requestStop() {
        stopping = true
    }

    /** Waits until all sound is delivered. */
    fun awaitEnd() {
        stopping = true
        worker.join(1000)
        if (worker.isAlive) {
            // A read can hang when the device has gone; this ends it.
            try {
                record.stop()
            } catch (_: IllegalStateException) {
            }
            worker.join(1000)
        }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            copySound()
        } catch (_: RuntimeException) {
            output.onSoundFailed()
        } finally {
            codec.release()
            record.release()
        }
    }

    private fun copySound() {
        val frameSize = 2 * channels
        val pcm = ByteBuffer.allocateDirect(CHUNK * frameSize).order(ByteOrder.nativeOrder())
        // Which clock the camera uses is known only after its first frame, so both are followed.
        val boottime = SoundTime(AudioTimestamp.TIMEBASE_BOOTTIME)
        val monotonic = SoundTime(AudioTimestamp.TIMEBASE_MONOTONIC)
        val waiting = ArrayDeque<Chunk>()
        var frames = 0L
        var chunks = 0
        while (true) {
            val last = stopping
            pcm.clear()
            val read = record.read(pcm, CHUNK * frameSize)
            check(read >= 0) { "Microphone error $read" }
            val count = read / frameSize
            val bootTime = boottime.of(frames, count)
            val monoTime = monotonic.of(frames, count)
            frames += count
            if (count > 0) {
                pcm.limit(count * frameSize)
                waiting.add(Chunk(ByteArray(count * frameSize).also { pcm.get(it) }, bootTime, monoTime))
                if (waiting.size > MAX_WAITING) waiting.removeFirst()
                if (chunks++ % 2 == 0) output.onSoundLevel(level(waiting.last().data))
            }
            val start = output.videoStart
            if (start != null) {
                while (waiting.isNotEmpty()) {
                    val chunk = waiting.removeFirst()
                    val timeNs = (if (start.boottime) chunk.boottimeNs else chunk.monotonicNs) - start.timeNs
                    val early = (-timeNs * SAMPLE_RATE / 1_000_000_000L).toInt().coerceAtLeast(0) * frameSize
                    if (early < chunk.data.size) encode(chunk.data, early, timeNs.coerceAtLeast(0) / 1000)
                }
            }
            if (last) break
        }
        if (output.videoStart != null) finishEncoding()
    }

    private inner class SoundTime(private val timebase: Int) {
        private val clock = SoundClock(SAMPLE_RATE)
        private val timestamp = AudioTimestamp()

        /** Time of sample [first], just after it and the rest of its [count] samples were read. */
        fun of(first: Long, count: Int): Long {
            val now = if (timebase == AudioTimestamp.TIMEBASE_BOOTTIME) SystemClock.elapsedRealtimeNanos() else System.nanoTime()
            if (record.getTimestamp(timestamp, timebase) == AudioRecord.SUCCESS) {
                val end = timestamp.nanoTime + (first + count - timestamp.framePosition) * 1_000_000_000L / SAMPLE_RATE
                // Some phones report a wrong time for a while after the start.
                if (now - end in -20_000_000L..500_000_000L) {
                    return clock.timeNs(first, timestamp.framePosition, timestamp.nanoTime)
                }
            }
            return clock.timeNs(first, first + count, now)
        }
    }

    private fun encode(data: ByteArray, offset: Int, timeUs: Long) {
        // The output has to be emptied for the encoder to take more input.
        var index = -1
        var tries = 0
        while (index < 0) {
            check(tries++ < 100) { "The sound encoder is stuck" }
            drain(0)
            index = codec.dequeueInputBuffer(10_000)
        }
        val buffer = checkNotNull(codec.getInputBuffer(index))
        buffer.put(data, offset, data.size - offset)
        codec.queueInputBuffer(index, 0, data.size - offset, timeUs, 0)
        lastTimeUs = timeUs
        drain(0)
    }

    private fun finishEncoding() {
        val index = codec.dequeueInputBuffer(200_000)
        if (index < 0) return
        codec.queueInputBuffer(index, 0, 0, lastTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(200_000)
    }

    private fun drain(waitUs: Long) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, waitUs)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) output.onSoundFormat(codec.outputFormat)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (index < 0) continue
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (!config && info.size > 0) output.onSound(checkNotNull(codec.getOutputBuffer(index)), info)
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Loudness from 0 at -60 dB to 1 at full scale. */
    private fun level(data: ByteArray): Float {
        val samples = ByteBuffer.wrap(data).order(ByteOrder.nativeOrder()).asShortBuffer()
        var sum = 0.0
        for (i in 0 until samples.limit()) sum += samples[i].toDouble() * samples[i]
        val rms = sqrt(sum / samples.limit()) / Short.MAX_VALUE
        return (1 + 20 * log10(rms.coerceAtLeast(1e-6)) / 60).coerceIn(0.0, 1.0).toFloat()
    }

    private companion object {
        const val SAMPLE_RATE = 48_000

        /** One AAC frame, 21 ms. */
        const val CHUNK = 1024

        /** About 3 seconds. */
        const val MAX_WAITING = 140

        @SuppressLint("MissingPermission") // Checked by the caller.
        private fun openMicrophone(device: AudioDeviceInfo?): AudioRecord {
            val sources = listOf(MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC)
            val channelMasks = listOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)
            var problem: Exception? = null
            for (source in sources) for (mask in channelMasks) {
                try {
                    val smallest = AudioRecord.getMinBufferSize(SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
                    val halfSecond = SAMPLE_RATE * 2 * Integer.bitCount(mask) / 2
                    val record = AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE).setChannelMask(mask).build()
                        )
                        .setBufferSizeInBytes(maxOf(2 * smallest, halfSecond))
                        .build()
                    if (record.state == AudioRecord.STATE_INITIALIZED) {
                        device?.let { record.preferredDevice = it }
                        return record
                    }
                    record.release()
                } catch (e: Exception) {
                    problem = e
                }
            }
            throw IllegalStateException("No microphone could be opened", problem)
        }
    }
}
