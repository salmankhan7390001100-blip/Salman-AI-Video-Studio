package com.example.ai

import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.util.Log
import com.example.utils.containsUrduOrArabic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Gemini TTS voices requested for Salman AI Video Studio.
 * Each voice has a friendly character label for quick Urdu/kids storytelling.
 */
enum class StudioVoice(
    val voiceName: String,
    val label: String,
    val characterHint: String
) {
    AOEDE("Aoede", "Aoede", "Narrator (Female)"),
    CHARON("Charon", "Charon", "Narrator (Deep Male)"),
    PUCK("Puck", "Puck", "Rabbit / خرگوش"),
    KORE("Kore", "Kore", "Cat / بلی"),
    FENRIR("Fenrir", "Fenrir", "Elephant / ہاتھی"),
    LEDA("Leda", "Leda", "Soft Female"),
    ORUS("Orus", "Orus", "Calm Male");

    companion object {
        fun forCharacter(rawSpeaker: String, defaultVoice: StudioVoice): StudioVoice {
            val s = rawSpeaker.trim().lowercase(Locale.US)
            return when {
                s.contains("rabbit") || s.contains("bunny") || s.contains("khargosh") || s.contains("خرگوش") -> PUCK
                s.contains("cat") || s.contains("billi") || s.contains("kitten") || s.contains("بلی") -> KORE
                s.contains("elephant") || s.contains("hathi") || s.contains("ہاتھی") -> FENRIR
                s.contains("charon") || s.contains("lion") || s.contains("sher") || s.contains("father") || s.contains("baba") -> CHARON
                s.contains("aoede") || s.contains("girl") || s.contains("mother") || s.contains("mama") -> AOEDE
                s.contains("leda") || s.contains("sister") || s.contains("fairy") -> LEDA
                s.contains("orus") || s.contains("boy") || s.contains("narrator") -> ORUS
                else -> defaultVoice
            }
        }
    }
}

enum class VoiceLanguage(val label: String, val localeTag: String) {
    URDU("Urdu (اردو)", "ur-PK"),
    HINDI("Hindi (ہندی)", "hi-IN"),
    ENGLISH("English", "en-US")
}

data class DialogueLine(
    val speaker: String,
    val text: String,
    val voice: StudioVoice
)

/**
 * Gemini TTS primary client (`gemini-2.5-flash-preview-tts`) with automatic Android TTS (`ur-PK`) backup.
 * Supports multi-character dialogue parsing, PCM->WAV wrapping, concatenation, and live preview playback.
 */
object GeminiTtsClient {

    private const val TAG = "GeminiTtsClient"
    const val TTS_MODEL = "gemini-2.5-flash-preview-tts"
    private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val DEFAULT_SAMPLE_RATE = 24000
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 45_000

    /**
     * Parses multi-line dialogue text like:
     *   Rabbit: Assalam o Alaikum!
     *   Cat: Wa Alaikum Assalam!
     * Lines without a speaker label use [defaultVoice].
     */
    fun parseDialogueLines(rawScript: String, defaultVoice: StudioVoice): List<DialogueLine> {
        val lines = rawScript.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return emptyList()

        val speakerRegex = Regex("^([^:：]{1,24})[:：]\\s*(.+)$")
        return lines.mapNotNull { line ->
            val match = speakerRegex.matchEntire(line)
            if (match != null) {
                val speaker = match.groupValues[1].trim()
                val text = match.groupValues[2].trim()
                if (text.isNotEmpty()) {
                    DialogueLine(speaker, text, StudioVoice.forCharacter(speaker, defaultVoice))
                } else null
            } else {
                DialogueLine("", line, defaultVoice)
            }
        }
    }

