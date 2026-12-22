package com.offlineradar.app.features.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Records compact .aac (M4A/AAC) voice notes completely offline.
 * All errors are caught cleanly so core chat never crashes if mic permission is missing.
 */
class VoiceNoteRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startTimeMs: Long = 0L
    private var mediaPlayer: MediaPlayer? = null

    fun startRecording(): File? {
        return try {
            stopRecording() // Ensure clean state
            val dir = File(context.filesDir, "voice_notes").apply { mkdirs() }
            val file = File(dir, "VN_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(44_100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            outputFile = file
            startTimeMs = System.currentTimeMillis()
            file
        } catch (_: Exception) {
            releaseRecorder()
            null
        }
    }

    fun stopRecording(): Pair<File, Int>? {
        val file = outputFile ?: return null
        val durationSec = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt().coerceAtLeast(1)
        return try {
            recorder?.stop()
            releaseRecorder()
            if (file.exists() && file.length() > 0L) Pair(file, durationSec) else null
        } catch (_: Exception) {
            releaseRecorder()
            file.delete()
            null
        }
    }

    fun playVoiceNote(path: String, onComplete: () -> Unit = {}) {
        try {
            stopPlayback()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(path)
                prepare()
                setOnCompletionListener {
                    stopPlayback()
                    onComplete()
                }
                start()
            }
        } catch (_: Exception) {
            stopPlayback()
            onComplete()
        }
    }

    fun stopPlayback() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
        }
    }

    private fun releaseRecorder() {
        try {
            recorder?.release()
        } catch (_: Exception) {
        } finally {
            recorder = null
            outputFile = null
        }
    }
}
