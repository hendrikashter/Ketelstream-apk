package com.ketelstream.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.library.rtmp.RtmpDisplay

/**
 * Activity utama KetelStream Studio.
 * Mengelola WebView UI, encoding RTMP (RootEncoder), Floating Overlay,
 * serta siklus hidup NetKeepAlive, VoiceService, dan MirrorActivity.
 */
class MainActivity : AppCompatActivity(), ConnectChecker {

    private lateinit var webView: WebView
    private lateinit var audioManager: AudioManager
    private lateinit var rtmpDisplay: RtmpDisplay
    private var lastMediaVolumePercent: Int = 75
    private var pendingRtmpUrl: String? = null
    private var pendingQuality: Int = 720
    private var pendingWsUrl: String = ""

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                val url = pendingRtmpUrl
                if (!url.isNullOrBlank()) {
                    // Kirim ke OverlayService agar dock samping kanan & RTMP (GOP 2 detik H.264) berjalan
                    val serviceIntent = Intent(this, OverlayService::class.java).apply {
                        action = OverlayService.ACTION_START_STREAM
                        putExtra(OverlayService.EXTRA_RTMP_URL, url)
                        putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                        putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
                        putExtra(OverlayService.EXTRA_QUALITY, pendingQuality)
                        putExtra(OverlayService.EXTRA_WS_URL, pendingWsUrl)
                    }
                    startStreamSupportServices()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    Toast.makeText(this, "Menghubungkan ke server RTMP (${pendingQuality}p)...", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error mulai stream: ${e.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Izin rekam layar ditolak.", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Menyalakan service pendukung (NetKeepAlive & VoiceService)
     * agar koneksi RTMP dan mikrofon tetap stabil di latar belakang.
     */
    private fun startStreamSupportServices() {
        try {
            val netIntent = Intent(this, NetKeepAlive::class.java)
            val voiceIntent = Intent(this, VoiceService::class.java).apply {
                putExtra(VoiceService.EXTRA_MUTED, audioManager.isMicrophoneMute)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(netIntent)
                startForegroundService(voiceIntent)
            } else {
                startService(netIntent)
                startService(voiceIntent)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Peringatan service pendukung: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Menghentikan NetKeepAlive & VoiceService saat live streaming berhenti
     * untuk menghemat baterai HP.
     */
    private fun stopStreamSupportServices() {
        try {
            stopService(Intent(this, NetKeepAlive::class.java))
            stopService(Intent(this, VoiceService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun updateOverlayLiveStatus(isLive: Boolean) {
        val statusIntent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_UPDATE_LIVE_STATUS
            putExtra(OverlayService.EXTRA_IS_LIVE, isLive)
        }
        try {
            startService(statusIntent)
        } catch (_: Exception) {
        }
        val broadcastIntent = Intent(OverlayService.ACTION_UPDATE_LIVE_STATUS).apply {
            putExtra("connected", isLive)
            putExtra(OverlayService.EXTRA_IS_LIVE, isLive)
        }
        LocalBroadcastManager.getInstance(this).sendBroadcast(broadcastIntent)
    }

    inner class AndroidAudioBridge {

        @JavascriptInterface
        fun openMirrorActivity() {
            runOnUiThread {
                try {
                    val intent = Intent(this@MainActivity, MirrorActivity::class.java)
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Gagal buka Screen Mirroring: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun setStreamQuality(quality: Int) {
            pendingQuality = when {
                quality <= 360 -> 360
                quality <= 480 -> 420
                else -> 720
            }
        }

        @JavascriptInterface
        fun setViewerWsUrl(wsUrl: String) {
            pendingWsUrl = wsUrl.trim()
        }

        @JavascriptInterface
        fun startFloatingOverlay() {
            runOnUiThread {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(intent)
                        Toast.makeText(
                            this@MainActivity,
                            "Aktifkan izin 'Tampilkan di atas aplikasi lain' untuk KetelStream",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        val serviceIntent = Intent(this@MainActivity, OverlayService::class.java).apply {
                            putExtra("connected", OverlayService.isStreaming || rtmpDisplay.isStreaming)
                            putExtra(OverlayService.EXTRA_QUALITY, pendingQuality)
                            putExtra(OverlayService.EXTRA_WS_URL, pendingWsUrl)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(serviceIntent)
                        } else {
                            startService(serviceIntent)
                        }
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Gagal buka overlay: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun stopFloatingOverlay() {
            runOnUiThread {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
            }
        }

        @JavascriptInterface
        fun updateOverlayViewers(count: Int) {
            val serviceIntent = Intent(this@MainActivity, OverlayService::class.java).apply {
                action = OverlayService.ACTION_UPDATE_VIEWERS
                putExtra(OverlayService.EXTRA_VIEWERS, count)
            }
            try {
                startService(serviceIntent)
            } catch (_: Exception) {
            }
            val broadcastIntent = Intent(OverlayService.ACTION_UPDATE_VIEWERS).apply {
                putExtra("viewers", count)
                putExtra(OverlayService.EXTRA_VIEWERS, count)
            }
            LocalBroadcastManager.getInstance(this@MainActivity).sendBroadcast(broadcastIntent)
        }

        @JavascriptInterface
        fun startRtmpStream(fullRtmpUrl: String) {
            startRtmpStreamWithOptions(fullRtmpUrl, pendingQuality, pendingWsUrl)
        }

        @JavascriptInterface
        fun startRtmpStreamWithOptions(fullRtmpUrl: String, quality: Int, wsUrl: String) {
            runOnUiThread {
                if (fullRtmpUrl.isBlank()) {
                    Toast.makeText(this@MainActivity, "Stream Key / URL RTMP kosong!", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (OverlayService.isStreaming || rtmpDisplay.isStreaming) {
                    Toast.makeText(this@MainActivity, "Siaran sudah berjalan.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                pendingRtmpUrl = fullRtmpUrl
                pendingQuality = when {
                    quality <= 360 -> 360
                    quality <= 480 -> 420
                    else -> 720
                }
                if (wsUrl.isNotBlank()) pendingWsUrl = wsUrl.trim()

                val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }
        }

        @JavascriptInterface
        fun stopRtmpStream() {
            runOnUiThread {
                val stopIntent = Intent(this@MainActivity, OverlayService::class.java).apply {
                    action = OverlayService.ACTION_STOP_STREAM
                }
                try {
                    startService(stopIntent)
                } catch (_: Exception) {
                }
                if (rtmpDisplay.isStreaming) {
                    rtmpDisplay.stopStream()
                    Toast.makeText(this@MainActivity, "Siaran RTMP dihentikan.", Toast.LENGTH_SHORT).show()
                }
                stopStreamSupportServices()
                updateOverlayLiveStatus(false)
            }
        }

        @JavascriptInterface
        fun setMediaVolume(percent: Int) {
            val safePercent = percent.coerceIn(0, 100)
            if (safePercent > 0) lastMediaVolumePercent = safePercent
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val targetVol = (safePercent * maxVol) / 100
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, AudioManager.FLAG_SHOW_UI)
        }

        @JavascriptInterface
        fun getMediaVolumePercent(): Int {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            return if (maxVol > 0) (current * 100) / maxVol else 50
        }

        @JavascriptInterface
        fun setMicMuted(muted: Boolean) {
            try {
                audioManager.isMicrophoneMute = muted
                val voiceIntent = Intent(this@MainActivity, VoiceService::class.java).apply {
                    action = VoiceService.ACTION_SET_MUTE
                    putExtra(VoiceService.EXTRA_MUTED, muted)
                }
                startService(voiceIntent)
                runOnUiThread {
                    val status = if (muted) "Mikrofon HP dibisukan" else "Mikrofon HP aktif"
                    Toast.makeText(this@MainActivity, status, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Gagal ubah status mic: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun setMediaMuted(muted: Boolean) {
            if (muted) {
                lastMediaVolumePercent = getMediaVolumePercent().coerceAtLeast(10)
                setMediaVolume(0)
            } else {
                setMediaVolume(lastMediaVolumePercent)
            }
        }

        @JavascriptInterface
        fun setKeepScreenOn(enabled: Boolean) {
            runOnUiThread {
                if (enabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        @JavascriptInterface
        fun showToast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        runOnUiThread {
            Toast.makeText(this, "TERKONEKSI! Siaran LIVE sedang berjalan.", Toast.LENGTH_LONG).show()
            updateOverlayLiveStatus(true)
        }
    }

    override fun onConnectionFailed(reason: String) {
        runOnUiThread {
            Toast.makeText(this, "Koneksi RTMP Gagal: $reason", Toast.LENGTH_LONG).show()
            if (rtmpDisplay.isStreaming) rtmpDisplay.stopStream()
            stopStreamSupportServices()
            updateOverlayLiveStatus(false)
        }
    }

    override fun onNewBitrate(bitrate: Long) {}

    override fun onDisconnect() {
        runOnUiThread {
            Toast.makeText(this, "Terputus dari server RTMP.", Toast.LENGTH_SHORT).show()
            stopStreamSupportServices()
            updateOverlayLiveStatus(false)
        }
    }

    override fun onAuthError() {
        runOnUiThread {
            Toast.makeText(this, "Stream Key salah / ditolak server.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onAuthSuccess() {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        rtmpDisplay = RtmpDisplay(this, true, this).apply {
            setVideoCodec(VideoCodec.H264)
        }

        webView = WebView(this)
        setContentView(webView)

        setupWebView()
    }

    private fun setupWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false

        webView.addJavascriptInterface(AndroidAudioBridge(), "AndroidAudio")
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (rtmpDisplay.isStreaming) rtmpDisplay.stopStream()
        stopStreamSupportServices()
    }
}
