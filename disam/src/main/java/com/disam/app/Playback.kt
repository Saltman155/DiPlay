package com.disam.app

import android.os.Process
import android.os.SystemClock
import java.io.Closeable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Count fresh buffers presented to TextureView. A display's refresh rate is not the stream rate. */
internal class FrameMeter {
    private var start = 0L
    private var count = 0
    private var lastStamp = -1L

    fun reset(now: Long = SystemClock.elapsedRealtime()) {
        start = now
        count = 0
        lastStamp = -1
    }

    fun frame(stamp: Long) {
        if (stamp > 0 && stamp == lastStamp) return
        lastStamp = stamp
        count++
    }

    fun sample(now: Long = SystemClock.elapsedRealtime()): Int? {
        val ms = now - start
        if (ms < 2000) return null
        val value = (count * 1000.0 / ms).roundToInt()
        count = 0
        start = now
        return value
    }
}

internal object MusicFormat {
    private val rate = Regex("""sampleRate=(\d{4,6})\b""")

    fun read(line: String): String? {
        // AudioTrack and decoder output are PCM even when the transport is AAC.
        if (!line.contains("createPlayer, type: STREAM_CAST_MUSIC, format: ")) return null
        val format = when {
            line.contains("mimeType='audio/pcm'") -> "PCM"
            line.contains("mimeType='audio/mp4a-latm'") -> "AAC"
            else -> return "其他格式"
        }
        val hz = rate.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return format
        return format + "  " + (hz / 1000.0).toString().removeSuffix(".0") + " kHz"
    }
}

/**
 * The vendor SDK has no public music-format callback. Limit input to this process and
 * the SDK player's tag, extract the format only, and never save or forward raw lines.
 */
internal class MusicProbe(private val onFormat: (String) -> Unit) : Closeable {
    @Volatile private var worker: java.lang.Process? = null
    @Volatile private var stopped = false

    fun start() {
        val since = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        Thread({
            try {
                val job = ProcessBuilder(
                    "logcat", "-v", "raw", "-T", since, "--pid=" + Process.myPid(),
                    "UCar_AudioPlayerMgr:I", "easylog_AudioPlayerMgr:I", "*:S"
                ).redirectErrorStream(true).start()
                worker = job
                if (!stopped) job.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (stopped) break
                        MusicFormat.read(line)?.let(onFormat)
                    }
                }
            } catch (_: Exception) {
                // Some ROMs disable logcat for apps. No evidence means "unconfirmed".
            } finally {
                worker?.destroy()
                worker = null
            }
        }, "DiSam-music-format").start()
    }

    override fun close() {
        stopped = true
        worker?.destroy()
    }
}

internal fun fitVideo(w: Int, h: Int, sourceW: Int, sourceH: Int): Pair<Int, Int> {
    if (sourceW <= 0 || sourceH <= 0 || w <= 0 || h <= 0) return w to h
    val scale = minOf(w.toDouble() / sourceW, h.toDouble() / sourceH)
    return (sourceW * scale).roundToInt().coerceAtLeast(1) to (sourceH * scale).roundToInt().coerceAtLeast(1)
}

/** Select the requested stream size. fitVideo fits the resulting stream to the actual display. */
internal fun projectionSize(w: Int, h: Int, limit: Boolean, hd720: Boolean): Pair<Int, Int> {
    if (!hd720) return requestSize(w, h, if (limit) 1920 else 3840)
    return if (w >= h) 1280 to 720 else 720 to 1280
}

/** Scale only if needed, preserving aspect and even encoder dimensions. */
internal fun requestSize(w: Int, h: Int, cap: Int): Pair<Int, Int> {
    val scale = minOf(1.0, cap.coerceIn(960, 3840).toDouble() / maxOf(w, h, 1))
    return ((w * scale / 2).roundToInt() * 2).coerceAtLeast(2) to
        ((h * scale / 2).roundToInt() * 2).coerceAtLeast(2)
}
