package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.export.VideoExporter
import com.example.model.ExportResolution
import com.example.model.VideoProject
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSuccess
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackAudioColor
import com.example.ui.theme.TrackTextColor
import com.example.utils.formatDurationShort
import com.example.viewmodel.ExportState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    project: VideoProject,
    exportState: ExportState,
    onDismiss: () -> Unit,
    onExportMp4: (ExportResolution, Int, Boolean) -> Unit,
    onExportPng: (Boolean) -> Unit,
    onExportSrt: () -> Unit,
    onExportJson: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var resolution by remember { mutableStateOf(ExportResolution.HD_720) }
    var fps by remember { mutableIntStateOf(24) }
    var watermark by remember { mutableStateOf(project.branding.showWatermarkInExport) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioPanel,
        contentColor = StudioTextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Export Studio", style = MaterialTheme.typography.headlineMedium, color = StudioTextPrimary)
                    Text(
                        "${project.name} • ${project.settings.aspectRatio.label} • ${formatDurationShort(project.totalDurationSec)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close export", tint = StudioTextSecondary)
                }
            }

            // Resolution & FPS selectors
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportResolution.entries.forEach { res ->
                    StudioChip(
                        label = res.label,
                        selected = resolution == res,
                        onClick = { resolution = res }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(24, 30).forEach { targetFps ->
                    StudioChip(
                        label = "$targetFps FPS",
                        selected = fps == targetFps,
                        onClick = { fps = targetFps },
                        accent = StudioAccent
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("STV Logo", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = watermark,
                        onCheckedChange = { watermark = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon)
                    )
                }
            }

            // Status panel
            when (exportState) {
                is ExportState.Working -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(exportState.status, style = MaterialTheme.typography.titleSmall, color = StudioNeon)
                        LinearProgressIndicator(
                            progress = { exportState.progress.coerceIn(0f, 1f) },
                            color = StudioNeon,
                            trackColor = StudioBorder,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                is ExportState.Done -> {
                    var galleryMessage by remember(exportState.file.absolutePath) { mutableStateOf<String?>(null) }
                    val canSaveToGallery = exportState.mimeType.startsWith("video/") || exportState.mimeType.startsWith("image/")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioSuccess.copy(alpha = 0.14f))
                            .border(1.dp, StudioSuccess, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StudioSuccess)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(exportState.label, style = MaterialTheme.typography.titleSmall, color = StudioTextPrimary)
                        }
                        if (galleryMessage != null) {
                            Text(galleryMessage!!, style = MaterialTheme.typography.bodySmall, color = StudioNeon)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (canSaveToGallery) {
                                NeonActionButton(
                                    text = "Save Gallery",
                                    icon = Icons.Rounded.Image,
                                    onClick = {
                                        val saved = VideoExporter.saveToGallery(
                                            context,
                                            exportState.file,
                                            exportState.mimeType,
                                            exportState.file.name
                                        )
                                        galleryMessage = if (saved) "Saved to Gallery/SalmanAIStudio" else "Use Share button to save file"
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            NeonActionButton(
                                text = "Share",
                                icon = Icons.Rounded.Share,
                                onClick = {
                                    VideoExporter.shareFile(context, exportState.file, exportState.mimeType, "Share ${project.name}")
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                is ExportState.Error -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioError.copy(alpha = 0.14f))
                            .border(1.dp, StudioError, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(exportState.message, style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                    }
                }
                ExportState.Idle -> Unit
            }

            // Primary MP4 Render CTA
            NeonActionButton(
                text = "Render H.264 Video (.MP4)",
                icon = Icons.Rounded.Movie,
                onClick = { onExportMp4(resolution, fps, watermark) },
                enabled = exportState !is ExportState.Working,
                modifier = Modifier.fillMaxWidth()
            )

            // Secondary export formats
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                ExportFormatTile("Frame PNG", Icons.Rounded.Image, StudioAccent, Modifier.weight(1f)) {
                    onExportPng(watermark)
                }
                ExportFormatTile("Subtitles .SRT", Icons.Rounded.Subtitles, TrackTextColor, Modifier.weight(1f)) {
                    onExportSrt()
                }
                ExportFormatTile("Project JSON", Icons.Rounded.DataObject, TrackAudioColor, Modifier.weight(1f)) {
                    onExportJson()
                }
            }
        }
    }
}

@Composable
private fun ExportFormatTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(70.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(StudioSurface)
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = accent, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = StudioTextPrimary, maxLines = 1)
    }
}
