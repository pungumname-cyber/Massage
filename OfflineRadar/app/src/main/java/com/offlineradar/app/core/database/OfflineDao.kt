package com.offlineradar.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OfflineDao {
    @Query("SELECT * FROM peers ORDER BY lastSeenMs DESC")
    fun observePeers(): Flow<List<PeerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: PeerEntity)

    @Query("SELECT * FROM messages WHERE peerId = :peerId ORDER BY timestampMs ASC")
    fun observeMessages(peerId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM messages WHERE mediaPath IS NOT NULL OR fileName IS NOT NULL ORDER BY timestampMs DESC")
    fun observeMediaFiles(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM messages WHERE fileName = 'SIM_SMS' ORDER BY timestampMs DESC")
    fun observeSmsMessages(): Flow<List<ChatMessageEntity>>

    // Retry Queue: fetch messages queued while disconnected
    @Query("SELECT * FROM messages WHERE peerId = :peerId AND isFromMe = 1 AND transferStatus IN ('PENDING', 'PAUSED_RESUME_READY', 'SENDING') ORDER BY timestampMs ASC")
    suspend fun getPendingMessagesForPeer(peerId: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: ChatMessageEntity)

    @Query("UPDATE messages SET transferProgress = :progress, transferStatus = :status WHERE id = :messageId")
    suspend fun updateTransferProgress(messageId: String, progress: Int, status: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordChunk(chunk: TransferChunkEntity)

    @Query("SELECT chunkIndex FROM transfer_chunks WHERE transferId = :transferId ORDER BY chunkIndex ASC")
    suspend fun getReceivedChunkIndices(transferId: String): List<Int>

    @Query("SELECT * FROM transfer_chunks WHERE transferId = :transferId ORDER BY chunkIndex ASC")
    suspend fun getChunksForTransfer(transferId: String): List<TransferChunkEntity>

    @Query("DELETE FROM transfer_chunks WHERE transferId = :transferId")
    suspend fun clearChunksForTransfer(transferId: String)
}
