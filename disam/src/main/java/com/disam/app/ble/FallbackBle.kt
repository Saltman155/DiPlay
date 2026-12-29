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
import android.os.ParcelUuid
import com.share.connect.ble.BleAdvertisementBuilder

/**
 * Optional second advertiser for head units with an unreliable AdvertisingSet API.
 * The SDK owns discovery, GATT and the session. SamLink calls start only after an
 * SDK broadcast and stops this advertiser as soon as the session changes.
 */
internal class FallbackBle(context: Context, private val log: (String) -> Unit) {
    private val app = context.applicationContext
    private var current: Attempt? = null
    private var beforeRequest: Int? = null

    /** Called immediately before the SDK is asked to advertise a new session. */
    fun prepare() {
        stop()
        beforeRequest = sdkSerial()
    }

    private fun sdkSerial(): Int? = try {
        app.getSharedPreferences("serial_num_prefs", Context.MODE_PRIVATE)
            .getInt("last_serial_num", Int.MIN_VALUE)
    } catch (_: RuntimeException) {
        null
    }

    @SuppressLint("MissingPermission") // Checked below. A runtime revocation must not end the session.
    fun start(carId: ByteArray, modelId: String, name: String) {
        // startAdvertise() may only have queued work. An old preferences entry
        // alone is not evidence that the SDK has prepared a new advertisement.
        val previousSerial = beforeRequest ?: return
        beforeRequest = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            app.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) {
            log("BLE fallback unavailable: missing advertising permission")
            return
        }
        try {
            // Building fresh advertising data through the SDK would advance its
            // sequence. Only mirror the signed byte it saved for this session.
            val bytes = discoveryPayload(carId, modelId, sdkSerial(), previousSerial)
            if (bytes == null || name.isBlank()) {
                log("BLE fallback skipped: incomplete SDK discovery data")
                return
            }
            val advertiser = app.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser
            if (advertiser == null) {
                log("BLE fallback unavailable")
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
            log("BLE fallback unavailable")
        } catch (_: LinkageError) {
            stop()
            log("BLE fallback unsupported")
        }
    }

    fun stop() {
        beforeRequest = null
        val previous = current ?: return
        current = null
        previous.cancel()
    }

    private inner class Attempt(private val advertiser: BluetoothLeAdvertiser) : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            if (current === this) log("BLE fallback started") else cancel()
        }

        override fun onStartFailure(errorCode: Int) {
            if (current !== this) return
            current = null
            log("BLE fallback failed ($errorCode)")
        }

        @SuppressLint("MissingPermission")
        fun cancel() {
            try {
                advertiser.stopAdvertising(this)
            } catch (_: RuntimeException) {
                log("BLE fallback stop unavailable")
            } catch (_: LinkageError) {
                log("BLE fallback stop unsupported")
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
