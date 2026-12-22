package com.offlineradar.app.features.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.widget.Toast
import com.offlineradar.app.core.database.ChatMessageEntity
import com.offlineradar.app.core.database.OfflineRadarDatabase
import com.offlineradar.app.core.model.MessageType
import com.offlineradar.app.core.model.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Receives offline SIM SMS messages (50+ km via mobile tower, ZERO internet needed)
 * and persists them directly into the local Room SQLite database.
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        // Group multipart SMS fragments from the same sender
        val sender = messages.firstOrNull()?.displayOriginatingAddress
            ?: messages.firstOrNull()?.originatingAddress
            ?: "Unknown"
        val fullBody = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        if (fullBody.isBlank()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = OfflineRadarDatabase.getInstance(appContext)
                db.offlineDao().upsertMessage(
                    ChatMessageEntity(
                        id = "sms_${UUID.randomUUID()}",
                        peerId = sender,
                        senderName = sender,
                        isFromMe = false,
                        type = MessageType.TEXT.name,
                        textContent = fullBody,
                        mediaPath = null,
                        fileName = "SIM_SMS",
                        fileSizeBytes = 0L,
                        durationSeconds = 0,
                        transferProgress = 100,
                        transferStatus = TransferStatus.COMPLETED.name,
                        timestampMs = System.currentTimeMillis()
                    )
                )
            } catch (_: Exception) {
                // Keep receiver crash-proof
            } finally {
                pendingResult.finish()
            }
        }

        Toast.makeText(appContext, "Offline SMS from $sender", Toast.LENGTH_SHORT).show()
    }
}
