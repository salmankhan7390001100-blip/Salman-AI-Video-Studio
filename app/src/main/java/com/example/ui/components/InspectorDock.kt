package com.example.ui.components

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.CropRotate
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BrandLogoSettings
import com.example.model.ClipFitMode
import com.example.model.ColorFilterPreset
import com.example.model.EffectPreset
import com.example.model.MaskShape
import com.example.model.MediaAsset
import com.example.model.TextAnimation
import com.example.model.TextFontOption
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.TransitionType
import com.example.model.VideoProject
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackAudioColor
import com.example.ui.theme.TrackTextColor
import com.example.utils.formatDurationShort
import com.example.viewmodel.EditorToolTab

@Composable
fun InspectorDock(
    project: VideoProject,
    selectedClip: TimelineClip?,
    activeTab: EditorToolTab,
    onSelectTab: (EditorToolTab) -> Unit,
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
    onUpdateBranding: ((BrandLogoSettings) -> BrandLogoSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(StudioPanel)
            .border(width = 1.dp, color = StudioBorder)
    ) {
        // Contextual drawer content (compact so video preview gets maximum space)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            when (activeTab) {
                EditorToolTab.MEDIA -> MediaInspector(
                    assets = project.mediaAssets,
                    isRecordingVoiceOver = isRecordingVoiceOver,
                    onImportVisual = onImportVisual,
                    onImportAudio = onImportAudio,
                    onToggleVoiceOverRecord = onToggleVoiceOverRecord,
                    onAddDemoScene = onAddDemoScene,
                    onAppendAsset = onAppendAsset
                )
                EditorToolTab.EDIT -> EditInspector(
                    clip = selectedClip,
                    onSplit = onSplit,
                    onDuplicate = onDuplicate,
                    onDelete = onDelete,
                    onUpdateClip = onUpdateClip,
                    onSetClipSpeed = onSetClipSpeed,
                    onSetClipDuration = onSetClipDuration,
                    onSetClipFitMode = onSetClipFitMode,
                    onToggleHdEnhance = onToggleHdEnhance
                )
                EditorToolTab.TEXT -> TextInspector(
                    clip = selectedClip,
                    onAddText = onAddText,
                    onAddSticker = onAddSticker,
                    onUpdateClip = onUpdateClip
                )
                EditorToolTab.FX -> FxInspector(
                    clip = selectedClip,
                    onUpdateClip = onUpdateClip
                )
                EditorToolTab.TRANSFORM -> TransformInspector(
                    clip = selectedClip,
                    onUpdateClip = onUpdateClip,
                    onSetClipFitMode = onSetClipFitMode,
                    onAddKeyframe = onAddKeyframe,
                    onClearKeyframes = onClearKeyframes
                )
                EditorToolTab.BRAND -> BrandInspector(
                    branding = project.branding,
                    onUpdateBranding = onUpdateBranding
                )
                EditorToolTab.AI -> Unit
            }
        }

        // Bottom tab bar — horizontally scrollable with clear non-wrapping labels and full safe insets
        val tabScrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .border(width = 1.dp, color = StudioBorder)
                .navigationBarsPadding()
                .horizontalScroll(tabScrollState)
                .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EditorToolTab.entries.forEach { tab ->
                val isSelected = activeTab == tab
                val icon = when (tab) {
                    EditorToolTab.MEDIA -> Icons.Rounded.VideoLibrary
                    EditorToolTab.EDIT -> Icons.Rounded.Tune
                    EditorToolTab.TEXT -> Icons.Rounded.TextFields
                    EditorToolTab.FX -> Icons.Rounded.AutoFixHigh
                    EditorToolTab.TRANSFORM -> Icons.Rounded.CropRotate
                    EditorToolTab.BRAND -> Icons.Rounded.BrandingWatermark
                    EditorToolTab.AI -> Icons.Rounded.AutoAwesome
                }
                val accent = if (tab == EditorToolTab.AI) StudioAccent else StudioNeon
                Column(
                    modifier = Modifier
                        .height(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 10.dp)
                        .testTag("tool_tab_${tab.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = if (isSelected) accent else StudioTextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = tab.label,
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) accent else StudioTextSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaInspector(
    assets: List<MediaAsset>,
    isRecordingVoiceOver: Boolean,
    onImportVisual: () -> Unit,
    onImportAudio: () -> Unit,
    onToggleVoiceOverRecord: () -> Unit,
    onAddDemoScene: (Boolean) -> Unit,
    onAppendAsset: (MediaAsset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            DockActionCard("Photo/Video", Icons.Rounded.AddPhotoAlternate, StudioNeon, onImportVisual, Modifier.weight(1f))
            DockActionCard("Sound", Icons.Rounded.AudioFile, TrackAudioColor, onImportAudio, Modifier.weight(1f))
            DockActionCard(
                if (isRecordingVoiceOver) "Stop VO" else "Voice Over",
                if (isRecordingVoiceOver) Icons.Rounded.Stop else Icons.Rounded.Mic,
                if (isRecordingVoiceOver) StudioError else StudioAccent,
                onToggleVoiceOverRecord,
                Modifier.weight(1f)
            )
        }
        Text("Quick Studio Scenes & Project Bin", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioChip("City Scene +", selected = false, onClick = { onAddDemoScene(false) })
            StudioChip("Studio Shot +", selected = false, onClick = { onAddDemoScene(true) })
            assets.forEach { asset ->
                StudioChip(
                    label = "${asset.name.take(14)} (${formatDurationShort(asset.durationSec)})",
                    selected = false,
                    onClick = { onAppendAsset(asset) },
                    accent = StudioAccent
                )
            }
        }
    }
}

@Composable
private fun EditInspector(
    clip: TimelineClip?,
    onSplit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onUpdateClip: (Boolean, (TimelineClip) -> TimelineClip) -> Unit,
    onSetClipSpeed: (Float) -> Unit,
    onSetClipDuration: (Float) -> Unit,
    onSetClipFitMode: (ClipFitMode) -> Unit,
    onToggleHdEnhance: () -> Unit
) {
    if (clip == null) {
        Text("Select a clip on the timeline to edit HD Enhance, speed, volume, fades, split, or duplicate.", color = StudioTextMuted, style = MaterialTheme.typography.bodyMedium)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DockActionCard("Split", Icons.Rounded.ContentCut, StudioNeon, onSplit, Modifier.weight(1f))
            DockActionCard("Duplicate", Icons.Rounded.ContentCopy, StudioAccent, onDuplicate, Modifier.weight(1f))
            DockActionCard("Delete", Icons.Rounded.Delete, StudioError, onDelete, Modifier.weight(1f))
        }
        if (clip.kind == TrackKind.VIDEO || clip.kind == TrackKind.OVERLAY) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (clip.hdEnhanced) StudioNeon.copy(alpha = 0.22f) else StudioSurface)
                        .border(
                            width = if (clip.hdEnhanced) 1.5.dp else 1.dp,
                            color = if (clip.hdEnhanced) StudioNeon else StudioBorder,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable(onClick = onToggleHdEnhance)
                        .padding(horizontal = 12.dp)
                        .testTag("enhance_hd_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = "Enhance HD",
                            tint = if (clip.hdEnhanced) StudioNeon else StudioTextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (clip.hdEnhanced) "HD ON" else "Enhance HD",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (clip.hdEnhanced) StudioNeon else StudioTextPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                ClipFitMode.entries.forEach { mode ->
                    StudioChip(
                        label = mode.label,
                        selected = clip.fitMode == mode,
                        onClick = { onSetClipFitMode(mode) }
                    )
                }
            }
        }
        if (clip.kind == TrackKind.VIDEO || clip.kind == TrackKind.AUDIO) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                StudioChip(
                    label = if (clip.muted) "Muted" else "Sound ON",
                    selected = !clip.muted,
                    onClick = { onUpdateClip(true) { it.copy(muted = !it.muted) } },
                    accent = TrackAudioColor
                )
                Icon(
                    imageVector = if (clip.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = if (clip.muted) StudioTextMuted else TrackAudioColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (clip.kind == TrackKind.VIDEO) "Original clip audio" else "Added track audio",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextMuted
                )
            }
            StudioSliderRow(
                label = if (clip.kind == TrackKind.VIDEO) "Original Vol" else "Volume",
                value = clip.volume,
                valueRange = 0f..1.5f,
                valueText = "${(clip.volume * 100).toInt()}%",
                onValueChange = { v -> onUpdateClip(false) { it.copy(volume = v, muted = v <= 0.01f) } }
            )
            StudioSliderRow(
                label = "Fade In",
                value = clip.fadeIn,
                valueRange = 0f..4f,
                valueText = "${"%.1f".format(clip.fadeIn)}s",
                onValueChange = { v -> onUpdateClip(false) { it.copy(fadeIn = v) } }
            )
            StudioSliderRow(
                label = "Fade Out",
                value = clip.fadeOut,
                valueRange = 0f..4f,
                valueText = "${"%.1f".format(clip.fadeOut)}s",
                onValueChange = { v -> onUpdateClip(false) { it.copy(fadeOut = v) } }
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Speed:", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
            listOf(0.5f, 1.0f, 1.5f, 2.0f).forEach { spd ->
                StudioChip(
                    label = if (spd == 1.0f) "1x" else "${spd}x",
                    selected = kotlin.math.abs(clip.speed - spd) < 0.05f,
                    onClick = { onSetClipSpeed(spd) },
                    accent = StudioNeon
                )
            }
        }
        StudioSliderRow(
            label = "Speed",
            value = clip.speed,
            valueRange = 0.5f..2.0f,
            valueText = "${"%.2f".format(clip.speed)}x",
            onValueChange = onSetClipSpeed
        )
        StudioSliderRow(
            label = "Duration",
            value = clip.duration,
            valueRange = 0.5f..60f,
            valueText = "${"%.1f".format(clip.duration)}s",
            onValueChange = onSetClipDuration
        )
    }
}

