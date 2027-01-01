package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.TimelineClip
import com.example.model.TimelineTrack
import com.example.model.TrackKind
import com.example.model.VideoProject
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioPlayhead
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackAudioColor
import com.example.ui.theme.TrackOverlayColor
import com.example.ui.theme.TrackTextColor
import com.example.ui.theme.TrackVideoColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Lightweight in-memory filmstrip thumbnail cache so timeline scrolling stays silky smooth. */
private object TimelineThumbCache {
    private val cache = mutableMapOf<String, List<ImageBitmap>>()
    fun get(key: String): List<ImageBitmap>? = synchronized(cache) { cache[key] }
    fun put(key: String, frames: List<ImageBitmap>) = synchronized(cache) {
        if (cache.size > 48) cache.remove(cache.keys.first())
        cache[key] = frames
    }
}

private suspend fun loadClipFilmstrip(
    context: Context,
    asset: MediaAsset?,
    sourceStartSec: Float,
    durationSec: Float,
    speed: Float,
    frameCount: Int
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    if (asset == null || frameCount <= 0) return@withContext emptyList()
    val safeCount = frameCount.coerceIn(1, 10)
    val cacheKey = "${asset.id}_${asset.uriString.hashCode()}_${(sourceStartSec * 2).roundToInt()}_${(durationSec * 2).roundToInt()}_$safeCount"
    TimelineThumbCache.get(cacheKey)?.let { return@withContext it }

    val result = mutableListOf<ImageBitmap>()
    runCatching {
        when {
            !asset.drawableResName.isNullOrBlank() -> {
                val resId = context.resources.getIdentifier(asset.drawableResName, "drawable", context.packageName)
                if (resId != 0) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeResource(context.resources, resId, opts)?.let { bmp ->
                        val thumb = scaleThumb(bmp, 96)
                        repeat(safeCount) { result.add(thumb.asImageBitmap()) }
                    }
                }
            }
            asset.kind == MediaKind.VIDEO && asset.uriString.isNotBlank() -> {
                val uri = Uri.parse(asset.uriString)
                val retriever = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        retriever.setDataSource(uri.path)
                    } else {
                        retriever.setDataSource(context, uri)
                    }
                    val totalDurMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: (durationSec * 1000f).toLong().coerceAtLeast(1000L)
                    val spanSec = (durationSec * speed).coerceAtLeast(0.5f)
                    for (i in 0 until safeCount) {
                        val frac = if (safeCount == 1) 0f else i.toFloat() / (safeCount - 1)
                        val timeUs = (((sourceStartSec + spanSec * frac) * 1000f).toLong()
                            .coerceIn(0L, (totalDurMs - 100L).coerceAtLeast(0L))) * 1000L
                        val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (raw != null) {
                            val scaled = scaleThumb(raw, 96)
                            result.add(scaled.asImageBitmap())
                            if (scaled !== raw) raw.recycle()
                        }
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }
            asset.kind == MediaKind.IMAGE && asset.uriString.isNotBlank() -> {
                val uri = Uri.parse(asset.uriString)
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                val bmp = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    BitmapFactory.decodeFile(uri.path, opts)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
                if (bmp != null) {
                    val thumb = scaleThumb(bmp, 96)
                    repeat(safeCount) { result.add(thumb.asImageBitmap()) }
                }
            }
        }
    }
    if (result.isNotEmpty()) TimelineThumbCache.put(cacheKey, result)
    result
}

private fun scaleThumb(src: Bitmap, targetHeightPx: Int): Bitmap {
    if (src.height <= targetHeightPx) return src.copy(Bitmap.Config.ARGB_8888, false)
    val scale = targetHeightPx.toFloat() / src.height
    val w = (src.width * scale).roundToInt().coerceAtLeast(24)
    return Bitmap.createScaledBitmap(src, w, targetHeightPx, true)
}

