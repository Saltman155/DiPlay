package com.disam.app.byd

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import com.shilapi.xcertplay.hud.BydHudPayload
import com.shilapi.xcertplay.hud.BydHudProtocol
import com.shilapi.xcertplay.hud.BydManeuverCodes

/**
 * The navigation-only portion of DiPlay's BydHudBridge. The SDK's ICCOA callbacks never make
 * binder calls. This bridge does not write to the vehicle bus or change the instrument mode.
 */
internal class HudGateway(
    private val app: Context,
    private val worker: Handler,
    private val notice: (String) -> Unit,
) {
    private var attached: Connection? = null
    private var remote: IBinder? = null
    private var bindStarted = 0L
    private var retryAfter = 0L
    private var failures = 0
    private var showing = false
    private var cached: Guidance? = null
    private var payload: ByteArray? = null

    fun show(frame: Guidance, now: Long) {
        val target = remote
        if (target == null) {
            if (attached != null && now - bindStarted >= BIND_TIMEOUT_MS) fail()
            if (attached == null && now >= retryAfter) bind(now)
            return
        }
        if (frame != cached) {
            val icon = frame.turn.hud
            val bytes = runCatching {
                app.assets.open("byd-hud-icons/0x${icon.toString(16)}.png").use { it.readBytes() }
            }.getOrNull()
            val arrow = BydManeuverCodes.hudArrow(icon)
            // The HUD needs the bitmap for turns with no native glyph.
            if (arrow == 99 && bytes == null) {
                clear()
                return
            }
            cached = frame
            payload = BydHudPayload.guidance(frame.meters, arrow, bytes, frame.road)
        }
        if (send(target, payload ?: return)) {
            showing = true
            failures = 0
        } else fail()
    }

    fun clear(): Boolean {
        cached = null
        payload = null
        if (!showing) return true
        val target = remote ?: return false
        if (!send(target, BydHudPayload.clear())) return false
        showing = false
        return true
    }

    fun release() {
        clear()
        detach()
        failures = 0
        retryAfter = 0L
    }

    private fun bind(now: Long) {
        val connection = Connection()
        val intent = Intent("com.ts.car.someip.SomeIpServerService").apply {
            setClassName(PACKAGE, SERVICE)
            // This gateway also reads the caller MIME type in onUnbind.
            type = app.packageName
        }
        attached = connection
        bindStarted = now
        val bound = try {
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: RuntimeException) {
            false
        }
        if (!bound) fail()
    }

    private fun fail() {
        detach()
        if (++failures == 1) notice("抬头显示服务暂不可用，将在导航期间重试")
        retryAfter = SystemClock.elapsedRealtime() + BydHudProtocol.bindRetryMillis(failures)
    }

    private fun detach() {
        val connection = attached
        attached = null
        remote = null
        showing = false
        if (connection != null) runCatching { app.unbindService(connection) }
    }

    private inner class Connection : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            worker.post {
                if (attached !== this) return@post
                val registered = transact(service, REGISTER, returnsValue = false) { it.writeStrongBinder(callback) }
                val status = if (registered == 0) transact(service, START) {
                    it.writeLong(BydHudProtocol.SERVICE_TOPIC)
                } else -1
                if (BydHudProtocol.serviceStarted(status)) remote = service else fail()
            }
        }

        private fun lost() {
            worker.post { if (attached === this) fail() }
        }

        override fun onServiceDisconnected(name: ComponentName) = lost()
        override fun onBindingDied(name: ComponentName) = lost()
        override fun onNullBinding(name: ComponentName) = lost()
    }

    companion object {
        const val PACKAGE = "com.ts.car.someip.service"
        const val SERVICE = "com.ts.car.someip.service.manager.SomeIpServerService"
        private const val TOKEN = "ts.car.someip.sdk.ISomeIpServerInterface"
        private const val CALLBACK = "ts.car.someip.sdk.ISomeIpCallback"
        private const val REGISTER = 1
        private const val START = 4
        private const val FIRE = 6
        private const val BIND_TIMEOUT_MS = 5_000L

        // Stateless, so the gateway never retains a session, activity or road name via this binder.
        private val callback = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                when (code) {
                    INTERFACE_TRANSACTION -> reply?.writeString(CALLBACK)
                    FIRST_CALL_TRANSACTION -> {
                        data.enforceInterface(CALLBACK)
                        reply?.writeNoException()
                        reply?.writeInt(0)
                    }
                    FIRST_CALL_TRANSACTION + 1 -> {
                        data.enforceInterface(CALLBACK)
                        data.readInt()
                        reply?.writeNoException()
                    }
                    FIRST_CALL_TRANSACTION + 2 -> {
                        data.enforceInterface(CALLBACK)
                        reply?.writeNoException()
                        reply?.writeInt(0)
                        reply?.writeInt(0)
                    }
                    else -> return super.onTransact(code, data, reply, flags)
                }
                return true
            }
        }

        private fun send(target: IBinder, payload: ByteArray) =
            BydHudProtocol.eventAccepted(transact(target, FIRE) {
                it.writeInt(1)
                it.writeLong(BydHudProtocol.NAVIGATION_TOPIC)
                it.writeLong(System.currentTimeMillis())
                it.writeInt(payload.size)
                it.writeByteArray(payload)
            })

        private inline fun transact(target: IBinder, code: Int, returnsValue: Boolean = true,
                                    write: (Parcel) -> Unit): Int {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(TOKEN)
                write(data)
                if (!target.transact(code, data, reply, 0)) return -1
                reply.readException()
                if (returnsValue) reply.readInt() else 0
            } catch (_: Exception) {
                -1
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }
}
