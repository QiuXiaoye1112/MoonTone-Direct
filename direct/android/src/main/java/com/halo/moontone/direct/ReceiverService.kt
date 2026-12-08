package com.halo.moontone.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import java.security.SecureRandom

internal const val PLAYBACK_PREFERENCES = "playback"
internal const val PREFER_STABILITY = "prefer_stability"
internal const val BUFFER_FLOOR_MS = "buffer_floor_ms"
internal const val LOUDNESS_EQUALIZER = "loudness_equalizer"

class ReceiverService : Service() {
    private var discoveryLock: WifiManager.MulticastLock? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (receiver != null) return START_NOT_STICKY
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel("receiver", "MoonTone Direct", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ReceiverService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "receiver")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("MoonTone Direct · 音频组已开启")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "退出音频组", stop).build()).build())

        error = null
        try {
            val key = ByteArray(32).also(SecureRandom()::nextBytes)
            discoveryLock = getSystemService(WifiManager::class.java)?.createMulticastLock("MoonTone Direct")
                ?.apply { acquire() }
            val started = Receiver(Build.MODEL, key, getSystemService(ConnectivityManager::class.java)) { failure ->
                error = failure.message ?: failure.javaClass.simpleName
                stopSelf()
            }
            val prefs = getSharedPreferences(PLAYBACK_PREFERENCES, MODE_PRIVATE)
            val savedFloor = if (prefs.contains(BUFFER_FLOOR_MS)) {
                prefs.getInt(BUFFER_FLOOR_MS, 0)
            } else if (prefs.getBoolean(PREFER_STABILITY, false)) {
                STABLE_BUFFER_MS
            } else {
                0
            }
            started.setBufferFloorMs(savedFloor)
            started.loudnessEqualizer = prefs.getBoolean(LOUDNESS_EQUALIZER, true)
            receiver = started
            started.start()
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val old = receiver
        receiver = null
        old?.close()
        discoveryLock?.release()
        discoveryLock = null
        super.onDestroy()
    }

    companion object {
        @Volatile internal var receiver: Receiver? = null
            private set
        @Volatile internal var error: String? = null
            private set
    }
}
