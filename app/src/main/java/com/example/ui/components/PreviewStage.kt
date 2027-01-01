package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.LayoutInflater
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.R
import com.example.audio.computeFadeGain
import com.example.model.ClipFitMode
import com.example.model.ColorFilterPreset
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
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.UrduArabicFontFamily
import com.example.utils.buildAndroidColorFilter
import com.example.utils.buildComposeColorFilter
import com.example.utils.effectiveAdjustments
import com.example.utils.evaluateKeyframes
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(UnstableApi::class)
private fun createLiveRgbMatrixEffect(clip: TimelineClip): RgbMatrix {
    val effAdj = effectiveAdjustments(clip)
    val cm = buildAndroidColorFilter(clip.colorFilter, effAdj).array
    val gl = floatArrayOf(
        cm[0], cm[5], cm[10], 0f,
        cm[1], cm[6], cm[11], 0f,
        cm[2], cm[7], cm[12], 0f,
        cm[4] / 255f, cm[9] / 255f, cm[14] / 255f, 1f
    )
    return object : RgbMatrix {
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = gl
    }
}

private fun clipNeedsVideoEffects(clip: TimelineClip): Boolean {
    if (clip.hdEnhanced) return true
    if (clip.colorFilter != ColorFilterPreset.NONE) return true
    val a = clip.adjustments
    return abs(a.brightness) > 0.01f ||
        abs(a.contrast - 1f) > 0.01f ||
        abs(a.saturation - 1f) > 0.01f ||
        abs(a.exposure) > 0.01f ||
        abs(a.temperature) > 0.01f
}

private fun buildVideoEffectKey(clip: TimelineClip?): String {
    if (clip == null || !clipNeedsVideoEffects(clip)) return "NONE"
    val a = effectiveAdjustments(clip)
    return "${clip.hdEnhanced}_${clip.colorFilter.name}_${(a.brightness * 100).roundToInt()}_${(a.contrast * 100).roundToInt()}_${(a.saturation * 100).roundToInt()}_${(a.exposure * 100).roundToInt()}_${(a.temperature * 100).roundToInt()}"
}

private fun buildClipEffectiveVolume(clip: TimelineClip, trackMuted: Boolean, localT: Float): Float {
    if (trackMuted || clip.muted || clip.volume <= 0.001f) return 0f
    val fade = computeFadeGain(localT, clip.duration, clip.fadeIn, clip.fadeOut)
    return (clip.volume * fade).coerceIn(0f, 1f)
}

private fun buildVideoExoPlayer(context: Context): ExoPlayer {
    val audioAttrs = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    return ExoPlayer.Builder(context)
        .build()
        .apply {
            setAudioAttributes(audioAttrs, /* handleAudioFocus= */ true)
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
            volume = 1f
            repeatMode = Player.REPEAT_MODE_OFF
        }
}

private fun buildAudioTrackExoPlayer(context: Context): ExoPlayer {
    val audioAttrs = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()
    return ExoPlayer.Builder(context)
        .build()
        .apply {
            // Do not steal audio focus from main video ExoPlayer so original + added audio play together
            setAudioAttributes(audioAttrs, /* handleAudioFocus= */ false)
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .build()
            volume = 1f
            repeatMode = Player.REPEAT_MODE_OFF
        }
}

