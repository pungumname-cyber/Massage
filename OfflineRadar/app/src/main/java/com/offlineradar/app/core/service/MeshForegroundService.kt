package com.offlineradar.app.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.offlineradar.app.R

/**
 * Keeps offline mesh discovery and chunked transfers alive in background.
 * Properly passes FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE on Android 14+ (API 34+)
 * to prevent ForegroundServiceStartNotAllowedException / MissingForegroundServiceTypeException.
 */
class MeshForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OfflineRadar Mesh Active")
            .setContentText("Scanning and keeping offline transfers alive")
            .setSmallIcon(R.drawable.ic_offline_radar_logo)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Do not crash the app if Android blocks foreground startup or a required
            // nearby permission has been revoked. The user can retry from the app.
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Offline Mesh Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "offline_radar_mesh_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
