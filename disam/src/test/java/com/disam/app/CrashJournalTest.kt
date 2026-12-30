package com.disam.app

import android.app.Application
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
@ConscryptMode(ConscryptMode.Mode.OFF)
class CrashJournalTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("test_journal", Context.MODE_PRIVATE)

    @Test fun interruptedRunIsInconclusiveWithoutExitHistory() {
        val live = CrashStore(prefs) { null }
        live.mark("start")
        live.mark("init")
        live.mark("SECRET-network-name")
        assertFalse(prefs.all.toString().contains("SECRET"))
        val restored = CrashStore(prefs) { null }
        val summary = checkNotNull(restored.report)
        assertTrue(summary.contains("初始化 ICCOA"))
        assertTrue(summary.contains("原因未确认"))
        assertEquals(summary, CrashStore(prefs) { "unrelated" }.report)
        restored.mark("start")
        restored.clearStage()
        assertNull(CrashStore(prefs) { null }.report)
    }

    @Test fun onlyUnfinishedRunsConsultSystemHistory() {
        val live = CrashStore(prefs) { error("No previous stage") }
        live.mark("advertise")
        val restored = CrashStore(prefs) { timestamp ->
            assertTrue(timestamp > 0)
            "系统记录了原生崩溃"
        }
        assertEquals("上次连接 · 启动蓝牙广播\n系统记录了原生崩溃", restored.report)
    }

    @Test fun nestedCauseComesFirstAndNoRawMessagesAreStored() {
        val live = CrashStore(prefs) { null }
        live.mark("bluetooth")
        val reason = SecurityException("SECRET-pin-654321").apply {
            stackTrace = arrayOf(StackTraceElement("android.bluetooth.Radio", "start", "SECRET-file", 42))
        }
        val failure = IllegalStateException("SECRET-network", reason).apply {
            stackTrace = arrayOf(StackTraceElement("com.disam.app.Test", "onClick", "SECRET-path", 12))
        }
        live.record(failure, fatal = false)
        live.clearStage()
        val text = checkNotNull(live.report)
        assertTrue(text.contains("检查蓝牙"))
        assertTrue(text.contains("android.bluetooth.Radio.start #42"))
        assertTrue(text.contains("com.disam.app.Test.onClick #12"))
        assertTrue(text.contains("SecurityException"))
        assertTrue(text.indexOf("SecurityException") < text.indexOf("IllegalStateException"))
        assertFalse(prefs.all.toString().contains("SECRET"))
        assertEquals(text, CrashStore(prefs) { null }.report)
    }

    @Test fun installationIsIdempotentAndPreservesPlatformHandler() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        val failure = IllegalStateException("SECRET")
        var count = 0
        try {
            Thread.setDefaultUncaughtExceptionHandler { thread, exception ->
                assertSame(Thread.currentThread(), thread)
                assertSame(failure, exception)
                count++
            }
            CrashJournal.install(app)
            val first = checkNotNull(Thread.getDefaultUncaughtExceptionHandler())
            CrashJournal.install(app)
            assertSame(first, Thread.getDefaultUncaughtExceptionHandler())
            CrashJournal.mark("service")
            first.uncaughtException(Thread.currentThread(), failure)
            assertEquals(1, count)
            val report = checkNotNull(CrashJournal.previous())
            assertTrue(report.contains("未捕获异常 · 启动前台服务"))
            assertFalse(report.contains("SECRET"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(old)
        }
    }
}