@Composable
private fun TextInspector(
    clip: TimelineClip?,
    onAddText: (String, Boolean) -> Unit,
    onAddSticker: (String) -> Unit,
    onUpdateClip: (Boolean, (TimelineClip) -> TimelineClip) -> Unit
) {
    val quickStickers = listOf("🔥", "✨", "❤️", "😂", "🎬", "⭐", "👍", "🎉", "🌙", "🎵", "💯", "😍")
    val colorSwatches = listOf(
        0xFFFFFFFFL to "White",
        0xFFFACC15L to "Yellow",
        0xFF38BDF8L to "Cyan",
        0xFFA855F7L to "Purple",
        0xFFEC4899L to "Pink",
        0xFF22C55EL to "Green",
        0xFFEF4444L to "Red",
        0xFF000000L to "Black"
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DockActionCard("+ English Title", Icons.Rounded.Add, TrackTextColor, { onAddText("SALMAN AI STUDIO", false) }, Modifier.weight(1f))
            DockActionCard("+ اردو کیپشن", Icons.Rounded.TextFields, StudioNeon, { onAddText("نئی ویڈیو کے لیے بہترین کیپشن", true) }, Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Stickers:", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
            quickStickers.forEach { emoji ->
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioSurface)
                        .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
                        .clickable { onAddSticker(emoji) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(emoji, fontSize = 20.sp)
                }
            }
        }
        val textCfg = clip?.takeIf { it.kind == TrackKind.TEXT }?.text
        if (textCfg != null) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Color:", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
                colorSwatches.forEach { (hex, label) ->
                    val selected = textCfg.colorHex == hex
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) StudioNeon else StudioBorder,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable { onUpdateClip(true) { it.copy(text = textCfg.copy(colorHex = hex)) } },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(hex))
                                .border(0.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        )
                    }
                }
            }
            OutlinedTextField(
                value = textCfg.content,
                onValueChange = { newText ->
                    onUpdateClip(false) { it.copy(text = textCfg.copy(content = newText)) }
                },
                label = { Text("Caption text") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = StudioNeon,
                    unfocusedBorderColor = StudioBorder,
                    focusedTextColor = StudioTextPrimary,
                    unfocusedTextColor = StudioTextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextFontOption.entries.forEach { font ->
                    StudioChip(
                        label = font.label,
                        selected = textCfg.font == font,
                        onClick = { onUpdateClip(true) { it.copy(text = textCfg.copy(font = font)) } },
                        accent = TrackTextColor
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StudioChip(
                    label = if (textCfg.rtl) "RTL: ON" else "RTL: OFF",
                    selected = textCfg.rtl,
                    onClick = { onUpdateClip(true) { it.copy(text = textCfg.copy(rtl = !textCfg.rtl)) } }
                )
                TextAnimation.entries.forEach { anim ->
                    StudioChip(
                        label = anim.label,
                        selected = textCfg.animation == anim,
                        onClick = { onUpdateClip(true) { it.copy(text = textCfg.copy(animation = anim)) } }
                    )
                }
            }
            StudioSliderRow(
                label = "Size",
                value = textCfg.fontSizeSp,
                valueRange = 14f..40f,
                valueText = "${textCfg.fontSizeSp.toInt()}sp",
                onValueChange = { sz -> onUpdateClip(false) { it.copy(text = textCfg.copy(fontSizeSp = sz)) } }
            )
            StudioSliderRow(
                label = "Vertical Position",
                value = textCfg.yOffset,
                valueRange = -0.4f..0.4f,
                valueText = "${(textCfg.yOffset * 100).toInt()}%",
                onValueChange = { y -> onUpdateClip(false) { it.copy(text = textCfg.copy(yOffset = y)) } }
            )
        }
    }
}

