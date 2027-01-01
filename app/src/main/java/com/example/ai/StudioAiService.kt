package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.model.AiEditDecision
import com.example.model.AiEditPlan
import com.example.model.AiEditStyle
import com.example.model.CaptionCue
import com.example.model.EffectPreset
import com.example.model.MediaAsset
import com.example.model.ScriptScenePlan
import com.example.model.TransitionType
import com.example.utils.containsUrduOrArabic
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "StudioAiService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

class StudioAiService {

    private val autoEditSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "summary" to Schema.string(description = "One-sentence summary of the editing plan"),
                "decisions" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "assetId" to Schema.string(description = "ID of the media asset"),
                            "assetName" to Schema.string(description = "Display name of the media asset"),
                            "sourceStart" to Schema.double(description = "Start offset in seconds"),
                            "duration" to Schema.double(description = "Clip duration in seconds between 2 and 8"),
                            "reason" to Schema.string(description = "Short creative editing reason"),
                            "suggestedEffect" to Schema.enumeration(
                                values = EffectPreset.entries.map { it.name },
                                description = "Visual effect preset"
                            ),
                            "suggestedTransition" to Schema.enumeration(
                                values = TransitionType.entries.map { it.name },
                                description = "Transition into this clip"
                            ),
                            "caption" to Schema.string(description = "Punchy short overlay caption text")
                        )
                    ),
                    description = "Ordered timeline editing decisions"
                )
            )
        )
    }

    private val scriptSceneSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "sceneNumber" to Schema.integer(description = "1-based scene number"),
                            "narration" to Schema.string(description = "Voiceover narration line for the scene"),
                            "visualPrompt" to Schema.string(description = "Short cinematic visual direction"),
                            "duration" to Schema.double(description = "Duration in seconds between 3 and 8"),
                            "suggestedTransition" to Schema.enumeration(
                                values = TransitionType.entries.map { it.name },
                                description = "Transition entering this scene"
                            ),
                            "musicMood" to Schema.string(description = "Short music mood tag")
                        )
                    ),
                    description = "Ordered storyboard scenes"
                )
            )
        )
    }

    private val captionSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "cues" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "startTime" to Schema.double(description = "Start time in seconds"),
                            "duration" to Schema.double(description = "Duration in seconds between 1.5 and 6"),
                            "text" to Schema.string(description = "Concise subtitle text")
                        )
                    ),
                    description = "Ordered subtitle cues"
                )
            )
        )
    }

    private fun buildJsonModel(modelName: String, level: ThinkingLevel, schema: Schema, maxTokens: Int = 4096): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
                maxOutputTokens = maxTokens
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryAutoEditModel by lazy { buildJsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, autoEditSchema, 4096) }
    private val fallbackAutoEditModel by lazy { buildJsonModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, autoEditSchema, 4096) }

    private val primaryScriptModel by lazy { buildJsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, scriptSceneSchema, 8192) }
    private val fallbackScriptModel by lazy { buildJsonModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, scriptSceneSchema, 8192) }

    private val primaryCaptionModel by lazy { buildJsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, captionSchema, 4096) }
    private val fallbackCaptionModel by lazy { buildJsonModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, captionSchema, 4096) }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateAutoEditPlan(
        projectName: String,
        style: AiEditStyle,
        assets: List<MediaAsset>,
        targetDurationSec: Int,
        captionLanguage: String
    ): AiEditPlan {
        val assetSummary = if (assets.isEmpty()) {
            "No custom clips uploaded yet. Create 3 virtual storyboard decisions using assetId='demo_city' (Cyber Skyline Intro) and assetId='demo_studio' (Creator Studio Shot)."
        } else {
            assets.joinToString("\n") {
                "- assetId='${it.id}', name='${it.name}', kind=${it.kind.name}, duration=${"%.1f".format(it.durationSec)}s"
            }
        }

        val prompt = """
            You are a senior video editor at Salman AI Video Studio.
            Build a tight, engaging Auto Edit timeline plan for project "$projectName".
            Editing style: ${style.label} (${style.description}).
            Target total duration: ~${targetDurationSec}s.
            Caption language: $captionLanguage. If Urdu is requested, write captions in natural Urdu script.
            Available media assets:
            $assetSummary

            Use only the exact assetId values provided above. Keep each clip duration between 2.0 and 7.0 seconds and sourceStart within the clip's duration. Return 2 to 6 dynamic decisions.
        """.trimIndent()

        val jsonText = runWithFallback(primaryAutoEditModel, fallbackAutoEditModel) { model ->
            val buf = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { buf.append(it) }
            }
            buf.toString()
        }
        if (jsonText.isBlank()) throw IllegalStateException("AI returned an empty editing plan.")

        val obj = JSONObject(jsonText)
        val summary = obj.optString("summary", "AI Auto Edit plan ready.")
        val arr = obj.getJSONArray("decisions")
        val decisions = (0 until arr.length()).map { i ->
            val d = arr.getJSONObject(i)
            AiEditDecision(
                assetId = d.optString("assetId", assets.firstOrNull()?.id ?: "demo_city"),
                assetName = d.optString("assetName", "Clip ${i + 1}"),
                sourceStart = d.optDouble("sourceStart", 0.0).toFloat().coerceAtLeast(0f),
                duration = d.optDouble("duration", 4.0).toFloat().coerceIn(1.5f, 10f),
                reason = d.optString("reason", "Dynamic pacing"),
                suggestedEffect = safeEnum(d.optString("suggestedEffect"), EffectPreset.ZOOM_IN),
                suggestedTransition = safeEnum(d.optString("suggestedTransition"), TransitionType.CROSSFADE),
                caption = d.optString("caption", ""),
                accepted = true
            )
        }
        return AiEditPlan(style = style.label, summary = summary, decisions = decisions)
    }

    suspend fun generateScriptScenes(
        topic: String,
        language: String,
        targetDurationSec: Int
    ): List<ScriptScenePlan> {
        val prompt = """
            You are a scriptwriter and director for Salman AI Video Studio.
            Turn this concept/script into a punchy multi-scene video storyboard totaling roughly $targetDurationSec seconds (3 to 6 scenes):
            "$topic"

            Language for narration lines: $language.
            - If "Urdu (اردو)", write natural, engaging Urdu narration lines in Urdu script.
            - If "Bilingual (EN + UR)", alternate crisp English title hooks with Urdu narration lines.
            - Keep visualPrompt concise in English.
            - Each scene duration should be between 3.0 and 7.0 seconds.
        """.trimIndent()

        val jsonText = runWithFallback(primaryScriptModel, fallbackScriptModel) { model ->
            val buf = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { buf.append(it) }
            }
            buf.toString()
        }
        if (jsonText.isBlank()) throw IllegalStateException("AI returned an empty storyboard.")

        val arr = JSONObject(jsonText).getJSONArray("scenes")
        return (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            val narration = s.optString("narration", "")
            ScriptScenePlan(
                sceneNumber = s.optInt("sceneNumber", i + 1),
                narration = narration,
                visualPrompt = s.optString("visualPrompt", "Cinematic wide shot"),
                duration = s.optDouble("duration", 4.5).toFloat().coerceIn(2f, 10f),
                suggestedTransition = safeEnum(s.optString("suggestedTransition"), TransitionType.CROSSFADE),
                musicMood = s.optString("musicMood", "Ambient"),
                rtl = containsUrduOrArabic(narration)
            )
        }
    }

    suspend fun generateCaptions(
        sourceText: String,
        languageMode: String,
        totalDurationSec: Float,
        frameBitmap: Bitmap? = null
    ): List<CaptionCue> {
        val instruction = """
            You are a subtitle specialist for Salman AI Video Studio.
            Generate clean, rhythmic, timecoded video caption cues fitting within ${"%.1f".format(totalDurationSec.coerceAtLeast(4f))} seconds.
            Output language mode: $languageMode.
            If translating or writing Urdu, use clean natural Urdu script (اردو).
            Keep each cue short (3 to 9 words) for crisp mobile readability.
            Source dialogue / description:
            "$sourceText"
        """.trimIndent()

        val jsonText = runWithFallback(primaryCaptionModel, fallbackCaptionModel) { model ->
            val buf = StringBuilder()
            if (frameBitmap != null) {
                val input = content {
                    image(frameBitmap)
                    text("$instruction\nAlso take inspiration from what is visually happening in the attached frame.")
                }
                model.generateContentStream(input).collect { chunk ->
                    chunk.text?.let { buf.append(it) }
                }
            } else {
                model.generateContentStream(instruction).collect { chunk ->
                    chunk.text?.let { buf.append(it) }
                }
            }
            buf.toString()
        }
        if (jsonText.isBlank()) throw IllegalStateException("AI returned empty captions.")

        val arr = JSONObject(jsonText).getJSONArray("cues")
        return (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val txt = c.optString("text", "").trim()
            CaptionCue(
                startTime = c.optDouble("startTime", i * 2.5).toFloat().coerceAtLeast(0f),
                duration = c.optDouble("duration", 2.5).toFloat().coerceIn(1f, 8f),
                text = txt,
                rtl = containsUrduOrArabic(txt)
            )
        }.filter { it.text.isNotBlank() }
    }

    private inline fun <reified T : Enum<T>> safeEnum(name: String, fallback: T): T =
        try {
            enumValueOf<T>(name)
        } catch (_: Exception) {
            fallback
        }
}
