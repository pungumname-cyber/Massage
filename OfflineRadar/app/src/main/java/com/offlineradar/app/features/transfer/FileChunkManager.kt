package com.offlineradar.app.features.transfer

import android.content.Context
import com.offlineradar.app.core.database.OfflineDao
import com.offlineradar.app.core.database.TransferChunkEntity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Disk-backed file chunk helper. It never loads an entire source file into memory.
 * Incoming chunks are persisted in Room and can be resumed after an app restart.
 */
class FileChunkManager(
    private val context: Context,
    private val dao: OfflineDao,
    val chunkSizeBytes: Int = 256 * 1024,
    private val streamBufferBytes: Int = 64 * 1024
) {
    init {
        require(chunkSizeBytes > 0) { "chunkSizeBytes must be positive" }
        require(streamBufferBytes > 0) { "streamBufferBytes must be positive" }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file), streamBufferBytes).use { input ->
            val buffer = ByteArray(streamBufferBytes)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun calculateTotalChunks(fileSizeBytes: Long): Int {
        require(fileSizeBytes >= 0L) { "File size cannot be negative" }
        if (fileSizeBytes == 0L) return 1
        return ((fileSizeBytes - 1L) / chunkSizeBytes.toLong() + 1L)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** Reads one logical chunk. Returns an empty array for the single chunk of an empty file. */
    fun readChunkAtIndex(file: File, chunkIndex: Int): ByteArray? {
        if (!file.isFile || chunkIndex < 0) return null
        val total = calculateTotalChunks(file.length())
        if (chunkIndex >= total) return null
        val offset = chunkIndex.toLong() * chunkSizeBytes.toLong()
        val length = minOf(chunkSizeBytes.toLong(), (file.length() - offset).coerceAtLeast(0L)).toInt()
        if (length == 0) return ByteArray(0)
        val result = ByteArray(length)
        RandomAccessFileCompat.readFully(file, offset, result)
        return result
    }

    /** Splits a file into fixed-size disk chunks using bounded memory. */
    fun splitFileIntoStreamedChunks(sourceFile: File, transferId: String): Int {
        require(sourceFile.isFile) { "Source file does not exist" }
        val safeId = safeTransferId(transferId)
        val dir = File(context.filesDir, "out_chunks/$safeId")
        if (dir.exists()) dir.deleteRecursively()
        check(dir.mkdirs() || dir.isDirectory) { "Could not create chunk directory" }

        val buffer = ByteArray(chunkSizeBytes)
        val totalChunks = calculateTotalChunks(sourceFile.length())
        var index = 0
        BufferedInputStream(FileInputStream(sourceFile), streamBufferBytes).use { input ->
            while (index < totalChunks) {
                var used = 0
                val expected = minOf(chunkSizeBytes.toLong(), (sourceFile.length() - index.toLong() * chunkSizeBytes).coerceAtLeast(0L)).toInt()
                while (used < expected) {
                    val count = input.read(buffer, used, expected - used)
                    if (count < 0) throw java.io.EOFException("Source file changed while splitting")
                    if (count > 0) used += count
                }
                BufferedOutputStream(
                    FileOutputStream(File(dir, partName(index))), streamBufferBytes
                ).use { output -> if (used > 0) output.write(buffer, 0, used) }
                index++
            }
        }
        return index
    }

    suspend fun saveIncomingChunk(
        transferId: String,
        fileName: String,
        sha256: String,
        chunkIndex: Int,
        totalChunks: Int,
        bytes: ByteArray
    ): Int {
        require(totalChunks > 0) { "totalChunks must be positive" }
        require(chunkIndex in 0 until totalChunks) { "Invalid chunk index" }
        require(bytes.size <= chunkSizeBytes) { "Chunk exceeds configured chunk size" }
        require(sha256.matches(Regex("[a-fA-F0-9]{64}"))) { "Invalid SHA-256 value" }

        val safeId = safeTransferId(transferId)
        val safeName = safeFileName(fileName)
        val dir = File(context.filesDir, "chunks/$safeId").apply {
            check(mkdirs() || isDirectory) { "Could not create incoming chunk directory" }
        }
        val chunkFile = File(dir, partName(chunkIndex))
        val tempFile = File(dir, "${partName(chunkIndex)}.tmp")
        BufferedOutputStream(FileOutputStream(tempFile), streamBufferBytes).use { it.write(bytes) }
        if (!tempFile.renameTo(chunkFile)) {
            tempFile.copyTo(chunkFile, overwrite = true)
            tempFile.delete()
        }

        dao.recordChunk(
            TransferChunkEntity(
                transferId = safeId,
                chunkIndex = chunkIndex,
                totalChunks = totalChunks,
                fileName = safeName,
                sha256 = sha256.lowercase(),
                chunkFilePath = chunkFile.absolutePath,
                receivedAtMs = System.currentTimeMillis()
            )
        )
        val received = dao.getReceivedChunkIndices(safeId).distinct().size
        return ((received.toFloat() / totalChunks.toFloat()) * 100f).toInt().coerceIn(0, 100)
    }

    suspend fun getMissingChunks(transferId: String, totalChunks: Int): List<Int> {
        require(totalChunks >= 0) { "totalChunks cannot be negative" }
        val receivedSet = dao.getReceivedChunkIndices(safeTransferId(transferId)).toSet()
        return (0 until totalChunks).filterNot(receivedSet::contains)
    }

    /** Assembles only when all chunks exist and the complete SHA-256 matches. */
    suspend fun assembleFileIfComplete(
        transferId: String,
        fileName: String,
        totalChunks: Int,
        expectedSha256: String? = null
    ): File? {
        require(totalChunks > 0) { "totalChunks must be positive" }
        val safeId = safeTransferId(transferId)
        if (getMissingChunks(safeId, totalChunks).isNotEmpty()) return null

        val records = dao.getChunksForTransfer(safeId).sortedBy { it.chunkIndex }
        if (records.size != totalChunks || records.any { it.totalChunks != totalChunks }) return null
        val recordHash = records.firstOrNull()?.sha256 ?: return null
        if (records.any { it.sha256 != recordHash }) return null
        if (expectedSha256 != null && !expectedSha256.equals(recordHash, ignoreCase = true)) return null

        val chunkDir = File(context.filesDir, "chunks/$safeId")
        val outDir = File(context.filesDir, "received_media").apply { mkdirs() }
        val safeName = safeFileName(fileName.ifBlank { records.first().fileName })
        val finalFile = File(outDir, "${safeId.take(8)}_$safeName")
        val tempFile = File(outDir, "${finalFile.name}.partial")
        val buffer = ByteArray(streamBufferBytes)

        try {
            BufferedOutputStream(FileOutputStream(tempFile), streamBufferBytes).use { output ->
                for (index in 0 until totalChunks) {
                    val part = File(chunkDir, partName(index))
                    if (!part.isFile) return null
                    BufferedInputStream(FileInputStream(part), streamBufferBytes).use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) output.write(buffer, 0, count)
                        }
                    }
                }
            }
            if (!computeSha256(tempFile).equals(recordHash, ignoreCase = true)) {
                tempFile.delete()
                return null
            }
            if (finalFile.exists() && !finalFile.delete()) return null
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            dao.clearChunksForTransfer(safeId)
            chunkDir.deleteRecursively()
            return finalFile
        } catch (error: Exception) {
            tempFile.delete()
            throw error
        }
    }

    private fun safeTransferId(value: String): String {
        require(value.isNotBlank()) { "Transfer ID cannot be blank" }
        return value.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "transfer" }
    }

    private fun safeFileName(value: String): String {
        val leaf = value.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.', '_')
        return cleaned.take(120).ifBlank { "received_file" }
    }

    private fun partName(index: Int) = "part_%05d.chk".format(index)

    private object RandomAccessFileCompat {
        fun readFully(file: File, offset: Long, target: ByteArray) {
            java.io.RandomAccessFile(file, "r").use { input ->
                input.seek(offset)
                input.readFully(target)
            }
        }
    }
}