    /**
     * Synthesizes a full voiceover WAV file (single voice or multi-character dialogue).
     * Tries Gemini TTS first (if API key present); falls back cleanly to Android TTS (`ur-PK` / `hi-IN` / `en-US`).
     */
    suspend fun synthesizeToWav(
        context: Context,
        geminiApiKey: String,
        scriptText: String,
        defaultVoice: StudioVoice = StudioVoice.AOEDE,
        language: VoiceLanguage = VoiceLanguage.URDU,
        outputFile: File,
        onProgress: ((String) -> Unit)? = null
    ): AiResult<Pair<File, String>> = withContext(Dispatchers.IO) {
        val dialogueLines = parseDialogueLines(scriptText, defaultVoice)
        if (dialogueLines.isEmpty()) {
            return@withContext AiResult.Error("Dialogue / script text is empty")
        }
        outputFile.parentFile?.mkdirs()

        // Primary: Gemini TTS per line (concatenated into one clean 24kHz mono WAV)
        if (geminiApiKey.isNotBlank()) {
            onProgress?.invoke("Generating voice (HD TTS)...")
            val pcmChunks = mutableListOf<ByteArray>()
            var allOk = true
            var lastErr = ""
            for ((idx, line) in dialogueLines.withIndex()) {
                val pcmRes = callGeminiTtsPcm(
                    apiKey = geminiApiKey.trim(),
                    text = line.text,
                    voiceName = line.voice.voiceName
                )
                when (pcmRes) {
                    is AiResult.Success -> {
                        pcmChunks.add(pcmRes.data)
                        if (idx < dialogueLines.lastIndex) {
                            // Short 220ms pause between character dialogue lines
                            pcmChunks.add(ByteArray((DEFAULT_SAMPLE_RATE * 2 * 0.22).toInt()))
                        }
                    }
                    is AiResult.Error -> {
                        allOk = false
                        lastErr = pcmRes.message
                        Log.w(TAG, "Gemini TTS failed on line $idx (${line.voice.voiceName}): $lastErr")
                        break
                    }
                }
            }
            if (allOk && pcmChunks.isNotEmpty()) {
                val outPcm = ByteArrayOutputStream()
                pcmChunks.forEach { outPcm.write(it) }
                val pcmBytes = outPcm.toByteArray()
                if (pcmBytes.isNotEmpty()) {
                    val wavBytes = wrapPcmAsWav(pcmBytes, DEFAULT_SAMPLE_RATE, channels = 1, bitsPerSample = 16)
                    outputFile.writeBytes(wavBytes)
                    if (outputFile.exists() && outputFile.length() > 44L) {
                        return@withContext AiResult.Success(outputFile to "Gemini TTS")
                    }
                }
            }
        }

        // Backup: Android built-in TextToSpeech (ur-PK / hi-IN / en-US)
        onProgress?.invoke("Generating voice (Device TTS backup)...")
        val joinedText = dialogueLines.joinToString(". ") { it.text }
        val backupOk = synthesizeWithAndroidTts(context, joinedText, language, outputFile)
        if (backupOk && outputFile.exists() && outputFile.length() > 44L) {
            return@withContext AiResult.Success(outputFile to "Android TTS (${language.localeTag})")
        }

        AiResult.Error("Voice generate nahi ho saki. Gemini key ya TTS language pack check karein.")
    }

