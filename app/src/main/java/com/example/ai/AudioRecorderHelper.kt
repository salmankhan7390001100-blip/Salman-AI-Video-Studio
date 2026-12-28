package com.example.ai

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Lightweight MediaRecorder wrapper for recording short voice prompts in AI Chat.
 * Writes MPEG-4/AAC audio (.m4a) inside app cache so it can be uploaded to Groq Whisper
 * and deleted immediately after transcription.
 */
class AudioRecorderHelper(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    val isRecording: Boolean
        get() = recorder != null

    fun startRecording(): Result<File> = runCatching {
        stopAndReleaseInternal(deleteFile = true)

        val dir = File(context.cacheDir, VOICE_CACHE_DIR).apply { mkdirs() }
        val file = File(dir, "voice_${System.currentTimeMillis()}.m4a")
        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context.applicationContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        mediaRecorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(64_000)
            setAudioSamplingRate(16_000)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }

        recorder = mediaRecorder
        outputFile = file
        file
    }.onFailure { err ->
        Log.e(TAG, "Failed to start voice recording: ${err.message}", err)
        stopAndReleaseInternal(deleteFile = true)
    }

    fun stopRecording(): File? {
        val currentRecorder = recorder ?: return null
        val file = outputFile
        recorder = null
        outputFile = null
        return try {
            currentRecorder.stop()
            currentRecorder.reset()
            currentRecorder.release()
            if (file != null && file.exists() && file.length() > 0L) file else {
                file?.delete()
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Voice recording stopped too soon or failed: ${t.message}")
            runCatching { currentRecorder.reset() }
            runCatching { currentRecorder.release() }
            file?.delete()
            null
        }
    }

    fun cancelRecording() {
        stopAndReleaseInternal(deleteFile = true)
    }

    private fun stopAndReleaseInternal(deleteFile: Boolean) {
        val currentRecorder = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        if (currentRecorder != null) {
            runCatching { currentRecorder.stop() }
            runCatching { currentRecorder.reset() }
            runCatching { currentRecorder.release() }
        }
        if (deleteFile) {
            runCatching { file?.delete() }
        }
    }

    companion object {
        private const val TAG = "AudioRecorderHelper"
        private const val VOICE_CACHE_DIR = "voice_notes"
    }
}
