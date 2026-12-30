package com.disam.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder

/** Never start on boot or after process death. Only a user-initiated session owns this notification. */
class SessionService : Service() {
    companion object {
        const val STOP = "com.disam.app.STOP_SESSION"
        const val FAILED = "com.disam.app.SESSION_UNAVAILABLE"
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            promote()
        } catch (error: RuntimeException) {
            CrashJournal.mark("service")
            CrashJournal.record(error)
            stopSelf(startId)
            sendBroadcast(Intent(FAILED).setPackage(packageName))
        }
        return START_NOT_STICKY
    }

    private fun promote() {
        val channel = "projection"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "DiSam 连接", NotificationManager.IMPORTANCE_LOW)
        )
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getBroadcast(this, 1, Intent(STOP).setPackage(packageName), immutable)
        val note = Notification.Builder(this, channel)
            .setContentTitle("DiSam · 三星车联")
            .setContentText("连接服务运行中，点按返回车机界面")
            .setSmallIcon(R.drawable.ic_projection)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_projection), "断开连接", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(11, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else startForeground(11, note)
    }
}