@Composable
private fun FxInspector(
    clip: TimelineClip?,
    onUpdateClip: (Boolean, (TimelineClip) -> TimelineClip) -> Unit
) {
    if (clip == null) {
        Text("Select a video or image clip to apply effects, color filters, and transitions.", color = StudioTextMuted)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Effects", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EffectPreset.entries.forEach { eff ->
                StudioChip(
                    label = eff.label,
                    selected = clip.effect == eff,
                    onClick = { onUpdateClip(true) { it.copy(effect = eff) } }
                )
            }
        }
        Text("Color Filter", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ColorFilterPreset.entries.forEach { flt ->
                StudioChip(
                    label = flt.label,
                    selected = clip.colorFilter == flt,
                    onClick = { onUpdateClip(true) { it.copy(colorFilter = flt) } },
                    accent = StudioAccent
                )
            }
        }
        Text("Transition In", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TransitionType.entries.forEach { tr ->
                StudioChip(
                    label = tr.label,
                    selected = clip.transitionIn == tr,
                    onClick = { onUpdateClip(true) { it.copy(transitionIn = tr) } },
                    accent = TrackTextColor
                )
            }
        }
        StudioSliderRow("Brightness", clip.adjustments.brightness, -0.6f..0.6f, { v ->
            onUpdateClip(false) { it.copy(adjustments = it.adjustments.copy(brightness = v)) }
        }, "${(clip.adjustments.brightness * 100).toInt()}%")
        StudioSliderRow("Contrast", clip.adjustments.contrast, 0.5f..1.8f, { v ->
            onUpdateClip(false) { it.copy(adjustments = it.adjustments.copy(contrast = v)) }
        }, "${(clip.adjustments.contrast * 100).toInt()}%")
        StudioSliderRow("Saturation", clip.adjustments.saturation, 0f..2f, { v ->
            onUpdateClip(false) { it.copy(adjustments = it.adjustments.copy(saturation = v)) }
        }, "${(clip.adjustments.saturation * 100).toInt()}%")
        StudioSliderRow("Opacity", clip.adjustments.opacity, 0.1f..1f, { v ->
            onUpdateClip(false) { it.copy(adjustments = it.adjustments.copy(opacity = v)) }
        }, "${(clip.adjustments.opacity * 100).toInt()}%")
    }
}

