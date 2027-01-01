package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.AspectRatioPreset
import com.example.model.VideoProject
import com.example.ui.components.NeonActionButton
import com.example.ui.components.SalmanLogoMark
import com.example.ui.components.StudioChip
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBg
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
import com.example.viewmodel.AiToolTab

@Composable
fun HomeScreen(
    projects: List<VideoProject>,
    onOpenProject: (VideoProject) -> Unit,
    onCreateProject: (String, AspectRatioPreset) -> Unit,
    onLoadDemo: () -> Unit,
    onImportQuickMedia: () -> Unit,
    onOpenAiTool: (AiToolTab) -> Unit,
    onOpenAiChat: () -> Unit,
    onOpenAiImage: () -> Unit,
    onOpenAiVideo: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onDuplicateProject: (VideoProject) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    var showNewDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Top header bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SalmanLogoMark(size = 40.dp, cornerRadius = 11.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Salman AI Video Studio",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "AI ویڈیو، آواز اور ایڈیٹر",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = StudioNeon
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "AI API Settings",
                            tint = StudioTextSecondary
                        )
                    }
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenAiTool(AiToolTab.AUTO_EDIT) }
                            .testTag("home_ai_hub_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI Studio", tint = StudioNeon, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "AI Hub",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                color = StudioTextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Hero Studio Banner
        item {
            val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_studio_hero_1798193457587) else null
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, StudioNeon.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                AsyncImage(
                    model = R.drawable.img_studio_hero_1798193457587,
                    contentDescription = "Salman AI Video Studio Banner",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xF00F0F1A),
                                    Color(0xCC0F0F1A),
                                    Color(0x407C3AED)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Edit. Caption.\nCreate with AI.",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 26.sp,
                        lineHeight = 30.sp,
                        color = StudioTextPrimary
                    )
                    Text(
                        text = "Multi-track timeline, Urdu RTL subtitles,\neffects, H.264 MP4 export & Gemini tools.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeonActionButton(
                            text = "New Project",
                            icon = Icons.Rounded.Add,
                            onClick = { showNewDialog = true },
                            modifier = Modifier.testTag("new_project_button")
                        )
                        Surface(
                            color = Color(0xCC18182A),
                            shape = RoundedCornerShape(14.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onImportQuickMedia)
                                .testTag("import_media_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import", style = MaterialTheme.typography.labelLarge, color = StudioTextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // AI Studio Quick Launchers
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("AI Video Tools", style = MaterialTheme.typography.titleLarge, color = StudioTextPrimary)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        AiToolCard(
                            title = "AI Chat • چیٹ",
                            subtitle = "Urdu, Roman & English AI",
                            icon = Icons.Rounded.ChatBubbleOutline,
                            accent = StudioNeon,
                            onClick = onOpenAiChat
                        )
                    }
                    item {
                        AiToolCard(
                            title = "AI Image • تصویر",
                            subtitle = "3D Cartoon, Logo, Poster",
                            icon = Icons.Rounded.Image,
                            accent = StudioAccent,
                            onClick = onOpenAiImage
                        )
                    }
                    item {
                        AiToolCard(
                            title = "AI Video • ویڈیو",
                            subtitle = "Fast 720P + Voice & Script",
                            icon = Icons.Rounded.MovieCreation,
                            accent = StudioNeon,
                            onClick = onOpenAiVideo
                        )
                    }
                    item {
                        AiToolCard(
                            title = "API Keys",
                            subtitle = "Gemini & Cloudflare setup",
                            icon = Icons.Rounded.Settings,
                            accent = TrackAudioColor,
                            onClick = onOpenSettings
                        )
                    }
                    item {
                        AiToolCard(
                            title = "AI Auto Edit",
                            subtitle = "Smart cuts, FX & pacing",
                            icon = Icons.Rounded.AutoFixHigh,
                            accent = StudioNeon,
                            onClick = { onOpenAiTool(AiToolTab.AUTO_EDIT) }
                        )
                    }
                    item {
                        AiToolCard(
                            title = "Script to Video",
                            subtitle = "Scenes & narration plan",
                            icon = Icons.Rounded.MovieCreation,
                            accent = StudioAccent,
                            onClick = { onOpenAiTool(AiToolTab.SCRIPT_TO_VIDEO) }
                        )
                    }
                    item {
                        AiToolCard(
                            title = "UR / EN Captions",
                            subtitle = "RTL Urdu & SRT export",
                            icon = Icons.Rounded.Subtitles,
                            accent = TrackTextColor,
                            onClick = { onOpenAiTool(AiToolTab.CAPTIONS) }
                        )
                    }
                }
            }
        }

        // Recent Projects Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent Projects (${projects.size})", style = MaterialTheme.typography.titleLarge, color = StudioTextPrimary)
                TextButton(onClick = onLoadDemo) {
                    Text("+ Demo Reel", color = StudioNeon, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        if (projects.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.MovieCreation, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(40.dp))
                    Text("No projects yet", style = MaterialTheme.typography.titleMedium, color = StudioTextPrimary)
                    Text("Create a fresh canvas or load the showcase reel to explore every studio feature.", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                    Spacer(modifier = Modifier.height(4.dp))
                    NeonActionButton("Load Showcase Reel", Icons.Rounded.PlayArrow, onLoadDemo)
                }
            }
        } else {
            items(projects, key = { it.id }) { project ->
                ProjectCard(
                    project = project,
                    onOpen = { onOpenProject(project) },
                    onDuplicate = { onDuplicateProject(project) },
                    onDelete = { onDeleteProject(project.id) }
                )
            }
        }
    }

    if (showNewDialog) {
        NewProjectDialog(
            onDismiss = { showNewDialog = false },
            onCreate = { name, ratio ->
                showNewDialog = false
                onCreateProject(name, ratio)
            }
        )
    }
}

