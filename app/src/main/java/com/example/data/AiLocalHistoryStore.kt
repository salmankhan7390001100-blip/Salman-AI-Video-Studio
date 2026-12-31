package com.example.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import com.example.ai.AiAttemptLog
import java.io.File
import java.util.UUID

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" or "model"
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isRtl: Boolean = false,
    val imagePath: String? = null,
    val videoPath: String? = null,
    val videoDurationSec: Int = 0,
    val mediaContext: String? = null // Saved image description / video summary + transcript for follow-up turns
)

data class AiChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val messages: List<AiChatMessage> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class AiGeneratedImageRecord(
    val id: String = UUID.randomUUID().toString(),
    val originalPrompt: String,
    val expandedPrompt: String,
    val styleLabel: String,
    val sizeLabel: String,
    val width: Int,
    val height: Int,
    val filePath: String,
    val mimeType: String,
    val createdAt: Long = System.currentTimeMillis()
)

object AiHistoryJsonCodec {

    fun encodeSessions(sessions: List<AiChatSession>): String {
        val root = JSONArray()
        sessions.forEach { session ->
            val obj = JSONObject().apply {
                put("id", session.id)
                put("title", session.title)
                put("updatedAt", session.updatedAt)
                val msgs = JSONArray()
                session.messages.forEach { m ->
                    msgs.put(
                        JSONObject().apply {
                            put("id", m.id)
                            put("role", m.role)
                            put("text", m.text)
                            put("timestamp", m.timestamp)
                            put("isRtl", m.isRtl)
                            if (!m.imagePath.isNullOrBlank()) {
                                put("imagePath", m.imagePath)
                            }
                            if (!m.videoPath.isNullOrBlank()) {
                                put("videoPath", m.videoPath)
                            }
                            if (m.videoDurationSec > 0) {
                                put("videoDurationSec", m.videoDurationSec)
                            }
                            if (!m.mediaContext.isNullOrBlank()) {
                                put("mediaContext", m.mediaContext)
                            }
                        }
                    )
                }
                put("messages", msgs)
            }
            root.put(obj)
        }
        return root.toString()
    }

