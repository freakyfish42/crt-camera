package com.freakyfish.crtcamera.video

internal enum class Track { VIDEO, SOUND }

/**
 * Puts encoded samples in the order a muxer needs. The muxer can't start before it knows every track, and an
 * empty track can spoil the file, so samples wait here until each expected track has a format and a sample.
 *
 * All times count from the first recorded frame.
 *
 * Safe to call from several threads. An exception from the [sink] passes through to the caller.
 */
internal class SampleQueue<F, S>(withSound: Boolean, private val sink: Sink<F, S>) {
    interface Sink<F, S> {
        fun start(formats: Map<Track, F>)
        fun write(track: Track, timeUs: Long, sample: S)
    }

    private class Held<S>(val track: Track, val timeUs: Long, val sample: S)

    private val expected = mutableSetOf(Track.VIDEO).apply { if (withSound) add(Track.SOUND) }
    private val formats = mutableMapOf<Track, F>()
    private val held = mutableListOf<Held<S>>()
    private var soundEndUs = Long.MAX_VALUE
    private var lastSoundUs = -1L

    @get:Synchronized
    var started = false
        private set

    @get:Synchronized
    var videoSamples = 0
        private set

    /** True when the video had to go on without its sound track. */
    @get:Synchronized
    var soundLeftOut = false
        private set

    /** Leaves out sound from [timeUs] on. */
    @Synchronized
    fun setSoundEnd(timeUs: Long) {
        soundEndUs = timeUs
    }

    @Synchronized
    fun format(track: Track, format: F) {
        if (started || track !in expected) return
        formats[track] = format
        startIfReady()
    }

    /** Takes a sample that is only valid during this call; [keep] makes a lasting copy when it has to wait. */
    @Synchronized
    fun sample(track: Track, timeUs: Long, sample: S, keep: (S) -> S) {
        if (track !in expected) return
        if (track == Track.SOUND) {
            if (timeUs <= lastSoundUs || timeUs >= soundEndUs) return
            lastSoundUs = timeUs
            put(track, timeUs, sample, keep)
        } else {
            put(track, timeUs, sample, keep)
            videoSamples++
            // A microphone that never delivers must not fill the memory with waiting video.
            if (!started && timeUs > MAX_WAIT_US) leaveOutSound()
        }
        startIfReady()
    }

    /** Goes on without sound, if none was written yet. Call this at the end too, to write what still waits. */
    @Synchronized
    fun leaveOutSound() {
        if (started || !expected.remove(Track.SOUND)) return
        soundLeftOut = true
        held.removeAll { it.track == Track.SOUND }
        startIfReady()
    }

    private fun put(track: Track, timeUs: Long, sample: S, keep: (S) -> S) {
        if (started) sink.write(track, timeUs, sample) else held.add(Held(track, timeUs, keep(sample)))
    }

    private fun startIfReady() {
        if (started) return
        if (!expected.all { track -> track in formats && held.any { it.track == track } }) return
        sink.start(formats)
        started = true
        val samples = held.sortedBy { it.timeUs }
        held.clear()
        samples.forEach { sink.write(it.track, it.timeUs, it.sample) }
    }

    companion object {
        const val MAX_WAIT_US = 2_000_000L
    }
}