@OptIn(UnstableApi::class)
@Composable
fun PreviewStage(
    project: VideoProject,
    playheadSec: Float,
    isPlaying: Boolean,
    selectedClipId: String?,
    onSelectClip: (String) -> Unit,
    onPlaybackTimeSync: (sec: Float, reachedEnd: Boolean) -> Unit,
    onDisableHdOnError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val ratio = project.settings.aspectRatio.ratio

    val visibleTrackIds = remember(project.tracks) {
        project.tracks.filterNot { it.hidden }.map { it.id }.toSet()
    }
    val visualTrackIds = remember(project.tracks) {
        project.tracks.filter { (it.kind == TrackKind.VIDEO || it.kind == TrackKind.OVERLAY) && !it.hidden }
            .map { it.id }.toSet()
    }
    val videoTrackMuted = remember(project.tracks) {
        project.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.muted ?: false
    }
    val unmutedAudioTrackIds = remember(project.tracks) {
        project.tracks.filter { it.kind == TrackKind.AUDIO && !it.muted }.map { it.id }.toSet()
    }

    val lastVideoEnd = remember(project.clips) {
        project.clips.filter { it.kind == TrackKind.VIDEO }.maxOfOrNull { it.endTime } ?: -1f
    }

    val activeMainClip = project.clips
        .filter { it.kind == TrackKind.VIDEO && it.trackId in visualTrackIds }
        .firstOrNull {
            playheadSec >= it.startTime &&
                (playheadSec < it.endTime || (lastVideoEnd > 0f && abs(it.endTime - lastVideoEnd) < 0.005f && playheadSec <= lastVideoEnd + 0.05f))
        }
    val activeMainAsset = activeMainClip?.let { c -> project.mediaAssets.firstOrNull { it.id == c.assetId } }
    val isRealVideoActive = activeMainClip != null &&
        activeMainAsset != null &&
        activeMainAsset.kind == MediaKind.VIDEO &&
        activeMainAsset.uriString.isNotBlank()

    val activeOverlayClips = project.clips
        .filter {
            it.kind == TrackKind.OVERLAY &&
                it.trackId in visualTrackIds &&
                playheadSec >= it.startTime &&
                playheadSec < it.endTime
        }
        .sortedBy { clip -> project.tracks.firstOrNull { it.id == clip.trackId }?.order ?: 0 }

    val activeTextClips = project.clips
        .filter {
            it.kind == TrackKind.TEXT &&
                it.trackId in visibleTrackIds &&
                it.text != null &&
                playheadSec >= it.startTime &&
                playheadSec < it.endTime
        }

    // Ordered playlist of ALL real video clips on the main VIDEO track
    val videoPlaylistEntries = remember(project.clips, project.mediaAssets) {
        project.clips
            .filter { it.kind == TrackKind.VIDEO }
            .sortedBy { it.startTime }
            .mapNotNull { clip ->
                val asset = project.mediaAssets.firstOrNull { it.id == clip.assetId }
                if (asset != null && asset.kind == MediaKind.VIDEO && asset.uriString.isNotBlank()) {
                    clip to asset
                } else null
            }
    }
    val playlistSignature = remember(videoPlaylistEntries) {
        videoPlaylistEntries.joinToString("|") { (c, a) ->
            "${c.id}:${a.uriString}:${(c.sourceStart * 100).roundToInt()}:${(c.sourceDuration * 100).roundToInt()}:${(c.speed * 100).roundToInt()}"
        }
    }

    // --- ONE real ExoPlayer for main video playlist + original audio ---
    val videoPlayer = remember { buildVideoExoPlayer(context.applicationContext) }
    var videoError by remember { mutableStateOf<String?>(null) }
    var videoErrorIsEffect by remember { mutableStateOf(false) }
    var appliedPlaylistSig by remember { mutableStateOf("") }
    var appliedEffectKey by remember { mutableStateOf("NONE") }
    var lastPlayerPushedSec by remember { mutableFloatStateOf(-1f) }

    DisposableEffect(videoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val codeName = error.errorCodeName
                videoErrorIsEffect = error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                videoError = "Playback error ($codeName): ${error.localizedMessage ?: "Unable to decode video."}"
            }

            override fun onRenderedFirstFrame() {
                videoError = null
                videoErrorIsEffect = false
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val entry = mediaItem?.mediaId?.let { id -> videoPlaylistEntries.firstOrNull { it.first.id == id } }
                if (entry != null) {
                    val clip = entry.first
                    videoPlayer.setPlaybackSpeed(clip.speed.coerceIn(0.25f, 3f))
                    val vol = buildClipEffectiveVolume(clip, videoTrackMuted, 0f)
                    videoPlayer.volume = vol
                    videoError = null
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && isPlaying) {
                    val total = project.totalDurationSec
                    lastPlayerPushedSec = total
                    onPlaybackTimeSync(total, true)
                }
            }
        }
        videoPlayer.addListener(listener)
        onDispose {
            videoPlayer.removeListener(listener)
            runCatching {
                videoPlayer.playWhenReady = false
                videoPlayer.stop()
                videoPlayer.clearVideoSurface()
            }
            videoPlayer.release()
        }
    }

    // Rebuild playlist whenever clips/URIs/trims change
    LaunchedEffect(playlistSignature) {
        if (videoPlaylistEntries.isEmpty()) {
            appliedPlaylistSig = playlistSignature
            videoPlayer.clearMediaItems()
            videoError = null
            return@LaunchedEffect
        }
        // Verify local files exist before loading so user gets a clear message instead of black screen
        val missingClip = videoPlaylistEntries.firstOrNull { (_, asset) ->
            val u = Uri.parse(asset.uriString)
            u.scheme == "file" && !u.path.isNullOrBlank() && !File(u.path!!).exists()
        }
        if (missingClip != null) {
            videoErrorIsEffect = false
            videoError = "Video file missing for \"${missingClip.first.name}\". Please re-import it from Gallery."
            return@LaunchedEffect
        }

        val items = videoPlaylistEntries.map { (clip, asset) ->
            val uri = Uri.parse(asset.uriString)
            val builder = MediaItem.Builder()
                .setMediaId(clip.id)
                .setUri(uri)
            val startMs = (clip.sourceStart.coerceAtLeast(0f) * 1000f).toLong()
            val endMs = ((clip.sourceStart + clip.sourceDuration.coerceAtLeast(0.4f)) * 1000f).toLong()
            val assetDurMs = (asset.durationSec * 1000f).toLong()
            if (startMs > 50L || (assetDurMs > 0L && endMs < assetDurMs - 150L)) {
                builder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs.coerceAtLeast(startMs + 250L))
                        .build()
                )
            }
            builder.build()
        }

        val targetIdx = activeMainClip?.let { active ->
            videoPlaylistEntries.indexOfFirst { it.first.id == active.id }
        }?.takeIf { it >= 0 } ?: 0
        val targetEntry = videoPlaylistEntries[targetIdx]
        val localMs = ((playheadSec - targetEntry.first.startTime).coerceAtLeast(0f) * targetEntry.first.speed * 1000f).toLong()

        appliedPlaylistSig = playlistSignature
        videoError = null
        videoPlayer.setMediaItems(items, targetIdx, localMs)
        videoPlayer.setPlaybackSpeed(targetEntry.first.speed.coerceIn(0.25f, 3f))
        videoPlayer.volume = buildClipEffectiveVolume(
            targetEntry.first,
            videoTrackMuted,
            (playheadSec - targetEntry.first.startTime).coerceAtLeast(0f)
        )
        videoPlayer.prepare()
    }

    // Apply GPU RgbMatrix effect ONLY when HD Enhance or a custom color filter/adjustment is active
    val desiredEffectKey = buildVideoEffectKey(if (isRealVideoActive) activeMainClip else null)
    LaunchedEffect(desiredEffectKey, isRealVideoActive) {
        if (!isRealVideoActive || videoPlaylistEntries.isEmpty()) return@LaunchedEffect
        if (desiredEffectKey == appliedEffectKey) return@LaunchedEffect
        val clip = activeMainClip ?: return@LaunchedEffect
        appliedEffectKey = desiredEffectKey
        val savedIdx = videoPlayer.currentMediaItemIndex.coerceAtLeast(0)
        val savedPos = videoPlayer.currentPosition.coerceAtLeast(0L)
        val wasPlaying = videoPlayer.playWhenReady

        val effects: List<Effect> = if (desiredEffectKey == "NONE") {
            emptyList()
        } else {
            listOf(createLiveRgbMatrixEffect(clip))
        }
        runCatching {
            videoPlayer.setVideoEffects(effects)
            videoPlayer.prepare()
            videoPlayer.seekTo(savedIdx, savedPos)
            videoPlayer.playWhenReady = wasPlaying
        }.onFailure { err ->
            videoErrorIsEffect = true
            videoError = "HD/Filter shader error: ${err.localizedMessage ?: "Unsupported on this GPU."}"
        }
    }

    // Play / Pause synchronization
    LaunchedEffect(isPlaying, isRealVideoActive, videoPlaylistEntries.size) {
        if (isRealVideoActive && videoPlaylistEntries.isNotEmpty()) {
            videoPlayer.playWhenReady = isPlaying
            if (isPlaying) {
                activeMainClip?.let { clip ->
                    val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
                    videoPlayer.volume = buildClipEffectiveVolume(clip, videoTrackMuted, localT)
                    videoPlayer.setPlaybackSpeed(clip.speed.coerceIn(0.25f, 3f))
                }
                videoPlayer.play()
            } else {
                videoPlayer.pause()
            }
        } else {
            videoPlayer.playWhenReady = false
            videoPlayer.pause()
        }
    }

    // Sync timeline scrubbing -> ExoPlayer exact frame (skipped when playhead came from ExoPlayer itself!)
    LaunchedEffect(playheadSec, isPlaying, isRealVideoActive, appliedPlaylistSig, videoTrackMuted, activeMainClip?.volume, activeMainClip?.muted, activeMainClip?.fadeIn, activeMainClip?.fadeOut, activeMainClip?.speed) {
        if (!isRealVideoActive || videoPlaylistEntries.isEmpty() || appliedPlaylistSig != playlistSignature) return@LaunchedEffect
        val clip = activeMainClip ?: return@LaunchedEffect
        val idx = videoPlaylistEntries.indexOfFirst { it.first.id == clip.id }
        if (idx < 0) return@LaunchedEffect

        val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
        videoPlayer.volume = buildClipEffectiveVolume(clip, videoTrackMuted, localT)
        videoPlayer.setPlaybackSpeed(clip.speed.coerceIn(0.25f, 3f))

        val isSelfUpdate = isPlaying && abs(playheadSec - lastPlayerPushedSec) < 0.35f
        if (isSelfUpdate) return@LaunchedEffect

        val targetLocalMs = (localT * clip.speed * 1000f).toLong().coerceAtLeast(0L)
        val sameIndex = videoPlayer.currentMediaItemIndex == idx
        val posDiff = abs(videoPlayer.currentPosition - targetLocalMs)
        val threshold = if (isPlaying) 750L else 25L

        if (!sameIndex || posDiff > threshold) {
            videoPlayer.setSeekParameters(if (isPlaying) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT)
            videoPlayer.seekTo(idx, targetLocalMs)
            lastPlayerPushedSec = playheadSec
        }
    }

    // Real ExoPlayer clock -> Timeline playhead during active video playback
    LaunchedEffect(isPlaying, isRealVideoActive, videoPlaylistEntries, videoTrackMuted) {
        if (!isPlaying || !isRealVideoActive || videoPlaylistEntries.isEmpty()) return@LaunchedEffect
        while (isPlaying) {
            val state = videoPlayer.playbackState
            val idx = videoPlayer.currentMediaItemIndex
            val entry = videoPlaylistEntries.getOrNull(idx)
            if (entry != null && (state == Player.STATE_READY || state == Player.STATE_ENDED)) {
                val clip = entry.first
                val localSec = (videoPlayer.currentPosition.coerceAtLeast(0L) / 1000f) / clip.speed.coerceAtLeast(0.25f)
                val timelineSec = (clip.startTime + localSec).coerceIn(clip.startTime, clip.endTime + 0.05f)
                videoPlayer.volume = buildClipEffectiveVolume(clip, videoTrackMuted, localSec)
                val ended = state == Player.STATE_ENDED
                if (videoPlayer.isPlaying || ended) {
                    lastPlayerPushedSec = timelineSec
                    onPlaybackTimeSync(timelineSec, ended)
                }
                if (ended) break
            }
            delay(33L)
        }
    }

    // --- Second real ExoPlayer for Audio Track (Music / SFX / Extracted Video Audio) ---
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
    val audioPlayer = remember { buildAudioTrackExoPlayer(context.applicationContext) }
    var loadedAudioUri by remember { mutableStateOf("") }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, videoPlayer, audioPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                runCatching {
                    videoPlayer.pause()
                    audioPlayer.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(audioPlayer) {
        onDispose {
            runCatching {
                audioPlayer.playWhenReady = false
                audioPlayer.stop()
            }
            audioPlayer.release()
        }
    }

    LaunchedEffect(activeAudioAsset?.uriString, activeAudioClip?.sourceStart, activeAudioClip?.sourceDuration) {
        val clip = activeAudioClip
        val uriStr = activeAudioAsset?.uriString
        if (clip == null || uriStr.isNullOrBlank()) {
            loadedAudioUri = ""
            audioPlayer.pause()
            audioPlayer.clearMediaItems()
            return@LaunchedEffect
        }
        val sig = "$uriStr:${(clip.sourceStart * 100).roundToInt()}:${(clip.sourceDuration * 100).roundToInt()}"
        if (loadedAudioUri != sig) {
            loadedAudioUri = sig
            val builder = MediaItem.Builder().setUri(Uri.parse(uriStr))
            val startMs = (clip.sourceStart.coerceAtLeast(0f) * 1000f).toLong()
            val endMs = ((clip.sourceStart + clip.sourceDuration.coerceAtLeast(0.2f)) * 1000f).toLong()
            if (startMs > 50L || (activeAudioAsset.durationSec > 0f && endMs < (activeAudioAsset.durationSec * 1000f).toLong() - 150L)) {
                builder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs.coerceAtLeast(startMs + 200L))
                        .build()
                )
            }
            val localMs = ((playheadSec - clip.startTime).coerceAtLeast(0f) * clip.speed * 1000f).toLong()
            audioPlayer.setMediaItem(builder.build(), localMs)
            audioPlayer.prepare()
        }
    }

    LaunchedEffect(isPlaying, activeAudioClip?.id, (playheadSec * 4f).roundToInt(), activeAudioClip?.volume, activeAudioClip?.muted, activeAudioClip?.fadeIn, activeAudioClip?.fadeOut, loadedAudioUri) {
        val clip = activeAudioClip
        if (clip == null || loadedAudioUri.isBlank()) {
            audioPlayer.playWhenReady = false
            audioPlayer.pause()
            return@LaunchedEffect
        }
        val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
        val gain = buildClipEffectiveVolume(clip, trackMuted = false, localT = localT)
        audioPlayer.volume = gain
        audioPlayer.setPlaybackSpeed(clip.speed.coerceIn(0.25f, 3f))

        val targetMs = (localT * clip.speed * 1000f).toLong().coerceAtLeast(0L)
        if (isPlaying) {
            if (abs(audioPlayer.currentPosition - targetMs) > 650L) {
                audioPlayer.seekTo(targetMs)
            }
            audioPlayer.playWhenReady = true
            audioPlayer.play()
        } else {
            audioPlayer.playWhenReady = false
            audioPlayer.pause()
            if (abs(audioPlayer.currentPosition - targetMs) > 120L) {
                audioPlayer.seekTo(targetMs)
            }
        }
    }

    // --- UI Stage Layout ---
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
                .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
        ) {
            val stageWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val stageHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            // LAYER 1: Real ExoPlayer PlayerView (TextureView) — avoids SurfaceView BufferQueue races inside Compose clips
            AndroidView(
                factory = { ctx ->
                    @SuppressLint("InflateParams")
                    val pv = LayoutInflater.from(ctx)
                        .inflate(R.layout.view_texture_player, null) as PlayerView
                    pv.apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setKeepContentOnPlayerReset(true)
                        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        resizeMode = if (activeMainClip?.fitMode == ClipFitMode.FIT) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                        player = videoPlayer
                        visibility = if (isRealVideoActive) android.view.View.VISIBLE else android.view.View.INVISIBLE
                        setOnClickListener { activeMainClip?.let { onSelectClip(it.id) } }
                    }
                },
                update = { pv ->
                    if (pv.player !== videoPlayer) pv.player = videoPlayer
                    val desiredResize = if (activeMainClip?.fitMode == ClipFitMode.FIT) {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    }
                    if (pv.resizeMode != desiredResize) {
                        pv.resizeMode = desiredResize
                    }
                    val targetVis = if (isRealVideoActive) android.view.View.VISIBLE else android.view.View.INVISIBLE
                    if (pv.visibility != targetVis) {
                        pv.visibility = targetVis
                    }
                    pv.setOnClickListener { activeMainClip?.let { onSelectClip(it.id) } }
                },
                onRelease = { pv ->
                    runCatching {
                        val current = pv.player
                        if (current != null) {
                            current.pause()
                            (pv.videoSurfaceView as? TextureView)?.let { tv ->
                                current.clearVideoTextureView(tv)
                            }
                            current.clearVideoSurface()
                        }
                        pv.player = null
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // LAYER 2: Image / Demo storyboard / Empty state (drawn ONLY when NOT showing a real video!)
            if (!isRealVideoActive) {
                if (activeMainClip == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(StudioSurfaceElevated, StudioBg),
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
                    LiveImageOrCardLayer(
                        clip = activeMainClip,
                        asset = activeMainAsset,
                        playheadSec = playheadSec,
                        stageWidthPx = stageWidthPx,
                        stageHeightPx = stageHeightPx,
                        onClick = { onSelectClip(activeMainClip.id) }
                    )
                }
            }

            // LAYER 3: Overlay track images/cards (transparent background)
            activeOverlayClips.forEach { overlayClip ->
                val ovAsset = project.mediaAssets.firstOrNull { it.id == overlayClip.assetId }
                if (ovAsset != null && ovAsset.kind != MediaKind.VIDEO) {
                    LiveImageOrCardLayer(
                        clip = overlayClip,
                        asset = ovAsset,
                        playheadSec = playheadSec,
                        stageWidthPx = stageWidthPx,
                        stageHeightPx = stageHeightPx,
                        onClick = { onSelectClip(overlayClip.id) }
                    )
                }
            }

            // LAYER 4: Subtle HD badge when Enhance HD is enabled on the active clip
            if (activeMainClip?.hdEnhanced == true) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xD90F0F1A))
                        .border(1.dp, StudioNeon.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = "HD Enhanced", tint = StudioNeon, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("HD+", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = StudioNeon)
                }
            }

            // LAYER 5: Active captions / Urdu RTL overlays (transparent background outside pill)
            activeTextClips.forEach { clip ->
                val textConfig = clip.text ?: return@forEach
                val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)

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

            // LAYER 6: STV Brand Watermark Overlay (transparent background, above video surface)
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

            // LAYER 7: Real decode error banner (never silent black screen)
            if (videoError != null && isRealVideoActive) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xE60F0F1A))
                        .border(1.dp, StudioError.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = "Playback error", tint = StudioError, modifier = Modifier.size(28.dp))
                    Text(
                        text = videoError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (videoErrorIsEffect && activeMainClip != null) {
                            TextButton(
                                onClick = {
                                    videoError = null
                                    videoErrorIsEffect = false
                                    appliedEffectKey = "NONE"
                                    onDisableHdOnError(activeMainClip.id)
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = StudioNeon)
                            ) {
                                Text("Turn Off HD")
                            }
                        }
                        TextButton(
                            onClick = {
                                videoError = null
                                videoPlayer.prepare()
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = StudioNeon)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Retry")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveImageOrCardLayer(
    clip: TimelineClip,
    asset: MediaAsset?,
    playheadSec: Float,
    stageWidthPx: Float,
    stageHeightPx: Float,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val localT = (playheadSec - clip.startTime).coerceAtLeast(0f)
    val progress = (localT / clip.duration.coerceAtLeast(0.1f)).coerceIn(0f, 1f)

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
    val transZoomScale = if (clip.transitionIn == TransitionType.ZOOM) 1.32f - 0.32f * transProgress else 1f

    val maskShape: Shape = when (clip.mask.shape) {
        MaskShape.NONE -> RectangleShape
        MaskShape.RECTANGLE -> RoundedCornerShape(24.dp)
        MaskShape.CIRCLE -> CircleShape
        MaskShape.STAR -> StarMaskShape(5)
        MaskShape.HEART -> HeartMaskShape
    }

    val colorFilter: ColorFilter = remember(clip.colorFilter, clip.adjustments, clip.hdEnhanced) {
        buildComposeColorFilter(clip.colorFilter, effectiveAdjustments(clip))
    }

    val blurDp = if (clip.effect == EffectPreset.BLUR) (clip.adjustments.blur + 6f * clip.effectIntensity) else clip.adjustments.blur
    val contentScale = if (clip.fitMode == ClipFitMode.FILL) ContentScale.Crop else ContentScale.Fit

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
                    scaleX = kfScale * effectScale * transZoomScale * (if (clip.transform.flipH) -1f else 1f)
                    scaleY = kfScale * effectScale * transZoomScale * (if (clip.transform.flipV) -1f else 1f)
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
                            contentScale = contentScale,
                            colorFilter = colorFilter,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                asset != null && asset.uriString.isNotBlank() -> {
                    AsyncImage(
                        model = Uri.parse(asset.uriString),
                        contentDescription = asset.name,
                        contentScale = contentScale,
                        colorFilter = colorFilter,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(StudioPanel, Color(clip.accentHex).copy(alpha = 0.22f), StudioBg)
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
                                color = StudioTextPrimary,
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
