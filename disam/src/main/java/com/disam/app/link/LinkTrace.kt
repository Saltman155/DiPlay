package com.disam.app.link

import android.os.Process
import com.disam.app.LinkOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Per-button-press history. Record status before the reconnect policy coalesces callbacks. */
internal class LinkTrace {
    private var attempt = Attempt(1)
    private var retained: Attempt? = null
    private var retrying = false

    private class Attempt(val number: Int) {
        var start = -1L
        var peak = 0
        var peakAt = 0L
        var stoppedAt = 0L
        var since = 0L
        val steps = mutableListOf<Int>()
        val errors = mutableListOf<String>()
        @Volatile var evidence = ""
    }

    fun retry() { retrying = true }

    fun progress(value: Int, now: Long, wall: Long) {
        // Both a disconnect and an SDK permission prompt can reset progress to zero.
        if (value !in 1..100) return
        if (retrying) {
            attempt = Attempt(attempt.number + 1)
            retrying = false
        }
        val a = attempt
        if (a.start < 0) {
            a.start = now
            a.since = wall - 200
        }
        if (value > a.peak) {
            a.peak = value
            a.peakAt = now
            if (a.steps.size < 12) a.steps.add(value)
        }
    }

    /** Sample once per failed attempt. A late sample always belongs to the original attempt. */
    fun state(state: Int, param: Int, now: Long, wall: Long,
              sample: (Long, (String) -> Unit) -> Unit = { _, _ -> }) {
        if (state != 1 && state != 3 && state != 5) return
        val a = attempt
        val elapsed = if (a.peak > 0) " +${(now - a.peakAt).coerceAtLeast(0)} ms" else ""
        val event = "${stateLabel(state)}（$state/$param）$elapsed"
        if (a.errors.size >= 4 || event == a.errors.lastOrNull()) return
        if (a.errors.isEmpty()) a.stoppedAt = wall
        a.errors.add(event)
        if (a.peak >= (retained?.peak ?: 0)) retained = a
        if (a.errors.size == 1 && a.peak >= 70 && a.peak < 100) {
            a.evidence = "正在核对本次投屏事件"
            sample(maxOf(a.since, wall - 12_000)) { summary -> a.evidence = summary }
        }
    }

    fun report(): String? {
        val a = retained ?: return null
        return buildString {
            val at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(a.stoppedAt))
            append("$at · 第 ${a.number} 轮 · 最高 ${a.peak}%")
            if (a.peak > 0) append(" · ${phaseLabel(a.peak)}")
            for (event in a.errors) append("\n$event")
            if (a.evidence.isNotEmpty()) append("\n${a.evidence}")
            if (a.steps.isNotEmpty()) append("\n进度  ${a.steps.joinToString(" → ")}")
        }
    }
}

internal fun stateLabel(state: Int): String = when (state) {
    1 -> "连接断开"
    2 -> "连接完成"
    3 -> "连接失败"
    4 -> "投屏就绪"
    5 -> "投屏停止"
    6 -> "返回主页"
    7 -> "恢复投屏"
    else -> "状态变化"
}

internal fun phaseLabel(phase: Int): String = when (phase) {
    10 -> "收到手机信息"
    20 -> "准备网络"
    30 -> "已发送连接地址"
    40 -> "网络就绪"
    50 -> "核对配对码"
    60 -> "配对通过"
    70 -> "收到手机地址"
    80 -> "等待视频初始化"
    90 -> "视频已初始化"
    100 -> "连接完成"
    else -> "正在连接手机"
}

/** Only this app's SDK tags, one bounded read after failure. Never retain a raw log line. */
internal object ChannelEvents {
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "DiSam-events") }
    private const val UNKNOWN = "未读到相关事件，原因待确认"

    fun read(since: Long, result: (String) -> Unit) {
        reader.execute {
            var job: java.lang.Process? = null
            val summary = try {
                val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(since))
                val tags = listOf("UCarAdapter", "ControlManager", "SinkNative", "CastManager", "TimerManager")
                    .flatMap { listOf("UCar_$it:I", "easylog_$it:I") }
                val command = listOf("logcat", "-d", "-v", "raw", "-T", stamp, "--pid=${Process.myPid()}") +
                    tags + "*:S"
                job = ProcessBuilder(command).redirectErrorStream(true).start()
                job.inputStream.bufferedReader().useLines { summarize(it.take(2000)) }
            } catch (_: Exception) {
                UNKNOWN
            } finally {
                job?.destroy()
            }
            result(summary)
        }
    }

    fun summarize(lines: Sequence<String>): String {
        val events = linkedSetOf<String>()
        for (line in lines) {
            val message = line.trimStart()
            val label = when {
                message.startsWith("onNativeWfdSinkStarted,") -> "接收端启动"
                message.startsWith("onNativeCastVideoInitialized,") -> "视频初始化"
                message.startsWith("onNativeCastAudioInitialized,") -> "音频初始化"
                message.startsWith("onNativeWfdSinkStopped,") || message.startsWith("onWfdSinkStopped,") -> "接收端停止"
                message.startsWith("onHeartbeat, timeStamp") -> "收到手机心跳"
                message.startsWith("sendHeartBeat to phone succeeded") -> "发出心跳"
                message.startsWith("onSendHeartBeatError") || message.startsWith("failed to sendHeartBeat") -> "发送心跳失败"
                message.startsWith("onHeartBeatTimeout") || message.startsWith("heart beat time out") -> "心跳超时"
                message.startsWith("onConnectTimeout") || message.startsWith("connect time out") -> "连接超时"
                message.startsWith("MDevice is null, can not cast") -> "接收端缺少手机地址"
                message.startsWith("Start control channel error") || message.startsWith("control socket channel init failed") -> "控制通道启动失败"
                message.startsWith("control channel not ready") -> "控制通道未就绪"
                else -> continue
            }
            events.add(label)
        }
        return if (events.isEmpty()) UNKNOWN else "本机事件  " + events.joinToString(" → ")
    }
}

/** Keep only a redacted configuration label, never a LinkOptions containing hotspot credentials. */
internal class TraceBook {
    private var serial = 0
    private val recent = ArrayDeque<Pair<String, LinkTrace>>()

    fun begin(options: LinkOptions): LinkTrace {
        val codec = if (options.hevc) "H.265 可用" else "H.264"
        val title = "手动连接 #${++serial} · ${options.transport} · ${options.width}×${options.height} · ${options.fps} fps · $codec"
        if (recent.size == 2) recent.removeFirst()
        return LinkTrace().also { recent.addLast(title to it) }
    }

    fun report(): String? = recent.reversed().mapNotNull { (title, trace) ->
        trace.report()?.let { "$title\n$it" }
    }.joinToString("\n\n").ifEmpty { null }
}