    private fun callGeminiTtsPcm(
        apiKey: String,
        text: String,
        voiceName: String
    ): AiResult<ByteArray> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", text))
                        )
                    )
                )
                put(
                    "generationConfig",
                    JSONObject().apply {
                        put("responseModalities", JSONArray().put("AUDIO"))
                        put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", voiceName)
                                )
                            )
                        )
                    }
                )
            }
            val endpoint = "$GEMINI_API_BASE/$TTS_MODEL:generateContent"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return AiResult.Error("Gemini TTS HTTP $code: ${body.take(180)}", statusCode = code, rawErrorBody = body)
            }
            val b64 = extractAudioBase64(body)
                ?: return AiResult.Error("Gemini TTS returned no audio data", statusCode = code)
            val decoded = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                ?: return AiResult.Error("Could not decode Gemini TTS audio")
            if (decoded.isEmpty()) AiResult.Error("Empty PCM audio returned")
            else AiResult.Success(decoded)
        } catch (t: Throwable) {
            AiResult.Error(t.message ?: "Gemini TTS error")
        } finally {
            conn?.disconnect()
        }
    }

    internal fun extractAudioBase64(body: String): String? = runCatching {
        val obj = JSONObject(body)
        val candidates = obj.optJSONArray("candidates") ?: return@runCatching null
        for (c in 0 until candidates.length()) {
            val parts = candidates.optJSONObject(c)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                val data = inline.optString("data").trim()
                if (data.isNotEmpty()) return@runCatching data
            }
        }
        null
    }.getOrNull()

    /**
     * Wraps raw little-endian PCM bytes into a valid RIFF/WAVE file header.
     */
    internal fun wrapPcmAsWav(
        pcmData: ByteArray,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmData.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmData.size)
        }.array()
        return header + pcmData
    }

    private suspend fun synthesizeWithAndroidTts(
        context: Context,
        text: String,
        language: VoiceLanguage,
        outputFile: File
    ): Boolean = withTimeoutOrNull(30_000L) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                var engine: TextToSpeech? = null
                val utteranceId = "tts_${UUID.randomUUID()}"
                cont.invokeOnCancellation {
                    runCatching {
                        engine?.stop()
                        engine?.shutdown()
                    }
                }
                try {
                    engine = TextToSpeech(context.applicationContext) { status ->
                        if (status != TextToSpeech.SUCCESS) {
                            Log.w(TAG, "Android TTS init failed with status=$status")
                            runCatching { engine?.shutdown() }
                            if (cont.isActive) cont.resume(false)
                            return@TextToSpeech
                        }
                        val tts = engine ?: run {
                            if (cont.isActive) cont.resume(false)
                            return@TextToSpeech
                        }
                        val preferredLocale = when {
                            language == VoiceLanguage.URDU || containsUrduOrArabic(text) -> Locale.forLanguageTag("ur-PK")
                            language == VoiceLanguage.HINDI -> Locale.forLanguageTag("hi-IN")
                            else -> Locale.US
                        }
                        val fallbacks = listOf(
                            preferredLocale,
                            Locale.forLanguageTag("ur-IN"),
                            Locale.forLanguageTag("hi-IN"),
                            Locale.US,
                            Locale.getDefault()
                        ).distinct()
                        val chosen = fallbacks.firstOrNull {
                            runCatching { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                        } ?: Locale.US
                        val langResult = runCatching { tts.setLanguage(chosen) }.getOrDefault(TextToSpeech.LANG_MISSING_DATA)
                        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                            Log.w(TAG, "Android TTS locale $chosen missing/unsupported ($langResult), falling back to en-US")
                            runCatching { tts.setLanguage(Locale.US) }
                        }
                        runCatching { tts.setSpeechRate(0.95f) }
                        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) = Unit
                            override fun onDone(id: String?) {
                                runCatching { tts.shutdown() }
                                val ok = outputFile.exists() && outputFile.length() > 44L
                                if (cont.isActive) cont.resume(ok)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) {
                                runCatching { tts.shutdown() }
                                if (cont.isActive) cont.resume(false)
                            }

                            override fun onError(id: String?, errorCode: Int) {
                                Log.w(TAG, "Android TTS synthesis errorCode=$errorCode")
                                runCatching { tts.shutdown() }
                                if (cont.isActive) cont.resume(false)
                            }
                        })
                        runCatching { if (outputFile.exists()) outputFile.delete() }
                        val res = runCatching {
                            tts.synthesizeToFile(text.take(3000), Bundle(), outputFile, utteranceId)
                        }.getOrDefault(TextToSpeech.ERROR)
                        if (res != TextToSpeech.SUCCESS) {
                            Log.w(TAG, "Android TTS synthesizeToFile returned $res")
                            runCatching { tts.shutdown() }
                            if (cont.isActive) cont.resume(false)
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Android TTS exception: ${t.message}")
                    runCatching { engine?.shutdown() }
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
    } ?: false
}

/**
 * Simple preview audio player for synthesized TTS voiceover WAVs and Sound Library clips.
 */
class WavPreviewPlayer {
    private var player: MediaPlayer? = null

    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()

    fun togglePlay(id: String, file: File, volume: Float = 1f) {
        if (_playingId.value == id) {
            stop()
            return
        }
        stop()
        if (!file.exists() || file.length() == 0L) return
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setVolume(volume.coerceIn(0f, 1f), volume.coerceIn(0f, 1f))
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ ->
                    stop()
                    true
                }
                prepare()
                start()
            }
            _playingId.value = id
        }.onFailure {
            Log.w("WavPreviewPlayer", "Preview play failed: ${it.message}")
            stop()
        }
    }

    fun togglePlayUrl(id: String, url: String, volume: Float = 1f) {
        if (_playingId.value == id) {
            stop()
            return
        }
        stop()
        if (url.isBlank()) return
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(url)
                setVolume(volume.coerceIn(0f, 1f), volume.coerceIn(0f, 1f))
                setOnPreparedListener { it.start() }
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ ->
                    stop()
                    true
                }
                prepareAsync()
            }
            _playingId.value = id
        }.onFailure {
            Log.w("WavPreviewPlayer", "URL preview play failed: ${it.message}")
            stop()
        }
    }

    fun stop() {
        _playingId.value = null
        runCatching {
            player?.stop()
        }
        runCatching {
            player?.release()
        }
        player = null
    }
}