@Composable
private fun TransformInspector(
    clip: TimelineClip?,
    onUpdateClip: (Boolean, (TimelineClip) -> TimelineClip) -> Unit,
    onSetClipFitMode: (ClipFitMode) -> Unit,
    onAddKeyframe: () -> Unit,
    onClearKeyframes: () -> Unit
) {
    if (clip == null) {
        Text("Select a clip to adjust transform, mask shape, chroma key, or keyframes.", color = StudioTextMuted)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DockActionCard("Add Keyframe", Icons.Rounded.Diamond, StudioNeon, onAddKeyframe, Modifier.weight(1f))
            DockActionCard("Flip H", Icons.Rounded.Flip, StudioAccent, {
                onUpdateClip(true) { it.copy(transform = it.transform.copy(flipH = !it.transform.flipH)) }
            }, Modifier.weight(1f))
            DockActionCard("Clear KFs", Icons.Rounded.Delete, StudioError, onClearKeyframes, Modifier.weight(1f))
        }
        if (clip.kind == TrackKind.VIDEO || clip.kind == TrackKind.OVERLAY) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clip Fit / Fill", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
                ClipFitMode.entries.forEach { mode ->
                    StudioChip(
                        label = mode.label,
                        selected = clip.fitMode == mode,
                        onClick = { onSetClipFitMode(mode) }
                    )
                }
            }
        }
        Text("Mask Shape", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MaskShape.entries.forEach { shape ->
                StudioChip(
                    label = shape.label,
                    selected = clip.mask.shape == shape,
                    onClick = { onUpdateClip(true) { it.copy(mask = it.mask.copy(shape = shape)) } }
                )
            }
        }
        StudioSliderRow("Scale", clip.transform.scale, 0.4f..2.2f, { v ->
            onUpdateClip(false) { it.copy(transform = it.transform.copy(scale = v)) }
        }, "${"%.2f".format(clip.transform.scale)}x")
        StudioSliderRow("Rotation", clip.transform.rotation, -180f..180f, { v ->
            onUpdateClip(false) { it.copy(transform = it.transform.copy(rotation = v)) }
        }, "${clip.transform.rotation.toInt()}°")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Chroma Key Backdrop", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
            Switch(
                checked = clip.chromaKey.enabled,
                onCheckedChange = { en -> onUpdateClip(true) { it.copy(chromaKey = it.chromaKey.copy(enabled = en)) } },
                colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon)
            )
        }
    }
}

