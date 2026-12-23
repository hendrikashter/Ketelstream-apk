package com.ketelstream.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.pedro.common.ConnectChecker
import com.pedro.library.rtmp.RtmpDisplay

class MainActivity : AppCompatActivity(), ConnectChecker {

    private lateinit var webView: WebView
    private lateinit var audioManager: AudioManager
    private lateinit var rtmpDisplay: RtmpDisplay
    private var lastMediaVolumePercent: Int = 75
    private var pendingRtmpUrl: String? = null

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                rtmpDisplay.setIntentResult(result.resultCode, result.data)
                val url = pendingRtmpUrl
                if (!url.isNullOrBlank()) {
                    val preparedAudio = rtmpDisplay.prepareAudio(128 * 1024, 44100, true)
                    val preparedVideo = rtmpDisplay.prepareVideo(1280, 720, 30, 2500 * 1024, 0, 320)
                    if (preparedAudio && preparedVideo) {
                        rtmpDisplay.startStream(url)
                        Toast.makeText(this, "Menghubungkan ke server RTMP...", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Gagal menyiapkan encoder video/audio.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error mulai stream: ${e.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Izin rekam layar ditolak.", Toast.LENGTH_SHORT).show()
        }
    }

    inner class AndroidAudioBridge {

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
                            putExtra("connected", rtmpDisplay.isStreaming)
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
            val intent = Intent(OverlayService.ACTION_UPDATE_VIEWERS).apply {
                putExtra("viewers", count)
            }
            LocalBroadcastManager.getInstance(this@MainActivity).sendBroadcast(intent)
        }

        @JavascriptInterface
        fun startRtmpStream(fullRtmpUrl: String) {
            runOnUiThread {
                if (fullRtmpUrl.isBlank()) {
                    Toast.makeText(this@MainActivity, "Stream Key / URL RTMP kosong!", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (rtmpDisplay.isStreaming) {
                    Toast.makeText(this@MainActivity, "Siaran sudah berjalan.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                pendingRtmpUrl = fullRtmpUrl
                val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }
        }

        @JavascriptInterface
        fun stopRtmpStream() {
            runOnUiThread {
                if (rtmpDisplay.isStreaming) {
                    rtmpDisplay.stopStream()
                    Toast.makeText(this@MainActivity, "Siaran RTMP dihentikan.", Toast.LENGTH_SHORT).show()
                }
                val statusIntent = Intent(OverlayService.ACTION_UPDATE_LIVE_STATUS).apply {
                    putExtra("connected", false)
                }
                LocalBroadcastManager.getInstance(this@MainActivity).sendBroadcast(statusIntent)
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
            try {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    putExtra("connected", true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                val statusIntent = Intent(OverlayService.ACTION_UPDATE_LIVE_STATUS).apply {
                    putExtra("connected", true)
                }
                LocalBroadcastManager.getInstance(this).sendBroadcast(statusIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Error notif LIVE: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onConnectionFailed(reason: String) {
        runOnUiThread {
            Toast.makeText(this, "Koneksi RTMP Gagal: $reason", Toast.LENGTH_LONG).show()
            if (rtmpDisplay.isStreaming) rtmpDisplay.stopStream()
            val statusIntent = Intent(OverlayService.ACTION_UPDATE_LIVE_STATUS).apply {
                putExtra("connected", false)
            }
            LocalBroadcastManager.getInstance(this).sendBroadcast(statusIntent)
        }
    }

    override fun onNewBitrate(bitrate: Long) {}

    override fun onDisconnect() {
        runOnUiThread {
            Toast.makeText(this, "Terputus dari server RTMP.", Toast.LENGTH_SHORT).show()
            val statusIntent = Intent(OverlayService.ACTION_UPDATE_LIVE_STATUS).apply {
                putExtra("connected", false)
            }
            LocalBroadcastManager.getInstance(this).sendBroadcast(statusIntent)
        }
    }

    override fun onAuthError() {
        runOnUiThread {
            Toast.makeText(this, "Stream Key salah / ditolak server.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onAuthSuccess() {}

    private val danaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val amount = intent?.getIntExtra("amount", 0) ?: 0
            if (amount > 0) {
                val js = """
                    (function() {
                        var nameEl = document.getElementById('donorName');
                        var amtEl = document.getElementById('donorAmount');
                        var msgEl = document.getElementById('donorMessage');
                        var formEl = document.getElementById('danaSimForm');
                        if (nameEl) nameEl.value = 'DANA Masuk';
                        if (amtEl) amtEl.value = '$amount';
                        if (msgEl) msgEl.value = 'Transfer Rp $amount diterima!';
                        if (typeof currentUniqueCode !== 'undefined') currentUniqueCode = 0;
                        if (formEl) formEl.dispatchEvent(new Event('submit', { cancelable: true }));
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
                Toast.makeText(this@MainActivity, "DANA Masuk: Rp$amount!", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        rtmpDisplay = RtmpDisplay(this, true, this)

        webView = WebView(this)
        setContentView(webView)

        setupWebView()
        checkNotificationPermission()

        LocalBroadcastManager.getInstance(this).registerReceiver(
            danaReceiver, IntentFilter(DanaNotificationListener.ACTION_DANA_RECEIVED)
        )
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

    private fun checkNotificationPermission() {
        if (!isNotificationServiceEnabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("Akses Notifikasi Diperlukan")
                .setMessage("Aktifkan izin akses notifikasi agar KetelStream bisa membaca notifikasi transfer DANA masuk secara otomatis.")
                .setPositiveButton("Buka Pengaturan") { _, _ ->
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                .setNegativeButton("Nanti", null)
                .show()
        }
    }

    private fun isNotificationServiceEnabled(context: Context): Boolean {
        val pkgName = context.packageName
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        return flat?.contains(pkgName) == true
    }

    override fun onDestroy() {
        super.onDestroy()
        if (rtmpDisplay.isStreaming) rtmpDisplay.stopStream()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(danaReceiver)
    }
}
