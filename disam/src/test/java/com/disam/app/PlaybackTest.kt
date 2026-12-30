package com.disam.app

import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val music = "createPlayer, type: STREAM_CAST_MUSIC, format: AudioFormat{"
    @Test fun reportsOnlyMusicInputFormat() {
        assertEquals("PCM  48 kHz", MusicFormat.read(music + "mimeType='audio/pcm', sampleRate=48000}"))
        assertEquals("AAC  44.1 kHz", MusicFormat.read(music + "mimeType='audio/mp4a-latm', sampleRate=44100}"))
        assertNull(MusicFormat.read("pcm@STREAM_CAST_MUSIC: 2816"))
        assertNull(MusicFormat.read(music.replace("MUSIC", "NAV") + "mimeType='audio/pcm'}"))
    }
    @Test fun countsOnlyNewFramesAndDisplaysIdle() {
        val meter = FrameMeter()
        meter.reset(500)
        for (stamp in 1L..120L) { meter.frame(stamp); meter.frame(stamp) }
        assertNull(meter.sample(2000))
        assertEquals(60, meter.sample(2500))
        assertEquals(0, meter.sample(4500))
    }
    @Test fun keepsAspectAndDoesNotUpscaleRequests() {
        assertEquals(1280 to 720, requestSize(1280, 720, 1920))
        assertEquals(1080 to 1920, requestSize(1440, 2560, 1920))
        assertEquals(1920 to 1080, fitVideo(1920, 1200, 1280, 720))
        assertEquals(405 to 720, fitVideo(1280, 720, 1080, 1920))
    }
    @Test fun defaultKeepsTheCarDisplayAndExistingLongEdgeLimits() {
        assertFalse(Option.HD720.default)
        assertEquals(1920 to 942, projectionSize(1920, 942, Option.LIMIT.default, Option.HD720.default))
        assertEquals(1920 to 1080, projectionSize(2560, 1440, limit = true, hd720 = false))
        assertEquals(2560 to 1440, projectionSize(2560, 1440, limit = false, hd720 = false))
        assertEquals(2160 to 3840, projectionSize(2880, 5120, limit = false, hd720 = false))
    }
    @Test fun standard720pFollowsOrientationAndOverridesTheLongEdgeLimit() {
        for (limit in listOf(false, true)) {
            assertEquals(1280 to 720, projectionSize(1920, 942, limit, hd720 = true))
            assertEquals(720 to 1280, projectionSize(942, 1920, limit, hd720 = true))
        }
    }
}
