package com.ketelstream.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager

class OverlayService : Service() {

    companion object {
        const val ACTION_UPDATE_VIEWERS = "com.ketelstream.app.ACTION_UPDATE_VIEWERS"
        const val ACTION_UPDATE_LIVE_STATUS = "com.ketelstream.app.ACTION_UPDATE_LIVE_STATUS"
        private const val CHANNEL_ID = "ketelstream_overlay_channel"
        private const val NOTIFICATION_ID = 1002
    }

    private lateinit var windowManager: WindowManager
    private lateinit var rootContainer: LinearLayout
    private lateinit var capsuleBar: LinearLayout
    private lateinit var liveDot: TextView
    private lateinit var liveStatusText: TextView
    private lateinit var viewersText: TextView
    private lateinit var closeBtn: TextView
    private lateinit var params: WindowManager.LayoutParams
    private var isLiveConnected = false

    private val viewerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val count = intent?.getIntExtra("viewers", 0) ?: 0
            if (::viewersText.isInitialized) viewersText.text = "$count"
        }
    }

    private val liveStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val connected = intent?.getBooleanExtra("connected", false) ?: false
            isLiveConnected = connected
            if (::liveDot.isInitialized) updateLiveIndicator(connected)
            startForegroundNotification(connected)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val connected = intent?.getBooleanExtra("connected", isLiveConnected) ?: isLiveConnected
        isLiveConnected = connected
        startForegroundNotification(connected)
        if (::liveDot.isInitialized) updateLiveIndicator(connected)
        return START_STICKY
    }

    private fun startForegroundNotification(connected: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "KetelStream Live Status",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Menampilkan status LIVE KetelStream di bar atas HP"
                    setShowBadge(true)
                }
                val manager = getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(channel)
            }
            val title = if (connected) "🔴 LIVE TERKONEKSI • KetelStream" else "KetelStream Sidebar Aktif"
            val text = if (connected) "Siaran langsung sedang berjalan ke server RTMP." else "Floating sidebar siap di atas game."
            val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Toast.makeText(this, "Notif error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateLiveIndicator(connected: Boolean) {
        if (connected) {
            liveDot.setTextColor(Color.parseColor("#00F5A0"))
            liveStatusText.text = "LIVE"
            liveStatusText.setTextColor(Color.parseColor("#00F5A0"))
        } else {
            liveDot.setTextColor(Color.parseColor("#FF2E4C"))
            liveStatusText.text = "SIAP"
            liveStatusText.setTextColor(Color.parseColor("#CBD5E1"))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#E60D101C"))
            cornerRadius = 40f
            setStroke(3, Color.parseColor("#00F0FF"))
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        capsuleBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = bg
            setPadding(18, 16, 18, 16)
        }

        liveDot = TextView(this).apply {
            text = "●"
            textSize = 16f
            setTextColor(Color.parseColor("#FF2E4C"))
            gravity = Gravity.CENTER
        }

        liveStatusText = TextView(this).apply {
            text = "SIAP"
            textSize = 9f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
        }

        viewersText = TextView(this).apply {
            text = "0"
            textSize = 10f
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 8)
        }

        closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 11f
            setTextColor(Color.parseColor("#FF2E4C"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 0)
            setOnClickListener { stopSelf() }
        }

        capsuleBar.addView(liveDot)
        capsuleBar.addView(liveStatusText)
        capsuleBar.addView(viewersText)
        capsuleBar.addView(closeBtn)
        rootContainer.addView(capsuleBar)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 300
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        val dragListener = View.OnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    try {
                        windowManager.updateViewLayout(rootContainer, params)
                    } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }

        capsuleBar.setOnTouchListener(dragListener)
        liveDot.setOnTouchListener(dragListener)
        liveStatusText.setOnTouchListener(dragListener)
        viewersText.setOnTouchListener(dragListener)

        try {
            windowManager.addView(rootContainer, params)
            Toast.makeText(this, "Sidebar melayang aktif!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal tampilkan overlay: ${e.message}", Toast.LENGTH_LONG).show()
        }

        LocalBroadcastManager.getInstance(this).registerReceiver(
            viewerReceiver,
            IntentFilter(ACTION_UPDATE_VIEWERS)
        )
        LocalBroadcastManager.getInstance(this).registerReceiver(
            liveStatusReceiver,
            IntentFilter(ACTION_UPDATE_LIVE_STATUS)
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(viewerReceiver)
            LocalBroadcastManager.getInstance(this).unregisterReceiver(liveStatusReceiver)
        } catch (_: Exception) {}
        if (::rootContainer.isInitialized && rootContainer.windowToken != null) {
            try {
                windowManager.removeView(rootContainer)
            } catch (_: Exception) {}
        }
    }
}
