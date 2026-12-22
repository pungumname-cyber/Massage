package com.offlineradar.app.features.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileOutputStream

/**
 * Offline Image & Video preparation helper.
 * - Images are compressed directly via BitmapFactory into JPEG (max 1280px, quality 78).
 * - Videos use a safe metadata inspection + raw copy fallback by default so core transfers
 *   always work offline without crashing. To enable hardware-accelerated H.264/HEVC video
 *   re-encoding later, add androidx.media3:media3-transformer and plug it into compressVideoOffline().
 */
object MediaCompressor {
    fun compressImageOffline(
        context: Context,
        sourceUri: Uri,
        maxDimension: Int = 1280,
        quality: Int = 78
    ): File? {
        val outDir = File(context.filesDir, "media_cache").apply { mkdirs() }
        val targetFile = File(outDir, "IMG_${System.currentTimeMillis()}.jpg")
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(sourceUri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = context.contentResolver.openInputStream(sourceUri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return copyRawFallback(context, sourceUri, rawFallbackTarget(context, sourceUri))

            val compressed = FileOutputStream(targetFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), fos)
            }
            bitmap.recycle()
            if (compressed && targetFile.length() > 0L) targetFile
            else {
                targetFile.delete()
                copyRawFallback(context, sourceUri, rawFallbackTarget(context, sourceUri))
            }
        } catch (_: Exception) {
            targetFile.delete()
            copyRawFallback(context, sourceUri, rawFallbackTarget(context, sourceUri))
        }
    }

    /**
     * Prepares a video file for chunked offline transfer (returns file + duration in seconds).
     * Never crashes even on huge videos or unsupported codecs.
     */
    fun prepareVideoForOfflineTransfer(context: Context, sourceUri: Uri): Pair<File, Int>? {
        val outDir = File(context.filesDir, "media_cache").apply { mkdirs() }
        val targetFile = File(outDir, "VID_${System.currentTimeMillis()}.mp4")
        val copied = copyRawFallback(context, sourceUri, targetFile) ?: return null
        val durationSec = extractDurationSeconds(context, sourceUri)
        return Pair(copied, durationSec)
    }

    private fun extractDurationSeconds(context: Context, uri: Uri): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (ms / 1000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun rawFallbackTarget(context: Context, sourceUri: Uri): File {
        val mime = context.contentResolver.getType(sourceUri).orEmpty()
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.replace(Regex("[^A-Za-z0-9]"), "")
            ?.take(10)
            ?.ifBlank { "img" }
            ?: "img"
        val outDir = File(context.filesDir, "media_cache").apply { mkdirs() }
        return File(outDir, "RAW_${System.currentTimeMillis()}.$extension")
    }

    private fun copyRawFallback(context: Context, sourceUri: Uri, targetFile: File): File? {
        return try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(targetFile).use { output -> input.copyTo(output) }
            }
            targetFile.takeIf { it.isFile && it.length() > 0L }
        } catch (_: Exception) {
            targetFile.delete()
            null
        }
    }
}
