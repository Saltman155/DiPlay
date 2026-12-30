package com.disam.app.link

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.util.AtomicFile
import android.util.Base64
import com.disam.app.CrashJournal
import com.disam.app.LinkOptions
import com.ucar.vehiclesdk.UCarCommon
import com.ucar.vehiclesdk.UCarConfig
import java.io.File
import java.security.SecureRandom

internal const val DISCOVERY_NAME = "DiSam"
internal const val DISCOVERY_MODEL = "001a0010"

/** The SDK keeps this Context in its process-wide adapter. Never retain an Activity here. */
internal class DiscoveryContext(app: Context) : ContextWrapper(app) {
    override fun startService(service: Intent): ComponentName? {
        val component = service.component
        if (component == null || component.packageName != packageName ||
            component.className != "com.share.connect.ShareLinkService" ||
            service.action != "" || !service.hasExtra("mod_id")
        ) return super.startService(service)
        // Keep the original service binding, car ID and pairing exchange owned by the SDK.
        CrashJournal.mark("binding")
        val display = Intent(service)
            .putExtra("car_short_name", DISCOVERY_NAME)
            .putExtra("car_name", DISCOVERY_NAME)
            .putExtra("mod_id", DISCOVERY_MODEL)
        return super.startService(display)
    }
}

internal fun persistentCarId(app: Context): ByteArray {
    val prefs = app.getSharedPreferences("disam_link", Context.MODE_PRIVATE)
    prefs.getString("local_id", null)?.let {
        val decoded = runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
        if (decoded?.size == 6) return decoded
    }
    // Private, stable, locally administered unicast address. Both advertisers use the same ID.
    val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
    bytes[0] = ((bytes[0].toInt() and 0xfc) or 2).toByte()
    prefs.edit().putString("local_id", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    return bytes
}

internal fun LinkOptions.micAllowed(context: Context): Boolean =
    mic && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

/** Give the SDK its unmodified bundled asset by absolute path on the link worker.
 * Refresh atomically on each init so an app update cannot leave a stale file in use. */
private fun sdkAssetPath(app: Context): String {
    val destination = File(app.filesDir, "ccd.data")
    val file = AtomicFile(destination)
    app.assets.open(destination.name).use { source ->
        val out = file.startWrite()
        try {
            check(source.copyTo(out) > 0) { "Empty ICCOA asset" }
            file.finishWrite(out)
        } catch (failure: Throwable) {
            file.failWrite(out)
            throw failure
        }
    }
    return destination.absolutePath
}

internal fun LinkOptions.asSdkConfig(app: Context, carId: ByteArray): UCarConfig {
    val density = (if (dpi > 0) dpi else app.resources.displayMetrics.densityDpi).coerceIn(120, 640)
    val ap = transport == "ap"
    val microphone = micAllowed(app)
    val builder = UCarConfig.Builder()
        .setCarBrMac(carId)
        .setCcdFilePath(sdkAssetPath(app))
        .setScreenWidth(width).setScreenHeight(height)
        .setVideoDisplayWidth(width).setVideoDisplayHeight(height)
        .setDpi(density).setRealDpi(density)
        .setFps(if (fps == 30) 30 else 60)
        .setSupportHevc(hevc)
        .setSupportRotation(true)
        .setSupportLowLatencyDecodingMode(true)
        .setSupportMic(microphone)
        .setSupportVoiceWaken(microphone)
        .setUseCustomAudioRecord(false)
        .setSupportStereoRecord(false)
        .setSupportCamera(false)
        .setSupportedWorkModes(UCarCommon.WorkMode.NORMAL_CAST)
        .setSupportSoftAP(ap).setSupportP2P(!ap)
    if (ap) {
        builder.setWifiSsid(ssid).setWifiPassword(password)
    } else if (fiveGhz) {
        builder.setAllowed5gChannels(intArrayOf(36, 40, 44, 48, 149, 153, 157, 161, 165))
    }
    return builder.build()
}
