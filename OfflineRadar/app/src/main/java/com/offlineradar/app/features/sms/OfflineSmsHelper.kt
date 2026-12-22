package com.offlineradar.app.features.sms

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.offlineradar.app.core.database.ChatMessageEntity
import com.offlineradar.app.core.database.OfflineRadarDatabase
import com.offlineradar.app.core.model.MessageType
import com.offlineradar.app.core.model.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Long-distance offline messaging (50–70+ km) using the device's SIM tower SMS network.
 * Requires NO internet/Wi-Fi/mobile data (uses normal SIM signal & carrier SMS balance).
 */
object OfflineSmsHelper {

    fun hasSendPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasReceivePermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun sendSmsOffline(
        context: Context,
        phoneNumber: String,
        message: String,
        database: OfflineRadarDatabase? = null
    ): Result<String> {
        val cleanNumber = phoneNumber.trim()
        val cleanMsg = message.trim()
        if (cleanNumber.isEmpty() || cleanMsg.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter phone number and message"))
        }
        return runCatching {
            if (hasSendPermission(context)) {
                val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                val parts = smsManager.divideMessage(cleanMsg)
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(cleanNumber, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(cleanNumber, null, cleanMsg, null, null)
                }

                // Save outgoing SMS in local SQLite inbox/history
                if (database != null) {
                    CoroutineScope(Dispatchers.IO).launch {
                        database.offlineDao().upsertMessage(
                            ChatMessageEntity(
                                id = "sms_${UUID.randomUUID()}",
                                peerId = cleanNumber,
                                senderName = "Me → $cleanNumber",
                                isFromMe = true,
                                type = MessageType.TEXT.name,
                                textContent = cleanMsg,
                                mediaPath = null,
                                fileName = "SIM_SMS",
                                fileSizeBytes = 0L,
                                durationSeconds = 0,
                                transferProgress = 100,
                                transferStatus = TransferStatus.COMPLETED.name,
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
                "Offline SMS sent via SIM tower to $cleanNumber"
            } else {
                openDefaultSmsApp(context, cleanNumber, cleanMsg)
                "Opened phone Messages app for $cleanNumber"
            }
        }
    }

    fun openDefaultSmsApp(context: Context, phoneNumber: String, message: String) {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${Uri.encode(phoneNumber)}")
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
