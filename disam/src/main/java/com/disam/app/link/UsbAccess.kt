package com.disam.app.link

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build

/** Ask only about a phone or an Android accessory interface. Skip car hubs and peripherals. */
internal class UsbAccess(private val app: Context, private val result: (Boolean) -> Unit) {
    private val manager = app.getSystemService(UsbManager::class.java)
    private val action = "${app.packageName}.USB_PERMISSION"
    private var registered = false
    private var pending: UsbDevice? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != action) return
            val requested = pending ?: return
            pending = null
            // Recheck with the system. No mutable intent, extras or trust in the sender required.
            result(manager?.hasPermission(requested) == true)
        }
    }

    private fun phone(device: UsbDevice): Boolean {
        if (device.vendorId == 0x04e8 || (device.vendorId == 0x18d1 && device.productId in 0x2d00..0x2d05)) return true
        return (0 until device.interfaceCount).any {
            val port = device.getInterface(it)
            port.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE ||
                (port.interfaceClass == 255 && port.interfaceSubclass == 66)
        }
    }

    fun check(): Boolean {
        val usb = checkNotNull(manager)
        val phones = usb.deviceList.values.filter(::phone)
        if (phones.any { usb.hasPermission(it) }) return true
        val device = phones.firstOrNull() ?: return true
        if (pending == device) return false
        if (!registered) {
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
            registered = true
        }
        val request = PendingIntent.getBroadcast(
            app, device.deviceId, Intent(action).setPackage(app.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        pending = device
        usb.requestPermission(device, request)
        return false
    }

    fun close() {
        if (registered) runCatching { app.unregisterReceiver(receiver) }
        registered = false
        pending = null
    }
}
