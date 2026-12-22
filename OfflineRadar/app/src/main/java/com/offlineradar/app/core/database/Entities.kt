package com.offlineradar.app.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "peers")
data class PeerEntity(
    @PrimaryKey val endpointId: String,
    val name: String,
    val signalBars: Int,
    val estimatedDistanceMeters: Int,
    val lastSeenMs: Long
)

@Entity(tableName = "messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val senderName: String,
    val isFromMe: Boolean,
    val type: String,
    val textContent: String,
    val mediaPath: String?,
    val fileName: String?,
    val fileSizeBytes: Long,
    val durationSeconds: Int,
    val transferProgress: Int,
    val transferStatus: String,
    val timestampMs: Long
)

/**
 * Tracks chunk indices for large offline videos so interrupted transfers
 * can resume from the exact last received chunk.
 */
@Entity(tableName = "transfer_chunks", primaryKeys = ["transferId", "chunkIndex"])
data class TransferChunkEntity(
    val transferId: String,
    val chunkIndex: Int,
    val totalChunks: Int,
    val fileName: String,
    val sha256: String,
    val chunkFilePath: String,
    val receivedAtMs: Long
)
