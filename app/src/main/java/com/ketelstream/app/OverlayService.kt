package com.ketelstream.app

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
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager

class OverlayService : Service() {

    companion object {
        const val ACTION_TOGGLE_PAUSE = "com.ketelstream.app.ACTION_TOGGLE_PAUSE"
        const val ACTION_UPDATE_VIEWERS = "com.ketelstream.app.ACTION_UPDATE_VIEWERS"
        private const val CHANNEL_ID = "ketelstream_overlay_channel"
        private const val NOTIFICATION_ID = 1002
    }

    private lateinit var windowManager: WindowManager
    private lateinit var audioManager: AudioManager
    private lateinit var rootContainer: LinearLayout
    private lateinit var capsuleBar: LinearLayout
    private lateinit var iconsContainer: LinearLayout
    private lateinit var volumePopup: LinearLayout
    private lateinit var viewersText: TextView
    private lateinit var toggleArrow: TextView
    private lateinit var params: WindowManager.LayoutParams

    private val viewerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val count = intent?.getIntExtra("viewers", 0) ?: 0
            viewersText.text = "$count"
        }
    }

    private var isExpanded = true
    private var isVolumeOpen = false
    private var isMicMuted = false
    private var isStreamPaused = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        return START_STICKY
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "KetelStream Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("KetelStream Sidebar Aktif")
            .setContentText("Floating sidebar sedang tampil di atas game.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 220
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        volumePopup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB0D101C"))
                cornerRadius = 28f
                setStroke(2, Color.parseColor("#00F0FF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = 12
            }
        }

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volLabel = TextView(this).apply {
            val pct = if (maxVol > 0) (currentVol * 100) / maxVol else 50
            text = "Vol: $pct%"
            textSize = 11f
            setTextColor(Color.parseColor("#00F0FF"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 8)
        }
        val volSeekBar = SeekBar(this).apply {
            max = maxVol
            progress = currentVol
            layoutParams = LinearLayout.LayoutParams(260, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                        val pct = if (maxVol > 0) (progress * 100) / maxVol else 0
                        volLabel.text = "Vol: $pct%"
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        volumePopup.addView(volLabel)
        volumePopup.addView(volSeekBar)

        capsuleBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(12, 16, 12, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60D101C"))
                cornerRadius = 56f
                setStroke(2, Color.parseColor("#334155"))
            }
        }

        val liveDot = TextView(this).apply {
            text = "●"
            textSize = 14f
            setTextColor(Color.parseColor("#FF2E4C"))
            gravity = Gravity.CENTER
        }
        viewersText = TextView(this).apply {
            text = "0"
            textSize = 9f
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        }

        iconsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        fun makeIconBtn(symbol: String, colorHex: String, onClick: (TextView) -> Unit): TextView {
            return TextView(this).apply {
                text = symbol
                textSize = 16f
                setTextColor(Color.parseColor(colorHex))
                gravity = Gravity.CENTER
                setPadding(14, 14, 14, 14)
                setOnClickListener { onClick(this) }
            }
        }

        val micIcon = makeIconBtn("🎙", "#00F5A0") { v ->
            isMicMuted = !isMicMuted
            audioManager.isMicrophoneMute = isMicMuted
            v.text = if (isMicMuted) "🔇" else "🎙"
            v.setTextColor(Color.parseColor(if (isMicMuted) "#FF2E4C" else "#00F5A0"))
            Toast.makeText(
                this,
                if (isMicMuted) "Mic dibisukan" else "Mic aktif",
                Toast.LENGTH_SHORT
            ).show()
        }

        val volIcon = makeIconBtn("🔊", "#00F0FF") {
            isVolumeOpen = !isVolumeOpen
            volumePopup.visibility = if (isVolumeOpen) View.VISIBLE else View.GONE
        }

        val pauseIcon = makeIconBtn("⏸", "#FBBF24") { v ->
            isStreamPaused = !isStreamPaused
            v.text = if (isStreamPaused) "▶" else "⏸"
            v.setTextColor(Color.parseColor(if (isStreamPaused) "#00F5A0" else "#FBBF24"))
            val pauseIntent = Intent(ACTION_TOGGLE_PAUSE).apply {
                putExtra("paused", isStreamPaused)
            }
            LocalBroadcastManager.getInstance(this).sendBroadcast(pauseIntent)
        }

        val homeIcon = makeIconBtn("⌂", "#E2E8F0") {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        }

        val studioIcon = makeIconBtn("⚙", "#A855F7") {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
        }

        val closeIcon = makeIconBtn("✕", "#FF2E4C") {
            stopSelf()
        }

        iconsContainer.addView(micIcon)
        iconsContainer.addView(volIcon)
        iconsContainer.addView(pauseIcon)
        iconsContainer.addView(homeIcon)
        iconsContainer.addView(studioIcon)
        iconsContainer.addView(closeIcon)

        toggleArrow = TextView(this).apply {
            text = "⌃"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 4)
            setOnClickListener {
                isExpanded = !isExpanded
                iconsContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE
                if (!isExpanded) {
                    isVolumeOpen = false
                    volumePopup.visibility = View.GONE
                }
                text = if (isExpanded) "⌃" else "⌄"
            }
        }

        capsuleBar.addView(liveDot)
        capsuleBar.addView(viewersText)
        capsuleBar.addView(iconsContainer)
        capsuleBar.addView(toggleArrow)

        rootContainer.addView(volumePopup)
        rootContainer.addView(capsuleBar)

        val dragListener = object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX + (event.rawX - initialTouchX).toInt()
                        params.y = initialY + (event.rawY - initialTouchY).toInt()
                        windowManager.updateViewLayout(rootContainer, params)
                        return true
                    }
                }
                return false
            }
        }
        liveDot.setOnTouchListener(dragListener)
        viewersText.setOnTouchListener(dragListener)
        capsuleBar.setOnTouchListener(dragListener)

        windowManager.addView(rootContainer, params)

        LocalBroadcastManager.getInstance(this).registerReceiver(
            viewerReceiver,
            IntentFilter(ACTION_UPDATE_VIEWERS)
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(viewerReceiver)
        if (::rootContainer.isInitialized && rootContainer.windowToken != null) {
            windowManager.removeView(rootContainer)
        }
    }
}