    fun decodeSessions(json: String): List<AiChatSession> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val msgArr = obj.optJSONArray("messages") ?: JSONArray()
                    val msgs = buildList {
                        for (j in 0 until msgArr.length()) {
                            val m = msgArr.optJSONObject(j) ?: continue
                            add(
                                AiChatMessage(
                                    id = m.optString("id", UUID.randomUUID().toString()),
                                    role = m.optString("role", "user"),
                                    text = m.optString("text", ""),
                                    timestamp = m.optLong("timestamp", 0L),
                                    isRtl = m.optBoolean("isRtl", false),
                                    imagePath = m.optString("imagePath", "").takeIf { it.isNotBlank() },
                                    videoPath = m.optString("videoPath", "").takeIf { it.isNotBlank() },
                                    videoDurationSec = m.optInt("videoDurationSec", 0),
                                    mediaContext = m.optString("mediaContext", "").takeIf { it.isNotBlank() }
                                )
                            )
                        }
                    }
                    add(
                        AiChatSession(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            title = obj.optString("title", "New Chat"),
                            messages = msgs,
                            updatedAt = obj.optLong("updatedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeImages(images: List<AiGeneratedImageRecord>): String {
        val root = JSONArray()
        images.forEach { img ->
            root.put(
                JSONObject().apply {
                    put("id", img.id)
                    put("originalPrompt", img.originalPrompt)
                    put("expandedPrompt", img.expandedPrompt)
                    put("styleLabel", img.styleLabel)
                    put("sizeLabel", img.sizeLabel)
                    put("width", img.width)
                    put("height", img.height)
                    put("filePath", img.filePath)
                    put("mimeType", img.mimeType)
                    put("createdAt", img.createdAt)
                }
            )
        }
        return root.toString()
    }

    fun decodeImages(json: String): List<AiGeneratedImageRecord> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val filePath = obj.optString("filePath", "")
                    if (filePath.isBlank()) continue
                    add(
                        AiGeneratedImageRecord(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            originalPrompt = obj.optString("originalPrompt", ""),
                            expandedPrompt = obj.optString("expandedPrompt", ""),
                            styleLabel = obj.optString("styleLabel", "Real Photo"),
                            sizeLabel = obj.optString("sizeLabel", "9:16 Short"),
                            width = obj.optInt("width", 576),
                            height = obj.optInt("height", 1024),
                            filePath = filePath,
                            mimeType = obj.optString("mimeType", "image/jpeg"),
                            createdAt = obj.optLong("createdAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
    fun encodeAttempts(logs: List<AiAttemptLog>): String {
        val root = JSONArray()
        logs.take(20).forEach { log ->
            root.put(
                JSONObject().apply {
                    put("task", log.task)
                    put("provider", log.provider)
                    put("model", log.model)
                    put("status", log.status)
                    put("errorSnippet", log.errorSnippet.take(4000))
                    put("timestampMs", log.timestampMs)
                    if (log.extraInfo.isNotBlank()) put("extraInfo", log.extraInfo)
                    if (log.mode.isNotBlank()) put("mode", log.mode)
                    if (log.requestBody.isNotBlank()) put("requestBody", log.requestBody.take(4000))
                }
            )
        }
        return root.toString()
    }

    fun decodeAttempts(json: String): List<AiAttemptLog> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        AiAttemptLog(
                            task = obj.optString("task", ""),
                            provider = obj.optString("provider", ""),
                            model = obj.optString("model", ""),
                            status = obj.optString("status", ""),
                            errorSnippet = obj.optString("errorSnippet", ""),
                            timestampMs = obj.optLong("timestampMs", 0L),
                            extraInfo = obj.optString("extraInfo", ""),
                            mode = obj.optString("mode", ""),
                            requestBody = obj.optString("requestBody", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

class AiLocalHistoryStore(context: Context) {

    private val appContext = context.applicationContext
    private val dataDir = File(appContext.filesDir, "ai_data").apply { mkdirs() }
    private val imagesDir = File(appContext.filesDir, "ai_images").apply { mkdirs() }
    private val chatsFile = File(dataDir, "chats.json")
    private val imagesMetaFile = File(dataDir, "images.json")
    private val attemptsFile = File(dataDir, "attempts.json")

    fun loadChatSessions(): List<AiChatSession> {
        if (!chatsFile.exists()) return emptyList()
        return runCatching { AiHistoryJsonCodec.decodeSessions(chatsFile.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
            .sortedByDescending { it.updatedAt }
    }

    fun saveChatSessions(sessions: List<AiChatSession>) {
        runCatching {
            chatsFile.writeText(AiHistoryJsonCodec.encodeSessions(sessions), Charsets.UTF_8)
        }
    }

    fun loadImages(): List<AiGeneratedImageRecord> {
        if (!imagesMetaFile.exists()) return emptyList()
        return runCatching { AiHistoryJsonCodec.decodeImages(imagesMetaFile.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
            .filter { File(it.filePath).exists() }
            .sortedByDescending { it.createdAt }
    }

    fun saveImageFile(id: String, bytes: ByteArray, extension: String): File {
        val safeExt = extension.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "jpg" }
        val file = File(imagesDir, "ai_${id}.$safeExt")
        file.outputStream().buffered().use { out -> out.write(bytes) }
        return file
    }

    fun saveImagesMeta(images: List<AiGeneratedImageRecord>) {
        runCatching {
            imagesMetaFile.writeText(AiHistoryJsonCodec.encodeImages(images), Charsets.UTF_8)
        }
    }

    fun deleteImageFile(record: AiGeneratedImageRecord) {
        runCatching {
            val f = File(record.filePath)
            if (f.exists()) f.delete()
        }
    }

    fun loadAttemptLogs(): List<AiAttemptLog> {
        if (!attemptsFile.exists()) return emptyList()
        return runCatching { AiHistoryJsonCodec.decodeAttempts(attemptsFile.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun saveAttemptLogs(logs: List<AiAttemptLog>) {
        runCatching {
            attemptsFile.writeText(AiHistoryJsonCodec.encodeAttempts(logs.take(20)), Charsets.UTF_8)
        }
    }
}
