package com.ketelstream.app

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import java.util.regex.Pattern

class DanaNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "KetelStreamDANA"
        private const val DANA_PACKAGE = "id.dana"
        const val ACTION_DANA_RECEIVED = "com.ketelstream.app.DANA_RECEIVED"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != DANA_PACKAGE) return

        val extras = sbn.notification.extras
        val title = extras.getString(Notification.EXTRA_TITLE) ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val combined = "$title $text"

        Log.d(TAG, "Notif DANA masuk: $combined")

        val isIncoming = combined.contains("menerima", ignoreCase = true) ||
                         combined.contains("masuk", ignoreCase = true) ||
                         combined.contains("transfer", ignoreCase = true) ||
                         combined.contains("top up", ignoreCase = true)

        if (!isIncoming) return

        val amount = extractRupiahAmount(combined)
        if (amount != null && amount >= 1000) {
            val intent = Intent(ACTION_DANA_RECEIVED).apply {
                putExtra("amount", amount)
                putExtra("raw_text", combined)
            }
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        }
    }

    private fun extractRupiahAmount(raw: String): Int? {
        val pattern = Pattern.compile("Rp\\s*([0-9.]+)", Pattern.CASE_INSENSITIVE)
        val matcher = pattern.matcher(raw)
        return if (matcher.find()) {
            matcher.group(1)?.replace(".", "")?.toIntOrNull()
        } else {
            null
        }
    }
}
