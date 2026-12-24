package com.excalidraw.android.spen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.excalidraw.android.MainActivity
import com.excalidraw.android.R

/**
 * Minimal silent foreground keep-alive service so Android 16 doesn't freeze the
 * Shizuku S Pen evdev listener when Excalidraw Sketch is in the background.
 */
class SPenKeepAliveService : Service() {

    companion object {
        const val ACTION_START = "com.excalidraw.android.spen.START"
        const val ACTION_STOP = "com.excalidraw.android.spen.STOP"
        private const val CHANNEL_ID = "excalidraw_spen_listener"
        private const val NOTIF_ID = 4101
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ShizukuSPenManager.stopWatchingInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val openPi = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this,
            2,
            Intent(this, SPenKeepAliveService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Excalidraw Sketch — S Pen sẵn sàng")
            .setContentText("Rút S Pen ra khỏi máy để mở nhanh")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, "Tắt", stopPi)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        ShizukuSPenManager.init(applicationContext)
        ShizukuSPenManager.ensureWatchingIfEnabled()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Rút S Pen tự mở app",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            description = "Giữ kết nối Shizuku lắng nghe rút bút S Pen"
        }
        nm.createNotificationChannel(ch)
    }
}
