package com.example.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

enum class SoundCategory(val label: String, val queryTerm: String) {
    KIDS("Kids", "kids playful"),
    HAPPY("Happy", "happy upbeat"),
    SAD("Sad", "sad emotional piano"),
    NATURE("Nature", "nature birds rain"),
    CARTOON("Cartoon", "cartoon funny boing"),
    BACKGROUND_MUSIC("Background Music", "background music instrumental")
}

data class SoundLibraryItem(
    val id: String,
    val title: String,
    val category: SoundCategory,
    val sourceLabel: String,
    val durationSec: Float,
    val previewUrl: String? = null,
    val builtInPresetId: String? = null,
    val tags: String = ""
)

object SoundLibraryClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun builtInCatalog(): List<SoundLibraryItem> = listOf(
        SoundLibraryItem(
            id = "builtin_kids_marimba",
            title = "Kids Playtime Melody",
            category = SoundCategory.KIDS,
            sourceLabel = "Built-in",
            durationSec = 8f,
            builtInPresetId = "kids_marimba",
            tags = "kids playful toy bright fun happy nursery"
        ),
        SoundLibraryItem(
            id = "builtin_kids_chime",
            title = "Tiny Bells Loop",
            category = SoundCategory.KIDS,
            sourceLabel = "Built-in",
            durationSec = 6f,
            builtInPresetId = "kids_chime",
            tags = "kids bells chime cute story"
        ),
        SoundLibraryItem(
            id = "builtin_happy_bounce",
            title = "Happy Morning Beat",
            category = SoundCategory.HAPPY,
            sourceLabel = "Built-in",
            durationSec = 8f,
            builtInPresetId = "happy_bounce",
            tags = "happy upbeat cheerful sunny vlog"
        ),
        SoundLibraryItem(
            id = "builtin_happy_spark",
            title = "Victory Sparkle",
            category = SoundCategory.HAPPY,
            sourceLabel = "Built-in",
            durationSec = 5f,
            builtInPresetId = "happy_spark",
            tags = "happy celebration win positive"
        ),
        SoundLibraryItem(
            id = "builtin_sad_rain_piano",
            title = "Soft Emotional Pad",
            category = SoundCategory.SAD,
            sourceLabel = "Built-in",
            durationSec = 10f,
            builtInPresetId = "sad_piano",
            tags = "sad emotional slow drama story urdu"
        ),
        SoundLibraryItem(
            id = "builtin_sad_strings",
            title = "Lonely Echo Tone",
            category = SoundCategory.SAD,
            sourceLabel = "Built-in",
            durationSec = 8f,
            builtInPresetId = "sad_echo",
            tags = "sad calm quiet reflection"
        ),
        SoundLibraryItem(
            id = "builtin_nature_breeze",
            title = "Morning Wind Breeze",
            category = SoundCategory.NATURE,
            sourceLabel = "Built-in",
            durationSec = 10f,
            builtInPresetId = "nature_breeze",
            tags = "nature wind air forest calm outdoor"
        ),
        SoundLibraryItem(
            id = "builtin_nature_birds",
            title = "Spring Birds Chirp",
            category = SoundCategory.NATURE,
            sourceLabel = "Built-in",
            durationSec = 7f,
            builtInPresetId = "nature_birds",
            tags = "nature birds morning garden"
        ),
        SoundLibraryItem(
            id = "builtin_cartoon_boing",
            title = "Cartoon Spring Boing",
            category = SoundCategory.CARTOON,
            sourceLabel = "Built-in",
            durationSec = 3f,
            builtInPresetId = "cartoon_boing",
            tags = "cartoon funny boing jump bounce comedy"
        ),
        SoundLibraryItem(
            id = "builtin_cartoon_pop",
            title = "Cartoon Slide Whistle",
            category = SoundCategory.CARTOON,
            sourceLabel = "Built-in",
            durationSec = 3.5f,
            builtInPresetId = "cartoon_whistle",
            tags = "cartoon slide whistle silly joke"
        ),
        SoundLibraryItem(
            id = "builtin_bg_chill",
            title = "Warm Studio Ambient",
            category = SoundCategory.BACKGROUND_MUSIC,
            sourceLabel = "Built-in",
            durationSec = 12f,
            builtInPresetId = "bg_ambient",
            tags = "background music ambient lofi smooth podcast"
        ),
        SoundLibraryItem(
            id = "builtin_bg_cinematic",
            title = "Cinematic Pulse Bed",
            category = SoundCategory.BACKGROUND_MUSIC,
            sourceLabel = "Built-in",
            durationSec = 12f,
            builtInPresetId = "bg_pulse",
            tags = "background music cinematic promo epic intro"
        )
    )

    fun filterBuiltIn(query: String, category: SoundCategory?): List<SoundLibraryItem> {
        val q = query.trim().lowercase()
        return builtInCatalog().filter { item ->
            val catOk = category == null || item.category == category
            val qOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.category.label.lowercase().contains(q) ||
                item.tags.lowercase().contains(q)
            catOk && qOk
        }
    }

    suspend fun search(
        query: String,
        category: SoundCategory?,
        freesoundApiKey: String,
        pixabayApiKey: String
    ): List<SoundLibraryItem> = withContext(Dispatchers.IO) {
        val effectiveQuery = buildString {
            if (query.isNotBlank()) append(query.trim())
            if (category != null) {
                if (isNotEmpty()) append(' ')
                append(category.queryTerm)
            }
            if (isEmpty()) append("background music")
        }

        val results = mutableListOf<SoundLibraryItem>()

        if (freesoundApiKey.isNotBlank()) {
            results.addAll(searchFreesound(effectiveQuery, category, freesoundApiKey.trim()))
        }
        // Pixabay's standard public REST API only documents images & videos, so we skip crashing on 404
        // while still honoring a saved key cleanly if a compatible endpoint ever responds.
        if (pixabayApiKey.isNotBlank() && results.size < 6) {
            results.addAll(searchPixabayAudioBestEffort(effectiveQuery, category, pixabayApiKey.trim()))
        }

        val localMatches = filterBuiltIn(query, category)
        val merged = (results + localMatches).distinctBy { it.id }
        if (merged.isEmpty()) builtInCatalog() else merged
    }

    private fun searchFreesound(
        query: String,
        category: SoundCategory?,
        apiKey: String
    ): List<SoundLibraryItem> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://freesound.org/apiv2/search/text/?query=$encoded&fields=id,name,duration,previews,tags&page_size=12&token=${URLEncoder.encode(apiKey, "UTF-8")}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) return@runCatching emptyList()

        val root = JSONObject(body)
        val arr = root.optJSONArray("results") ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val previews = obj.optJSONObject("previews")
                val previewUrl = previews?.optString("preview-hq-mp3")?.takeIf { it.startsWith("http") }
                    ?: previews?.optString("preview-lq-mp3")?.takeIf { it.startsWith("http") }
                    ?: continue
                val id = obj.optLong("id", i.toLong())
                val name = obj.optString("name", "Freesound Track").trim().ifBlank { "Freesound Track" }
                val dur = obj.optDouble("duration", 5.0).toFloat().coerceIn(0.5f, 120f)
                add(
                    SoundLibraryItem(
                        id = "fs_$id",
                        title = name.take(44),
                        category = category ?: SoundCategory.BACKGROUND_MUSIC,
                        sourceLabel = "Freesound",
                        durationSec = dur,
                        previewUrl = previewUrl,
                        builtInPresetId = null
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun searchPixabayAudioBestEffort(
        query: String,
        category: SoundCategory?,
        apiKey: String
    ): List<SoundLibraryItem> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://pixabay.com/api/audio/?key=${URLEncoder.encode(apiKey, "UTF-8")}&q=$encoded&per_page=8"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 6_000
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299 || !body.trimStart().startsWith("{")) return@runCatching emptyList()

        val root = JSONObject(body)
        val arr = root.optJSONArray("hits") ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val audioUrl = obj.optString("audio").takeIf { it.startsWith("http") }
                    ?: obj.optString("previewURL").takeIf { it.startsWith("http") }
                    ?: continue
                val id = obj.optLong("id", i.toLong())
                val title = obj.optString("tags", "Pixabay Sound").split(",").firstOrNull()?.trim()
                    ?.replaceFirstChar { it.uppercase() } ?: "Pixabay Sound"
                val dur = obj.optDouble("duration", 8.0).toFloat().coerceIn(0.5f, 120f)
                add(
                    SoundLibraryItem(
                        id = "px_$id",
                        title = title.take(44),
                        category = category ?: SoundCategory.BACKGROUND_MUSIC,
                        sourceLabel = "Pixabay",
                        durationSec = dur,
                        previewUrl = audioUrl
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    suspend fun resolvePlayableFile(
        context: Context,
        item: SoundLibraryItem,
        trimDurationSec: Float = item.durationSec
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "sound_library").apply { mkdirs() }
            if (item.builtInPresetId != null) {
                val clamped = trimDurationSec.coerceIn(0.5f, 30f)
                val file = File(dir, "${item.builtInPresetId}_${(clamped * 10).toInt()}.wav")
                if (!file.exists() || file.length() == 0L) {
                    file.writeBytes(generateCategoryToneWavBytes(item.builtInPresetId, clamped))
                }
                return@runCatching file
            }

            val remoteUrl = item.previewUrl ?: throw IllegalStateException("Sound preview URL is missing")
            val dest = File(dir, "${item.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.mp3")
            if (dest.exists() && dest.length() > 1024L) {
                return@runCatching dest
            }
            val conn = (URL(remoteUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Download failed (HTTP $code)")
            }
            conn.inputStream.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            conn.disconnect()
            if (!dest.exists() || dest.length() == 0L) {
                throw IllegalStateException("Downloaded audio file is empty")
            }
            dest
        }
    }

    /**
     * Synthesizes a valid 16-bit mono RIFF/WAVE file for built-in offline sounds so the
     * Sound Library preview player and video timeline always have crisp real audio.
     */
    fun generateCategoryToneWavBytes(
        presetId: String,
        durationSec: Float,
        sampleRate: Int = 22_050
    ): ByteArray {
        val safeSec = durationSec.coerceIn(0.5f, 30f)
        val totalSamples = (safeSec * sampleRate).toInt().coerceAtLeast(1)
        val pcm = ByteArray(totalSamples * 2)
        var seed = 0x51A7BEEFL

        fun nextNoise(): Double {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return (((seed shr 33).toInt() and 0xFFFF) / 32768.0) - 1.0
        }

        val kidsNotes = doubleArrayOf(523.25, 659.25, 783.99, 659.25, 880.0, 783.99, 659.25, 587.33)
        val happyNotes = doubleArrayOf(392.0, 493.88, 587.33, 783.99, 659.25, 783.99)
        val sadNotes = doubleArrayOf(220.0, 261.63, 329.63, 196.0, 246.94, 293.66)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val envEdge = when {
                t < 0.04 -> t / 0.04
                t > safeSec - 0.12 -> ((safeSec - t) / 0.12).coerceAtLeast(0.0)
                else -> 1.0
            }

            val raw = when (presetId) {
                "kids_marimba" -> {
                    val step = (t / 0.35).toInt()
                    val localT = t % 0.35
                    val freq = kidsNotes[step % kidsNotes.size]
                    val decay = exp(-localT * 6.5)
                    (sin(2 * PI * freq * localT) + 0.25 * sin(4 * PI * freq * localT)) * decay * 0.65
                }
                "kids_chime" -> {
                    val step = (t / 0.5).toInt()
                    val localT = t % 0.5
                    val freq = kidsNotes[(step * 2) % kidsNotes.size] * 2.0
                    sin(2 * PI * freq * localT) * exp(-localT * 5.0) * 0.45
                }
                "happy_bounce" -> {
                    val step = (t / 0.32).toInt()
                    val localT = t % 0.32
                    val freq = happyNotes[step % happyNotes.size]
                    val bass = sin(2 * PI * (freq * 0.5) * t) * 0.22
                    (sin(2 * PI * freq * localT) * exp(-localT * 5.5) * 0.55) + bass
                }
                "happy_spark" -> {
                    val arpeg = doubleArrayOf(523.25, 659.25, 783.99, 1046.5, 1318.5)
                    val step = (t / 0.22).toInt()
                    val localT = t % 0.22
                    val freq = arpeg[step % arpeg.size]
                    (sin(2 * PI * freq * localT) + 0.3 * sin(2 * PI * freq * 1.5 * localT)) * exp(-localT * 6.0) * 0.55
                }
                "sad_piano" -> {
                    val step = (t / 1.4).toInt()
                    val localT = t % 1.4
                    val freq = sadNotes[step % sadNotes.size]
                    (sin(2 * PI * freq * t) + 0.35 * sin(2 * PI * freq * 1.5 * t)) * exp(-localT * 1.6) * 0.55
                }
                "sad_echo" -> {
                    val freq = if ((t / 2.0).toInt() % 2 == 0) 196.0 else 220.0
                    (sin(2 * PI * freq * t) + 0.4 * sin(2 * PI * freq * 1.189 * t)) * (0.4 + 0.15 * sin(2 * PI * 0.7 * t))
                }
                "nature_breeze" -> {
                    val gust = 0.25 + 0.2 * sin(2 * PI * 0.25 * t)
                    nextNoise() * gust * 0.45
                }
                "nature_birds" -> {
                    val slot = t % 1.4
                    val chirp = if (slot < 0.22) {
                        val f = 2200.0 + sin(slot * 52.0) * 650.0
                        sin(2 * PI * f * slot) * sin(PI * (slot / 0.22)) * 0.45
                    } else if (slot in 0.34..0.52) {
                        val lt = slot - 0.34
                        val f = 2600.0 + sin(lt * 46.0) * 500.0
                        sin(2 * PI * f * lt) * sin(PI * (lt / 0.18)) * 0.4
                    } else 0.0
                    chirp + nextNoise() * 0.04
                }
                "cartoon_boing" -> {
                    val freq = 180.0 + 360.0 * (1.0 - exp(-t * 3.0)) + sin(2 * PI * 9.0 * t) * 90.0 * exp(-t * 1.2)
                    sin(2 * PI * freq * t * 0.55) * exp(-t * 0.85) * 0.7
                }
                "cartoon_whistle" -> {
                    val half = safeSec * 0.5
                    val freq = if (t < half) 420.0 + 1400.0 * (t / half) else 1820.0 - 1350.0 * ((t - half) / half)
                    sin(2 * PI * freq * t * 0.5) * 0.52
                }
                "bg_pulse" -> {
                    val pulse = 0.55 + 0.45 * abs(sin(PI * t * 1.5))
                    (sin(2 * PI * 110.0 * t) * 0.35 + sin(2 * PI * 164.81 * t) * 0.22 + sin(2 * PI * 220.0 * t) * 0.18) * pulse
                }
                else -> {
                    // bg_ambient
                    (sin(2 * PI * 174.61 * t) * 0.24 +
                        sin(2 * PI * 220.0 * t) * 0.20 +
                        sin(2 * PI * 261.63 * t) * 0.18) * (0.75 + 0.25 * sin(2 * PI * 0.4 * t))
                }
            }

            val sample = (raw * envEdge * 28_000.0).toInt().coerceIn(-32_767, 32_767)
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }

        return wrapPcm16MonoAsWav(pcm, sampleRate)
    }

    private fun wrapPcm16MonoAsWav(pcmData: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val riffChunkSize = 36 + dataSize

        return ByteArrayOutputStream(44 + dataSize).apply {
            write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLe(riffChunkSize)
            write("WAVE".toByteArray(Charsets.US_ASCII))
            write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLe(16) // PCM fmt chunk size
            writeShortLe(1) // PCM audio format
            writeShortLe(channels)
            writeIntLe(sampleRate)
            writeIntLe(byteRate)
            writeShortLe(blockAlign)
            writeShortLe(bitsPerSample)
            write("data".toByteArray(Charsets.US_ASCII))
            writeIntLe(dataSize)
            write(pcmData)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntLe(v: Int) {
        write(v and 0xFF)
        write((v shr 8) and 0xFF)
        write((v shr 16) and 0xFF)
        write((v shr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeShortLe(v: Int) {
        write(v and 0xFF)
        write((v shr 8) and 0xFF)
    }
}
