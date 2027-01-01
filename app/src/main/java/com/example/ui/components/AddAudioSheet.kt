package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.ai.SoundCategory
import com.example.ai.SoundLibraryClient
import com.example.ai.SoundLibraryItem
import com.example.audio.AudioTools
import com.example.audio.SoundEffectPreset
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioOnPrimary
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackAudioColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAudioSheet(
    isExtracting: Boolean,
    pixabayApiKey: String = "",
    freesoundApiKey: String = "",
    onDismiss: () -> Unit,
    onPickMyMusic: () -> Unit,
    onAddSoundEffect: (SoundEffectPreset) -> Unit,
    onAddLibraryAudio: (file: File, title: String, trimDurationSec: Float, volume: Float) -> Unit,
    onPickVideoToExtract: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var previewingId by remember { mutableStateOf<String?>(null) }

    // Sound Library state
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<SoundCategory?>(null) }
    var libraryResults by remember { mutableStateOf(SoundLibraryClient.builtInCatalog()) }
    var isSearching by remember { mutableStateOf(false) }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var libraryError by remember { mutableStateOf<String?>(null) }
    var volumeLevel by remember { mutableFloatStateOf(0.9f) }
    var trimDurationSec by remember { mutableFloatStateOf(6f) }

    val previewPlayer = remember {
        ExoPlayer.Builder(context.applicationContext).build()
    }
    DisposableEffect(previewPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    previewingId = null
                }
            }
        }
        previewPlayer.addListener(listener)
        onDispose {
            previewPlayer.removeListener(listener)
            previewPlayer.release()
        }
    }

    LaunchedEffect(volumeLevel) {
        previewPlayer.volume = volumeLevel.coerceIn(0f, 1f)
    }

    fun runSearch(query: String = searchQuery, category: SoundCategory? = selectedCategory) {
        scope.launch {
            isSearching = true
            libraryError = null
            libraryResults = SoundLibraryClient.search(
                query = query,
                category = category,
                freesoundApiKey = freesoundApiKey,
                pixabayApiKey = pixabayApiKey
            )
            isSearching = false
        }
    }

    LaunchedEffect(selectedCategory) {
        runSearch(searchQuery, selectedCategory)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioPanel,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .heightIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sound Library & Audio", style = MaterialTheme.typography.titleMedium, color = StudioTextPrimary)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close audio panel", tint = StudioTextSecondary)
                }
            }

            val tabs = listOf("Library", "My Music", "SFX", "Extract")
            SecondaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = StudioSurface,
                contentColor = StudioNeon,
                indicator = {
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(selectedTab),
                        color = StudioNeon
                    )
                },
                modifier = Modifier.clip(RoundedCornerShape(10.dp))
            ) {
                tabs.forEachIndexed { idx, title ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = {
                            Text(
                                text = title,
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Normal,
                                color = if (selectedTab == idx) StudioNeon else StudioTextSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }

            when (selectedTab) {
                0 -> {
                    // Search bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search music or sound...", fontSize = 12.sp, color = StudioTextMuted) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = StudioNeon,
                                unfocusedBorderColor = StudioBorder,
                                focusedTextColor = StudioTextPrimary,
                                unfocusedTextColor = StudioTextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sound_library_search_input")
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(StudioNeon)
                                .clickable { runSearch() }
                                .testTag("sound_library_search_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = "Search sounds", tint = StudioOnPrimary)
                        }
                    }

                    // Categories
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioChip(
                            label = "All",
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            accent = StudioNeon
                        )
                        SoundCategory.entries.forEach { cat ->
                            StudioChip(
                                label = cat.label,
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                accent = StudioAccent
                            )
                        }
                    }

                    // Volume control (full real sound duration is kept; trim manually on timeline)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Volume: ${(volumeLevel * 100).toInt()}%", fontSize = 11.sp, color = StudioTextSecondary)
                            Text("Full length • added at playhead", fontSize = 10.sp, color = StudioNeon, fontFamily = JetBrainsMonoFontFamily)
                        }
                        Slider(
                            value = volumeLevel,
                            onValueChange = { volumeLevel = it },
                            valueRange = 0.1f..1.5f,
                            colors = SliderDefaults.colors(thumbColor = StudioNeon, activeTrackColor = StudioNeon),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    val sourceHint = when {
                        freesoundApiKey.isNotBlank() && pixabayApiKey.isNotBlank() -> "Live search: Freesound + Pixabay + Built-in tones"
                        freesoundApiKey.isNotBlank() -> "Live search: Freesound + Built-in tones"
                        pixabayApiKey.isNotBlank() -> "Pixabay key saved (built-in tones ready offline)"
                        else -> "Using built-in offline library. Add Freesound/Pixabay key in Settings for online search."
                    }
                    Text(sourceHint, fontSize = 10.sp, color = StudioTextMuted)

                    if (libraryError != null) {
                        Text(libraryError ?: "", fontSize = 11.sp, color = StudioError)
                    }

                    if (isSearching) {
                        Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = StudioNeon, modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(libraryResults, key = { it.id }) { item ->
                                val isPlayingThis = previewingId == item.id
                                val isBusyThis = busyItemId == item.id
                                SoundLibraryRow(
                                    item = item,
                                    isPlaying = isPlayingThis,
                                    isBusy = isBusyThis,
                                    onPreview = {
                                        if (isPlayingThis) {
                                            previewPlayer.stop()
                                            previewingId = null
                                        } else {
                                            scope.launch {
                                                busyItemId = item.id
                                                libraryError = null
                                                val res = SoundLibraryClient.resolvePlayableFile(
                                                    context = context,
                                                    item = item,
                                                    trimDurationSec = item.durationSec.coerceAtLeast(1f)
                                                )
                                                busyItemId = null
                                                res.onSuccess { file ->
                                                    previewingId = item.id
                                                    previewPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                                                    previewPlayer.volume = volumeLevel.coerceIn(0f, 1f)
                                                    previewPlayer.prepare()
                                                    previewPlayer.play()
                                                }.onFailure { err ->
                                                    libraryError = err.message ?: "Preview failed"
                                                }
                                            }
                                        }
                                    },
                                    onAdd = {
                                        scope.launch {
                                            previewPlayer.stop()
                                            previewingId = null
                                            busyItemId = item.id
                                            libraryError = null
                                            val realItemDur = item.durationSec.coerceAtLeast(1f)
                                            val res = SoundLibraryClient.resolvePlayableFile(
                                                context = context,
                                                item = item,
                                                trimDurationSec = realItemDur
                                            )
                                            busyItemId = null
                                            res.onSuccess { file ->
                                                val measuredSec = runCatching {
                                                    val mmr = android.media.MediaMetadataRetriever()
                                                    try {
                                                        mmr.setDataSource(file.absolutePath)
                                                        val ms = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                                        if (ms > 0L) ms / 1000f else realItemDur
                                                    } finally {
                                                        runCatching { mmr.release() }
                                                    }
                                                }.getOrDefault(realItemDur)
                                                onAddLibraryAudio(file, item.title, measuredSec.coerceAtLeast(0.5f), volumeLevel)
                                                onDismiss()
                                            }.onFailure { err ->
                                                libraryError = err.message ?: "Could not add sound"
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                1 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(TrackAudioColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = TrackAudioColor, modifier = Modifier.size(28.dp))
                        }
                        Text(
                            "Import Music or Voiceover",
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary
                        )
                        Text(
                            "Pick any MP3, M4A, WAV, or audio file from your phone. It will be copied safely to your project and placed on the Audio track.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                        Button(
                            onClick = {
                                onDismiss()
                                onPickMyMusic()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = TrackAudioColor, contentColor = StudioOnPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("pick_music_button")
                        ) {
                            Icon(Icons.Rounded.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Choose Audio File", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(SoundEffectPreset.entries, key = { it.id }) { preset ->
                            val isPlayingThis = previewingId == preset.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(StudioSurface)
                                    .border(
                                        1.dp,
                                        if (isPlayingThis) TrackAudioColor else StudioBorder,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        if (isPlayingThis) {
                                            previewPlayer.stop()
                                            previewingId = null
                                        } else {
                                            scope.launch {
                                                val file = withContext(Dispatchers.IO) {
                                                    AudioTools.ensureSfxFile(context, preset)
                                                }
                                                previewingId = preset.id
                                                previewPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                                                previewPlayer.volume = 1f
                                                previewPlayer.prepare()
                                                previewPlayer.play()
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(TrackAudioColor.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingThis) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                            contentDescription = if (isPlayingThis) "Stop preview" else "Preview ${preset.title}",
                                            tint = TrackAudioColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                                    Text(
                                        text = preset.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StudioTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(preset.category, fontSize = 11.sp, color = StudioTextMuted)
                                        Text(
                                            "${"%.2f".format(preset.durationSec)}s",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 10.sp,
                                            color = StudioNeon
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(TrackAudioColor.copy(alpha = 0.2f))
                                        .border(1.dp, TrackAudioColor.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                        .clickable {
                                            previewPlayer.stop()
                                            previewingId = null
                                            onAddSoundEffect(preset)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Add, contentDescription = "Add ${preset.title}", tint = TrackAudioColor, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Add", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TrackAudioColor)
                                    }
                                }
                            }
                        }
                    }
                }

                3 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(StudioNeon.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Movie, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(28.dp))
                        }
                        Text(
                            "Extract Sound from Video",
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary
                        )
                        Text(
                            "Pick any video from your Gallery to quickly pull out its audio track onto the timeline with zero quality loss.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                        if (isExtracting) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                CircularProgressIndicator(color = StudioNeon, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Extracting audio...", color = StudioNeon, fontSize = 13.sp)
                            }
                        } else {
                            Button(
                                onClick = {
                                    onDismiss()
                                    onPickVideoToExtract()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = StudioNeon, contentColor = StudioOnPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("extract_audio_video_button")
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Select Video to Extract", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SoundLibraryRow(
    item: SoundLibraryItem,
    isPlaying: Boolean,
    isBusy: Boolean,
    onPreview: () -> Unit,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioSurface)
            .border(
                1.dp,
                if (isPlaying) StudioNeon else StudioBorder,
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onPreview,
            enabled = !isBusy,
            modifier = Modifier.size(48.dp)
        ) {
            if (isBusy) {
                CircularProgressIndicator(color = StudioNeon, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(StudioNeon.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Stop preview" else "Preview ${item.title}",
                        tint = StudioNeon,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = StudioTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.category.label, fontSize = 10.sp, color = StudioAccent)
                Text(item.sourceLabel, fontSize = 10.sp, color = StudioTextMuted)
                Text(
                    "${"%.1f".format(item.durationSec)}s",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    color = StudioNeon
                )
            }
        }
        Box(
            modifier = Modifier
                .height(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(StudioNeon.copy(alpha = 0.2f))
                .border(1.dp, StudioNeon.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .clickable(enabled = !isBusy, onClick = onAdd)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Add, contentDescription = "Add ${item.title}", tint = StudioNeon, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Add", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = StudioNeon)
            }
        }
    }
}
