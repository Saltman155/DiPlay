package com.disam.app.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.disam.app.TrackData
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Main-thread owner of the remote player's controls. Audio focus belongs to the audio pipeline. */
internal class MediaBridge(context: Context, private val sendKey: (Int) -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val decoder = Executors.newSingleThreadExecutor { Thread(it, "DiSam-artwork") }
    private var session: MediaSession? = null
    private var closed = false
    private var song: Song? = null
    private var artwork: Bitmap? = null
    private var coverBytes: ByteArray? = null
    private var decoding: Future<*>? = null

    private data class Song(val title: String, val artist: String, val album: String, val duration: Long)

    fun setActive(active: Boolean) {
        if (closed || active == (session != null)) return
        if (!active) {
            val old = session ?: return
            session = null
            clearTrack()
            old.setCallback(null)
            old.isActive = false
            old.release()
            return
        }
        val player = MediaSession(app, "DiSam")
        session = player
        player.setCallback(Controls(player), main)
        update(null)
        player.isActive = true
    }

    fun update(track: TrackData?) {
        val player = session ?: return
        val state = PlaybackState.Builder().setActions(ACTIONS)
        if (track == null) {
            clearTrack()
            player.setMetadata(null)
            state.setState(PlaybackState.STATE_STOPPED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
        } else {
            val next = Song(track.title, track.artist, track.album, track.durationMs)
            val previous = song
            val sameTrack = next.title == previous?.title && next.artist == previous.artist &&
                next.album == previous.album
            if (!sameTrack) clearTrack()
            song = next
            if (next != previous) publishMetadata()
            // Progress-only notifications can omit the cover. Do not decode the
            // same image again or re-send the whole bitmap on every clock tick.
            track.cover?.takeIf { it.size in 1..MAX_COVER_BYTES }?.let {
                if (!it.contentEquals(coverBytes)) decodeCover(it.copyOf())
            }
            state.setState(
                if (track.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                playbackPosition(track.positionMs, track.durationMs),
                if (track.playing) 1f else 0f,
            )
        }
        player.setPlaybackState(state.build())
    }

    private fun publishMetadata() {
        val item = song ?: return
        val data = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, item.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, item.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, item.album)
        if (item.duration > 0) data.putLong(MediaMetadata.METADATA_KEY_DURATION, item.duration)
        artwork?.let { data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session?.setMetadata(data.build())
    }

    private fun decodeCover(bytes: ByteArray) {
        decoding?.cancel(false)
        coverBytes = bytes
        decoding = decoder.submit {
            val image = try {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                val sample = coverSample(options.outWidth, options.outHeight) ?: return@submit
                options.inSampleSize = sample
                options.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@submit
            } catch (_: RuntimeException) {
                return@submit
            }
            main.post {
                if (coverBytes === bytes) {
                    artwork = image
                    publishMetadata()
                } else {
                    image.recycle()
                }
            }
        }
    }

    private fun clearTrack() {
        decoding?.cancel(false)
        decoding = null
        coverBytes = null
        artwork = null
        song = null
    }

    fun close() {
        setActive(false)
        closed = true
        decoder.shutdownNow()
    }

    private inner class Controls(private val owner: MediaSession) : MediaSession.Callback() {
        private fun forward(code: Int) {
            if (session === owner) sendKey(code)
        }

        override fun onPlay() = forward(KeyEvent.KEYCODE_MEDIA_PLAY)
        override fun onPause() = forward(KeyEvent.KEYCODE_MEDIA_PAUSE)
        override fun onStop() = forward(KeyEvent.KEYCODE_MEDIA_STOP)
        override fun onSkipToNext() = forward(KeyEvent.KEYCODE_MEDIA_NEXT)
        override fun onSkipToPrevious() = forward(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
            @Suppress("DEPRECATION")
            val event = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
            val code = mediaKey(event.keyCode) ?: return false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) forward(code)
            return true
        }
    }

    private companion object {
        const val MAX_COVER_BYTES = 4 * 1024 * 1024
        const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    }
}

internal fun mediaKey(code: Int): Int? = when (code) {
    KeyEvent.KEYCODE_HEADSETHOOK -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY,
    KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> code
    else -> null
}

internal fun playbackPosition(position: Long, duration: Long): Long = when {
    position < 0 -> PlaybackState.PLAYBACK_POSITION_UNKNOWN
    duration > 0 -> minOf(position, duration)
    else -> position
}

internal fun coverSample(width: Int, height: Int): Int? {
    if (width !in 1..16_384 || height !in 1..16_384) return null
    var sample = 1
    while (maxOf(width, height) > 256 * sample) sample *= 2
    return sample
}
