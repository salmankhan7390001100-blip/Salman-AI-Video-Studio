package com.example.ai

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

enum class AiProvider(val displayName: String) {
    GROQ("Groq"),
    CLOUDFLARE("Cloudflare"),
    GEMINI("Gemini"),
    POLLINATIONS("Pollinations")
}

enum class AiTaskType {
    CHAT,
    VISION,
    IMAGE_GENERATE,
    IMAGE_EDIT,
    SCRIPT,
    TRANSCRIBE,
    VIDEO_HELP
}

enum class ProviderTestLabel(val text: String) {
    WORKING("Working"),
    KEY_MISSING("Key missing"),
    KEY_WRONG("Key wrong"),
    SERVER_BUSY("Server busy")
}

data class TestConnectionResult(
    val label: ProviderTestLabel,
    val statusCode: Int? = null,
    val detail: String = ""
) {
    val displayText: String
        get() = when (label) {
            ProviderTestLabel.KEY_MISSING -> label.text
            ProviderTestLabel.WORKING -> if (statusCode != null) "${label.text} ($statusCode)" else label.text
            ProviderTestLabel.KEY_WRONG,
            ProviderTestLabel.SERVER_BUSY -> if (statusCode != null) "${label.text} ($statusCode)" else label.text
        }
}

data class AiAttemptLog(
    val task: String,
    val provider: String,
    val model: String,
    val status: String, // e.g. "200", "403", "503", "ERR", "SKIP"
    val errorSnippet: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val extraInfo: String = "", // e.g. "frames=6, tx=OK"
    val mode: String = "", // e.g. "text", "keyframe", "reference"
    val requestBody: String = "" // sanitized JSON body sent ([image] placeholders, never API keys)
) {
    fun formatDebugLine(): String = buildString {
        append(provider)
        if (model.isNotBlank()) append(" / ").append(model)
        if (mode.isNotBlank()) append(" [mode=").append(mode).append("]")
        append(" [").append(status).append("]")
        if (extraInfo.isNotBlank()) append(" (").append(extraInfo).append(")")
        if (requestBody.isNotBlank()) append(" body=").append(requestBody)
        if (errorSnippet.isNotBlank()) append(": ").append(errorSnippet)
    }
}

/**
 * Tracks temporary 2-minute cooldowns when a provider returns HTTP 429 or 503 ONLY.
 * Never cools down on 400, 401, 403, or 404.
 */
class ProviderHealthTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private val cooldownUntilByProvider = ConcurrentHashMap<AiProvider, Long>()

    fun isCoolingDown(provider: AiProvider): Boolean {
        val until = cooldownUntilByProvider[provider] ?: return false
        val now = clockMs()
        if (now >= until) {
            cooldownUntilByProvider.remove(provider)
            return false
        }
        return true
    }

    fun recordHttpFailure(provider: AiProvider, statusCode: Int?) {
        // Strictly cooldown ONLY on 429 or 503 — never on 400, 401, 403, or 404.
        if (statusCode == 429 || statusCode == 503) {
            val until = clockMs() + cooldownMs
            cooldownUntilByProvider[provider] = until
            Log.w(TAG, "${provider.displayName} marked cooling down for ${cooldownMs / 1000}s (HTTP $statusCode)")
        }
    }

    fun recordSuccess(provider: AiProvider) {
        cooldownUntilByProvider.remove(provider)
    }

    fun reset(provider: AiProvider) {
        cooldownUntilByProvider.remove(provider)
    }

    fun resetAll() {
        cooldownUntilByProvider.clear()
    }

    companion object {
        private const val TAG = "ProviderHealthTracker"
        const val DEFAULT_COOLDOWN_MS = 2 * 60 * 1000L // 2 minutes
    }
}

/**
 * Keeps the last 20 AI attempts in memory so Settings -> "Last AI Attempts"
 * and Debug Mode can inspect real provider/model/status details without ever logging API keys.
 */
class AiAttemptHistoryBuffer(private val maxEntries: Int = MAX_ATTEMPTS) {
    private val entries = CopyOnWriteArrayList<AiAttemptLog>()

    @Synchronized
    fun add(entry: AiAttemptLog) {
        entries.add(
            0,
            entry.copy(
                errorSnippet = entry.errorSnippet.take(MAX_DEBUG_TEXT_LEN),
                requestBody = entry.requestBody.take(MAX_DEBUG_TEXT_LEN)
            )
        )
        while (entries.size > maxEntries) {
            entries.removeAt(entries.lastIndex)
        }
    }

    @Synchronized
    fun replaceAll(list: List<AiAttemptLog>) {
        entries.clear()
        entries.addAll(list.take(maxEntries))
    }

    fun snapshot(): List<AiAttemptLog> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        const val MAX_ATTEMPTS = 20
        const val MAX_DEBUG_TEXT_LEN = 4000
    }
}

fun classifyProviderTestError(error: AiResult.Error, hasKey: Boolean): ProviderTestLabel {
    if (!hasKey) return ProviderTestLabel.KEY_MISSING
    val code = error.statusCode
    val lower = (error.message + " " + error.rawErrorBody).lowercase()
    return when {
        code == 401 || code == 403 -> ProviderTestLabel.KEY_WRONG
        code == 400 && (
            lower.contains("wrong") ||
                lower.contains("invalid") ||
                lower.contains("api key") ||
                lower.contains("api_key_invalid") ||
                lower.contains("account id")
            ) -> ProviderTestLabel.KEY_WRONG
        error.isKeyIssue && (code == null || code in 400..404) -> ProviderTestLabel.KEY_WRONG
        code == 429 || code == 500 || code == 502 || code == 503 || code == 504 -> ProviderTestLabel.SERVER_BUSY
        lower.contains("busy") || lower.contains("too long") || lower.contains("timeout") ||
            lower.contains("high demand") || lower.contains("limit") -> ProviderTestLabel.SERVER_BUSY
        else -> ProviderTestLabel.SERVER_BUSY
    }
}
