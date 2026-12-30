package com.disam.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import com.share.connect.ble.BleAdvertisementBuilder

/**
 * Optional second advertiser for head units with an unreliable AdvertisingSet API.
 * The SDK owns discovery, GATT and the session. SamLink calls start only after an
 * SDK broadcast and stops this advertiser as soon as the session changes.
 */
internal class FallbackBle(context: Context, private val log: (String) -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var current: Attempt? = null
    private var beforeRequest: Int? = null
    private var pending: Runnable? = null

    /** Called immediately before the SDK is asked to advertise a new session. */
    fun prepare() {
        stop()
        beforeRequest = sdkSerial()?.takeIf { it == Int.MIN_VALUE || it in -128..127 }
        if (beforeRequest == null) log("无法读取原有发现数据，已跳过补充蓝牙广播")
    }

    private fun sdkSerial(): Int? = try {
        app.getSharedPreferences("serial_num_prefs", Context.MODE_PRIVATE)
            .getInt("last_serial_num", Int.MIN_VALUE)
    } catch (_: RuntimeException) {
        null
    }

    fun start(carId: ByteArray, modelId: String, name: String) {
        // startAdvertise() queues work. Keep the original snapshot through all
        // checks so a slow Wi-Fi service never makes an old SDK entry look new.
        val previousSerial = beforeRequest ?: return
        beforeRequest = null
        val id = carId.copyOf()
        val deadline = SystemClock.uptimeMillis() + 4_000L
        val check = object : Runnable {
            override fun run() {
                if (pending !== this) return
                val now = SystemClock.uptimeMillis()
                val serial = if (now <= deadline) sdkSerial() else null
                if (serial != null && serial != previousSerial && serial in -128..127) {
                    pending = null
                    val bytes = discoveryPayload(id, modelId, serial, previousSerial)
                    if (bytes == null || name.isBlank()) {
                        log("发现数据无效，已跳过补充蓝牙广播")
                    } else {
                        advertise(bytes, name)
                    }
                    return
                }
                if (now < deadline && main.postAtTime(this, minOf(now + 500L, deadline))) return
                pending = null
                log("4 秒内未收到本轮发现数据，已跳过补充蓝牙广播")
            }
        }
        pending = check
        check.run()
    }

    /** The phone has responded. Leave any advertising already in progress alone. */
    fun cancelPending() {
        beforeRequest = null
        pending?.let { main.removeCallbacks(it) }
        pending = null
    }

    @SuppressLint("MissingPermission") // Checked below. A runtime revocation must not end the session.
    private fun advertise(bytes: ByteArray, name: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                app.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
            ) {
                log("未获蓝牙广播权限，已跳过补充蓝牙广播")
                return
            }
            val advertiser = app.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser
            if (advertiser == null) {
                log("车机蓝牙广播不可用，已跳过补充蓝牙广播")
                return
            }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder()
                .addServiceUuid(ParcelUuid.fromString("0000fcfb-0000-1000-8000-00805f9b34fb"))
                .addServiceData(ParcelUuid.fromString("00000001-0000-1000-8000-00805f9b34fb"), bytes)
                .build()
            val response = BleAdvertisementBuilder.buildScanResponse(name)
            val attempt = Attempt(advertiser)
            current = attempt
            advertiser.startAdvertising(settings, data, response, attempt)
        } catch (_: RuntimeException) {
            stop()
            log("补充蓝牙广播启动异常")
        } catch (_: LinkageError) {
            stop()
            log("车机不支持补充蓝牙广播")
        }
    }

    fun stop() {
        cancelPending()
        val previous = current ?: return
        current = null
        previous.cancel()
    }

    private inner class Attempt(private val advertiser: BluetoothLeAdvertiser) : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            if (current === this) log("补充蓝牙广播已启动") else cancel()
        }

        override fun onStartFailure(errorCode: Int) {
            if (current !== this) return
            current = null
            log("补充蓝牙广播启动失败（错误码 $errorCode）")
        }

        @SuppressLint("MissingPermission")
        fun cancel() {
            try {
                advertiser.stopAdvertising(this)
            } catch (_: RuntimeException) {
                log("停止补充蓝牙广播时发生异常")
            } catch (_: LinkageError) {
                log("车机不支持停止补充蓝牙广播")
            }
        }
    }
}

/** General discovery only. The SDK handles targeted reconnection itself. */
internal fun discoveryPayload(
    carId: ByteArray,
    modelId: String,
    serial: Int?,
    previous: Int = Int.MIN_VALUE,
): ByteArray? {
    if (serial == null || serial == previous || serial !in -128..127) return null
    if (carId.size < 6 || modelId.length != 8) return null
    val frame = ByteArray(16)
    frame[0] = 1
    frame[1] = 5
    frame[2] = serial.toByte()
    carId.copyInto(frame, destinationOffset = 3, endIndex = 6)
    for (i in 0 until 4) {
        val hi = modelId[i * 2].digitToIntOrNull(16) ?: return null
        val lo = modelId[i * 2 + 1].digitToIntOrNull(16) ?: return null
        frame[9 + i] = (hi * 16 + lo).toByte()
    }
    // The SDK uses two zero vendor bytes followed by its discovery RSSI threshold.
    frame[15] = -60
    return frame
}
