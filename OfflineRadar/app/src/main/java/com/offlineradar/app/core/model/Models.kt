package com.offlineradar.app.core.model

enum class SignalLevel(val bars: Int, val label: String) {
    STRONG(3, "Strong Signal"),
    MEDIUM(2, "Medium Signal"),
    WEAK(1, "Weak Signal"),
    UNKNOWN(0, "Nearby")
}

enum class MessageType {
    TEXT,
    IMAGE,
    VIDEO,
    VOICE_NOTE,
    FILE
}

enum class TransferStatus {
    PENDING,
    SENDING,
    PAUSED_RESUME_READY,
    COMPLETED,
    FAILED
}

data class PeerDevice(
    val endpointId: String,
    val name: String,
    val signalLevel: SignalLevel = SignalLevel.UNKNOWN,
    val estimatedDistanceMeters: Int = 0,
    val isConnected: Boolean = false,
    val isLaptop: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val id: String,
    val peerId: String,
    val senderName: String,
    val isFromMe: Boolean,
    val type: MessageType,
    val textContent: String = "",
    val mediaPath: String? = null,
    val fileName: String? = null,
    val fileSizeBytes: Long = 0L,
    val durationSeconds: Int = 0,
    val transferProgress: Int = 100,
    val transferStatus: TransferStatus = TransferStatus.COMPLETED,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Lightweight packet transmitted offline over Nearby Connections.
 * Supports multi-hop mesh relay safely via packetId deduplication + max 5 hops.
 */
data class MeshPacket(
    val packetId: String,
    val originId: String,
    val originName: String,
    val targetPeerId: String,
    val type: MessageType,
    val body: String,
    val ttl: Int = 5,
    val timestampMs: Long = System.currentTimeMillis()
)

data class FileChunkHeader(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val totalSizeBytes: Long,
    val totalChunks: Int,
    val chunkIndex: Int,
    val sha256: String
)

/**
 * Tiny offline metadata packet sent right before a file Payload so the receiver
 * keeps the exact original file name, MessageType (IMAGE/VIDEO/VOICE_NOTE/FILE),
 * and voice note duration instead of Nearby's numeric temp filename.
 */
data class FileMetaHeader(
    val payloadId: Long,
    val fileName: String,
    val messageType: MessageType,
    val durationSeconds: Int = 0,
    val fileSizeBytes: Long = 0L
)
