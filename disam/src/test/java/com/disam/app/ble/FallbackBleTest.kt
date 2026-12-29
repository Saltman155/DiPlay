package com.disam.app.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
            org.junit.Assert.assertEquals(serial, bytes[2].toInt())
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
