package com.disam.app

import android.Manifest.permission
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.disam.app.byd.BydGuidanceBridge
import com.disam.app.link.DISCOVERY_MODEL
import com.disam.app.link.SamLink
import com.disam.app.media.MediaBridge

internal class MainActivity : Activity(), LinkListener, TextureView.SurfaceTextureListener {
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val dialogs by lazy { Options(this, prefs) }
    private val link by lazy { SamLink(applicationContext, this) }
    private val media by lazy { MediaBridge(applicationContext, link::mediaKey) }
    private val guidance by lazy { BydGuidanceBridge(applicationContext, ::log) }
    private lateinit var stage: FrameLayout
    private lateinit var video: TextureView
    private lateinit var home: Dashboard
    private lateinit var badge: TextView
    private var surface: Surface? = null
    private var sourceW = 0
    private var sourceH = 0
    private var mode = "p2p"
    private var running = false
    private var connected = false
    private var casting = false
    private var showingHome = true
    private var message = "准备连接"
    private var pin = ""
    private var hud = false
    private var targetFps = 60
    private var frames: Int? = null
    private var musicFormat = "待确认"
    private val meter = FrameMeter()
    private var probe: MusicProbe? = null
    private val history = ArrayDeque<String>()
    private var pendingPermission = false

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                SessionService.STOP -> link.stop()
                SessionService.FAILED -> {
                    link.stop()
                    status("前台服务不可用，请查看诊断")
                }
                else -> link.usbChanged(intent)
            }
        }
    }

    private val sample = object : Runnable {
        override fun run() {
            if (!casting) return
            meter.sample()?.let {
                frames = it
                metrics()
            }
            stage.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashJournal.install(applicationContext)
        if (CrashJournal.previous() != null) message = "上次连接有记录，点「诊断」查看"
        mode = if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) "usb"
            else prefs.getString("mode", "p2p") ?: "p2p"
        stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        video = TextureView(this).apply {
            surfaceTextureListener = this@MainActivity
            setOnTouchListener { v, event -> link.touch(event, v.width, v.height) }
        }
        stage.addView(video, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        badge = action("DiSam", 13) { showHome(true) }.apply {
            tone(0xb3071a25.toInt(), MINT)
            contentDescription = "返回 DiSam 控制页"
            setOnLongClickListener {
                val params = layoutParams as FrameLayout.LayoutParams
                val top = params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP
                params.gravity = Gravity.END or if (top) Gravity.BOTTOM else Gravity.TOP
                layoutParams = params
                true
            }
        }
        stage.addView(badge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
        rebuildHome()
        stage.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) fit()
        }
        setContentView(stage)
        ContextCompat.registerReceiver(this, events, IntentFilter().apply {
            addAction(SessionService.STOP)
            addAction(SessionService.FAILED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            if (running) link.usbChanged(intent) else choose("usb")
        }
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        if (connected) link.syncTheme(config.uiMode)
        rebuildHome()
    }

    private fun rebuildHome() {
        if (::home.isInitialized) stage.removeView(home)
        home = Dashboard(this, ::settings, ::report, ::choose, ::primary, link::stop)
        stage.addView(home, MATCH_PARENT, MATCH_PARENT)
        showHome(showingHome)
    }

    private fun settings() {
        dialogs.settings(guidance.availability()) {
            if (running) {
                android.widget.Toast.makeText(this, "设置已保存，下次连接生效", android.widget.Toast.LENGTH_SHORT).show()
            }
            metrics()
        }
    }

    private fun choose(value: String) {
        if (running || pendingPermission) return
        mode = value
        prefs.edit().putString("mode", mode).apply()
        status("准备连接")
    }

    private fun primary() {
        when {
            casting -> showHome(false)
            running -> link.stop()
            !pendingPermission -> startChecked {
                CrashJournal.mark("start")
                val needed = (permissions(mode) + if (prefs.enabled(Option.MIC)) listOf(permission.RECORD_AUDIO)
                    else emptyList()).filterNot(::granted)
                if (needed.isEmpty()) prepare() else {
                    CrashJournal.mark("permissions")
                    pendingPermission = true
                    requestPermissions(needed.toTypedArray(), 100)
                }
            }
        }
    }

    private inline fun startChecked(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            pendingPermission = false
            CrashJournal.record(e)
            if (running) {
                link.stop()
                if (running) ended()
            }
            status("车机启动失败（${e.javaClass.simpleName}），请查看诊断")
        } finally {
            if (!running && !pendingPermission) CrashJournal.clearStage()
        }
    }

    private fun granted(name: String) = checkSelfPermission(name) == PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, result: IntArray) {
        super.onRequestPermissionsResult(code, names, result)
        if (code != 100 || !pendingPermission) return
        pendingPermission = false
        if (result.isEmpty()) {
            CrashJournal.clearStage()
            status("已取消授权")
            return
        }
        if (!permissions(mode).all(::granted)) {
            CrashJournal.clearStage()
            status(if (Build.VERSION.SDK_INT >= 33) "请在应用权限中允许使用附近的设备"
                else "请允许无线发现所需的定位和蓝牙权限")
            return
        }
        startChecked { prepare() }
    }

    @SuppressLint("MissingPermission") // Verified at entry and again after the Android grant dialog.
    private fun prepare() {
        if (running || isFinishing || isDestroyed) return
        if (mode != "usb") {
            if (!permissions(mode).all(::granted)) {
                status("缺少附近设备权限，请检查应用权限后重试")
                return
            }
            CrashJournal.mark("bluetooth")
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                status("请先开启车机蓝牙")
                return
            }
            val ble = adapter.bluetoothLeAdvertiser != null && adapter.bluetoothLeScanner != null
            if (!ble) {
                status("车机蓝牙广播或扫描不可用，请检查蓝牙设置或改用 USB")
                return
            }
            CrashJournal.mark("wifi")
            if (mode == "p2p" && getSystemService(WifiP2pManager::class.java) == null) {
                status("车机未提供 Wi-Fi 直连服务，请选择车机热点或 USB")
                return
            }
            if (mode == "p2p" && applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled != true) {
                status("请先开启车机 Wi-Fi，或选择车机热点")
                return
            }
        }
        if (mode == "ap") {
            CrashJournal.mark("hotspot")
            dialogs.hotspot { name, password ->
                startChecked { begin(name, password) }
            }
        } else begin("", "")
    }

    private fun fps() = if (prefs.enabled(Option.FAST)) 60 else 30

    private fun begin(ssid: String, password: String) {
        if (running || isFinishing || isDestroyed) return
        val (w, h) = projectionSize(stage.width, stage.height, prefs.enabled(Option.LIMIT), prefs.enabled(Option.HD720))
        val mic = prefs.enabled(Option.MIC) && granted(permission.RECORD_AUDIO)
        targetFps = fps()
        hud = prefs.enabled(Option.GUIDANCE)
        val config = LinkOptions(mode, targetFps, w, h, resources.displayMetrics.densityDpi,
            prefs.enabled(Option.BAND), prefs.enabled(Option.HEVC), prefs.enabled(Option.BEACON), ssid, password, mic)
        CrashJournal.mark("foreground")
        if (startForegroundService(Intent(this, SessionService::class.java)) == null) {
            status("车机未允许启动前台连接服务")
            return
        }
        running = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoSize(w, h)
        log("开始连接 $mode · ${if (config.hevc) "H.265 可用" else "H.264"} · 麦克风${if (mic) "开" else "关"}")
        link.start(config)
    }

    private fun showHome(value: Boolean) {
        showingHome = value || !casting
        home.visibility = if (showingHome) View.VISIBLE else View.GONE
        badge.visibility = if (showingHome) View.GONE else View.VISIBLE
        refresh()
    }

    private fun refresh() {
        home.update(mode, running, casting, message, pin)
        metrics()
    }

    private fun metrics() {
        home.metrics(if (running) targetFps else fps(), frames, musicFormat)
        badge.text = listOfNotNull("DiSam", frames?.let { "$it fps" },
            musicFormat.takeUnless { it == "待确认" }?.substringBefore(' ')).joinToString(" · ")
    }

    override fun status(text: String) {
        message = text
        refresh()
    }

    override fun log(text: String) {
        if (history.size == 30) history.removeFirst()
        history.addLast(text)
    }

    private fun report() {
        dialogs.report(buildString {
            val bits = if (android.os.Process.is64Bit()) "64" else "32"
            appendLine("DiSam ${BuildConfig.VERSION_NAME}   ·   Android ${Build.VERSION.RELEASE}   ·   $bits 位进程")
            link.failureReport()?.let {
                appendLine(it)
                appendLine()
            }
            CrashJournal.previous()?.let {
                appendLine(it)
                appendLine()
            }
            appendLine("ICCOA   $DISCOVERY_MODEL   ·   $mode")
            appendLine(message)
            val size = if (sourceW > 0 && sourceH > 0) "${sourceW}×$sourceH" else "尺寸待确认"
            appendLine("请求 ${if (running) targetFps else fps()} fps   ·   $size")
            appendLine("画面 ${frames?.let { "$it fps" } ?: "待测"}   ·   音乐 $musicFormat")
            appendLine(guidance.availability())
            appendLine()
            history.forEach { appendLine(it) }
        })
    }

    override fun pairing(pin: String) {
        if (pin.isNotEmpty()) CrashJournal.mark("pairing")
        this.pin = pin
        refresh()
    }

    override fun connected(value: Boolean) {
        if (value) CrashJournal.mark("connected")
        connected = value
        media.setActive(value)
        probe?.close()
        probe = null
        musicFormat = "待确认"
        if (value) {
            link.syncTheme(resources.configuration.uiMode)
            lateinit var current: MusicProbe
            current = MusicProbe { format ->
                runOnUiThread {
                    if (probe === current) {
                        musicFormat = format
                        log("音乐流 $format")
                        metrics()
                    }
                }
            }
            probe = current
            current.start()
        } else {
            guidance.update(null)
            projecting(false)
        }
        metrics()
    }

    override fun projecting(value: Boolean) {
        if (casting == value) return
        casting = value
        stage.removeCallbacks(sample)
        frames = null
        if (value) {
            CrashJournal.mark("projecting")
            meter.reset()
            stage.postDelayed(sample, 2_000)
        }
        showHome(!value)
    }

    override fun ended() {
        running = false
        connected(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { stopService(Intent(this, SessionService::class.java)) }
        CrashJournal.clearStage()
        refresh()
    }

    override fun navigation(data: NavData?) {
        if (hud && connected) guidance.update(data)
    }

    override fun music(data: TrackData?) = media.update(data)

    override fun videoSize(width: Int, height: Int) {
        sourceW = width
        sourceH = height
        fit()
    }

    private fun fit() {
        if (stage.width < 1 || stage.height < 1) return
        val (w, h) = fitVideo(stage.width, stage.height, sourceW, sourceH)
        val params = video.layoutParams
        if (params.width == w && params.height == h) return
        params.width = w
        params.height = h
        video.layoutParams = params
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture)
        link.surface(surface, width, height)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) =
        link.surface(surface, width, height)

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        link.surface(null, 0, 0)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (!connected || texture !== video.surfaceTexture) return
        if (!casting) link.displayed(surface)
        if (casting) meter.frame(texture.timestamp)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = !showingHome && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
        if (connected && (event.keyCode in mediaCodes || direction)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) link.mediaKey(event.keyCode)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Hardware back support on older head units")
    override fun onBackPressed() {
        when {
            !showingHome -> showHome(true)
            running -> link.stop()
            else -> finish()
        }
    }

    override fun onDestroy() {
        unregisterReceiver(events)
        stage.removeCallbacks(sample)
        link.close()
        probe?.close()
        probe = null
        guidance.close()
        media.close()
        surface?.release()
        surface = null
        runCatching { stopService(Intent(this, SessionService::class.java)) }
        CrashJournal.clearStage()
        super.onDestroy()
    }

    companion object {
        private val mediaCodes = setOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_HEADSETHOOK)
    }
}

internal fun permissions(mode: String, api: Int = Build.VERSION.SDK_INT): List<String> = buildList {
    if (mode == "usb") return@buildList
    if (api >= 31) {
        add(permission.BLUETOOTH_SCAN)
        add(permission.BLUETOOTH_CONNECT)
        add(permission.BLUETOOTH_ADVERTISE)
    }
    if (api >= 33) add(permission.NEARBY_WIFI_DEVICES) else {
        add(permission.ACCESS_COARSE_LOCATION)
        add(permission.ACCESS_FINE_LOCATION)
    }
}
