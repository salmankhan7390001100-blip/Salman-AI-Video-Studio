package com.example.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.utils.containsUrduOrArabic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Lightweight Android TextToSpeech player for AI Chat replies.
 * Automatically picks Urdu (ur-PK), Hindi (hi-IN), or English (en-US) locale based on reply script.
 */
class ChatTtsPlayer(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var pendingSpeak: Pair<String, String>? = null

    private val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    private fun ensureInitialized() {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                isReady = status == TextToSpeech.SUCCESS
                if (!isReady) {
                    Log.w(TAG, "TTS init failed with status=$status")
                    _speakingMessageId.value = null
                    return@TextToSpeech
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _speakingMessageId.value = utteranceId
                    }

                    override fun onDone(utteranceId: String?) {
                        if (_speakingMessageId.value == utteranceId) {
                            _speakingMessageId.value = null
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (_speakingMessageId.value == utteranceId) {
                            _speakingMessageId.value = null
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (_speakingMessageId.value == utteranceId) {
                            _speakingMessageId.value = null
                        }
                    }
                })
                pendingSpeak?.let { (id, text) ->
                    pendingSpeak = null
                    speakInternal(id, text)
                }
            }
        }.onFailure {
            Log.w(TAG, "TTS creation error: ${it.message}")
            isReady = false
        }
    }

    fun toggleSpeak(messageId: String, rawText: String) {
        if (_speakingMessageId.value == messageId) {
            stop()
            return
        }
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) return
        ensureInitialized()
        if (!isReady) {
            pendingSpeak = messageId to clean
            _speakingMessageId.value = messageId
            return
        }
        speakInternal(messageId, clean)
    }

    private fun speakInternal(messageId: String, text: String) {
        val engine = tts ?: return
        val locale = pickBestLocale(engine, text)
        runCatching {
            engine.language = locale
            engine.setSpeechRate(0.95f)
            _speakingMessageId.value = messageId
            engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, messageId)
        }.onFailure {
            Log.w(TAG, "TTS speak error: ${it.message}")
            _speakingMessageId.value = null
        }
    }

    fun stop() {
        pendingSpeak = null
        _speakingMessageId.value = null
        runCatching { tts?.stop() }
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        isReady = false
    }

    private fun pickBestLocale(engine: TextToSpeech, text: String): Locale {
        if (containsUrduOrArabic(text)) {
            val candidates = listOf(Locale("ur", "PK"), Locale("ur"), Locale("hi", "IN"), Locale.US)
            for (loc in candidates) {
                val avail = runCatching { engine.isLanguageAvailable(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (avail >= TextToSpeech.LANG_AVAILABLE) return loc
            }
        }
        val enPk = Locale("en", "PK")
        val enAvail = runCatching { engine.isLanguageAvailable(Locale.US) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (enAvail >= TextToSpeech.LANG_AVAILABLE) return Locale.US
        return enPk
    }

    companion object {
        private const val TAG = "ChatTtsPlayer"

        internal fun sanitizeForSpeech(raw: String): String =
            raw.replace(Regex("```[\\s\\S]*?```"), " ")
                .replace(Regex("[*_#`~>]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}
