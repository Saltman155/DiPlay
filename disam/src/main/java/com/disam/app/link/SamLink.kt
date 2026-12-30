package com.disam.app.link

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import com.disam.app.CrashJournal
import com.disam.app.LinkListener
import com.disam.app.LinkOptions
import com.disam.app.NavData
import com.disam.app.TrackData
import com.disam.app.ble.FallbackBle
import com.share.connect.WifiOwnerConfig
import com.ucar.vehiclesdk.ICarConnectListener
import com.ucar.vehiclesdk.ICarInitCallback
import com.ucar.vehiclesdk.IPhoneDataListener
import com.ucar.vehiclesdk.UCarAdapter
import com.ucar.vehiclesdk.UCarCommon
import com.ucar.vehiclesdk.UCarCommon.KeyCodeType
import com.ucar.vehiclesdk.UCarCommon.KeyEventActionType
import com.ucar.vehiclesdk.UCarConnectState
import java.util.concurrent.Executors

/** One foreground owner. UI operations and SDK callbacks are serialized on the main thread. */
class SamLink(context: Context, private val listener: LinkListener) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val carId by lazy { persistentCarId(app) }
    private val fallback = FallbackBle(app) { listener.log(it) }
    private val traces = TraceBook()
    fun failureReport(): String? = traces.report()
    @Volatile private var current: Session? = null
    private var closed = false
    private var output: Surface? = null
    private var viewWidth = 0
    private var viewHeight = 0

    // deInit waits for the SDK's worker. Never wait on the UI thread, or race the next init.
    private companion object {
        val lifecycle = Executors.newSingleThreadExecutor { Thread(it, "DiSam-link") }
    }

    fun start(options: LinkOptions) {
        if (closed) return
        if (options.transport !in setOf("p2p", "ap", "usb") || options.width < 1 || options.height < 1) {
            listener.status("请检查连接方式和画面尺寸")
            if (current == null) listener.ended()
            return
        }
        if (options.transport == "ap" &&
            (options.ssid.toByteArray().size !in 9..32 || options.password.length !in 8..63)
        ) {
            listener.status("热点名称需为 9–32 字节，密码需为 8–63 个字符")
            if (current == null) listener.ended()
            return
        }
        stopSession()
        listener.status("正在启动三星车联接收服务")
        val session = Session(options, traces.begin(options))
        current = session
        session.begin()
    }

    fun stop() {
        if (closed) return
        val wasRunning = current != null
        if (wasRunning) CrashJournal.mark("stop")
        stopSession()
        listener.status("已断开")
        if (wasRunning) listener.ended()
    }

    private fun stopSession() {
        val old = current ?: return
        current = null
        main.removeCallbacksAndMessages(null)
        old.clear()
        old.release()
    }

    fun close() {
        if (closed) return
        closed = true
        stopSession()
        output = null
    }

    /** The view owns and releases its Surface. Width/height are local touch coordinates. */
    fun surface(surface: Surface?, width: Int, height: Int) {
        if (closed) return
        if (surface === output && width == viewWidth && height == viewHeight &&
            surface?.isValid == true && current?.casting == true
        ) return
        current?.pause()
        output = surface
        viewWidth = width
        viewHeight = height
        current?.render()
    }

    /** Some decoders delay the SDK listener long after new buffers reach the texture. */
    fun displayed(surface: Surface?) {
        if (surface != null && surface === output && surface.isValid) current?.displayed()
    }

    fun touch(event: MotionEvent, width: Int, height: Int): Boolean {
        val run = current ?: return false
        if (!run.casting || width <= 0 || height <= 0 || output?.isValid != true) return false
        val count = event.pointerCount
        if (count !in 1..32) return false
        val ids = IntArray(count) { event.getPointerId(it) }
        val x = IntArray(count) { (event.getX(it) * viewWidth / width).toInt().coerceIn(0, viewWidth - 1) }
        val y = IntArray(count) { (event.getY(it) * viewHeight / height).toInt().coerceIn(0, viewHeight - 1) }
        // action includes the index of a secondary pointer. UIBC converts view to source pixels.
        return runCatching { run.adapter.sendTouchEvent(event.action, count, ids, x, y) }.getOrDefault(false)
    }

    fun syncTheme(uiMode: Int) {
        val run = current?.takeIf { it.connected } ?: return
        val mode = when (uiMode and Configuration.UI_MODE_NIGHT_MASK) {
            Configuration.UI_MODE_NIGHT_YES -> UCarCommon.DayNightMode.NIGHT_MODE
            Configuration.UI_MODE_NIGHT_NO -> UCarCommon.DayNightMode.DAY_MODE
            else -> return
        }
        runCatching { run.adapter.notifySwitchDayOrNight(mode) }
    }

    fun mediaKey(keyCode: Int) {
        val run = current?.takeIf { it.connected } ?: return
        val key = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> KeyCodeType.KEY_CODE_MEDIA_PREVIOUS
            KeyEvent.KEYCODE_MEDIA_NEXT -> KeyCodeType.KEY_CODE_MEDIA_NEXT
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> KeyCodeType.KEY_CODE_MEDIA_PAUSE
            KeyEvent.KEYCODE_MEDIA_PLAY -> KeyCodeType.KEY_CODE_MEDIA_PLAY
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                if (run.playing) KeyCodeType.KEY_CODE_MEDIA_PAUSE else KeyCodeType.KEY_CODE_MEDIA_PLAY
            KeyEvent.KEYCODE_BACK -> KeyCodeType.KEY_CODE_BACK
            KeyEvent.KEYCODE_DPAD_UP -> KeyCodeType.KEY_CODE_DPAD_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> KeyCodeType.KEY_CODE_DPAD_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyCodeType.KEY_CODE_DPAD_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyCodeType.KEY_CODE_DPAD_RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER -> KeyCodeType.KEY_CODE_DPAD_CENTER
            else -> return
        }
        val sent = runCatching {
            val down = run.adapter.sendKeyEvent(KeyEventActionType.KEY_EVENT_ACTION_DOWN, key, 0)
            val up = run.adapter.sendKeyEvent(KeyEventActionType.KEY_EVENT_ACTION_UP, key, 0)
            down && up
        }.getOrDefault(false)
        if (!sent) listener.log("手机未接受媒体按键请求")
    }

    fun usbChanged(intent: Intent) {
        val run = current ?: return
        if (!run.usb || !run.ready) return
        when (intent.action) {
            UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_ACCESSORY_ATTACHED ->
                run.scanUsb()
            UsbManager.ACTION_USB_DEVICE_DETACHED, UsbManager.ACTION_USB_ACCESSORY_DETACHED ->
                if (!run.connected) listener.status("等待 USB 数据线连接")
        }
    }

    private inner class Session(val options: LinkOptions, val trace: LinkTrace) :
        ICarInitCallback, ICarConnectListener, IPhoneDataListener {
        val usb = options.transport == "usb"
        lateinit var adapter: UCarAdapter
        var ready = false
        private val signals = LinkSignals(listener, usb)
        val connected get() = signals.connected
        var casting = false
        private var boundEpoch = -1L
        var playing = false
        private var retryPending = false
        private var broadcast = 0L
        private var renderRetry = 0
        private val access = UsbAccess(app) { allowed ->
            if (current === this && ready && !connected) {
                if (allowed) scanUsb() else fail("未获得手机 USB 使用权限，请重新连接")
            }
        }

        private fun post(delay: Long = 0L, task: () -> Unit) {
            main.postDelayed({ if (current === this) task() }, delay)
        }

        fun begin() {
            post(9_000) {
                if (!ready) fail("车联服务初始化超时，请检查车机兼容性后重试")
            }
            lifecycle.execute {
                if (current !== this) return@execute
                try {
                    // ShareLinkService binds AOA even for P2P and AP. Load under
                    // our exception boundary before Android dispatches onBind.
                    prepareLibraries { Class.forName(it, true, app.classLoader) }
                    if (current !== this) return@execute
                    CrashJournal.mark("config")
                    val config = options.asSdkConfig(app, carId)
                    if (current !== this) return@execute
                    CrashJournal.mark("init")
                    adapter = UCarAdapter.getInstance()
                    // A phone can already be plugged in when the SDK binds its services.
                    adapter.registerCarConnectListener(this)
                    adapter.registerPhoneDataListener(this)
                    if (!adapter.init(DiscoveryContext(app), config, this)) {
                        post { fail("车联服务无法启动") }
                    }
                } catch (error: Throwable) {
                    post {
                        CrashJournal.record(error)
                        val reason = if (error is LinkageError) "车机组件加载失败" else "启动失败"
                        fail("$reason（${error.javaClass.simpleName}），请查看诊断")
                    }
                }
            }
        }

        override fun onInitFailed(code: Int) = post { fail("车联服务未就绪（$code），请再点一次开始连接") }

        override fun onInitSuccess() = post {
            try {
                // Listener registration is idempotent. Restore it if a previous asynchronous
                // deInit completed late and cleared the adapter's shared listener collections.
                adapter.registerCarConnectListener(this)
                adapter.registerPhoneDataListener(this)
                CrashJournal.mark("ready")
                ready = true
                listener.log("ICCOA 请求 ${options.width}×${options.height} @ ${if (options.fps == 30) 30 else 60} fps")
                signals.size(options.width, options.height, initial = true)
                if (connected) {
                    render()
                } else if (usb) {
                    scanUsb()
                } else {
                    adapter.enableUsbDeviceDetection(false)
                    advertise()
                }
            } catch (error: Throwable) {
                CrashJournal.record(error)
                fail("启动连接失败（${error.javaClass.simpleName}）")
            }
        }

        fun scanUsb() {
            if (!ready || connected) return
            runCatching {
                CrashJournal.mark("usb")
                if (!access.check()) {
                    listener.status("请在车机上确认手机 USB 使用权限")
                    return
                }
                adapter.enableUsbDeviceDetection(true)
                listener.status("等待手机通过 USB 连接")
            }.onFailure {
                CrashJournal.record(it)
                fail("USB 检测不可用，请检查数据接口和系统授权")
            }
        }

        private fun advertise() {
            if (!ready || connected || usb) return
            CrashJournal.mark("advertise")
            val id = ++broadcast
            if (options.fallbackBle) fallback.prepare()
            val accepted = runCatching { adapter.startAdvertise() }.getOrElse {
                CrashJournal.record(it)
                fail("无线发现启动失败，请查看诊断")
                return
            }
            if (!accepted) {
                retry("无线发现未启动")
                return
            }
            listener.status(if (options.transport == "ap") "请开启原车热点，等待手机弹窗" else "等待三星车联弹出连接提示")
            if (options.fallbackBle) post(800) {
                if (!connected && id == broadcast) fallback.start(carId.copyOf(), DISCOVERY_MODEL, DISCOVERY_NAME)
            }
        }

        override fun onPinCode(pinCode: String?, carDeviceName: String?) = post {
            if (!retryPending) signals.pin(pinCode)
        }

        override fun onConnectingProgress(phoneId: String?, progress: Int) = post {
            if (retryPending && progress > 0) return@post
            trace.progress(progress, SystemClock.elapsedRealtime(), System.currentTimeMillis())
            if (progress > 0) fallback.cancelPending()
            if (progress >= 80) fallback.stop()
            if (!connected && progress in 1..100) listener.status("${phaseLabel(progress)}  $progress%")
        }

        override fun onSelectWorkMode(id: String?, supported: UCarCommon.WorkMode?): UCarCommon.WorkMode =
            if (supported?.isSupportNormalCast() == true) UCarCommon.WorkMode.NORMAL_CAST else UCarCommon.WorkMode.NONE

        override fun onReconfigureWifiInfo(config: WifiOwnerConfig?) = Unit
        override fun onRethinkBluetoothConnect(rethink: Boolean) = Unit

        override fun onConnectStateChanged(id: String?, state: Int, param: Int) = post {
            // The SDK can deliver a sink-stop and a disconnect for one failure.
            trace.state(state, param, SystemClock.elapsedRealtime(), System.currentTimeMillis(), ChannelEvents::read)
            listener.log("${stateLabel(state)}（$state/$param）")
            when (state) {
                UCarConnectState.UCAR_DEVICE_CONNECTED, UCarConnectState.UCAR_DEVICE_CAST_CONNECTED -> {
                    if (signals.linkUp()) {
                        ++broadcast
                        retryPending = false
                        fallback.stop()
                        runCatching { adapter.allowGainAudioFocus() }
                    }
                    render()
                }
                UCarConnectState.UCAR_DEVICE_DISCONNECT, UCarConnectState.UCAR_DEVICE_CAST_DISCONNECTED ->
                    if (param == UCarConnectState.DISCONNECT_BY_USER) {
                        fail("手机已断开，请点连接重新连接")
                    } else retry("${stateLabel(state)}（$param）", logged = true)
                UCarConnectState.UCAR_DEVICE_CONNECT_FAILED -> retry("连接失败（$param）", logged = true)
                UCarConnectState.UCAR_DEVICE_GO_TO_HOME -> pause()
                UCarConnectState.UCAR_DEVICE_BACK_TO_FOREGROUND -> render()
            }
        }

        private fun retry(reason: String, logged: Boolean = false) {
            // WFD stop and link drop may both describe the same physical disconnect.
            if (retryPending) return
            retryPending = true
            clear()
            if (!logged) listener.log(reason)
            val delay = signals.nextRetryMs()
            if (delay == null) {
                fail("$reason，请检查连接设置后重试")
                return
            }
            listener.status("$reason，准备重连")
            val id = broadcast
            post(delay) {
                if (id == broadcast && !connected) {
                    retryPending = false
                    trace.retry()
                    if (usb) scanUsb() else advertise()
                }
            }
        }

        fun render() {
            val surface = output ?: return
            if (!ready || !connected || casting || !surface.isValid || viewWidth < 1 || viewHeight < 1) return
            CrashJournal.mark("cast")
            val bound = signals.beginSurface()
            boundEpoch = bound
            if (Build.VERSION.SDK_INT >= 30) {
                runCatching {
                    surface.setFrameRate(if (options.fps == 30) 30f else 60f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                }
            }
            casting = runCatching {
                adapter.startCast(surface, viewWidth, viewHeight) {
                    post { if (casting) signals.frame(bound) }
                }
            }.getOrDefault(false)
            if (casting) {
                renderRetry = 0
                listener.log("SDK 已接受投屏请求，等待首帧")
                post(8_000) {
                    if (signals.currentSurface(bound) && !signals.visible) {
                        listener.status("等待手机画面，请检查投屏授权或切换至 H.264")
                    }
                }
            } else if (++renderRetry <= 3) {
                post(500) { if (signals.currentSurface(bound)) render() }
            } else fail("无法开始投屏，请重新连接")
        }

        fun displayed() {
            if (casting && !signals.visible) signals.frame(boundEpoch)
        }

        fun pause() {
            signals.hide()
            renderRetry = 0
            if (!casting) return
            casting = false
            runCatching { adapter.pauseCast(false) }
        }

        fun clear() {
            ++broadcast
            fallback.stop()
            pause()
            playing = false
            signals.linkDown()
        }

        private fun fail(reason: String) {
            stopSession()
            listener.status(reason)
            listener.log(reason)
            listener.ended()
        }

        fun release() {
            access.close()
            lifecycle.execute {
                if (!::adapter.isInitialized) return@execute
                runCatching { adapter.unregisterCarConnectListener(this) }
                runCatching { adapter.unregisterPhoneDataListener(this) }
                runCatching { adapter.enableUsbDeviceDetection(false) }
                runCatching { adapter.stopAdvertise() }
                runCatching { adapter.disconnect() }
                runCatching { adapter.deInit() }
            }
        }

        override fun onNavigationInfoReceived(id: String?, info: UCarCommon.NavigationInfo?) {
            val data = info?.let {
                NavData(it.isNavigating, it.distance.orEmpty(), it.distanceUnit.orEmpty(), it.operation.orEmpty(),
                    it.where.orEmpty(), it.title1.orEmpty(), it.title2.orEmpty())
            }
            post { if (connected) listener.navigation(data) }
        }

        override fun onMusicInfoReceived(id: String?, info: UCarCommon.MusicInfo?) {
            val data = info?.takeUnless { it.isDestroyed }?.let {
                TrackData(it.title.orEmpty(), it.artistName.orEmpty(), it.albumName.orEmpty(), it.isPlaying,
                    it.playingCurrentTimeMs.toLong(), it.totalTimesMs, it.cover?.takeIf { bytes ->
                        bytes.size in 1..2_097_152
                    }?.copyOf())
            }
            post {
                if (connected) {
                    playing = data?.playing == true
                    listener.music(data)
                }
            }
        }

        // Let the vendor player create and own its tracks. No second decoder or audio capture.
        override fun getAudioAttributesByType(type: UCarCommon.AudioType?): UCarCommon.AudioAttributes? = null
        override fun onAudioFocusChanged(type: UCarCommon.AudioType?, focus: Int) = Unit
        override fun onCallInfoReceived(id: String?, info: UCarCommon.CallInfo?) = Unit
        override fun onAppListStateChanged(id: String?, apps: MutableList<*>?, state: UCarCommon.AppListState?) = Unit
        override fun onAppStateChanged(id: String?, appId: Int, foreground: Boolean,
                                       width: Int, height: Int, state: UCarCommon.AppState?) =
            post { signals.size(width, height) }

        override fun onPOIReceived(id: String?, address: UCarCommon.POIAddress?) = Unit
        override fun onPhoneStateInfoReceived(id: String?, info: UCarCommon.PhoneStateInfo?) = Unit
    }
}

/** Initialize each SDK loader exactly as its service would, on the serialized link worker. */
internal fun prepareLibraries(load: (String) -> Unit) {
    CrashJournal.mark("usbLibrary")
    load("com.ucar.connect.aoa.UsbNative")
    CrashJournal.mark("videoLibrary")
    load("com.ucarsink.sink.natives.SinkNative")
}
