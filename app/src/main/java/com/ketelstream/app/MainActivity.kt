package com.ketelstream.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.localbroadcastmanager.content.LocalBroadcastManager

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var audioManager: AudioManager
    private var lastMediaVolumePercent: Int = 75

    // Jembatan lengkap agar semua menu HTML bisa mengontrol fitur asli HP Android
    inner class AndroidAudioBridge {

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

                        if (formEl) {
                            formEl.dispatchEvent(new Event('submit', { cancelable: true }));
                        }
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

        // Daftarkan jembatan kontrol native ke JavaScript dengan nama "AndroidAudio"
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
        LocalBroadcastManager.getInstance(this).unregisterReceiver(danaReceiver)
    }
}
