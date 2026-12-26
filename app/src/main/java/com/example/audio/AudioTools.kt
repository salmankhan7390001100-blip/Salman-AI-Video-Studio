package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

enum class SoundEffectPreset(
    val id: String,
    val title: String,
    val category: String,
    val durationSec: Float
) {
    WHOOSH("whoosh", "Whoosh Transition", "Transition", 0.65f),
    SWISH("swish", "Fast Swish", "Transition", 0.35f),
    POP("pop", "Bubble Pop", "UI / Cut", 0.22f),
    CLICK("click", "Crisp Click", "UI / Cut", 0.12f),
    DING("ding", "Bell Ding", "Accent", 0.90f),
    SPARKLE("sparkle", "AI Sparkle", "Accent", 0.85f),
    SHUTTER("shutter", "Camera Shutter", "Photo", 0.28f),
    BASS_DROP("bass_drop", "Sub Bass Drop", "Impact", 1.15f),
    HIT("hit", "Cinematic Hit", "Impact", 0.55f),
    RISE("rise", "Tension Riser", "Build", 1.50f)
}

data class ExtractedAudio(
    val file: File,
    val displayName: String,
    val durationSec: Float
)

/**
 * Pure gain calculation shared by ExoPlayer preview and Media3 Transformer export
 * so volume + fade in / fade out behave identically everywhere.
 */
fun computeFadeGain(
    localTimeSec: Float,
    durationSec: Float,
    fadeInSec: Float,
    fadeOutSec: Float
): Float {
    val safeDur = durationSec.coerceAtLeast(0.05f)
    val t = localTimeSec.coerceIn(0f, safeDur)
    var gain = 1f
    if (fadeInSec > 0.02f && t < fadeInSec) {
        gain = min(gain, (t / fadeInSec).coerceIn(0f, 1f))
    }
    val remaining = safeDur - t
    if (fadeOutSec > 0.02f && remaining < fadeOutSec) {
        gain = min(gain, (remaining / fadeOutSec).coerceIn(0f, 1f))
    }
    return gain.coerceIn(0f, 1f)
}

object AudioTools {

    private const val SAMPLE_RATE = 44100

    fun ensureSfxFile(context: Context, preset: SoundEffectPreset): File {
        val dir = File(context.filesDir, "sfx").apply { mkdirs() }
        val outFile = File(dir, "sfx_${preset.id}.wav")
        if (outFile.exists() && outFile.length() > 100L) return outFile

        val totalSamples = (SAMPLE_RATE * preset.durationSec).toInt().coerceAtLeast(256)
        val samples = FloatArray(totalSamples)
        val rng = Random(preset.id.hashCode())

        for (i in 0 until totalSamples) {
            val t = i.toFloat() / SAMPLE_RATE
            val u = i.toFloat() / totalSamples
            samples[i] = when (preset) {
                SoundEffectPreset.WHOOSH -> {
                    val env = sin(u * PI).toFloat().pow(1.4f)
                    val noise = (rng.nextFloat() * 2f - 1f)
                    val sweep = sin(2.0 * PI * (90.0 + 380.0 * sin(u * PI)) * t).toFloat()
                    (noise * 0.65f + sweep * 0.35f) * env * 0.85f
                }
                SoundEffectPreset.SWISH -> {
                    val env = sin(u * PI).toFloat().pow(2.0f)
                    val noise = (rng.nextFloat() * 2f - 1f)
                    val tone = sin(2.0 * PI * (260.0 + 900.0 * u) * t).toFloat()
                    (noise * 0.72f + tone * 0.28f) * env * 0.8f
                }
                SoundEffectPreset.POP -> {
                    val env = exp(-t * 22f)
                    val freq = 220f + 540f * u
                    sin(2.0 * PI * freq * t).toFloat() * env * 0.9f
                }
                SoundEffectPreset.CLICK -> {
                    val env = exp(-t * 58f)
                    val n = (rng.nextFloat() * 2f - 1f) * 0.4f
                    val tone = sin(2.0 * PI * 1850.0 * t).toFloat() * 0.6f
                    (tone + n) * env * 0.9f
                }
                SoundEffectPreset.DING -> {
                    val env = exp(-t * 4.2f)
                    (sin(2.0 * PI * 1046.5 * t) * 0.65 +
                        sin(2.0 * PI * 2093.0 * t) * 0.25 +
                        sin(2.0 * PI * 3136.0 * t) * 0.10).toFloat() * env * 0.8f
                }
                SoundEffectPreset.SPARKLE -> {
                    val notes = floatArrayOf(1318.5f, 1568.0f, 2093.0f, 2637.0f)
                    var sum = 0f
                    notes.forEachIndexed { idx, f ->
                        val start = idx * 0.08f
                        if (t >= start) {
                            val lt = t - start
                            sum += sin(2.0 * PI * f * lt).toFloat() * exp(-lt * 6.5f) * 0.35f
                        }
                    }
                    sum.coerceIn(-0.95f, 0.95f)
                }
                SoundEffectPreset.SHUTTER -> {
                    val burst1 = if (t < 0.055f) (rng.nextFloat() * 2f - 1f) * exp(-t * 70f) else 0f
                    val burst2 = if (t in 0.09f..0.18f) {
                        val lt = t - 0.09f
                        (rng.nextFloat() * 2f - 1f) * exp(-lt * 55f) * 0.85f
                    } else 0f
                    (burst1 + burst2) * 0.95f
                }
                SoundEffectPreset.BASS_DROP -> {
                    val env = (1f - u).pow(1.3f) * (1f - exp(-t * 40f))
                    val freq = 135.0 * (0.28).pow(u.toDouble())
                    sin(2.0 * PI * freq * t).toFloat() * env * 0.92f
                }
                SoundEffectPreset.HIT -> {
                    val env = exp(-t * 9.5f)
                    val boom = sin(2.0 * PI * (95.0 - 55.0 * u) * t).toFloat() * 0.72f
                    val crack = (rng.nextFloat() * 2f - 1f) * exp(-t * 40f) * 0.45f
                    (boom + crack) * env * 0.95f
                }
                SoundEffectPreset.RISE -> {
                    val env = u.pow(1.8f) * (1f - (u - 0.92f).coerceAtLeast(0f) / 0.08f).coerceIn(0f, 1f)
                    val freq = 140.0 + 780.0 * u * u
                    val tone = sin(2.0 * PI * freq * t).toFloat() * 0.6f
                    val air = (rng.nextFloat() * 2f - 1f) * 0.3f * u
                    (tone + air) * env * 0.85f
                }
            }
        }

        writeMonoPcm16Wav(outFile, samples, SAMPLE_RATE)
        return outFile
    }

