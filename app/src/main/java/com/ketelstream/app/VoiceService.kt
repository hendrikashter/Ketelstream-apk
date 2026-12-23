package com.ketelstream.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Service latar belakang khusus untuk menjaga sesi mikrofon tetap aktif
 * dan stabil saat berpindah aplikasi atau saat layar HP sempat mati.
 */
class VoiceService : Service() {

    companion object {
        const val ACTION_SET_MUTE = "com.ketelstream.app.ACTION_SET_MUTE"
        const val EXTRA_MUTED = "muted"
        private const val CHANNEL_ID = "ketelstream_voice_channel"
        private const val NOTIFICATION_ID = 1004
    }

    private lateinit var audioManager: AudioManager
    private var isMuted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SET_MUTE) {
            isMuted = intent.getBooleanExtra(EXTRA_MUTED, false)
            applyMuteState(isMuted)
        } else {
            isMuted = intent?.getBooleanExtra(EXTRA_MUTED, false) ?: isMuted
            applyMuteState(isMuted)
        }
        startForegroundNotification()
        return START_STICKY
    }

    private fun applyMuteState(muted: Boolean) {
        try {
            audioManager.isMicrophoneMute = muted
        } catch (_: Exception) {
            // Abaikan jika perangkat membatasi perubahan mute
        }
    }

    private fun startForegroundNotification() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "KetelStream Mikrofon",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Menjaga mikrofon tetap aktif selama live streaming"
                }
                val manager = getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(channel)
            }

            val statusText = if (isMuted) "Mikrofon dibisukan (Muted)." else "Mikrofon aktif di latar belakang."
            val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("KetelStream • Voice Service")
                .setContentText(statusText)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Abaikan jika gagal memulai foreground notification
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            audioManager.isMicrophoneMute = false
        } catch (_: Exception) {}
    }
}
