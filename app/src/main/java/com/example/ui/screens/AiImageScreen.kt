package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddToQueue
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.ai.AiImageSize
import com.example.ai.AiImageStyle
import com.example.data.AiGeneratedImageRecord
import com.example.ui.components.NeonActionButton
import com.example.ui.components.StudioChip
import com.example.ui.theme.InterFontFamily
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
import com.example.ui.theme.UrduArabicFontFamily
import com.example.utils.containsUrduOrArabic
import com.example.viewmodel.AiErrorBanner
import java.io.File

@Composable
fun AiImageScreen(
    selectedSize: AiImageSize,
    selectedStyle: AiImageStyle,
    isGenerating: Boolean,
    progressStep: String,
    errorBanner: AiErrorBanner?,
    activeImage: AiGeneratedImageRecord?,
    history: List<AiGeneratedImageRecord>,
    hasAllKeys: Boolean,
    attachedImagePath: String? = null,
    isPreparingImage: Boolean = false,
    debugMode: Boolean = false,
    onAttachImage: (Uri) -> Unit = {},
    onClearAttachedImage: () -> Unit = {},
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectSize: (AiImageSize) -> Unit,
    onSelectStyle: (AiImageStyle) -> Unit,
    onGenerate: (String) -> Unit,
    onSelectHistoryImage: (AiGeneratedImageRecord) -> Unit,
    onSaveToGallery: (AiGeneratedImageRecord) -> Unit,
    onAddToTimeline: (AiGeneratedImageRecord) -> Unit,
    onUseInVideo: (AiGeneratedImageRecord) -> Unit = {},
    onShareImage: (AiGeneratedImageRecord) -> Unit,
    onDeleteImage: (AiGeneratedImageRecord) -> Unit,
    onRetry: () -> Unit = {},
    onDismissError: () -> Unit
) {
    BackHandler { onBack() }

    var promptText by remember { mutableStateOf("") }
    var fullScreenRecord by remember { mutableStateOf<AiGeneratedImageRecord?>(null) }
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }
    val fallbackImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("ai_image_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = StudioTextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Image Generator",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = StudioTextPrimary
                )
                Text(
                    text = "Smart AI Image Studio",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioNeon
                )
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("ai_image_settings_button")
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = "API Settings", tint = StudioTextSecondary)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!hasAllKeys && errorBanner == null) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(StudioSurface)
                            .border(1.dp, StudioNeon.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenSettings)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Add your API keys in Settings for faster image generation.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioNeon,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenSettings) {
                            Text("Settings", color = StudioNeon)
                        }
                    }
                }
            }

            // Prompt input card
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Describe your image",
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioTextPrimary
                    )
                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = { Text("Urdu, Roman Urdu, or English mein likhein...") },
                        minLines = 3,
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioNeon,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary,
                            focusedContainerColor = StudioSurface,
                            unfocusedContainerColor = StudioSurface
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = if (containsUrduOrArabic(promptText)) UrduArabicFontFamily else InterFontFamily
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_image_prompt_input")
                    )

                    // Optional source image picker for Gemini image editing
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (attachedImagePath != null) StudioNeon else StudioBorder
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isGenerating && !isPreparingImage) {
                                    runCatching {
                                        imagePickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }.onFailure {
                                        runCatching { fallbackImagePicker.launch("image/*") }
                                    }
                                }
                                .testTag("ai_image_add_source_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isPreparingImage) {
                                    CircularProgressIndicator(
                                        color = StudioNeon,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Add your image",
                                        tint = StudioNeon,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = if (attachedImagePath != null) "Change image" else "Add your image (optional)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = StudioTextPrimary,
                                    maxLines = 1
                                )
                            }
                        }

                        if (!attachedImagePath.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                AsyncImage(
                                    model = File(attachedImagePath),
                                    contentDescription = "Selected image to edit",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .border(1.dp, StudioNeon, RoundedCornerShape(10.dp))
                                )
                                IconButton(
                                    onClick = onClearAttachedImage,
                                    modifier = Modifier.testTag("ai_image_remove_source_button")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(StudioSurface)
                                            .border(1.dp, StudioBorder, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove selected image",
                                            tint = StudioTextPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text("Aspect Ratio", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    val availableSizes = remember(attachedImagePath) {
                        if (!attachedImagePath.isNullOrBlank()) AiImageSize.EDIT_OPTIONS else AiImageSize.GENERATE_OPTIONS
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(availableSizes, key = { it.name }) { size ->
                            StudioChip(
                                label = size.label,
                                selected = selectedSize == size,
                                onClick = { onSelectSize(size) },
                                modifier = Modifier.testTag("ratio_chip_${size.name.lowercase()}")
                            )
                        }
                    }

                    Text("Style", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AiImageStyle.entries) { style ->
                            StudioChip(
                                label = style.label,
                                selected = selectedStyle == style,
                                onClick = { onSelectStyle(style) }
                            )
                        }
                    }

                    NeonActionButton(
                        text = when {
                            isGenerating && attachedImagePath != null -> "Editing..."
                            isGenerating -> "Generating..."
                            attachedImagePath != null -> "Edit Image with AI"
                            else -> "Generate Image"
                        },
                        icon = Icons.Rounded.AutoAwesome,
                        enabled = !isGenerating && !isPreparingImage && promptText.isNotBlank(),
                        onClick = { onGenerate(promptText) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_image_generate_button")
                    )
                }
            }

            // Loading state
            if (isGenerating) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = StudioNeon, strokeWidth = 3.dp)
                        Text(
                            text = progressStep.ifBlank { "Creating your image..." },
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "This usually takes 5 to 15 seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                    }
                }
            }

            // Error banner (shows real debug details underneath ONLY when Debug Mode is ON)
            errorBanner?.let { banner ->
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioError.copy(alpha = 0.14f))
                            .border(1.dp, StudioError.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError, modifier = Modifier.size(20.dp))
                            Text(
                                text = banner.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (banner.isKeyIssue) {
                                TextButton(onClick = onOpenSettings) {
                                    Text("Settings", color = StudioNeon)
                                }
                            } else if (banner.canRetry) {
                                TextButton(
                                    onClick = onRetry,
                                    modifier = Modifier.testTag("ai_image_retry_button")
                                ) {
                                    Text("Retry", color = StudioNeon)
                                }
                            } else {
                                TextButton(onClick = onDismissError) {
                                    Text("OK", color = StudioTextSecondary)
                                }
                            }
                        }
                        if (banner.debugDetails.isNotBlank()) {
                            Text(
                                text = banner.debugDetails,
                                fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = StudioTextSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioSurface)
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }

            // Active Generated Image Showcase
            activeImage?.let { record ->
                item {
                    val ratio = (record.width.toFloat() / record.height.coerceAtLeast(1)).coerceIn(0.56f, 1.8f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                                .clip(RoundedCornerShape(14.dp))
                                .background(StudioSurface)
                                .clickable { fullScreenRecord = record }
                                .testTag("ai_image_preview_card")
                        ) {
                            AsyncImage(
                                model = File(record.filePath),
                                contentDescription = record.originalPrompt,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xAA060913))
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Rounded.Fullscreen, contentDescription = "Full screen", tint = Color.White, modifier = Modifier.size(16.dp))
                                    Text("${record.sizeLabel} • ${record.styleLabel}", style = MaterialTheme.typography.labelSmall, color = Color.White)
                                }
                            }
                        }

                        Text(
                            text = record.originalPrompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (debugMode && record.expandedPrompt.isNotBlank() && record.expandedPrompt != record.originalPrompt) {
                            Text(
                                text = "EN prompt: ${record.expandedPrompt}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                color = StudioTextSecondary
                            )
                        }

                        // Action Buttons Row 1
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ImageActionButton(
                                text = "Save to Gallery",
                                icon = Icons.Rounded.Download,
                                accent = StudioNeon,
                                onClick = { onSaveToGallery(record) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_image_save_button")
                            )
                            ImageActionButton(
                                text = "Use in Editor",
                                icon = Icons.Rounded.AddToQueue,
                                accent = StudioAccent,
                                onClick = { onAddToTimeline(record) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_image_add_timeline_button")
                            )
                        }

                        // Action Buttons Row 2
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ImageActionButton(
                                text = "Generate Again",
                                icon = Icons.Rounded.Refresh,
                                accent = StudioTextPrimary,
                                enabled = !isGenerating,
                                onClick = {
                                    promptText = record.originalPrompt
                                    onGenerate(record.originalPrompt)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_image_regenerate_button")
                            )
                            ImageActionButton(
                                text = "Share",
                                icon = Icons.Rounded.Share,
                                accent = StudioNeon,
                                onClick = { onShareImage(record) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_image_share_button")
                            )
                        }
                        // Primary Video CTA: Send generated image directly to AI Video Generator (I2V)
                        NeonActionButton(
                            text = "Use in Video (ویڈیو میں لگائیں)",
                            icon = Icons.Rounded.Videocam,
                            onClick = { onUseInVideo(record) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_image_use_in_video_button")
                        )
                    }
                }
            }

            // History Gallery
            if (history.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "History Gallery (${history.size})",
                            style = MaterialTheme.typography.titleLarge,
                            color = StudioTextPrimary
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(history, key = { it.id }) { item ->
                                val isSelected = item.id == activeImage?.id
                                Box(
                                    modifier = Modifier
                                        .width(116.dp)
                                        .height(148.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(StudioSurface)
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) StudioNeon else StudioBorder,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .clickable {
                                            onSelectHistoryImage(item)
                                            fullScreenRecord = item
                                        }
                                ) {
                                    AsyncImage(
                                        model = File(item.filePath),
                                        contentDescription = item.originalPrompt,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Color(0xCC0F0F1A))
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = item.styleLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = StudioTextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    // Full-screen viewer dialog
    fullScreenRecord?.let { record ->
        Dialog(
            onDismissRequest = { fullScreenRecord = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioBg)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                AsyncImage(
                    model = File(record.filePath),
                    contentDescription = record.originalPrompt,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 72.dp, horizontal = 8.dp)
                )

                // Top bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { fullScreenRecord = null },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, CircleShape)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close full screen", tint = StudioTextPrimary)
                    }
                    Text(
                        text = "${record.sizeLabel} • ${record.styleLabel}",
                        style = MaterialTheme.typography.labelLarge,
                        color = StudioTextPrimary
                    )
                    IconButton(
                        onClick = {
                            onDeleteImage(record)
                            fullScreenRecord = null
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, CircleShape)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete image", tint = StudioError)
                    }
                }

                // Bottom actions
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(StudioPanel)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NeonActionButton(
                        text = "Use in Video (ویڈیو میں لگائیں)",
                        icon = Icons.Rounded.Videocam,
                        onClick = {
                            fullScreenRecord = null
                            onUseInVideo(record)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_image_fullscreen_use_in_video_button")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ImageActionButton(
                            text = "Save",
                            icon = Icons.Rounded.Download,
                            accent = StudioNeon,
                            onClick = { onSaveToGallery(record) },
                            modifier = Modifier.weight(1f)
                        )
                        ImageActionButton(
                            text = "Use in Editor",
                            icon = Icons.Rounded.AddToQueue,
                            accent = StudioAccent,
                            onClick = {
                                fullScreenRecord = null
                                onAddToTimeline(record)
                            },
                            modifier = Modifier.weight(1.2f)
                        )
                        ImageActionButton(
                            text = "Share",
                            icon = Icons.Rounded.Share,
                            accent = StudioTextPrimary,
                            onClick = { onShareImage(record) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageActionButton(
    text: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (enabled) accent.copy(alpha = 0.45f) else StudioBorder),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) accent else StudioTextMuted, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) StudioTextPrimary else StudioTextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
