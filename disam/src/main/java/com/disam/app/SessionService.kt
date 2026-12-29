package com.disam.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Never start on boot or after process death. Only a user-initiated session owns this notification. */
class SessionService : Service() {
    companion object { const val STOP = "com.disam.app.STOP_SESSION" }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
            .addAction(Notification.Action.Builder(null, "断开连接", stop).build())
            .build()
        startForeground(11, note)
        return START_NOT_STICKY
    }
}
