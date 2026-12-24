package com.ketelstream.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.library.rtmp.RtmpDisplay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import kotlin.math.abs

class OverlayService : Service(), ConnectChecker {

    enum class VideoPreset(
        val label: String,
        val width: Int,
        val height: Int,
        val bitrate: Int,
        val fps: Int
    ) {
        // Semua width & height wajib kelipatan 16 agar encoder & replay TikTok tidak hitam
        P360("360p", 368, 640, 1000 * 1024, 30),
        P420("420p", 416, 736, 1500 * 1024, 30),
        P720("720p", 720, 1280, 2500 * 1024, 30);

        companion object {
            fun fromQuality(quality: Int): VideoPreset = when {
                quality <= 360 -> P360
                quality <= 480 -> P420
                else -> P720 // Maksimal dikunci di 720p
            }
        }
    }

    companion object {
        const val TAG = "KetelStreamOverlay"
        const val CHANNEL_ID = "ketelstream_live_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_STREAM = "com.ketelstream.app.ACTION_START_STREAM"
        const val ACTION_STOP_STREAM = "com.ketelstream.app.ACTION_STOP_STREAM"

        const val EXTRA_RTMP_URL = "extra_rtmp_url"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_QUALITY = "extra_quality"
        const val EXTRA_WS_URL = "extra_ws_url" // Opsional: URL WebSocket penonton asli

        @Volatile
        var isStreaming: Boolean = false
            private set
    }

    private var rtmpDisplay: RtmpDisplay? = null
    private var windowManager: WindowManager? = null
    private var rootOverlay: LinearLayout? = null
    private var dockIconsContainer: LinearLayout? = null
    private var qualityPopup: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null

    private var savedRtmpUrl: String = ""
    private var savedWsUrl: String = ""
    private var savedResultCode: Int = Activity.RESULT_CANCELED
    private var savedResultData: Intent? = null
    private var currentPreset: VideoPreset = VideoPreset.P720
    private var isMicMuted: Boolean = false
    private var isExpanded: Boolean = true
    private var isQualityOpen: Boolean = false
    private var isDestroyed: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient()
    private var viewerWebSocket: WebSocket? = null

    // Komponen UI di dalam dock
    private var statusDotView: TextView? = null
    private var viewerCountView: TextView? = null
    private var micIconView: TextView? = null
    private var qualityIconView: TextView? = null
    private var liveIconView: TextView? = null
    private var collapseIconView: TextView? = null
    private var opt360: TextView? = null
    private var opt420: TextView? = null
    private var opt720: TextView? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY

        when (intent.action) {
            ACTION_START_STREAM -> {
                val rtmpUrl = intent.getStringExtra(EXTRA_RTMP_URL) ?: ""
                val wsUrl = intent.getStringExtra(EXTRA_WS_URL) ?: ""
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                val quality = intent.getIntExtra(EXTRA_QUALITY, 720)

                if (rtmpUrl.isBlank() || resultCode != Activity.RESULT_OK || resultData == null) {
                    showToast("Data izin layar atau URL RTMP tidak valid")
                    stopSelf()
                    return START_NOT_STICKY
                }

                savedRtmpUrl = rtmpUrl
                savedWsUrl = wsUrl
                savedResultCode = resultCode
                savedResultData = resultData
                currentPreset = VideoPreset.fromQuality(quality)

                startForegroundServiceCompat("Menyiapkan siaran LIVE...")
                showSideDockOverlay()
                startTikTokLive()

                if (savedWsUrl.isNotBlank()) {
                    connectRealViewerCount(savedWsUrl)
                }
            }

            ACTION_STOP_STREAM -> {
                disconnectRealViewerCount()
                stopStreaming()
                removeOverlay()
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    // ================= UI DOCK VERTIKAL DI SAMPING KANAN =================

    private fun showSideDockOverlay() {
        if (rootOverlay != null) return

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 0
            y = 120
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Popup mini pilihan resolusi (muncul di sebelah kiri dock)
        val qPopup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = createRoundedBg("#E6161822", dp(12).toFloat(), "#33FFFFFF")
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            layoutParams = lp
        }

        opt360 = createQualityOption("360p") { switchQuality(VideoPreset.P360) }
        opt420 = createQualityOption("420p") { switchQuality(VideoPreset.P420) }
        opt720 = createQualityOption("720p") { switchQuality(VideoPreset.P720) }
        qPopup.addView(opt360)
        qPopup.addView(opt420)
        qPopup.addView(opt720)
        updateQualityUI()

        // Dock Vertikal Utama (ramping, gelap transparan menempel di tepi kanan)
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = createEdgeDockBg("#D9161822")
        }

        // 1. Pegangan geser + indikator status LIVE (titik hijau/merah)
        statusDotView = TextView(this).apply {
            text = "●"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FF5252"))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(26))
        }
        dock.addView(statusDotView)

        // 2. Angka penonton asli (real-time dari WebSocket)
        viewerCountView = TextView(this).apply {
            text = "👁 0"
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(20))
        }
        dock.addView(viewerCountView)

