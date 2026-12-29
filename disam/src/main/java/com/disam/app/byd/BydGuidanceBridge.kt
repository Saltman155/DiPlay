package com.disam.app.byd

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.disam.app.NavData
import com.shilapi.xcertplay.hud.BydHudProtocol
import java.util.Locale

/** Main-thread entry. The host supplies data only while the driver has opted in. */
class BydGuidanceBridge(context: Context, private val log: (String) -> Unit) {
    private val app = context.applicationContext
    private val cluster = listOf(AMAP, AMAP_DILINK3).firstOrNull { name ->
        runCatching { stock(app.packageManager.getApplicationInfo(name, 0)) }.getOrDefault(false)
    }
    private val hud = runCatching {
        val info = app.packageManager.getServiceInfo(ComponentName(HudGateway.PACKAGE, HudGateway.SERVICE), 0)
        val permission = info.permission
        info.enabled && info.exported && stock(info.applicationInfo) &&
            (permission.isNullOrBlank() || app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
    }.getOrDefault(false)
    private var closed = false
    private var session: Session? = null

    fun availability(): String {
        val outputs = mutableListOf<String>()
        if (cluster == AMAP) outputs += "高德仪表"
        if (cluster == AMAP_DILINK3) outputs += "DiLink 3 高德仪表（需已有简易导航模式）"
        if (hud) outputs += "SOME/IP 抬头显示"
        return if (outputs.isEmpty()) "未检测到可用的比亚迪导航显示服务"
        else "检测到" + outputs.joinToString("、") + "，显示效果取决于车机固件"
    }

    fun update(nav: NavData?) {
        if (closed || (cluster == null && !hud)) return
        val frame = GuidanceMapper.from(nav)
        if (frame == null && session == null) return
        val output = session ?: Session().also { session = it }
        output.offer(frame, SystemClock.elapsedRealtime())
    }

    fun close() {
        if (closed) return
        closed = true
        session?.finish()
        session = null
    }

    // All IPC, asset loads, callbacks and expiry run on the same worker. The main thread never
    // waits for the vendor gateway. Only frames actually sent by this instance need clearing.
    private inner class Session {
        private val thread = HandlerThread("DiSam-BYD-navigation").apply { start() }
        private val worker = Handler(thread.looper)
        private val main = Handler(Looper.getMainLooper())
        private val gateway = if (hud) HudGateway(app, worker, ::notice) else null
        private val window = GuidanceWindow()
        private var lastCluster: Guidance? = null
        private var nextClusterSend = 0L
        private var clusterError = false
        private var clears = 0
        private val tick = Runnable { publish() }
        @Volatile private var stopping = false

        fun offer(frame: Guidance?, at: Long) {
            worker.post {
                if (stopping) return@post
                val previous = window.current(at)
                window.update(frame, at)
                if (previous != frame || (frame == null && lastCluster != null)) {
                    clears = 0
                    publish()
                }
            }
        }

        fun finish() {
            stopping = true
            worker.post {
                worker.removeCallbacks(tick)
                window.update(null, 0)
                sendCluster(null)
                gateway?.release()
                thread.quitSafely()
            }
        }

        private fun notice(text: String) {
            main.post { if (!closed) log(text) }
        }

        private fun publish() {
            worker.removeCallbacks(tick)
            if (stopping) return
            val now = SystemClock.elapsedRealtime()
            val frame = window.current(now)
            if (cluster != null && (frame != lastCluster || (frame != null && now >= nextClusterSend))) {
                sendCluster(frame)
                nextClusterSend = now + 5_000L
            }
            if (frame != null) {
                gateway?.show(frame, now)
            } else {
                val hudCleared = gateway?.clear() ?: true
                if ((lastCluster == null && hudCleared) || ++clears >= 3) {
                    gateway?.release()
                    lastCluster = null
                    return
                }
            }
            worker.postDelayed(tick, BydHudProtocol.REPEAT_MILLIS)
        }

        private fun sendCluster(frame: Guidance?) {
            val target = cluster ?: return
            if (frame == null && lastCluster == null) return
            try {
                app.sendBroadcast(clusterIntent(target, frame))
                lastCluster = frame
                clusterError = false
            } catch (_: RuntimeException) {
                if (!clusterError) notice("高德仪表未接受导航广播，请检查车机兼容性")
                clusterError = true
            }
        }
    }

    private companion object {
        const val AMAP = "com.byd.amapservice"
        const val AMAP_DILINK3 = "com.example.amapservice"

        fun stock(info: ApplicationInfo) = info.enabled &&
            (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }
}

// DiPlay BydClusterBridge and the stock AMap adapter use this platform-only receiver flag.
private const val FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000

// The BYD flag is intentionally outside API 36's public @IntDef. Only use it
// on the package-targeted navigation broadcast sent to a verified system adapter.
@SuppressLint("WrongConstant")
private fun Intent.includeBackgroundAdapter() {
    addFlags(FLAG_RECEIVER_INCLUDE_BACKGROUND)
}

// Same targeted AMap broadcast as DiPlay's BydClusterBridge. A missing route ETA is not zero.
internal fun clusterIntent(target: String, frame: Guidance?): Intent =
    Intent("AUTONAVI_STANDARD_BROADCAST_SEND").apply {
        setPackage(target)
        includeBackgroundAdapter()
        putExtra("IS_BYD_MAP", true)
        putExtra("IS_BYD_BAIDU_MAP", false)
        putExtra("KEY_TYPE", if (frame == null) 10019 else 10001)
        putExtra("EXTRA_STATE", if (frame == null) 9 else 0)
        putExtra("EXTRA_IS_FOREGROUND", if (frame == null) 1 else 0)
        putExtra("NEW_ICON", frame?.turn?.cluster ?: -1)
        putExtra("SEG_REMAIN_DIS", frame?.meters ?: -1)
        putExtra("NEXT_ROAD_NAME", frame?.road.orEmpty())
        putExtra("ROUTE_REMAIN_DIS", -1)
        putExtra("ROUTE_REMAIN_TIME", -1)
        if (frame != null) {
            putExtra("TYPE", 0)
            putExtra("ROUNG_ABOUT_NUM", 0)
            if (target == "com.example.amapservice") {
                val text = when {
                    frame.meters < 1000 -> "${frame.meters} m"
                    frame.meters < 9950 -> String.format(Locale.US, "%.1f km", frame.meters / 1000.0)
                    else -> "${maxOf(10, frame.meters / 1000)} km"
                }
                putExtra("SEG_REMAIN_DIS_AUTO", text)
            }
        }
    }