@Composable
private fun BrandInspector(
    branding: BrandLogoSettings,
    onUpdateBranding: ((BrandLogoSettings) -> BrandLogoSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Show Watermark Badge", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
            Switch(
                checked = branding.enabled,
                onCheckedChange = { en -> onUpdateBranding { it.copy(enabled = en) } },
                colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon)
            )
        }
        OutlinedTextField(
            value = branding.label,
            onValueChange = { lbl -> onUpdateBranding { it.copy(label = lbl.take(8)) } },
            label = { Text("Badge Label (e.g. STV)") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = StudioNeon,
                unfocusedBorderColor = StudioBorder,
                focusedTextColor = StudioTextPrimary,
                unfocusedTextColor = StudioTextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
        StudioSliderRow("Scale", branding.scale, 0.6f..1.6f, { s -> onUpdateBranding { it.copy(scale = s) } }, "${"%.1f".format(branding.scale)}x")
        StudioSliderRow("Opacity", branding.opacity, 0.2f..1f, { o -> onUpdateBranding { it.copy(opacity = o) } }, "${(branding.opacity * 100).toInt()}%")
        StudioSliderRow("Horizontal", branding.x, -0.42f..0.42f, { x -> onUpdateBranding { it.copy(x = x) } }, "${(branding.x * 100).toInt()}%")
        StudioSliderRow("Vertical", branding.y, -0.42f..0.42f, { y -> onUpdateBranding { it.copy(y = y) } }, "${(branding.y * 100).toInt()}%")
    }
}

@Composable
private fun DockActionCard(
    label: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(StudioSurface)
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = StudioTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
