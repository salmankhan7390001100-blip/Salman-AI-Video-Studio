package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AspectRatioPreset
import com.example.model.BrandLogoSettings
import com.example.model.ClipFitMode
import com.example.model.MediaAsset
import com.example.model.TimelineClip
import com.example.model.VideoProject
import com.example.ui.components.InspectorDock
import com.example.ui.components.PreviewStage
import com.example.ui.components.TimelinePanel
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioOnPrimary
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.utils.formatTimecode
import com.example.viewmodel.EditorToolTab

@Composable
fun EditorScreen(
    project: VideoProject,
    selectedClipId: String?,
    playheadSec: Float,
    isPlaying: Boolean,
    zoomPxPerSec: Float,
    activeToolTab: EditorToolTab,
    canUndo: Boolean,
    canRedo: Boolean,
    onBack: () -> Unit,
    onRenameProject: (String) -> Unit,
    onCycleAspectRatio: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onAutoEdit: () -> Unit = {},
    onOpenExport: () -> Unit,
    onTogglePlay: () -> Unit,
    onRewind: () -> Unit,
    onStepFrame: (Boolean) -> Unit,
    onSeek: (Float) -> Unit,
    onPlaybackTimeSync: (Float, Boolean) -> Unit,
    onDisableHdOnError: (String) -> Unit,
    onToggleSnap: () -> Unit,
    onSetZoom: (Float) -> Unit,
    onSelectClip: (String?) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onReorderVideoClip: (String, Int) -> Unit,
    onToggleTrackMute: (String) -> Unit,
    onToggleTrackHidden: (String) -> Unit,
    onToggleTrackLock: (String) -> Unit,
    onSelectToolTab: (EditorToolTab) -> Unit,
    onImportVisual: () -> Unit,
    onImportAudio: () -> Unit,
    onAddDemoScene: (Boolean) -> Unit,
    onAppendAsset: (MediaAsset) -> Unit,
    onSplit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onAddText: (String, Boolean) -> Unit,
    onAddSticker: (String) -> Unit,
    isRecordingVoiceOver: Boolean,
    onToggleVoiceOverRecord: () -> Unit,
    onUpdateClip: (Boolean, (TimelineClip) -> TimelineClip) -> Unit,
    onSetClipSpeed: (Float) -> Unit,
    onSetClipDuration: (Float) -> Unit,
    onSetClipFitMode: (ClipFitMode) -> Unit,
    onToggleHdEnhance: () -> Unit,
    onAddKeyframe: () -> Unit,
    onClearKeyframes: () -> Unit,
    onUpdateBranding: ((BrandLogoSettings) -> BrandLogoSettings) -> Unit
) {
    BackHandler(onBack = onBack)
    var showRenameDialog by remember { mutableStateOf(false) }
    val selectedClip = remember(project.clips, selectedClipId) {
        project.clips.firstOrNull { it.id == selectedClipId }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
    ) {
        // Top studio header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .border(width = 0.5.dp, color = StudioBorder)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("editor_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Home", tint = StudioTextPrimary)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showRenameDialog = true }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${project.settings.aspectRatio.label} • ${project.settings.fps} FPS",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    color = StudioNeon
                )
            }
            IconButton(onClick = onUndo, enabled = canUndo) {
                Icon(
                    Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo",
                    tint = if (canUndo) StudioTextPrimary else StudioTextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onRedo, enabled = canRedo) {
                Icon(
                    Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = "Redo",
                    tint = if (canRedo) StudioTextPrimary else StudioTextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioSurface)
                    .border(1.dp, StudioNeon.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onAutoEdit)
                    .padding(horizontal = 8.dp)
                    .testTag("editor_auto_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = "Auto Edit", tint = StudioNeon, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Auto", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = StudioNeon, maxLines = 1, softWrap = false)
                }
            }
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.horizontalGradient(listOf(StudioNeon, StudioAccent)))
                    .clickable(onClick = onOpenExport)
                    .padding(horizontal = 10.dp)
                    .testTag("export_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.IosShare, contentDescription = "Export", tint = StudioOnPrimary, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Export", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = StudioOnPrimary, maxLines = 1, softWrap = false)
                }
            }
        }

        // Live Compositor Preview Stage (takes flexible upper height)
        PreviewStage(
            project = project,
            playheadSec = playheadSec,
            isPlaying = isPlaying,
            selectedClipId = selectedClipId,
            onSelectClip = { onSelectClip(it) },
            onPlaybackTimeSync = onPlaybackTimeSync,
            onDisableHdOnError = onDisableHdOnError,
            modifier = Modifier.weight(1f)
        )

        // Transport Controls Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .border(width = 0.5.dp, color = StudioBorder)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    text = formatTimecode(playheadSec, project.settings.fps),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = StudioNeon
                )
                Text(
                    text = "/ ${formatTimecode(project.totalDurationSec, project.settings.fps)}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    color = StudioTextMuted
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRewind) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Rewind", tint = StudioTextSecondary, modifier = Modifier.size(20.dp))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(StudioNeon)
                        .clickable(onClick = onTogglePlay)
                        .testTag("play_pause_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = StudioOnPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = { onStepFrame(true) }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Step forward", tint = StudioTextSecondary, modifier = Modifier.size(20.dp))
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onSplit) {
                    Icon(Icons.Rounded.ContentCut, contentDescription = "Split at playhead", tint = StudioTextPrimary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onToggleSnap) {
                    Icon(
                        Icons.Rounded.GridOn,
                        contentDescription = "Toggle snap",
                        tint = if (project.settings.snapEnabled) StudioNeon else StudioTextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = { onSetZoom(zoomPxPerSec - 16f) }) {
                    Icon(Icons.Rounded.ZoomOut, contentDescription = "Zoom out timeline", tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { onSetZoom(zoomPxPerSec + 16f) }) {
                    Icon(Icons.Rounded.ZoomIn, contentDescription = "Zoom in timeline", tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Scrollable Multi-Track Magnetic Timeline (CapCut-style center red playhead)
        TimelinePanel(
            project = project,
            playheadSec = playheadSec,
            isPlaying = isPlaying,
            selectedClipId = selectedClipId,
            zoomPxPerSec = zoomPxPerSec,
            onSeek = onSeek,
            onSelectClip = { onSelectClip(it) },
            onMoveClip = onMoveClip,
            onReorderVideoClip = onReorderVideoClip,
            onToggleMute = onToggleTrackMute,
            onToggleHidden = onToggleTrackHidden,
            onToggleLock = onToggleTrackLock
        )

        // Bottom Contextual Tool Dock
        InspectorDock(
            project = project,
            selectedClip = selectedClip,
            activeTab = activeToolTab,
            onSelectTab = onSelectToolTab,
            onImportVisual = onImportVisual,
            onImportAudio = onImportAudio,
            onAddDemoScene = onAddDemoScene,
            onAppendAsset = onAppendAsset,
            onSplit = onSplit,
            onDuplicate = onDuplicate,
            onDelete = onDelete,
            onAddText = onAddText,
            onAddSticker = onAddSticker,
            isRecordingVoiceOver = isRecordingVoiceOver,
            onToggleVoiceOverRecord = onToggleVoiceOverRecord,
            onUpdateClip = onUpdateClip,
            onSetClipSpeed = onSetClipSpeed,
            onSetClipDuration = onSetClipDuration,
            onSetClipFitMode = onSetClipFitMode,
            onToggleHdEnhance = onToggleHdEnhance,
            onAddKeyframe = onAddKeyframe,
            onClearKeyframes = onClearKeyframes,
            onUpdateBranding = onUpdateBranding
        )
    }

    if (showRenameDialog) {
        var draft by remember { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = StudioPanel,
            title = { Text("Project Settings", color = StudioTextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("Project name") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioNeon,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary
                        )
                    )
                    TextButton(onClick = onCycleAspectRatio) {
                        Text("Switch Aspect Ratio (${project.settings.aspectRatio.label})", color = StudioNeon)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameProject(draft)
                    showRenameDialog = false
                }) {
                    Text("Save", color = StudioNeon, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = StudioTextSecondary)
                }
            }
        )
    }
}
