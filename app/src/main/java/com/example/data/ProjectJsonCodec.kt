package com.example.data

import com.example.model.AspectRatioPreset
import com.example.model.BrandLogoSettings
import com.example.model.ChromaKeyConfig
import com.example.model.ClipAdjustments
import com.example.model.ClipFitMode
import com.example.model.ClipTransform
import com.example.model.ColorFilterPreset
import com.example.model.EasingType
import com.example.model.EffectPreset
import com.example.model.Keyframe
import com.example.model.KeyframeChannels
import com.example.model.MaskConfig
import com.example.model.MaskShape
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.ProjectSettings
import com.example.model.TextAnimation
import com.example.model.TextFontOption
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TimelineTrack
import com.example.model.TrackKind
import com.example.model.TransitionType
import com.example.model.VideoProject
import com.example.model.defaultTracks
import org.json.JSONArray
import org.json.JSONObject

object ProjectJsonCodec {

    fun encodeProject(project: VideoProject): String {
        val root = JSONObject()
        root.put("id", project.id)
        root.put("name", project.name)
        root.put("createdAt", project.createdAt)
        root.put("updatedAt", project.updatedAt)

        val settings = JSONObject().apply {
            put("aspectRatio", project.settings.aspectRatio.name)
            put("fps", project.settings.fps)
            put("backgroundColorHex", project.settings.backgroundColorHex)
            put("snapEnabled", project.settings.snapEnabled)
        }
        root.put("settings", settings)

        val branding = JSONObject().apply {
            put("enabled", project.branding.enabled)
            put("label", project.branding.label)
            put("subLabel", project.branding.subLabel)
            put("primaryColorHex", project.branding.primaryColorHex)
            put("accentColorHex", project.branding.accentColorHex)
            put("x", project.branding.x.toDouble())
            put("y", project.branding.y.toDouble())
            put("scale", project.branding.scale.toDouble())
            put("opacity", project.branding.opacity.toDouble())
            put("showWatermarkInExport", project.branding.showWatermarkInExport)
        }
        root.put("branding", branding)

        val tracksArr = JSONArray()
        project.tracks.forEach { t ->
            tracksArr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("kind", t.kind.name)
                    put("order", t.order)
                    put("muted", t.muted)
                    put("hidden", t.hidden)
                    put("locked", t.locked)
                }
            )
        }
        root.put("tracks", tracksArr)

        val assetsArr = JSONArray()
        project.mediaAssets.forEach { a ->
            assetsArr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("kind", a.kind.name)
                    put("uriString", a.uriString)
                    put("drawableResName", a.drawableResName ?: "")
                    put("mimeType", a.mimeType)
                    put("sizeBytes", a.sizeBytes)
                    put("durationSec", a.durationSec.toDouble())
                    put("width", a.width)
                    put("height", a.height)
                    put("createdAt", a.createdAt)
                    put("waveformPeaks", JSONArray(a.waveformPeaks.map { it.toDouble() }))
                }
            )
        }
        root.put("mediaAssets", assetsArr)

        val clipsArr = JSONArray()
        project.clips.forEach { c ->
            clipsArr.put(encodeClip(c))
        }
        root.put("clips", clipsArr)
        return root.toString()
    }

    private fun encodeClip(c: TimelineClip): JSONObject = JSONObject().apply {
        put("id", c.id)
        put("trackId", c.trackId)
        put("kind", c.kind.name)
        put("name", c.name)
        put("assetId", c.assetId ?: "")
        put("accentHex", c.accentHex)
        put("startTime", c.startTime.toDouble())
        put("duration", c.duration.toDouble())
        put("sourceStart", c.sourceStart.toDouble())
        put("sourceDuration", c.sourceDuration.toDouble())
        put("speed", c.speed.toDouble())
        put("reverse", c.reverse)
        put("freezeFrame", c.freezeFrame)
        put("volume", c.volume.toDouble())
        put("muted", c.muted)
        put("fadeIn", c.fadeIn.toDouble())
        put("fadeOut", c.fadeOut.toDouble())
        put("effect", c.effect.name)
        put("effectIntensity", c.effectIntensity.toDouble())
        put("colorFilter", c.colorFilter.name)
        put("transitionIn", c.transitionIn.name)
        put("transitionDuration", c.transitionDuration.toDouble())
        put("fitMode", c.fitMode.name)
        put("hdEnhanced", c.hdEnhanced)

        put("transform", JSONObject().apply {
            put("x", c.transform.x.toDouble())
            put("y", c.transform.y.toDouble())
            put("scale", c.transform.scale.toDouble())
            put("rotation", c.transform.rotation.toDouble())
            put("flipH", c.transform.flipH)
            put("flipV", c.transform.flipV)
        })

        put("adjustments", JSONObject().apply {
            put("brightness", c.adjustments.brightness.toDouble())
            put("contrast", c.adjustments.contrast.toDouble())
            put("saturation", c.adjustments.saturation.toDouble())
            put("exposure", c.adjustments.exposure.toDouble())
            put("temperature", c.adjustments.temperature.toDouble())
            put("blur", c.adjustments.blur.toDouble())
            put("opacity", c.adjustments.opacity.toDouble())
        })

        put("chromaKey", JSONObject().apply {
            put("enabled", c.chromaKey.enabled)
            put("colorHex", c.chromaKey.colorHex)
            put("similarity", c.chromaKey.similarity.toDouble())
            put("replacementColorHex", c.chromaKey.replacementColorHex)
        })

        put("mask", JSONObject().apply {
            put("shape", c.mask.shape.name)
            put("invert", c.mask.invert)
        })

        put("keyframes", JSONObject().apply {
            put("x", encodeKeyframes(c.keyframes.x))
            put("y", encodeKeyframes(c.keyframes.y))
            put("scale", encodeKeyframes(c.keyframes.scale))
            put("rotation", encodeKeyframes(c.keyframes.rotation))
            put("opacity", encodeKeyframes(c.keyframes.opacity))
        })

        c.text?.let { t ->
            put("text", JSONObject().apply {
                put("content", t.content)
                put("font", t.font.name)
                put("fontSizeSp", t.fontSizeSp.toDouble())
                put("colorHex", t.colorHex)
                put("backgroundColorHex", t.backgroundColorHex)
                put("showBackground", t.showBackground)
                put("align", t.align)
                put("bold", t.bold)
                put("italic", t.italic)
                put("animation", t.animation.name)
                put("rtl", t.rtl)
                put("yOffset", t.yOffset.toDouble())
            })
        }
    }

    private fun encodeKeyframes(list: List<Keyframe>): JSONArray {
        val arr = JSONArray()
        list.forEach { k ->
            arr.put(
                JSONObject().apply {
                    put("id", k.id)
                    put("time", k.time.toDouble())
                    put("value", k.value.toDouble())
                    put("easing", k.easing.name)
                }
            )
        }
        return arr
    }

    fun decodeProject(jsonStr: String): VideoProject {
        val root = JSONObject(jsonStr)
        val settingsObj = root.optJSONObject("settings")
        val settings = if (settingsObj != null) {
            ProjectSettings(
                aspectRatio = enumOrDefault(settingsObj.optString("aspectRatio"), AspectRatioPreset.LANDSCAPE_16_9),
                fps = settingsObj.optInt("fps", 30),
                backgroundColorHex = settingsObj.optLong("backgroundColorHex", 0xFF060913),
                snapEnabled = settingsObj.optBoolean("snapEnabled", true)
            )
        } else ProjectSettings()

        val brandObj = root.optJSONObject("branding")
        val branding = if (brandObj != null) {
            BrandLogoSettings(
                enabled = brandObj.optBoolean("enabled", true),
                label = brandObj.optString("label", "STV"),
                subLabel = brandObj.optString("subLabel", "SALMAN AI"),
                primaryColorHex = brandObj.optLong("primaryColorHex", 0xFF00D4FF),
                accentColorHex = brandObj.optLong("accentColorHex", 0xFF3B82F6),
                x = brandObj.optDouble("x", 0.36).toFloat(),
                y = brandObj.optDouble("y", -0.36).toFloat(),
                scale = brandObj.optDouble("scale", 1.0).toFloat(),
                opacity = brandObj.optDouble("opacity", 0.9).toFloat(),
                showWatermarkInExport = brandObj.optBoolean("showWatermarkInExport", true)
            )
        } else BrandLogoSettings()

        val tracksArr = root.optJSONArray("tracks")
        val tracks = if (tracksArr != null && tracksArr.length() > 0) {
            (0 until tracksArr.length()).map { i ->
                val t = tracksArr.getJSONObject(i)
                TimelineTrack(
                    id = t.getString("id"),
                    name = t.getString("name"),
                    kind = enumOrDefault(t.optString("kind"), TrackKind.VIDEO),
                    order = t.optInt("order", i),
                    muted = t.optBoolean("muted", false),
                    hidden = t.optBoolean("hidden", false),
                    locked = t.optBoolean("locked", false)
                )
            }
        } else defaultTracks()

        val assetsArr = root.optJSONArray("mediaAssets") ?: JSONArray()
        val assets = (0 until assetsArr.length()).map { i ->
            val a = assetsArr.getJSONObject(i)
            val peaksArr = a.optJSONArray("waveformPeaks") ?: JSONArray()
            val peaks = (0 until peaksArr.length()).map { j -> peaksArr.optDouble(j, 0.4).toFloat() }
            val drawableRaw = a.optString("drawableResName", "")
            MediaAsset(
                id = a.getString("id"),
                name = a.optString("name", "Media"),
                kind = enumOrDefault(a.optString("kind"), MediaKind.IMAGE),
                uriString = a.optString("uriString", ""),
                drawableResName = drawableRaw.ifBlank { null },
                mimeType = a.optString("mimeType", "image/jpeg"),
                sizeBytes = a.optLong("sizeBytes", 0L),
                durationSec = a.optDouble("durationSec", 5.0).toFloat(),
                width = a.optInt("width", 1920),
                height = a.optInt("height", 1080),
                waveformPeaks = peaks,
                createdAt = a.optLong("createdAt", System.currentTimeMillis())
            )
        }

        val clipsArr = root.optJSONArray("clips") ?: JSONArray()
        val clips = (0 until clipsArr.length()).map { i -> decodeClip(clipsArr.getJSONObject(i)) }

        return VideoProject(
            id = root.getString("id"),
            name = root.optString("name", "Untitled Project"),
            createdAt = root.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = root.optLong("updatedAt", System.currentTimeMillis()),
            settings = settings,
            branding = branding,
            tracks = tracks,
            clips = clips,
            mediaAssets = assets
        )
    }

    private fun decodeClip(o: JSONObject): TimelineClip {
        val tr = o.optJSONObject("transform")
        val ad = o.optJSONObject("adjustments")
        val ck = o.optJSONObject("chromaKey")
        val mk = o.optJSONObject("mask")
        val kf = o.optJSONObject("keyframes")
        val tx = o.optJSONObject("text")
        val assetIdRaw = o.optString("assetId", "")

        return TimelineClip(
            id = o.getString("id"),
            trackId = o.optString("trackId", "track_video"),
            kind = enumOrDefault(o.optString("kind"), TrackKind.VIDEO),
            name = o.optString("name", "Clip"),
            assetId = assetIdRaw.ifBlank { null },
            accentHex = o.optLong("accentHex", 0xFF0EA5E9),
            startTime = o.optDouble("startTime", 0.0).toFloat(),
            duration = o.optDouble("duration", 5.0).toFloat().coerceAtLeast(0.3f),
            sourceStart = o.optDouble("sourceStart", 0.0).toFloat(),
            sourceDuration = o.optDouble("sourceDuration", 5.0).toFloat().coerceAtLeast(0.3f),
            speed = o.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f),
            reverse = o.optBoolean("reverse", false),
            freezeFrame = o.optBoolean("freezeFrame", false),
            volume = o.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1.5f),
            muted = o.optBoolean("muted", false),
            fadeIn = o.optDouble("fadeIn", 0.0).toFloat(),
            fadeOut = o.optDouble("fadeOut", 0.0).toFloat(),
            effect = enumOrDefault(o.optString("effect"), EffectPreset.NONE),
            effectIntensity = o.optDouble("effectIntensity", 0.7).toFloat(),
            colorFilter = enumOrDefault(o.optString("colorFilter"), ColorFilterPreset.NONE),
            transitionIn = enumOrDefault(o.optString("transitionIn"), TransitionType.NONE),
            transitionDuration = o.optDouble("transitionDuration", 0.6).toFloat(),
            fitMode = enumOrDefault(o.optString("fitMode"), ClipFitMode.FILL),
            hdEnhanced = o.optBoolean("hdEnhanced", false),
            transform = if (tr != null) ClipTransform(
                x = tr.optDouble("x", 0.0).toFloat(),
                y = tr.optDouble("y", 0.0).toFloat(),
                scale = tr.optDouble("scale", 1.0).toFloat(),
                rotation = tr.optDouble("rotation", 0.0).toFloat(),
                flipH = tr.optBoolean("flipH", false),
                flipV = tr.optBoolean("flipV", false)
            ) else ClipTransform(),
            adjustments = if (ad != null) ClipAdjustments(
                brightness = ad.optDouble("brightness", 0.0).toFloat(),
                contrast = ad.optDouble("contrast", 1.0).toFloat(),
                saturation = ad.optDouble("saturation", 1.0).toFloat(),
                exposure = ad.optDouble("exposure", 0.0).toFloat(),
                temperature = ad.optDouble("temperature", 0.0).toFloat(),
                blur = ad.optDouble("blur", 0.0).toFloat(),
                opacity = ad.optDouble("opacity", 1.0).toFloat()
            ) else ClipAdjustments(),
            chromaKey = if (ck != null) ChromaKeyConfig(
                enabled = ck.optBoolean("enabled", false),
                colorHex = ck.optLong("colorHex", 0xFF00C853),
                similarity = ck.optDouble("similarity", 0.35).toFloat(),
                replacementColorHex = ck.optLong("replacementColorHex", 0xFF060913)
            ) else ChromaKeyConfig(),
            mask = if (mk != null) MaskConfig(
                shape = enumOrDefault(mk.optString("shape"), MaskShape.NONE),
                invert = mk.optBoolean("invert", false)
            ) else MaskConfig(),
            keyframes = if (kf != null) KeyframeChannels(
                x = decodeKeyframes(kf.optJSONArray("x")),
                y = decodeKeyframes(kf.optJSONArray("y")),
                scale = decodeKeyframes(kf.optJSONArray("scale")),
                rotation = decodeKeyframes(kf.optJSONArray("rotation")),
                opacity = decodeKeyframes(kf.optJSONArray("opacity"))
            ) else KeyframeChannels(),
            text = if (tx != null) TextStyleConfig(
                content = tx.optString("content", ""),
                font = enumOrDefault(tx.optString("font"), TextFontOption.MONTSERRAT),
                fontSizeSp = tx.optDouble("fontSizeSp", 22.0).toFloat(),
                colorHex = tx.optLong("colorHex", 0xFFFFFFFF),
                backgroundColorHex = tx.optLong("backgroundColorHex", 0xB3060913),
                showBackground = tx.optBoolean("showBackground", true),
                align = tx.optString("align", "center"),
                bold = tx.optBoolean("bold", true),
                italic = tx.optBoolean("italic", false),
                animation = enumOrDefault(tx.optString("animation"), TextAnimation.POP),
                rtl = tx.optBoolean("rtl", false),
                yOffset = tx.optDouble("yOffset", 0.30).toFloat()
            ) else null
        )
    }

    private fun decodeKeyframes(arr: JSONArray?): List<Keyframe> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val k = arr.getJSONObject(i)
            Keyframe(
                id = k.optString("id", "kf_$i"),
                time = k.optDouble("time", 0.0).toFloat(),
                value = k.optDouble("value", 0.0).toFloat(),
                easing = enumOrDefault(k.optString("easing"), EasingType.EASE_IN_OUT)
            )
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, default: T): T =
        try {
            enumValueOf<T>(raw)
        } catch (_: Exception) {
            default
        }
}