        val iconsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // 3. Ikon Pilih Kualitas (360 / 420 / 720)
        qualityIconView = createDockIcon(currentPreset.label.replace("p", ""), "#E0E0E0", 10f).apply {
            setOnClickListener {
                isQualityOpen = !isQualityOpen
                qPopup.visibility = if (isQualityOpen) View.VISIBLE else View.GONE
            }
        }
        iconsBox.addView(qualityIconView)

        // 4. Ikon Mic (On / Mute)
        micIconView = createDockIcon("🎤", "#FFFFFF", 15f).apply {
            setOnClickListener { toggleMic() }
        }
        iconsBox.addView(micIconView)

        // 5. Ikon Start / Stop LIVE
        liveIconView = createDockIcon("▶", "#FFFFFF", 14f).apply {
            background = createRoundedBg("#5C6BC0", dp(20).toFloat())
            setOnClickListener {
                if (isStreaming) {
                    stopStreaming()
                } else {
                    startTikTokLive()
                }
            }
        }
        iconsBox.addView(liveIconView)

        // 6. Ikon Tutup / Keluar Overlay
        val closeIcon = createDockIcon("×", "#B0BEC5", 18f).apply {
            setOnClickListener {
                disconnectRealViewerCount()
                stopStreaming()
                removeOverlay()
                stopSelf()
            }
        }
        iconsBox.addView(closeIcon)

        dock.addView(iconsBox)

        // 7. Tombol Collapse / Expand (› / ‹)
        collapseIconView = createDockIcon("›", "#90A4AE", 18f).apply {
            setOnClickListener {
                isExpanded = !isExpanded
                iconsBox.visibility = if (isExpanded) View.VISIBLE else View.GONE
                if (!isExpanded) {
                    isQualityOpen = false
                    qPopup.visibility = View.GONE
                }
                text = if (isExpanded) "›" else "‹"
            }
        }
        dock.addView(collapseIconView)