@Composable
private fun AiToolCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(158.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(StudioPanel)
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = title, tint = accent, modifier = Modifier.size(20.dp))
        }
        Text(text = title, style = MaterialTheme.typography.titleSmall, color = StudioTextPrimary, maxLines = 1)
        Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ProjectCard(
    project: VideoProject,
    onOpen: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    val importedImageUri = remember(project.mediaAssets) {
        project.mediaAssets.firstOrNull {
            it.kind == com.example.model.MediaKind.IMAGE && it.uriString.isNotBlank()
        }?.uriString
    }
    val thumbRes = if (project.mediaAssets.any { it.drawableResName == "img_demo_scene_city_1798193459255" }) {
        R.drawable.img_demo_scene_city_1798193459255
    } else R.drawable.img_demo_scene_studio_1798193459375

    val previewPainter = if (LocalInspectionMode.current) painterResource(thumbRes) else null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StudioPanel)
            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(84.dp)
                .height(58.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(StudioSurface)
        ) {
            AsyncImage(
                model = importedImageUri?.let { android.net.Uri.parse(it) } ?: thumbRes,
                contentDescription = project.name,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xD90F0F1A))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = formatDurationShort(project.totalDurationSec),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    maxLines = 1,
                    softWrap = false,
                    color = StudioNeon
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium,
                color = StudioTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = project.settings.aspectRatio.label,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    color = StudioNeon,
                    maxLines = 1,
                    softWrap = false
                )
                Text("•", color = StudioTextMuted, fontSize = 10.sp, maxLines = 1, softWrap = false)
                Text(
                    text = "${project.clips.size} clips",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 10.sp,
                    color = StudioTextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text("•", color = StudioTextMuted, fontSize = 10.sp, maxLines = 1, softWrap = false)
                Text(
                    text = "${project.settings.fps} FPS",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 10.sp,
                    color = TrackAudioColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        IconButton(onClick = onDuplicate) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate ${project.name}", tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${project.name}", tint = StudioError.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, AspectRatioPreset) -> Unit
) {
    var name by remember { mutableStateOf("My Studio Reel") }
    var aspect by remember { mutableStateOf(AspectRatioPreset.PORTRAIT_9_16) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioPanel,
        titleContentColor = StudioTextPrimary,
        textContentColor = StudioTextSecondary,
        title = { Text("Create New Project", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = StudioNeon,
                        unfocusedBorderColor = StudioBorder,
                        focusedTextColor = StudioTextPrimary,
                        unfocusedTextColor = StudioTextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Aspect Ratio", style = MaterialTheme.typography.bodySmall, color = StudioTextMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioPreset.entries.forEach { preset ->
                        StudioChip(
                            label = preset.label,
                            selected = aspect == preset,
                            onClick = { aspect = preset }
                        )
                    }
                }
            }
        },
        confirmButton = {
            NeonActionButton(
                text = "Create",
                icon = Icons.Rounded.Add,
                onClick = { onCreate(name, aspect) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = StudioTextSecondary)
            }
        }
    )
}
