package com.example.ai

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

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
    SERVER_BUSY("Server busy try later")
}

/**
 * Tracks temporary 2-minute cooldowns when a provider returns HTTP 429 or 503
 * so the shared AI router skips busy providers immediately without wasting time.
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

fun classifyProviderTestError(error: AiResult.Error, hasKey: Boolean): ProviderTestLabel {
    if (!hasKey) return ProviderTestLabel.KEY_MISSING
    val code = error.statusCode
    val lower = error.message.lowercase()
    return when {
        code == 401 || code == 403 -> ProviderTestLabel.KEY_WRONG
        code == 400 && (
            lower.contains("wrong") ||
                lower.contains("invalid") ||
                lower.contains("api key") ||
                lower.contains("account id")
            ) -> ProviderTestLabel.KEY_WRONG
        error.isKeyIssue && (code == null || code in 400..404) -> ProviderTestLabel.KEY_WRONG
        code == 429 || code == 500 || code == 502 || code == 503 || code == 504 -> ProviderTestLabel.SERVER_BUSY
        lower.contains("busy") || lower.contains("too long") || lower.contains("timeout") ||
            lower.contains("high demand") || lower.contains("limit") -> ProviderTestLabel.SERVER_BUSY
        else -> ProviderTestLabel.SERVER_BUSY
    }
}
