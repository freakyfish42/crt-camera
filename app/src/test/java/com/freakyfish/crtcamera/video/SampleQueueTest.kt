package com.freakyfish.crtcamera.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleQueueTest {
    private val log = mutableListOf<String>()
    private val sink = object : SampleQueue.Sink<String, String> {
        override fun start(formats: Map<Track, String>) {
            log.add("start " + formats.toSortedMap().values.joinToString("+"))
        }

        override fun write(track: Track, timeUs: Long, sample: String) {
            log.add("$timeUs $sample")
        }
    }

    private fun SampleQueue<String, String>.video(timeUs: Long) = sample(Track.VIDEO, timeUs, "v") { "$it held" }
    private fun SampleQueue<String, String>.sound(timeUs: Long) = sample(Track.SOUND, timeUs, "s") { "$it held" }

    @Test
    fun silentVideoStartsAtItsFirstFrame() {
        val queue = SampleQueue(false, sink)
        queue.format(Track.VIDEO, "hevc")
        assertFalse(queue.started)
        queue.video(0)
        queue.video(40)
        assertEquals(listOf("start hevc", "0 v held", "40 v"), log)
        assertEquals(2, queue.videoSamples)
        assertFalse(queue.soundLeftOut)
    }

    @Test
    fun waitsForBothTracksThenWritesInOrderOfTime() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.video(0)
        queue.video(40)
        queue.format(Track.SOUND, "aac")
        assertTrue(log.isEmpty())
        queue.sound(10)
        queue.video(80)
        assertEquals(listOf("start hevc+aac", "0 v held", "10 s held", "40 v held", "80 v"), log)
    }

    @Test
    fun soundAfterTheEndOrOutOfOrderIsLeftOut() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.format(Track.SOUND, "aac")
        queue.video(0)
        queue.sound(5)
        queue.sound(5)
        queue.sound(3)
        queue.setSoundEnd(40)
        queue.sound(39)
        queue.sound(40)
        assertEquals(listOf("start hevc+aac", "0 v held", "5 s held", "39 s"), log)
    }

    @Test
    fun aDeadMicrophoneDoesNotHoldTheVideoBack() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.video(0)
        queue.video(SampleQueue.MAX_WAIT_US)
        assertTrue(log.isEmpty())
        queue.video(SampleQueue.MAX_WAIT_US + 1)
        assertEquals("start hevc", log[0])
        assertEquals(4, log.size)
        queue.format(Track.SOUND, "aac")
        queue.sound(50)
        assertEquals(4, log.size)
        assertTrue(queue.soundLeftOut)
    }

    @Test
    fun shortVideoIsWrittenAtTheEndWithoutSound() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.video(0)
        queue.leaveOutSound()
        assertEquals(listOf("start hevc", "0 v held"), log)
    }

    @Test
    fun nothingIsStartedWithoutVideo() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.format(Track.SOUND, "aac")
        queue.sound(1)
        queue.leaveOutSound()
        assertFalse(queue.started)
        assertTrue(log.isEmpty())
    }

    @Test
    fun soundThatWasWrittenStaysWhenTheMicrophoneStops() {
        val queue = SampleQueue(true, sink)
        queue.format(Track.VIDEO, "hevc")
        queue.format(Track.SOUND, "aac")
        queue.video(0)
        queue.sound(1)
        queue.leaveOutSound()
        queue.video(40)
        assertFalse(queue.soundLeftOut)
        assertEquals("40 v", log.last())
    }
}