        // Logika Geser Bebas (kiri-kanan & atas-bawah) saat titik atas disentuh
        statusDotView?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val lp = params ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = lp.x
                        initialY = lp.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val deltaX = (initialTouchX - event.rawX).toInt()
                        val deltaY = (event.rawY - initialTouchY).toInt()
                        if (abs(deltaX) > 10 || abs(deltaY) > 10) {
                            isDragging = true
                            lp.x = (initialX + deltaX).coerceAtLeast(0)
                            lp.y = initialY + deltaY
                            windowManager?.updateViewLayout(root, lp)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) v.performClick()
                        return true
                    }
                }
                return false
            }
        })

        root.addView(qPopup)
        root.addView(dock)

        rootOverlay = root
        dockIconsContainer = iconsBox
        qualityPopup = qPopup
        windowManager?.addView(root, params)
    }

    private fun createDockIcon(symbol: String, colorHex: String, sizeSp: Float): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = sizeSp
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(colorHex))
            val lp = LinearLayout.LayoutParams(dp(38), dp(36)).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            }
            layoutParams = lp
        }
    }

    private fun createQualityOption(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun updateQualityUI() {
        qualityIconView?.text = currentPreset.label.replace("p", "")
        opt360?.background = createRoundedBg(
            if (currentPreset == VideoPreset.P360) "#5C6BC0" else "#232634", dp(8).toFloat()
        )
        opt420?.background = createRoundedBg(
            if (currentPreset == VideoPreset.P420) "#5C6BC0" else "#232634", dp(8).toFloat()
        )
        opt720?.background = createRoundedBg(
            if (currentPreset == VideoPreset.P720) "#5C6BC0" else "#232634", dp(8).toFloat()
        )
    }

    private fun updateLiveStateUI(live: Boolean) {
        handler.post {
            statusDotView?.setTextColor(
                Color.parseColor(if (live) "#00E676" else "#FF5252")
            )
            liveIconView?.text = if (live) "■" else "▶"
            liveIconView?.background = createRoundedBg(
                if (live) "#D32F2F" else "#5C6BC0", dp(20).toFloat()
            )
        }
    }

    private fun switchQuality(preset: VideoPreset) {
        isQualityOpen = false
        qualityPopup?.visibility = View.GONE
        if (currentPreset == preset) return

        currentPreset = preset
        updateQualityUI()
        showToast("Kualitas diubah ke ${preset.label}")

        if (isStreaming) {
            stopStreaming()
            handler.postDelayed({ startTikTokLive() }, 500)
        }
    }

    private fun toggleMic() {
        val display = rtmpDisplay ?: return
        isMicMuted = !isMicMuted
        if (isMicMuted) {
            display.disableAudio()
            micIconView?.text = "🔇"
            micIconView?.alpha = 0.6f
        } else {
            display.enableAudio()
            micIconView?.text = "🎤"
            micIconView?.alpha = 1.0f
        }
    }

    private fun removeOverlay() {
        rootOverlay?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
            }
        }
        rootOverlay = null
        dockIconsContainer = null
        qualityPopup = null
    }

    // ================= WEBSOCKET PENONTON ASLI (REAL-TIME) =================

    private fun connectRealViewerCount(wsUrl: String) {
        viewerWebSocket?.close(1000, "Reconnect")
        val request = Request.Builder().url(wsUrl).build()

        viewerWebSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    if (json.has("viewerCount")) {
                        val realViewers = json.getInt("viewerCount")
                        handler.post {
                            viewerCountView?.text = "👁 $realViewers"
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Gagal parsing penonton: ${e.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket penonton putus: ${t.message}")
                handler.post {
                    viewerCountView?.text = "👁 -"
                }
            }
        })
    }

    private fun disconnectRealViewerCount() {
        viewerWebSocket?.close(1000, "Stream ended")
        viewerWebSocket = null
    }

    // ================= LOGIKA STREAMING RTMP (FIX REPLAY HITAM) =================

    private fun startTikTokLive() {
        val data = savedResultData ?: return
        try {
            if (rtmpDisplay == null) {
                rtmpDisplay = RtmpDisplay(this, true, this)
            }

            val display = rtmpDisplay ?: return
            display.setIntentResult(savedResultCode, data)

            // Paksa H.264 & GOP 2 detik (9 parameter sesuai versi RootEncoder)
            display.setVideoCodec(VideoCodec.H264)
            val dpi = resources.displayMetrics.densityDpi
            val videoReady = display.prepareVideo(
                currentPreset.width,
                currentPreset.height,
                currentPreset.fps,
                currentPreset.bitrate,
                0,      // rotation (0 = portrait)
                dpi,    // densityDpi
                -1,     // avcProfile (otomatis)
                -1,     // avcProfileLevel (otomatis)
                2       // iFrameInterval = 2 detik (fix replay TikTok hitam)
            )

            val audioReady = display.prepareAudio(
                128 * 1024,
                44100,
                true,
                false,
                false
            )

            if (videoReady && audioReady) {
                display.startStream(savedRtmpUrl)
                isStreaming = true
                if (isMicMuted) display.disableAudio()
                updateLiveStateUI(true)
                updateNotification("Overlay ditempel ke video. Ketuk untuk buka KetelStream.")
            } else {
                isStreaming = false
                updateLiveStateUI(false)
                showToast("Gagal menyiapkan encoder video/audio")
            }
        } catch (e: Exception) {
            isStreaming = false
            Log.e(TAG, "Error startTikTokLive", e)
            updateLiveStateUI(false)
            showToast("Error: ${e.message}")
        }
    }

    private fun stopStreaming() {
        try {
            rtmpDisplay?.let {
                if (it.isStreaming) it.stopStream()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopStreaming", e)
        } finally {
            isStreaming = false
            rtmpDisplay = null
            updateLiveStateUI(false)
            updateNotification("Siaran LIVE berhenti")
        }
    }

    // ================= HELPER & NOTIFICATION =================

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun createRoundedBg(hexColor: String, radiusPx: Float, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = radiusPx
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun createEdgeDockBg(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            val r = dp(18).toFloat()
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
    }

    private fun startForegroundServiceCompat(statusText: String) {
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val stopIntent = Intent(this, OverlayService::class.java).apply {
            action = ACTION_STOP_STREAM
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LIVE dari KetelStream")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(openPendingIntent)
            .setUsesChronometer(true)
            .setOngoing(true)
            .addAction(0, "HENTIKAN", stopPendingIntent)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "KetelStream LIVE Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun showToast(message: String) {
        handler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        isDestroyed = true
        handler.removeCallbacksAndMessages(null)
        disconnectRealViewerCount()
        stopStreaming()
        removeOverlay()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ================= ConnectChecker + Auto-Reconnect =================

    override fun onConnectionStarted(url: String) {
        updateNotification("Menghubungkan ke server RTMP...")
    }

    override fun onConnectionSuccess() {
        isStreaming = true
        updateLiveStateUI(true)
        updateNotification("Overlay ditempel ke video. Ketuk untuk buka KetelStream.")
    }

    override fun onConnectionFailed(reason: String) {
        isStreaming = false
        updateLiveStateUI(false)
        updateNotification("Koneksi gagal, mencoba ulang...")
        if (!isDestroyed && savedRtmpUrl.isNotBlank()) {
            handler.postDelayed({
                if (!isDestroyed && !isStreaming) startTikTokLive()
            }, 3000)
        }
    }

    override fun onNewBitrate(bitrate: Long) {}

    override fun onDisconnect() {
        isStreaming = false
        updateLiveStateUI(false)
    }

    override fun onAuthError() {
        isStreaming = false
        updateLiveStateUI(false)
        updateNotification("Stream Key salah / tidak valid")
        stopStreaming()
    }

    override fun onAuthSuccess() {}
}
