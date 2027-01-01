package com.example.ui.components

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.export.VideoExporter
import com.example.model.ExportBitrate
import com.example.model.ExportResolution
import com.example.model.VideoProject
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSuccess
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackAudioColor
import com.example.ui.theme.TrackTextColor
import com.example.utils.formatDurationShort
import com.example.utils.formatFileSize
import com.example.viewmodel.ExportState
import java.io.File
import kotlin.math.roundToInt

private const val PREFS_EXPORT = "export_prefs"
private const val KEY_RES = "resolution"
private const val KEY_FPS = "fps"
private const val KEY_BITRATE = "bitrate"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    project: VideoProject,
    exportState: ExportState,
    onDismiss: () -> Unit,
    onCancelExport: () -> Unit = {},
    onSaveToGallery: () -> Unit = {},
    onExportMp4: (ExportResolution, Int, Boolean, Int) -> Unit,
    onExportPng: (Boolean) -> Unit,
    onExportSrt: () -> Unit,
    onExportJson: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(PREFS_EXPORT, Context.MODE_PRIVATE) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var resolution by remember {
        val saved = prefs.getString(KEY_RES, ExportResolution.HD_720.name)
        val parsed = ExportResolution.entries.firstOrNull { it.name == saved } ?: ExportResolution.HD_720
        mutableStateOf(parsed)
    }
    var fps by remember {
        val saved = prefs.getInt(KEY_FPS, 30)
        mutableIntStateOf(if (saved in listOf(24, 30, 60)) saved else 30)
    }
    var bitrate by remember {
        val saved = prefs.getString(KEY_BITRATE, ExportBitrate.RECOMMENDED.name)
        val parsed = ExportBitrate.entries.firstOrNull { it.name == saved } ?: ExportBitrate.RECOMMENDED
        mutableStateOf(parsed)
    }
    var watermark by remember { mutableStateOf(project.branding.showWatermarkInExport) }

    val persistQuality: (ExportResolution, Int, ExportBitrate) -> Unit = { r, f, b ->
        prefs.edit()
            .putString(KEY_RES, r.name)
            .putInt(KEY_FPS, f)
            .putString(KEY_BITRATE, b.name)
            .apply()
    }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Export Video", style = MaterialTheme.typography.headlineMedium, color = StudioTextPrimary)
                    Text(
                        "${project.name} • ${project.settings.aspectRatio.label} • ${formatDurationShort(project.totalDurationSec)} • $fps FPS",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close export", tint = StudioTextSecondary)
                }
            }

            when (exportState) {
                is ExportState.Working -> {
                    val pct = (exportState.progress.coerceIn(0f, 1f) * 100f).roundToInt()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                            .padding(vertical = 20.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(168.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            // Thumbnail inside ring
                            val thumbModifier = Modifier
                                .size(134.dp)
                                .clip(CircleShape)
                                .background(StudioSurfaceElevated)
                            when {
                                !exportState.thumbUriString.isNullOrBlank() -> {
                                    AsyncImage(
                                        model = Uri.parse(exportState.thumbUriString),
                                        contentDescription = "Exporting thumbnail",
                                        contentScale = ContentScale.Crop,
                                        modifier = thumbModifier
                                    )
                                }
                                !exportState.thumbDrawableRes.isNullOrBlank() -> {
                                    val resId = remember(exportState.thumbDrawableRes) {
                                        context.resources.getIdentifier(exportState.thumbDrawableRes, "drawable", context.packageName)
                                    }
                                    if (resId != 0) {
                                        Image(
                                            painter = painterResource(resId),
                                            contentDescription = "Exporting thumbnail",
                                            contentScale = ContentScale.Crop,
                                            modifier = thumbModifier
                                        )
                                    } else {
                                        Box(thumbModifier)
                                    }
                                }
                                else -> Box(thumbModifier)
                            }
                            // Dark scrim so center percentage is always sharp & legible
                            Box(
                                modifier = Modifier
                                    .size(134.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.48f))
                            )
                            // Circular progress ring
                            Canvas(modifier = Modifier.size(162.dp)) {
                                val stroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                                drawArc(
                                    color = StudioBorder,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = stroke
                                )
                                drawArc(
                                    color = StudioNeon,
                                    startAngle = -90f,
                                    sweepAngle = (exportState.progress.coerceIn(0f, 1f) * 360f),
                                    useCenter = false,
                                    style = stroke
                                )
                            }
                            Text(
                                text = "$pct%",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.testTag("export_progress_percent")
                            )
                        }

                        Text(
                            text = exportState.status,
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Elapsed: ${formatDurationShort(exportState.elapsedSec.toFloat())}",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = StudioTextSecondary
                            )
                            Text(
                                text = if (exportState.etaText.isNotBlank()) "Left: ${exportState.etaText}" else "Estimating...",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = StudioNeon
                            )
                        }
                        Text(
                            text = "You can close this sheet — export continues in the background.",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioTextSecondary
                        )
                        OutlinedButton(
                            onClick = onCancelExport,
                            border = BorderStroke(1.dp, StudioError),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("export_cancel_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = StudioError, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel Export", color = StudioError, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                is ExportState.Done -> {
                    val isVideo = exportState.mimeType.startsWith("video/")
                    val sizeText = formatFileSize(if (exportState.fileSizeBytes > 0L) exportState.fileSizeBytes else exportState.file.length())
                    val durText = if (exportState.durationSec > 0f) formatDurationShort(exportState.durationSec) else formatDurationShort(project.totalDurationSec)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioSuccess, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StudioSuccess)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (exportState.savedToGallery) "Export Ready • Saved" else "Export Complete",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StudioTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (isVideo) "$sizeText • $durText • ${exportState.label}" else exportState.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                        }

                        if (isVideo && exportState.file.exists()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(project.settings.aspectRatio.ratio.coerceIn(0.6f, 1.85f))
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(StudioBg)
                                    .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                            ) {
                                SurfaceSafeVideoPlayer(
                                    file = exportState.file,
                                    isLooping = true,
                                    autoPlay = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (isVideo) {
                                NeonActionButton(
                                    text = "Play",
                                    icon = Icons.Rounded.PlayArrow,
                                    onClick = {
                                        VideoExporter.openExportedMedia(
                                            context = context,
                                            galleryUri = exportState.galleryUri,
                                            file = exportState.file,
                                            mimeType = exportState.mimeType
                                        )
                                    },
                                    modifier = Modifier.weight(1f).testTag("export_play_button")
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    VideoExporter.shareFile(
                                        context = context,
                                        file = exportState.file,
                                        mimeType = exportState.mimeType,
                                        chooserTitle = "Share ${project.name}",
                                        galleryUri = exportState.galleryUri
                                    )
                                },
                                border = BorderStroke(1.dp, StudioNeon),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(48.dp).testTag("export_share_button")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share", color = StudioNeon, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onSaveToGallery,
                                border = BorderStroke(1.dp, StudioSuccess),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(48.dp).testTag("export_save_button")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = StudioSuccess, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save", color = StudioSuccess, maxLines = 1)
                            }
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

            if (exportState !is ExportState.Working) {
                // Resolution selector (480p, 720p, 1080p, 2K, 4K)
                Text("Resolution", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    ExportResolution.entries.forEach { res ->
                        StudioChip(
                            label = res.label,
                            selected = resolution == res,
                            onClick = {
                                resolution = res
                                persistQuality(res, fps, bitrate)
                            }
                        )
                    }
                }

                // Frame rate selector (24, 30, 60 fps)
                Text("Frame Rate", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(24, 30, 60).forEach { f ->
                        StudioChip(
                            label = "$f fps",
                            selected = fps == f,
                            onClick = {
                                fps = f
                                persistQuality(resolution, f, bitrate)
                            }
                        )
                    }
                }

                // Bitrate selector (Low / Recommended / High) with estimated MB
                Text("Code Rate (Estimated Size)", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ExportBitrate.entries.forEach { br ->
                        val estMb = br.estimatedSizeMb(project.totalDurationSec, resolution, fps)
                        val selected = bitrate == br
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) StudioNeon.copy(alpha = 0.16f) else StudioSurface)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) StudioNeon else StudioBorder,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    bitrate = br
                                    persistQuality(resolution, fps, br)
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = br.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) StudioNeon else StudioTextPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = "~${"%.1f".format(estMb)} MB",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = StudioTextSecondary
                            )
                        }
                    }
                }

                if (project.clips.any { it.hdEnhanced }) {
                    Text(
                        text = "HD Enhance active • Exports at least 1080p high bitrate",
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

                val selectedBitrateBps = bitrate.bitrateFor(resolution, fps)
                val selectedEstMb = bitrate.estimatedSizeMb(project.totalDurationSec, resolution, fps)
                NeonActionButton(
                    text = "Export ${resolution.label} • ${fps}fps (~${"%.1f".format(selectedEstMb)} MB)",
                    icon = Icons.Rounded.Movie,
                    onClick = { onExportMp4(resolution, fps, watermark, selectedBitrateBps) },
                    modifier = Modifier.fillMaxWidth().testTag("start_export_mp4_button")
                )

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
