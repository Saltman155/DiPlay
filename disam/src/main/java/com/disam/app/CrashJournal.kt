package com.disam.app

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/** One private report. No raw exception messages, thread names, extras or logcat. */
internal object CrashJournal {
    @Volatile private var store: CrashStore? = null

    @Synchronized fun install(context: Context) {
        if (store != null) return
        val app = context.applicationContext
        val journal = try {
            CrashStore(app.getSharedPreferences("connection_journal", Context.MODE_PRIVATE)) { since ->
                exitReason(app, since)
            }
        } catch (_: Exception) {
            return
        }
        store = journal
        // Never replace the platform's crash handling or recursively wrap it on recreation.
        val next = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                journal.record(error, fatal = true)
            } finally {
                next.uncaughtException(thread, error)
            }
        }
    }

    fun mark(stage: String) { store?.mark(stage) }
    fun clearStage() { store?.clearStage() }
    fun previous(): String? = store?.report
    fun record(error: Throwable) { store?.record(error, fatal = false) }

    private fun exitReason(app: Context, since: Long): String? {
        if (Build.VERSION.SDK_INT < 30 || since <= 0L) return null
        return try {
            val manager = app.getSystemService(ActivityManager::class.java) ?: return null
            val last = manager.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull()
                ?: return null
            if (last.timestamp < since || last.processName != app.packageName) return null
            when (last.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "系统记录了原生崩溃"
                ApplicationExitInfo.REASON_CRASH -> "系统记录了应用崩溃"
                ApplicationExitInfo.REASON_ANR -> "系统记录了应用无响应"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "系统因内存不足结束了进程"
                ApplicationExitInfo.REASON_USER_REQUESTED -> "系统记录了用户请求结束进程"
                else -> null
            }
        } catch (_: Exception) {
            null // Some head-unit ROMs do not expose process exit history.
        }
    }
}

// Commit only at coarse session transitions. Async writes may not survive a native abort.
@SuppressLint("ApplySharedPref")
internal class CrashStore(private val prefs: SharedPreferences, exitReason: (Long) -> String?) {
    @Volatile var report: String? = prefs.getString("failure", null) ?: lastStage()?.let { stage ->
        val why = exitReason(prefs.getLong("time", 0L)) ?: "连接未记录正常结束，原因未确认"
        "上次连接 · $stage\n$why"
    }
        private set

    init {
        // Freeze an incomplete run's status so a later unrelated exit cannot reclassify it.
        if (prefs.contains("stage")) prefs.edit().clear().putString("failure", report).commit()
    }

    private fun lastStage(): String? = prefs.getString("stage", null)?.let(stages::get)

    fun mark(stage: String) {
        if (stage !in stages) return
        try {
            val edit = prefs.edit()
            if (stage == "start") edit.remove("failure")
            edit.putString("stage", stage).putLong("time", System.currentTimeMillis()).commit()
        } catch (_: Exception) {
            // Diagnostic storage is optional.
        }
    }

    fun clearStage() {
        try {
            prefs.edit().remove("stage").remove("time").commit()
        } catch (_: Exception) {
            // Do not interfere with disconnection.
        }
    }

    fun record(error: Throwable, fatal: Boolean) {
        try {
            val title = if (fatal) "未捕获异常" else "连接异常"
            val summary = "$title · ${lastStage() ?: "阶段未知"}\n${trace(error)}"
            report = summary
            prefs.edit().putString("failure", summary).commit()
        } catch (_: Exception) {
            // A broken journal must never replace the original error.
        }
    }

    private fun trace(error: Throwable): String {
        // Put the innermost cause and its stack at the top of a head-unit screenshot.
        val causes = generateSequence(error) { it.cause }.take(12).toList().asReversed()
        return buildString {
            causes.take(3).forEachIndexed { index, cause ->
                if (index > 0) append("\n外层  ")
                append(symbol(cause.javaClass.name))
                for (frame in cause.stackTrace.take(if (index == 0) 7 else 2)) {
                    append("\n  ").append(symbol(frame.className)).append('.').append(symbol(frame.methodName))
                    if (frame.lineNumber > 0) append(" #").append(frame.lineNumber)
                }
            }
        }
    }

    private fun symbol(text: String) = if (text.matches(identifier)) text else "?"

    private companion object {
        val identifier = Regex("""[A-Za-z_$][A-Za-z0-9_.$]{0,95}|<init>|<clinit>""")
        val stages = mapOf(
            "start" to "开始连接", "permissions" to "申请连接权限", "bluetooth" to "检查蓝牙",
            "wifi" to "检查 Wi-Fi", "hotspot" to "配置车机热点", "foreground" to "请求前台服务",
            "service" to "启动前台服务", "config" to "配置 ICCOA", "init" to "初始化 ICCOA",
            "usbLibrary" to "加载 USB 库 libusbio", "videoLibrary" to "加载投屏库 libovmsink",
            "binding" to "绑定 ICCOA 连接服务", "ready" to "ICCOA 已就绪", "usb" to "检测 USB", "advertise" to "启动蓝牙广播",
            "pairing" to "配对", "connected" to "手机已连接", "cast" to "启动投屏",
            "projecting" to "正在投屏", "stop" to "断开连接",
        )
    }
}
