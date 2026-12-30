package com.disam.app.link

import com.disam.app.LinkOptions
import org.junit.Assert.*
import org.junit.Test

class LinkTraceTest {
    @Test fun progressResetAndTheFirstDisconnectDoNotHideTheSecondCallback() {
        val trace = LinkTrace()
        for (phase in listOf(10, 20, 20, 60, 70, 80, 0)) trace.progress(phase, phase * 10L, 15_000)
        var reads = 0
        trace.state(5, -1, 920, 16_000) { since, result ->
            reads++
            assertEquals(14_800, since)
            result("接收端停止")
        }
        trace.state(1, -1, 950, 16_030) { _, _ -> reads++ }
        val text = checkNotNull(trace.report())
        assertEquals(1, reads)
        assertTrue(text.contains("最高 80%"))
        assertTrue(text.contains("等待视频初始化"))
        assertTrue(text.contains("投屏停止（5/-1） +120 ms"))
        assertTrue(text.contains("连接断开（1/-1） +150 ms"))
        assertTrue(text.contains("10 → 20 → 60 → 70 → 80"))
        assertTrue(text.contains("接收端停止"))
    }

    @Test fun earlierFailureSurvivesDiscoveryRetryButLateEvidenceCannotLeakIntoANewFailure() {
        val trace = LinkTrace()
        var respond: ((String) -> Unit)? = null
        trace.progress(80, 10, 1_000)
        trace.state(1, -1, 20, 15_000) { since, result ->
            assertEquals(3_000L, since)
            respond = result
        }
        trace.retry()
        trace.progress(10, 100, 18_000)
        trace.state(3, 10003, 200, 19_000)
        assertTrue(checkNotNull(trace.report()).contains("最高 80%"))
        trace.retry()
        trace.progress(90, 240, 21_000)
        trace.state(3, 10006, 400, 22_000) { _, result -> result("本轮连接超时") }
        checkNotNull(respond).invoke("先前会话")
        val report = checkNotNull(trace.report())
        assertTrue(report.contains("最高 90%"))
        assertTrue(report.contains("3/10006"))
        assertTrue(report.contains("本轮连接超时"))
        assertFalse(report.contains("先前会话"))
    }

    @Test fun onlyAllowlistedEventLabelsSurviveAndNoMissingEvidenceIsInferred() {
        val summary = ChannelEvents.summarize(sequenceOf(
            "onNativeWfdSinkStarted, session: PRIVATE",
            "onHeartbeat, timeStamp = PRIVATE",
            "onHeartbeat, timeStamp = PRIVATE",
            "onNativeCastVideoInitialized, deviceId: PRIVATE",
            "onNativeCastAudioInitialized, deviceId: PRIVATE",
            "received PRIVATE",
            "onHeartBeatTimeout",
            "onNativeWfdSinkStopped, session: PRIVATE",
            "onWfdSinkStopped, sessionId: PRIVATE"))
        assertEquals("本机事件  接收端启动 → 收到手机心跳 → 视频初始化 → 音频初始化 → 心跳超时 → 接收端停止", summary)
        assertEquals("未读到相关事件，原因待确认", ChannelEvents.summarize(sequenceOf("PRIVATE")))
        assertTrue(ChannelEvents.summarize(sequenceOf("failed to sendHeartBeat")).contains("发送心跳失败"))
    }

    @Test fun twoManualAttemptsAreLabeledAndNoCredentialsAreStored() {
        val book = TraceBook()
        val options = LinkOptions("ap", 60, 1920, 942, 160, false, false, false, "PRIVATE-WIFI", "PRIVATE-PASS")
        assertNull(book.report())
        for (n in 1..3) {
            val trace = book.begin(options.copy(fps = if (n == 3) 30 else 60))
            trace.progress(80, 0, 0)
            trace.state(1, -1, 200, 200) { _, result -> result("心跳超时") }
        }
        val summary = checkNotNull(book.report())
        assertTrue(summary.contains("#3 · ap · 1920×942 · 30 fps"))
        assertTrue(summary.contains("#2 · ap · 1920×942 · 60 fps"))
        assertTrue(summary.indexOf("#3") < summary.indexOf("#2"))
        assertFalse(summary.contains("#1"))
        assertFalse(summary.contains("PRIVATE"))
    }
}
