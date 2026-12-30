package com.disam.app.ble

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Looper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

class FallbackBleTest {
    private val id = byteArrayOf(2, 3, 4, 5, 6, 7)

    @Test fun encodesDiscoveryWithTheSdkSerial() {
        val expected = byteArrayOf(1, 5, -128, 2, 3, 4, 5, 6, 7, 0, 26, 0, 16, 0, 0, -60)
        assertArrayEquals(expected, discoveryPayload(id, "001a0010", -128))
        assertArrayEquals(expected, discoveryPayload(id, "001A0010", -128))
    }

    @Test fun signedByteMinusOneAndZeroAreValidSerials() {
        for (serial in listOf(-1, 0, 127)) {
            val bytes = requireNotNull(discoveryPayload(id, "001a0010", serial))
            assertEquals(serial, bytes[2].toInt())
        }
    }

    @Test fun refusesMissingOrInvalidDiscoveryData() {
        for (serial in listOf(Int.MIN_VALUE, -129, 128)) {
            assertNull(discoveryPayload(id, "001a0010", serial))
        }
        for (model in listOf("", "001a", "001x0010", "000100010")) {
            assertNull(discoveryPayload(id, model, 1))
        }
        assertNull(discoveryPayload(ByteArray(5), "001a0010", 1))
    }

    @Test fun neverReusesAPreviousSessionOrInventsItsSerial() {
        assertNull(discoveryPayload(id, "001a0010", null, 17))
        assertNull(discoveryPayload(id, "001a0010", 17, 17))
        assertArrayEquals(discoveryPayload(id, "001a0010", 18), discoveryPayload(id, "001a0010", 18, 17))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
@LooperMode(LooperMode.Mode.PAUSED)
class FallbackBleWaitTest {
    private val logs = mutableListOf<String>()
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this

        // Stop exactly at the advertiser boundary without relying on a Bluetooth radio.
        override fun checkSelfPermission(permission: String): Int {
            assertEquals(Manifest.permission.BLUETOOTH_ADVERTISE, permission)
            return PackageManager.PERMISSION_DENIED
        }
    }
    private val fallback = FallbackBle(context) { logs += it }
    private fun serial(value: Int) {
        context.getSharedPreferences("serial_num_prefs", Context.MODE_PRIVATE)
            .edit().putInt("last_serial_num", value).apply()
    }
    private fun start() = fallback.start(byteArrayOf(2, 3, 4, 5, 6, 7), "001a0010", "private-name")
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Test fun waitsForTheNewSignedByteAndAttemptsOnceWithoutLoggingIdentifiers() {
        serial(127)
        fallback.prepare()
        start()
        advance(1_000)
        serial(-128)
        advance(499)
        assertTrue(logs.isEmpty())
        advance(1)
        start()
        advance(5_000)
        assertEquals(listOf("未获蓝牙广播权限，已跳过补充蓝牙广播"), logs)
    }

    @Test fun expiresAtFourSecondsAndIgnoresLaterData() {
        serial(17)
        fallback.prepare()
        start()
        advance(3_999)
        assertTrue(logs.isEmpty())
        advance(1)
        assertEquals(listOf("4 秒内未收到本轮发现数据，已跳过补充蓝牙广播"), logs)
        serial(18)
        start()
        advance(1_000)
        assertEquals(1, logs.size)
    }

    @Test fun aPhoneResponseCanCancelBeforeStartOrWhileWaiting() {
        serial(17)
        fallback.prepare()
        fallback.cancelPending()
        serial(18)
        start()
        fallback.prepare()
        start()
        advance(500)
        fallback.cancelPending()
        serial(19)
        advance(5_000)
        assertTrue(logs.isEmpty())
    }

    @Test fun stopAndPrepareInvalidateOlderChecks() {
        serial(10)
        fallback.prepare()
        start()
        fallback.stop()
        serial(11)
        advance(500)
        fallback.prepare()
        start()
        serial(12)
        fallback.prepare()
        start()
        advance(500)
        assertTrue(logs.isEmpty())
        serial(13)
        advance(500)
        assertEquals(listOf("未获蓝牙广播权限，已跳过补充蓝牙广播"), logs)
    }
}