@Composable
fun TimelinePanel(
    project: VideoProject,
    playheadSec: Float,
    isPlaying: Boolean,
    selectedClipId: String?,
    zoomPxPerSec: Float,
    onSeek: (Float) -> Unit,
    onSelectClip: (String) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onReorderVideoClip: (String, Int) -> Unit,
    onToggleMute: (String) -> Unit,
    onToggleHidden: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val maxDurationSec = project.totalDurationSec.coerceAtLeast(0f)
    val rulerTotalSec = maxDurationSec.coerceAtLeast(1f)
    val secToPx = zoomPxPerSec * (density.density / 2f).coerceAtLeast(1f)
    val contentWidthDp = with(density) { (rulerTotalSec * secToPx).toDp() }
    val trackHeight = 48.dp
    val headerWidth = 74.dp
    val rulerHeight = 24.dp

    // Ordered main video clips for magnetic drag-to-reorder
    val orderedVideoClips = remember(project.clips) {
        project.clips.filter { it.kind == TrackKind.VIDEO }.sortedBy { it.startTime }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(StudioBg)
            .border(width = 1.dp, color = StudioBorder)
    ) {
        // Left fixed track headers
        Column(
            modifier = Modifier
                .width(headerWidth)
                .background(StudioPanel)
                .border(width = 1.dp, color = StudioBorder)
        ) {
            Box(
                modifier = Modifier
                    .height(rulerHeight)
                    .fillMaxWidth()
                    .background(StudioSurface),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${project.settings.fps} FPS",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    maxLines = 1,
                    softWrap = false,
                    color = StudioTextMuted
                )
            }
            project.tracks.sortedBy { it.order }.forEach { track ->
                TrackHeaderCell(
                    track = track,
                    onToggleMute = { onToggleMute(track.id) },
                    onToggleHidden = { onToggleHidden(track.id) },
                    onToggleLock = { onToggleLock(track.id) },
                    modifier = Modifier.height(trackHeight)
                )
            }
        }

        // Right CapCut-style timeline: fixed red center playhead, scrollable track content
        BoxWithConstraints(
            modifier = Modifier.weight(1f)
        ) {
            val halfViewportDp = maxWidth / 2
            val totalHeight = rulerHeight + trackHeight * project.tracks.size

            // 1) User drags timeline left/right -> smoothly update playheadSec (never echo programmatic scroll!)
            val isUserDragging by scrollState.interactionSource.collectIsDraggedAsState()
            LaunchedEffect(scrollState, secToPx, maxDurationSec) {
                snapshotFlow { scrollState.value to isUserDragging }
                    .distinctUntilChanged()
                    .collect { (px, dragging) ->
                        if (dragging && secToPx > 0f) {
                            val sec = (px / secToPx).coerceIn(0f, maxDurationSec)
                            onSeek(sec)
                        }
                    }
            }

            // 2) Playback / Rewind / Step / Split moves timeline smoothly under fixed red center playhead
            LaunchedEffect(playheadSec, secToPx, isPlaying, scrollState.maxValue) {
                if (!isUserDragging && !scrollState.isScrollInProgress) {
                    val targetPx = (playheadSec * secToPx).roundToInt().coerceIn(0, scrollState.maxValue)
                    if (abs(scrollState.value - targetPx) > 2) {
                        scrollState.scrollTo(targetPx)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalHeight)
                    .horizontalScroll(scrollState)
            ) {
                // Half-viewport start/end padding puts 0:00 and totalDuration directly at the center red line
                Box(
                    modifier = Modifier
                        .padding(horizontal = halfViewportDp)
                        .width(contentWidthDp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Time Ruler (tap jumps playhead directly under center line)
                        Box(
                            modifier = Modifier
                                .height(rulerHeight)
                                .fillMaxWidth()
                                .background(StudioSurface)
                                .pointerInput(secToPx, maxDurationSec) {
                                    detectTapGestures { offset ->
                                        onSeek((offset.x / secToPx).coerceIn(0f, maxDurationSec))
                                    }
                                }
                        ) {
                            val tickCount = ceil(rulerTotalSec).toInt()
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                for (sec in 0..tickCount) {
                                    val x = (sec * secToPx).coerceAtMost(size.width)
                                    drawLine(
                                        color = StudioBorder,
                                        start = Offset(x, size.height * 0.45f),
                                        end = Offset(x, size.height),
                                        strokeWidth = 1.5f
                                    )
                                    val halfX = (sec + 0.5f) * secToPx
                                    if (halfX < size.width) {
                                        drawLine(
                                            color = StudioBorder.copy(alpha = 0.55f),
                                            start = Offset(halfX, size.height * 0.72f),
                                            end = Offset(halfX, size.height),
                                            strokeWidth = 1f
                                        )
                                    }
                                }
                            }
                            val tickStep = if (rulerTotalSec >= 90f) 5 else 2
                            for (sec in 0..tickCount step tickStep) {
                                if (sec * secToPx <= with(density) { contentWidthDp.toPx() }) {
                                    Text(
                                        text = com.example.utils.formatDurationShort(sec.toFloat()),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 9.sp,
                                        color = StudioTextSecondary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.offset {
                                            IntOffset((sec * secToPx + 3f).roundToInt(), 2)
                                        }
                                    )
                                }
                            }
                        }

                        // Track lanes
                        project.tracks.sortedBy { it.order }.forEach { track ->
                            val trackClips = project.clips.filter { it.trackId == track.id }
                            Box(
                                modifier = Modifier
                                    .height(trackHeight)
                                    .fillMaxWidth()
                                    .background(
                                        if (track.order % 2 == 0) StudioBg else StudioPanel
                                    )
                                    .border(width = 0.5.dp, color = StudioBorder.copy(alpha = 0.6f))
                                    .pointerInput(secToPx, maxDurationSec) {
                                        detectTapGestures { offset ->
                                            onSeek((offset.x / secToPx).coerceIn(0f, maxDurationSec))
                                        }
                                    }
                            ) {
                                trackClips.forEach { clip ->
                                    key(clip.id) {
                                        val asset = remember(clip.assetId, project.mediaAssets) {
                                            project.mediaAssets.firstOrNull { it.id == clip.assetId }
                                        }
                                        TimelineClipBlock(
                                            clip = clip,
                                            asset = asset,
                                            selected = clip.id == selectedClipId,
                                            locked = track.locked,
                                            secToPx = secToPx,
                                            waveformPeaks = asset?.waveformPeaks.orEmpty(),
                                            orderedVideoClips = orderedVideoClips,
                                            onSelect = { onSelectClip(clip.id) },
                                            onDragDeltaSec = { dt -> onMoveClip(clip.id, dt) },
                                            onReorderVideoClip = onReorderVideoClip
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Fixed Center Red Playhead Line (CapCut style)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(20.dp)
                    .height(totalHeight)
                    .zIndex(10f),
                contentAlignment = Alignment.TopCenter
            ) {
                Canvas(
                    modifier = Modifier.size(14.dp)
                ) {
                    val path = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(size.width / 2f, size.height * 0.9f)
                        close()
                    }
                    drawPath(path, color = StudioPlayhead)
                }
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .fillMaxHeight()
                        .background(StudioPlayhead)
                )
            }
        }
    }
}

@Composable
private fun TrackHeaderCell(
    track: TimelineTrack,
    onToggleMute: () -> Unit,
    onToggleHidden: () -> Unit,
    onToggleLock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (track.kind) {
        TrackKind.VIDEO -> TrackVideoColor
        TrackKind.OVERLAY -> TrackOverlayColor
        TrackKind.TEXT -> TrackTextColor
        TrackKind.AUDIO -> TrackAudioColor
    }
    val icon = when (track.kind) {
        TrackKind.VIDEO -> Icons.Rounded.Movie
        TrackKind.OVERLAY -> Icons.Rounded.Layers
        TrackKind.TEXT -> Icons.Rounded.TextFields
        TrackKind.AUDIO -> Icons.Rounded.AudioFile
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .border(width = 0.5.dp, color = StudioBorder)
            .padding(start = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onToggleLock)
                .padding(vertical = 4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (track.locked) StudioTextMuted else accent)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (track.locked) Icons.Rounded.Lock else icon,
                    contentDescription = if (track.locked) "Unlock ${track.name}" else "Lock ${track.name}",
                    tint = if (track.locked) StudioTextMuted else accent,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = when (track.kind) {
                    TrackKind.VIDEO -> "Video"
                    TrackKind.OVERLAY -> "FX"
                    TrackKind.TEXT -> "Text"
                    TrackKind.AUDIO -> "Audio"
                },
                fontSize = 9.sp,
                color = StudioTextSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = {
                when (track.kind) {
                    TrackKind.AUDIO -> onToggleMute()
                    TrackKind.TEXT, TrackKind.VIDEO, TrackKind.OVERLAY -> onToggleHidden()
                }
            },
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = when {
                    track.kind == TrackKind.AUDIO && track.muted -> Icons.AutoMirrored.Rounded.VolumeOff
                    track.kind == TrackKind.AUDIO -> Icons.AutoMirrored.Rounded.VolumeUp
                    track.hidden -> Icons.Rounded.VisibilityOff
                    track.locked -> Icons.Rounded.Lock
                    else -> Icons.Rounded.Visibility
                },
                contentDescription = "Toggle track ${track.name}",
                tint = if (track.muted || track.hidden) StudioTextMuted else StudioTextSecondary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun TimelineClipBlock(
    clip: TimelineClip,
    asset: MediaAsset?,
    selected: Boolean,
    locked: Boolean,
    secToPx: Float,
    waveformPeaks: List<Float>,
    orderedVideoClips: List<TimelineClip>,
    onSelect: () -> Unit,
    onDragDeltaSec: (Float) -> Unit,
    onReorderVideoClip: (String, Int) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val leftPx = (clip.startTime * secToPx).roundToInt()
    val widthPx = (clip.duration * secToPx).coerceAtLeast(36f)
    val widthDp = with(density) { widthPx.toDp() }
    val baseColor = Color(clip.accentHex)
    val isMainVideo = clip.kind == TrackKind.VIDEO
    val isVisualClip = clip.kind == TrackKind.VIDEO || clip.kind == TrackKind.OVERLAY
    val thumbCount = (widthDp.value / 40f).roundToInt().coerceIn(1, 10)

    var isReordering by remember(clip.id) { mutableStateOf(false) }
    var dragOffsetX by remember(clip.id) { mutableFloatStateOf(0f) }

    // Load real video/image thumbnail frames asynchronously off the UI thread
    val filmstripFrames by produceState<List<ImageBitmap>>(
        initialValue = emptyList(),
        key1 = "${asset?.id}_${asset?.uriString}",
        key2 = clip.sourceStart,
        key3 = thumbCount
    ) {
        if (isVisualClip && asset != null) {
            value = loadClipFilmstrip(
                context = context,
                asset = asset,
                sourceStartSec = clip.sourceStart,
                durationSec = clip.duration,
                speed = clip.speed,
                frameCount = thumbCount
            )
        }
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(leftPx, 4) }
            .zIndex(if (isReordering) 5f else if (selected) 2f else 0f)
            .graphicsLayer {
                translationX = if (isReordering) dragOffsetX else 0f
                scaleX = if (isReordering) 1.04f else 1f
                scaleY = if (isReordering) 1.06f else 1f
                alpha = if (isReordering) 0.9f else 1f
            }
            .width(widthDp)
            .height(40.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(baseColor.copy(alpha = if (selected) 0.42f else 0.25f))
            .border(
                width = if (isReordering) 2.5.dp else if (selected) 2.dp else 1.dp,
                color = if (isReordering) StudioPlayhead else if (selected) StudioNeon else baseColor.copy(alpha = 0.7f),
                shape = RoundedCornerShape(7.dp)
            )
            .clickable(onClick = onSelect)
            .then(
                when {
                    locked -> Modifier
                    isMainVideo -> Modifier.pointerInput(clip.id, orderedVideoClips, secToPx) {
                        // Magnetic reorder: normal swipe scrubs timeline; long-press drags to reorder clip slot
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                onSelect()
                                isReordering = true
                                dragOffsetX = 0f
                            },
                            onDragEnd = {
                                val draggedCenterSec = clip.startTime + clip.duration * 0.5f + dragOffsetX / secToPx
                                val targetIdx = orderedVideoClips.indexOfFirst { other ->
                                    draggedCenterSec < other.startTime + other.duration * 0.5f
                                }.let { if (it < 0) orderedVideoClips.lastIndex else it }
                                isReordering = false
                                dragOffsetX = 0f
                                onReorderVideoClip(clip.id, targetIdx)
                            },
                            onDragCancel = {
                                isReordering = false
                                dragOffsetX = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetX += dragAmount.x
                            }
                        )
                    }
                    else -> Modifier.pointerInput(clip.id, secToPx) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            onDragDeltaSec(dragAmount / secToPx)
                        }
                    }
                }
            )
    ) {
        // Real video/image filmstrip frames tiled across clip like CapCut
        if (isVisualClip && filmstripFrames.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxSize()) {
                filmstripFrames.forEachIndexed { idx, frameBmp ->
                    Image(
                        bitmap = frameBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    if (idx < filmstripFrames.lastIndex) {
                        Box(
                            modifier = Modifier
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .background(Color(0x880F0F1A))
                        )
                    }
                }
            }
            // Subtle top scrim so small clip name stays crisp over thumbnails
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(17.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xE60F0F1A), Color.Transparent)
                        )
                    )
            )
        }

        // Optional waveform bars for audio clips
        if (!isVisualClip && waveformPeaks.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp)) {
                val barW = (size.width / waveformPeaks.size).coerceAtLeast(2f)
                waveformPeaks.forEachIndexed { idx, amp ->
                    val x = idx * barW + barW * 0.5f
                    val h = size.height * amp * 0.85f
                    drawLine(
                        color = baseColor.copy(alpha = 0.65f),
                        start = Offset(x, size.height / 2f - h / 2f),
                        end = Offset(x, size.height / 2f + h / 2f),
                        strokeWidth = (barW * 0.55f).coerceAtLeast(1.5f)
                    )
                }
            }
        }

        // Small clip name pinned on top of thumbnails
        Text(
            text = clip.text?.content?.take(18) ?: clip.name,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = StudioTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )

        // Small duration pill at bottom-right
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 3.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (isVisualClip && filmstripFrames.isNotEmpty()) Color(0xCC0F0F1A) else Color.Transparent)
                .padding(horizontal = 2.dp)
        ) {
            Text(
                text = "${"%.1f".format(clip.duration)}s",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.sp,
                color = StudioTextSecondary
            )
        }

        // Keyframe diamond markers
        val kfTimes = remember(clip.keyframes) { clip.keyframes.allTimes() }
        kfTimes.forEach { t ->
            val ratio = (t / clip.duration.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = widthDp * ratio - 3.dp, y = (-3).dp)
                    .size(6.dp)
                    .background(StudioNeon, shape = RoundedCornerShape(1.dp))
            )
        }
    }
}
