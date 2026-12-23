package com.ketelstream.app

import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Activity transparan yang otomatis dipicu ketika perangkat USB Capture Card
 * atau perangkat USB OTG dicolokkan ke HP saat menggunakan KetelStream Studio.
 */
class UsbAttachActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }

            if (device != null) {
                val deviceName = device.productName ?: device.deviceName
                Toast.makeText(
                    this,
                    "USB Terdeteksi: $deviceName",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Perangkat USB terhubung ke KetelStream",
                    Toast.LENGTH_SHORT
                ).show()
            }

            // Arahkan kembali ke MainActivity (KetelStream Studio)
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (device != null) {
                    putExtra(UsbManager.EXTRA_DEVICE, device)
                }
            }
            startActivity(mainIntent)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Error deteksi USB: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        } finally {
            // Langsung tutup Activity ini agar tidak menumpuk di layar
            finish()
        }
    }
}
