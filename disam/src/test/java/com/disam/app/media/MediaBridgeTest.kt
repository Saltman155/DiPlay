package com.disam.app.media

import android.media.session.PlaybackState
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaBridgeTest {
    @Test fun preservesTransportKeysAndLeavesVolumeAndCallsAlone() {
        for (key in listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )) assertEquals(key, mediaKey(key))
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, mediaKey(KeyEvent.KEYCODE_HEADSETHOOK))
        assertNull(mediaKey(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(mediaKey(KeyEvent.KEYCODE_CALL))
    }

    @Test fun positionReflectsMissingClockOrDuration() {
        assertEquals(PlaybackState.PLAYBACK_POSITION_UNKNOWN, playbackPosition(-42L, 100L))
        assertEquals(50L, playbackPosition(50L, 0L))
        assertEquals(100L, playbackPosition(101L, 100L))
    }

    @Test fun limitsArtworkBeforeAllocatingPixels() {
        assertEquals(1, coverSample(256, 256))
        assertEquals(2, coverSample(257, 128))
        assertEquals(16, coverSample(1000, 3840))
        assertNull(coverSample(-1, 0))
        assertNull(coverSample(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
