package com.ketelstream.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/**
 * Activity khusus untuk mode Screen Mirroring KetelStream Studio.
 * Menyediakan tampilan layar penuh dengan kontrol mulai/stop mirroring
 * dan menjaga layar tetap menyala selama sesi berlangsung.
 */
class MirrorActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var actionButton: Button
    private lateinit var previewSurface: SurfaceView
    private var isMirroring = false

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            isMirroring = true
            updateUiState()
            Toast.makeText(this, "Screen Mirroring aktif!", Toast.LENGTH_SHORT).show()
        } else {
            isMirroring = false
            updateUiState()
            Toast.makeText(this, "Izin tangkap layar dibatalkan.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Jaga layar tetap menyala saat mirroring
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#06070D"))
            setPadding(32, 48, 32, 32)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val titleText = TextView(this).apply {
            text = "KetelStream • Screen Mirroring"
            textSize = 18f
            setTextColor(Color.parseColor("#00F0FF"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        statusText = TextView(this).apply {
            text = "Status: Standby (siap memantulkan layar)"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }

        previewSurface = SurfaceView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                setMargins(0, 0, 0, 24)
            }
            setBackgroundColor(Color.parseColor("#0D101C"))
        }

        actionButton = Button(this).apply {
            text = "Mulai Mirroring"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#A855F7"))
            setPadding(40, 24, 40, 24)
            setOnClickListener {
                if (isMirroring) {
                    stopMirroring()
                } else {
                    requestMirrorPermission()
                }
            }
        }

        val closeButton = Button(this).apply {
            text = "Kembali ke Studio"
            setTextColor(Color.parseColor("#CBD5E1"))
            setBackgroundColor(Color.parseColor("#131829"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 16
            }
            setOnClickListener { finish() }
        }

        root.addView(titleText)
        root.addView(statusText)
        root.addView(previewSurface)
        root.addView(actionButton)
        root.addView(closeButton)

        setContentView(root)
    }

    private fun requestMirrorPermission() {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val intent: Intent = manager.createScreenCaptureIntent()
            projectionLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal meminta izin mirroring: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopMirroring() {
        isMirroring = false
        updateUiState()
        Toast.makeText(this, "Screen Mirroring dihentikan.", Toast.LENGTH_SHORT).show()
    }

    private fun updateUiState() {
        if (isMirroring) {
            statusText.text = "Status: ● MIRRORING AKTIF"
            statusText.setTextColor(Color.parseColor("#00F5A0"))
            actionButton.text = "Hentikan Mirroring"
            actionButton.setBackgroundColor(Color.parseColor("#FF2E4C"))
        } else {
            statusText.text = "Status: Standby (siap memantulkan layar)"
            statusText.setTextColor(Color.parseColor("#CBD5E1"))
            actionButton.text = "Mulai Mirroring"
            actionButton.setBackgroundColor(Color.parseColor("#A855F7"))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
