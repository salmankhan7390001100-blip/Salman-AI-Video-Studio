package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.OpenInNew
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
import com.example.ui.theme.JetBrainsMonoFontFamily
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
import kotlin.math.roundToInt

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
    // Default fast export: 720p HD @ 30 FPS hardware accelerated
    var resolution by remember { mutableStateOf(ExportResolution.HD_720) }
    val fps = 30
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
                    Text("Export Video", style = MaterialTheme.typography.headlineMedium, color = StudioTextPrimary)
                    Text(
                        "${project.name} • ${project.settings.aspectRatio.label} • ${formatDurationShort(project.totalDurationSec)} • 30 FPS",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close export", tint = StudioTextSecondary)
                }
            }

            // Resolution (720p default / 1080p optional) + watermark toggle
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                ExportResolution.entries.forEach { res ->
                    StudioChip(
                        label = res.label,
                        selected = resolution == res,
                        onClick = { resolution = res }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text("30 FPS", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.labelMedium, color = StudioAccent)
            }
            if (project.clips.any { it.hdEnhanced }) {
                Text(
                    text = "HD Enhance active • Auto-exporting at 1080p high bitrate (10 Mbps)",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioNeon
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text("Include Watermark (${project.branding.label})", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                    Text("Saves directly to Gallery → Movies/SalmanAI", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                }
                Switch(
                    checked = watermark,
                    onCheckedChange = { watermark = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon)
                )
            }

            // Real-time progress / Done / Error panel
            when (exportState) {
                is ExportState.Working -> {
                    val pct = (exportState.progress.coerceIn(0f, 1f) * 100f).roundToInt()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(exportState.status, style = MaterialTheme.typography.titleSmall, color = StudioNeon)
                            Text(
                                text = if (exportState.etaText.isNotBlank()) "$pct% • ${exportState.etaText}" else "$pct%",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = StudioTextPrimary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { exportState.progress.coerceIn(0f, 1f) },
                            color = StudioNeon,
                            trackColor = StudioBorder,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                is ExportState.Done -> {
                    val canOpen = exportState.mimeType.startsWith("video/") || exportState.mimeType.startsWith("image/")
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
                            Column {
                                Text(
                                    text = if (exportState.savedToGallery) "Saved to Gallery" else "Export Complete",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StudioTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = exportState.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (canOpen) {
                                NeonActionButton(
                                    text = "Open",
                                    icon = Icons.Rounded.OpenInNew,
                                    onClick = {
                                        VideoExporter.openExportedMedia(
                                            context = context,
                                            galleryUri = exportState.galleryUri,
                                            file = exportState.file,
                                            mimeType = exportState.mimeType
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            NeonActionButton(
                                text = "Share",
                                icon = Icons.Rounded.Share,
                                onClick = {
                                    VideoExporter.shareFile(
                                        context = context,
                                        file = exportState.file,
                                        mimeType = exportState.mimeType,
                                        chooserTitle = "Share ${project.name}",
                                        galleryUri = exportState.galleryUri
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                is ExportState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioError.copy(alpha = 0.14f))
                            .border(1.dp, StudioError, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Export Error", style = MaterialTheme.typography.titleSmall, color = StudioError, fontWeight = FontWeight.Bold)
                        }
                        Text(exportState.message, style = MaterialTheme.typography.bodySmall, color = StudioTextPrimary)
                    }
                }

                ExportState.Idle -> Unit
            }

            // Primary fast hardware MP4 export CTA
            NeonActionButton(
                text = if (exportState is ExportState.Working) "Exporting..." else "Export to Gallery (${resolution.label})",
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
