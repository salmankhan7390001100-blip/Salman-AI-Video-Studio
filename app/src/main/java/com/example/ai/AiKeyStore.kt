package com.example.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Holds user-entered AI credentials stored locally on this phone only.
 * Never hardcoded, never uploaded to any backend server, and never logged.
 */
data class SavedAiKeys(
    val geminiApiKey: String = "",
    val cloudflareAccountId: String = "",
    val cloudflareApiToken: String = "",
    val groqApiKey: String = "",
    val agnesApiKey: String = "",
    val bigModelApiKey: String = "",
    val clodApiKey: String = "",
    val magicHourApiKey: String = "",
    val pixabayApiKey: String = "",
    val freesoundApiKey: String = ""
) {
    val hasGeminiKey: Boolean get() = geminiApiKey.isNotBlank()
    val hasCloudflareKeys: Boolean get() = cloudflareAccountId.isNotBlank() && cloudflareApiToken.isNotBlank()
    val hasGroqKey: Boolean get() = groqApiKey.isNotBlank()
    val hasAgnesKey: Boolean get() = agnesApiKey.isNotBlank()
    val hasBigModelKey: Boolean get() = bigModelApiKey.isNotBlank()
    val hasClodKey: Boolean get() = clodApiKey.isNotBlank()
    val hasMagicHourKey: Boolean get() = magicHourApiKey.isNotBlank()
    val hasPixabayKey: Boolean get() = pixabayApiKey.isNotBlank()
    val hasFreesoundKey: Boolean get() = freesoundApiKey.isNotBlank()
}

class AiKeyStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadKeys(): SavedAiKeys = SavedAiKeys(
        geminiApiKey = readSecret(KEY_GEMINI),
        cloudflareAccountId = readSecret(KEY_CF_ACCOUNT_ID),
        cloudflareApiToken = readSecret(KEY_CF_API_TOKEN),
        groqApiKey = readSecret(KEY_GROQ),
        agnesApiKey = readSecret(KEY_AGNES),
        bigModelApiKey = readSecret(KEY_BIGMODEL),
        clodApiKey = readSecret(KEY_CLOD),
        magicHourApiKey = readSecret(KEY_MAGIC_HOUR),
        pixabayApiKey = readSecret(KEY_PIXABAY),
        freesoundApiKey = readSecret(KEY_FREESOUND)
    )

    fun saveGeminiKey(apiKey: String): Boolean =
        writeSecret(KEY_GEMINI, apiKey.trim())

    fun saveCloudflareKeys(accountId: String, apiToken: String): Boolean {
        val okId = writeSecret(KEY_CF_ACCOUNT_ID, accountId.trim())
        val okToken = writeSecret(KEY_CF_API_TOKEN, apiToken.trim())
        return okId && okToken
    }

    fun saveGroqKey(apiKey: String): Boolean =
        writeSecret(KEY_GROQ, apiKey.trim())

    fun saveAgnesKey(apiKey: String): Boolean =
        writeSecret(KEY_AGNES, apiKey.trim())

    fun saveBigModelKey(apiKey: String): Boolean =
        writeSecret(KEY_BIGMODEL, apiKey.trim())

    fun saveClodKey(apiKey: String): Boolean =
        writeSecret(KEY_CLOD, apiKey.trim())

    fun saveMagicHourKey(apiKey: String): Boolean =
        writeSecret(KEY_MAGIC_HOUR, apiKey.trim())

    fun savePixabayKey(apiKey: String): Boolean =
        writeSecret(KEY_PIXABAY, apiKey.trim())

    fun saveFreesoundKey(apiKey: String): Boolean =
        writeSecret(KEY_FREESOUND, apiKey.trim())

    fun clearGeminiKey() {
        prefs.edit().remove(KEY_GEMINI).apply()
    }

    fun clearCloudflareKeys() {
        prefs.edit().remove(KEY_CF_ACCOUNT_ID).remove(KEY_CF_API_TOKEN).apply()
    }

    fun clearGroqKey() {
        prefs.edit().remove(KEY_GROQ).apply()
    }

    fun clearAgnesKey() {
        prefs.edit().remove(KEY_AGNES).apply()
    }

    fun clearBigModelKey() {
        prefs.edit().remove(KEY_BIGMODEL).apply()
    }

    fun clearClodKey() {
        prefs.edit().remove(KEY_CLOD).apply()
    }

    fun clearMagicHourKey() {
        prefs.edit().remove(KEY_MAGIC_HOUR).apply()
    }

    fun getClodDailyUseCount(dayKey: String = currentDayKey()): Int =
        if (prefs.getString(KEY_CLOD_DAY, "") == dayKey) prefs.getInt(KEY_CLOD_DAY_COUNT, 0) else 0

    fun recordClodUse(dayKey: String = currentDayKey()) {
        val current = getClodDailyUseCount(dayKey)
        prefs.edit()
            .putString(KEY_CLOD_DAY, dayKey)
            .putInt(KEY_CLOD_DAY_COUNT, current + 1)
            .apply()
    }

    fun canUseClodToday(maxDailyUses: Int = CLOD_FREE_DAILY_LIMIT, dayKey: String = currentDayKey()): Boolean =
        getClodDailyUseCount(dayKey) < maxDailyUses

    private fun currentDayKey(): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        return sdf.format(java.util.Date())
    }

    fun isDebugModeEnabled(): Boolean = prefs.getBoolean(KEY_DEBUG_MODE, false)

    fun setDebugModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEBUG_MODE, enabled).apply()
    }

    fun isLogoWatermarkEnabled(): Boolean = prefs.getBoolean(KEY_LOGO_WATERMARK, true)

    fun setLogoWatermarkEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOGO_WATERMARK, enabled).apply()
    }

    private fun writeSecret(prefKey: String, value: String): Boolean {
        if (value.isEmpty()) {
            prefs.edit().remove(prefKey).apply()
            return true
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ciphertext.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(prefKey, encoded).commit()
        }.getOrDefault(false)
    }

    private fun readSecret(prefKey: String): String {
        val encoded = prefs.getString(prefKey, null).orEmpty()
        if (encoded.isBlank()) return ""
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return ""
            val ivSize = combined[0].toInt() and 0xFF
            if (ivSize <= 0 || 1 + ivSize >= combined.size) return ""
            val iv = combined.copyOfRange(1, 1 + ivSize)
            val ciphertext = combined.copyOfRange(1 + ivSize, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "salman_ai_secure_prefs"
        private const val KEY_GEMINI = "enc_gemini_api_key"
        private const val KEY_CF_ACCOUNT_ID = "enc_cf_account_id"
        private const val KEY_CF_API_TOKEN = "enc_cf_api_token"
        private const val KEY_GROQ = "enc_groq_api_key"
        private const val KEY_AGNES = "enc_agnes_api_key"
        private const val KEY_BIGMODEL = "enc_bigmodel_api_key"
        private const val KEY_CLOD = "enc_clod_api_key"
        private const val KEY_MAGIC_HOUR = "enc_magic_hour_api_key"
        private const val KEY_PIXABAY = "enc_pixabay_api_key"
        private const val KEY_FREESOUND = "enc_freesound_api_key"
        private const val KEY_CLOD_DAY = "internal_v2_day"
        private const val KEY_CLOD_DAY_COUNT = "internal_v2_day_count"
        const val CLOD_FREE_DAILY_LIMIT = 5
        private const val KEY_DEBUG_MODE = "debug_mode_enabled"
        private const val KEY_LOGO_WATERMARK = "logo_watermark_enabled"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "salman_ai_keys_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
