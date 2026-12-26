package com.example.ui.components

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.model.EffectPreset
import com.example.model.MaskShape
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.TextAnimation
import com.example.model.TextFontOption
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.TransitionType
import com.example.model.VideoProject
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MontserratFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.UrduArabicFontFamily
import com.example.utils.buildComposeColorFilter
import com.example.utils.evaluateKeyframes
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PreviewStage(
    project: VideoProject,
    playheadSec: Float,
    isPlaying: Boolean,
    selectedClipId: String?,
    onSelectClip: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ratio = project.settings.aspectRatio.ratio
    val visibleTrackIds = remember(project.tracks) {
        project.tracks.filterNot { it.hidden }.map { it.id }.toSet()
    }
    val visualTrackIds = remember(project.tracks) {
        project.tracks.filter { (it.kind == TrackKind.VIDEO || it.kind == TrackKind.OVERLAY) && !it.hidden }
            .map { it.id }.toSet()
    }
    val activeVisualClips = project.clips
        .filter { it.trackId in visualTrackIds && playheadSec >= it.startTime && playheadSec < it.endTime }
        .sortedBy { clip -> project.tracks.firstOrNull { it.id == clip.trackId }?.order ?: 0 }

    val activeTextClips = project.clips
        .filter { it.kind == TrackKind.TEXT && it.trackId in visibleTrackIds && it.text != null && playheadSec >= it.startTime && playheadSec < it.endTime }

    // Real MediaPlayer playback for imported audio track clips
    val unmutedAudioTrackIds = remember(project.tracks) {
        project.tracks.filter { it.kind == TrackKind.AUDIO && !it.muted }.map { it.id }.toSet()
    }
    val activeAudioClip = project.clips.firstOrNull {
        it.kind == TrackKind.AUDIO &&
            it.trackId in unmutedAudioTrackIds &&
            !it.muted &&
            playheadSec >= it.startTime &&
            playheadSec < it.endTime
    }
    val activeAudioAsset = remember(activeAudioClip?.assetId, project.mediaAssets) {
        project.mediaAssets.firstOrNull { it.id == activeAudioClip?.assetId && it.uriString.isNotBlank() }
    }
    val audioContext = LocalContext.current
    val mediaPlayerRef = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Pair<String, android.media.MediaPlayer>?>(null)
    }
    androidx.compose.runtime.DisposableEffect(activeAudioAsset?.uriString) {
        val uriStr = activeAudioAsset?.uriString
        if (!uriStr.isNullOrBlank()) {
            val player = runCatching {
                android.media.MediaPlayer().apply {
                    val uri = Uri.parse(uriStr)
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        setDataSource(uri.path)
                    } else {
                        setDataSource(audioContext, uri)
                    }
                    prepare()
                }
            }.getOrNull()
            if (player != null) {
                mediaPlayerRef.value = uriStr to player
            }
        }
        onDispose {
            mediaPlayerRef.value?.second?.let { mp ->
                runCatching { if (mp.isPlaying) mp.stop() }
                runCatching { mp.release() }
            }
            mediaPlayerRef.value = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(isPlaying, activeAudioClip?.id, (playheadSec * 2f).roundToInt(), activeAudioClip?.volume) {
        val mp = mediaPlayerRef.value?.second ?: return@LaunchedEffect
        val clip = activeAudioClip ?: return@LaunchedEffect
        val targetMs = ((clip.sourceStart + (playheadSec - clip.startTime) * clip.speed) * 1000f).roundToInt().coerceAtLeast(0)
        val vol = clip.volume.coerceIn(0f, 1f)
        runCatching { mp.setVolume(vol, vol) }
        if (isPlaying) {
            if (abs(mp.currentPosition - targetMs) > 650) {
                runCatching { mp.seekTo(targetMs) }
            }
            if (!mp.isPlaying) runCatching { mp.start() }
        } else {
            if (mp.isPlaying) runCatching { mp.pause() }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(StudioPanel)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val containerRatio = if (availH > 0.dp) availW / availH else ratio
        val previewW = if (ratio >= containerRatio) availW else availH * ratio
        val previewH = if (ratio >= containerRatio) availW / ratio else availH

        BoxWithConstraints(
            modifier = Modifier
                .size(width = previewW, height = previewH)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(project.settings.backgroundColorHex))
                .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
        ) {
            val stageWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val stageHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            if (activeVisualClips.isEmpty()) {
                // Atmospheric dark canvas empty state
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF0F2540), Color(0xFF060913)),
                                center = Offset(stageWidthPx * 0.5f, stageHeightPx * 0.4f),
                                radius = stageWidthPx * 0.9f
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.MovieCreation,
                            contentDescription = null,
                            tint = StudioNeon.copy(alpha = 0.55f),
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = if (project.clips.isEmpty()) "Import media or launch AI Studio" else "No clip at playhead",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            } else {
                activeVisualClips.forEach { clip ->
                    val asset = project.mediaAssets.firstOrNull { it.id == clip.assetId }
                    key(clip.id, asset?.id, asset?.uriString) {
                        LiveVisualClipLayer(
                            clip = clip,
                            asset = asset,
                            playheadSec = playheadSec,
                            isPlaying = isPlaying,
                            stageWidthPx = stageWidthPx,
                            stageHeightPx = stageHeightPx,
                            onClick = { onSelectClip(clip.id) }
                        )
                    }
                }
            }

            // Active captions / Urdu RTL overlays
            activeTextClips.forEach { clip ->
                val textConfig = clip.text ?: return@forEach
                val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
                val progress = (localT / clip.duration.coerceAtLeast(0.1f)).coerceIn(0f, 1f)

                val fontFam = when (textConfig.font) {
                    TextFontOption.SPACE_GROTESK -> SpaceGroteskFontFamily
                    TextFontOption.MONTSERRAT -> MontserratFontFamily
                    TextFontOption.INTER -> InterFontFamily
                    TextFontOption.JETBRAINS_MONO -> JetBrainsMonoFontFamily
                    TextFontOption.URDU_ARABIC -> UrduArabicFontFamily
                }
                val visibleText = if (textConfig.animation == TextAnimation.TYPEWRITER) {
                    val count = (textConfig.content.length * (localT / (clip.duration * 0.6f).coerceAtLeast(0.5f)).coerceIn(0f, 1f)).roundToInt()
                    textConfig.content.take(count.coerceAtLeast(1))
                } else textConfig.content

                val animAlpha = when (textConfig.animation) {
                    TextAnimation.FADE -> min(min(1f, localT / 0.45f), min(1f, (clip.duration - localT) / 0.45f)).coerceIn(0f, 1f)
                    else -> 1f
                }
                val animScale = when (textConfig.animation) {
                    TextAnimation.POP -> if (localT < 0.25f) 0.72f + (localT / 0.25f) * 0.28f else 1f
                    else -> 1f
                }
                val animSlideY = when (textConfig.animation) {
                    TextAnimation.SLIDE_UP -> if (localT < 0.35f) (1f - localT / 0.35f) * 28f else 0f
                    else -> 0f
                }
                val layoutDir = if (textConfig.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                val isSelected = clip.id == selectedClipId

                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset {
                            IntOffset(0, (textConfig.yOffset * stageHeightPx + animSlideY).roundToInt())
                        }
                        .graphicsLayer {
                            alpha = animAlpha
                            scaleX = animScale
                            scaleY = animScale
                        }
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (textConfig.showBackground) Modifier.background(Color(textConfig.backgroundColorHex))
                            else Modifier
                        )
                        .then(
                            if (isSelected) Modifier.border(1.dp, StudioNeon, RoundedCornerShape(8.dp))
                            else Modifier
                        )
                        .clickable { onSelectClip(clip.id) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                        Text(
                            text = visibleText,
                            fontFamily = fontFam,
                            fontSize = (textConfig.fontSizeSp * (stageHeightPx / 320f).coerceIn(0.65f, 1.3f)).sp,
                            fontWeight = if (textConfig.bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (textConfig.italic) FontStyle.Italic else FontStyle.Normal,
                            color = Color(textConfig.colorHex),
                            textAlign = when (textConfig.align) {
                                "left" -> TextAlign.Start
                                "right" -> TextAlign.End
                                else -> TextAlign.Center
                            },
                            lineHeight = (textConfig.fontSizeSp * 1.32f * (stageHeightPx / 320f).coerceIn(0.65f, 1.3f)).sp
                        )
                    }
                }
            }

            // STV Brand Logo Watermark Overlay
            if (project.branding.enabled) {
                val b = project.branding
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset {
                            IntOffset(
                                x = (b.x * stageWidthPx).roundToInt(),
                                y = (b.y * stageHeightPx).roundToInt()
                            )
                        }
                        .graphicsLayer {
                            alpha = b.opacity.coerceIn(0.1f, 1f)
                            scaleX = b.scale.coerceIn(0.5f, 1.8f)
                            scaleY = b.scale.coerceIn(0.5f, 1.8f)
                        }
                ) {
                    StvBrandBadge(
                        label = b.label,
                        primaryColor = Color(b.primaryColorHex),
                        accentColor = Color(b.accentColorHex),
                        compact = true
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveVisualClipLayer(
    clip: TimelineClip,
    asset: MediaAsset?,
    playheadSec: Float,
    isPlaying: Boolean,
    stageWidthPx: Float,
    stageHeightPx: Float,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
    val progress = (localT / clip.duration.coerceAtLeast(0.1f)).coerceIn(0f, 1f)

    // Evaluate keyframed parameters
    val kfScale = evaluateKeyframes(clip.keyframes.scale, localT, clip.transform.scale)
    val kfRot = evaluateKeyframes(clip.keyframes.rotation, localT, clip.transform.rotation)
    val kfX = evaluateKeyframes(clip.keyframes.x, localT, clip.transform.x)
    val kfY = evaluateKeyframes(clip.keyframes.y, localT, clip.transform.y)
    val kfOpacity = evaluateKeyframes(clip.keyframes.opacity, localT, clip.adjustments.opacity)

    val effectScale = when (clip.effect) {
        EffectPreset.ZOOM_IN -> 1f + 0.14f * progress * clip.effectIntensity
        EffectPreset.ZOOM_OUT -> 1.14f - 0.14f * progress * clip.effectIntensity
        else -> 1f
    }
    val shakeX = if (clip.effect == EffectPreset.SHAKE) sin(localT * 42f) * 8f * clip.effectIntensity else 0f
    val glitchShift = if (clip.effect == EffectPreset.GLITCH && (localT * 10f).toInt() % 3 == 0) 6f * clip.effectIntensity else 0f
    val fadeAlpha = if (clip.effect == EffectPreset.FADE) {
        min(min(1f, localT / 0.6f), min(1f, (clip.duration - localT) / 0.6f)).coerceIn(0f, 1f)
    } else 1f

    val transProgress = if (clip.transitionDuration > 0.05f && localT < clip.transitionDuration) {
        (localT / clip.transitionDuration).coerceIn(0f, 1f)
    } else 1f
    val transAlpha = when (clip.transitionIn) {
        TransitionType.CROSSFADE, TransitionType.DISSOLVE -> transProgress
        else -> 1f
    }
    val transSlideX = when (clip.transitionIn) {
        TransitionType.SLIDE_LEFT -> (1f - transProgress) * stageWidthPx
        TransitionType.WIPE_LEFT -> (1f - transProgress) * stageWidthPx * 0.2f
        TransitionType.WIPE_RIGHT -> -(1f - transProgress) * stageWidthPx * 0.2f
        else -> 0f
    }
    val transSlideY = if (clip.transitionIn == TransitionType.SLIDE_UP) (1f - transProgress) * stageHeightPx else 0f

    val maskShape: Shape = when (clip.mask.shape) {
        MaskShape.NONE -> RectangleShape
        MaskShape.RECTANGLE -> RoundedCornerShape(24.dp)
        MaskShape.CIRCLE -> CircleShape
        MaskShape.STAR -> StarMaskShape(5)
        MaskShape.HEART -> HeartMaskShape
    }

    val colorFilter: ColorFilter = remember(clip.colorFilter, clip.adjustments) {
        buildComposeColorFilter(clip.colorFilter, clip.adjustments)
    }

    val blurDp = if (clip.effect == EffectPreset.BLUR) (clip.adjustments.blur + 6f * clip.effectIntensity) else clip.adjustments.blur

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (clip.chromaKey.enabled) Modifier.background(Color(clip.chromaKey.replacementColorHex)) else Modifier)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(maskShape)
                .graphicsLayer {
                    translationX = kfX * stageWidthPx * 0.5f + shakeX + glitchShift + transSlideX
                    translationY = kfY * stageHeightPx * 0.5f + transSlideY
                    rotationZ = kfRot
                    scaleX = kfScale * effectScale * (if (clip.transform.flipH) -1f else 1f)
                    scaleY = kfScale * effectScale * (if (clip.transform.flipV) -1f else 1f)
                    alpha = (kfOpacity * fadeAlpha * transAlpha).coerceIn(0f, 1f)
                }
                .then(if (blurDp > 0.4f) Modifier.blur(blurDp.dp) else Modifier)
        ) {
            when {
                asset != null && !asset.drawableResName.isNullOrBlank() -> {
                    val resId = remember(asset.drawableResName) {
                        context.resources.getIdentifier(asset.drawableResName, "drawable", context.packageName)
                    }
                    if (resId != 0) {
                        val previewPainter = if (LocalInspectionMode.current) painterResource(resId) else null
                        AsyncImage(
                            model = resId,
                            contentDescription = asset.name,
                            placeholder = previewPainter,
                            error = previewPainter,
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                asset != null && asset.kind == MediaKind.VIDEO && asset.uriString.isNotBlank() -> {
                    val videoUri = remember(asset.uriString) { Uri.parse(asset.uriString) }
                    val targetMs = ((clip.sourceStart + localT * clip.speed) * 1000f).roundToInt().coerceAtLeast(0)
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val playerState = VideoPlayerState()
                                tag = playerState
                                playerState.pendingSeekMs = targetMs
                                playerState.pendingPlay = isPlaying
                                playerState.pendingMuted = clip.muted
                                playerState.pendingVolume = clip.volume.coerceIn(0f, 1f)
                                loadVideoSource(this, videoUri, asset.uriString, playerState)
                            }
                        },
                        update = { vv ->
                            val playerState = (vv.tag as? VideoPlayerState) ?: VideoPlayerState().also { vv.tag = it }
                            val vol = if (clip.muted) 0f else clip.volume.coerceIn(0f, 1f)
                            playerState.pendingSeekMs = targetMs
                            playerState.pendingPlay = isPlaying
                            playerState.pendingMuted = clip.muted
                            playerState.pendingVolume = vol

                            if (playerState.loadedUri != asset.uriString) {
                                loadVideoSource(vv, videoUri, asset.uriString, playerState)
                                return@AndroidView
                            }

                            if (!playerState.prepared) return@AndroidView

                            runCatching { playerState.mediaPlayer?.setVolume(vol, vol) }

                            val maxDurMs = runCatching { playerState.mediaPlayer?.duration ?: 0 }.getOrDefault(0)
                            val clampedTarget = if (maxDurMs > 0) targetMs.coerceIn(0, (maxDurMs - 50).coerceAtLeast(0)) else targetMs
                            val seekThresholdMs = if (isPlaying) 450 else 120
                            val currentPos = runCatching { vv.currentPosition }.getOrDefault(0)
                            if (abs(currentPos - clampedTarget) > seekThresholdMs) {
                                runCatching { vv.seekTo(clampedTarget) }
                            }
                            if (isPlaying && !vv.isPlaying) {
                                runCatching { vv.start() }
                            } else if (!isPlaying && vv.isPlaying) {
                                runCatching { vv.pause() }
                            }
                        },
                        onRelease = { vv ->
                            val playerState = vv.tag as? VideoPlayerState
                            playerState?.prepared = false
                            playerState?.loadedUri = ""
                            playerState?.mediaPlayer = null
                            runCatching { vv.stopPlayback() }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                asset != null && asset.uriString.isNotBlank() -> {
                    AsyncImage(
                        model = Uri.parse(asset.uriString),
                        contentDescription = asset.name,
                        contentScale = ContentScale.Crop,
                        colorFilter = colorFilter,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                else -> {
                    // Rich gradient card for Script-to-Video storyboard scenes
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF0A1629), Color(clip.accentHex).copy(alpha = 0.72f), Color(0xFF060913))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
                            Text(
                                text = clip.name.uppercase(),
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                letterSpacing = 1.5.sp,
                                color = Color.White.copy(alpha = 0.85f),
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "Storyboard Scene • Add media to replace",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary.copy(alpha = 0.8f),
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            // Neon glow overlay effect
            if (clip.effect == EffectPreset.GLOW) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.28f * clip.effectIntensity)
                        .background(
                            Brush.radialGradient(
                                listOf(StudioNeon, Color.Transparent),
                                center = Offset(stageWidthPx * 0.5f, stageHeightPx * 0.5f),
                                radius = stageWidthPx * 0.7f
                            )
                        )
                )
            }
        }

        // Cinematic letterbox bars
        if (clip.effect == EffectPreset.CINEMATIC) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.11f)
                    .align(Alignment.TopCenter)
                    .background(Color.Black)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.11f)
                    .align(Alignment.BottomCenter)
                    .background(Color.Black)
            )
        }
    }
}