    private fun writeMonoPcm16Wav(outFile: File, samples: FloatArray, sampleRate: Int) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2) // byte rate
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray())
            putInt(dataSize)
        }
        val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            pcm.putShort(v)
        }
        FileOutputStream(outFile).use { fos ->
            fos.write(header.array())
            fos.write(pcm.array())
        }
    }

    /**
     * Fast zero-reencode audio extraction from a gallery video using MediaExtractor + MediaMuxer.
     * Saves the resulting .m4a file inside app internal storage so it persists across restarts.
     */
    suspend fun extractAudioFromVideo(context: Context, videoUri: Uri): Result<ExtractedAudio> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cr = context.contentResolver
                var baseName = "Extracted Audio"
                runCatching {
                    cr.query(videoUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) {
                                c.getString(idx)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }?.let {
                                    baseName = "$it Audio"
                                }
                            }
                        }
                    }
                }

                val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
                val destFile = File(mediaDir, "audio_${UUID.randomUUID()}.m4a")
                val extractor = MediaExtractor()
                var muxer: MediaMuxer? = null

                try {
                    if (videoUri.scheme == "file" && !videoUri.path.isNullOrBlank()) {
                        extractor.setDataSource(videoUri.path!!)
                    } else {
                        extractor.setDataSource(context, videoUri, null)
                    }

                    var audioTrackIndex = -1
                    var audioFormat: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            audioTrackIndex = i
                            audioFormat = fmt
                            break
                        }
                    }
                    if (audioTrackIndex < 0 || audioFormat == null) {
                        throw IllegalStateException("This video has no audio track to extract.")
                    }

                    extractor.selectTrack(audioTrackIndex)
                    val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                        audioFormat.getLong(MediaFormat.KEY_DURATION)
                    } else 0L

                    muxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    val dstTrack = muxer.addTrack(audioFormat)
                    muxer.start()

                    val bufferSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(256 * 1024)
                    } else 256 * 1024
                    val buffer = ByteBuffer.allocate(bufferSize)
                    val info = MediaCodec.BufferInfo()
                    var wroteSamples = 0
                    var lastPtsUs = 0L

                    while (true) {
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                        info.flags = extractor.sampleFlags
                        lastPtsUs = maxOf(lastPtsUs, info.presentationTimeUs)
                        muxer.writeSampleData(dstTrack, buffer, info)
                        wroteSamples++
                        extractor.advance()
                    }

                    if (wroteSamples == 0) {
                        throw IllegalStateException("No audio samples found in the selected video.")
                    }

                    val durSec = ((if (durationUs > 0L) durationUs else lastPtsUs) / 1_000_000f)
                        .coerceIn(0.5f, 3600f)
                    ExtractedAudio(file = destFile, displayName = baseName.take(26), durationSec = durSec)
                } catch (e: Exception) {
                    runCatching { if (destFile.exists()) destFile.delete() }
                    throw e
                } finally {
                    runCatching { muxer?.stop() }
                    runCatching { muxer?.release() }
                    runCatching { extractor.release() }
                }
            }
        }
}