private class VideoPlayerState(
    var loadedUri: String = "",
    var prepared: Boolean = false,
    var pendingSeekMs: Int = 0,
    var pendingPlay: Boolean = false,
    var pendingMuted: Boolean = false,
    var pendingVolume: Float = 1f,
    var mediaPlayer: android.media.MediaPlayer? = null
)

private fun loadVideoSource(
    videoView: VideoView,
    videoUri: Uri,
    uriString: String,
    state: VideoPlayerState
) {
    state.loadedUri = uriString
    state.prepared = false
    state.mediaPlayer = null
    runCatching { videoView.stopPlayback() }

    videoView.setOnErrorListener { _, _, _ ->
        state.prepared = false
        true
    }
    videoView.setOnPreparedListener { mp ->
        if (state.loadedUri != uriString) return@setOnPreparedListener
        state.mediaPlayer = mp
        state.prepared = true
        val vol = if (state.pendingMuted) 0f else state.pendingVolume.coerceIn(0f, 1f)
        runCatching { mp.setVolume(vol, vol) }
        val maxDur = runCatching { mp.duration }.getOrDefault(0)
        val target = if (maxDur > 0) state.pendingSeekMs.coerceIn(0, (maxDur - 50).coerceAtLeast(0)) else state.pendingSeekMs
        runCatching { videoView.seekTo(target) }
        if (state.pendingPlay) {
            runCatching { videoView.start() }
        }
    }

    runCatching {
        if (videoUri.scheme == "file" && !videoUri.path.isNullOrBlank()) {
            videoView.setVideoPath(videoUri.path)
        } else {
            videoView.setVideoURI(videoUri)
        }
    }
}

