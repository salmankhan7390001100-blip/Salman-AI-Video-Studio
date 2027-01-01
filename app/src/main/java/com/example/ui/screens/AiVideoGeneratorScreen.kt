package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ai.GeneratedVideoResult
import com.example.ai.SharedVideoService
import com.example.ai.StudioVoice
import com.example.ai.VideoAspectRatio
import com.example.ai.VideoGenerationMode
import com.example.ai.VoiceLanguage
import com.example.data.AiGeneratedImageRecord
import com.example.ui.components.NeonActionButton
import com.example.ui.components.SurfaceSafeVideoPlayer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioOnPrimary
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSuccess
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.utils.containsUrduOrArabic
import com.example.viewmodel.VideoGeneratorViewModel
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * AI Video Generator screen.
 * Strictly hides all provider names, model names, and API details from the user.
 */
@Composable
fun AiVideoGeneratorScreen(
    mode: VideoGenerationMode,
    prompt: String,
    inputImagePath: String?,
    isPreparingImage: Boolean,
    aspectRatio: VideoAspectRatio,
    durationSec: Int,
    fastMode: Boolean = true,
    autoVoiceEnabled: Boolean = false,
    dialogueText: String = "",
    selectedVoice: StudioVoice = StudioVoice.AOEDE,
    voiceLanguage: VoiceLanguage = VoiceLanguage.URDU,
    isPreviewingVoice: Boolean = false,
    isPlayingVoicePreview: Boolean = false,
    isGenerating: Boolean,
    elapsedSeconds: Int,
    progressPercent: Int = 0,
    statusText: String,
    errorMessage: String?,
    resultVideo: GeneratedVideoResult?,
    voiceRetryMessage: String? = null,
    isRetryingVoice: Boolean = false,
    pendingDownload: com.example.ai.PendingVideoDownload? = null,
    imageHistory: List<AiGeneratedImageRecord>,
    onBack: () -> Unit,
    onModeChange: (VideoGenerationMode) -> Unit,
    onPromptChange: (String) -> Unit,
    onAttachGalleryImage: (Uri) -> Unit,
    onSelectGeneratedImage: (String) -> Unit,
    onClearInputImage: () -> Unit,
    onSelectRatio: (VideoAspectRatio) -> Unit,
    onSelectDuration: (Int) -> Unit,
    onToggleFastMode: (Boolean) -> Unit = {},
    onToggleAutoVoice: (Boolean) -> Unit = {},
    onDialogueChange: (String) -> Unit = {},
    onSelectVoice: (StudioVoice) -> Unit = {},
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit = {},
    onPreviewVoice: () -> Unit = {},
    onGenerate: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRetryVoiceOnly: () -> Unit = {},
    onResumeDownload: () -> Unit = {},
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onMakeAgain: () -> Unit,
    onChangeDurationAndRegenerate: (Int) -> Unit
) {
    BackHandler { onBack() }

    var showHistoryPicker by remember { mutableStateOf(false) }
    var showChangeDurationDialog by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachGalleryImage(uri)
    }

    val legacyImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onAttachGalleryImage(uri)
    }

    val isUrduPrompt = remember(prompt) { containsUrduOrArabic(prompt) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioBg)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("video_gen_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = StudioTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Video Generator",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = StudioTextPrimary
                )
                Text(
                    text = "HD 720p+ • Exact Duration • Urdu / English",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
            }
            Surface(
                color = StudioNeon.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, StudioNeon.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Hd,
                        contentDescription = "HD quality",
                        tint = StudioNeon,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "720p+",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        color = StudioNeon
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Mode Tabs: Text to Video | Image to Video
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VideoGenerationMode.entries.forEach { tab ->
                            val selected = mode == tab
                            Surface(
                                color = if (selected) StudioNeon else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isGenerating) { onModeChange(tab) }
                                    .testTag(
                                        if (tab == VideoGenerationMode.TEXT_TO_VIDEO) "tab_text_to_video"
                                        else "tab_image_to_video"
                                    )
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (tab == VideoGenerationMode.TEXT_TO_VIDEO) {
                                            Icons.Rounded.MovieCreation
                                        } else {
                                            Icons.Rounded.Image
                                        },
                                        contentDescription = null,
                                        tint = if (selected) StudioOnPrimary else StudioTextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) StudioOnPrimary else StudioTextPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Image Picker (Image to Video tab)
                item {
                    androidx.compose.animation.AnimatedVisibility(visible = mode == VideoGenerationMode.IMAGE_TO_VIDEO) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(StudioPanel)
                                .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Starting Image (First Frame)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "Exact face, identity, hair and clothes are locked from this photo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )

                            val hasValidImage = !inputImagePath.isNullOrBlank() && File(inputImagePath).exists()
                            if (isPreparingImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(120.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(StudioSurfaceElevated),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = StudioNeon, modifier = Modifier.size(28.dp))
                                }
                            } else if (hasValidImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(190.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                        .background(StudioSurfaceElevated)
                                ) {
                                    AsyncImage(
                                        model = File(inputImagePath!!),
                                        contentDescription = "Selected first frame image",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    IconButton(
                                        onClick = onClearInputImage,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .testTag("clear_video_input_image")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(15.dp))
                                                .background(StudioBg.copy(alpha = 0.9f))
                                                .border(1.dp, StudioBorder, RoundedCornerShape(15.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove selected image",
                                                tint = StudioTextPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        }.onFailure {
                                            legacyImageLauncher.launch("image/*")
                                        }
                                    },
                                    enabled = !isGenerating,
                                    border = BorderStroke(1.dp, StudioNeon),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("video_pick_gallery_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PhotoLibrary,
                                        contentDescription = null,
                                        tint = StudioNeon,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Gallery", color = StudioNeon, maxLines = 1)
                                }

                                OutlinedButton(
                                    onClick = { showHistoryPicker = true },
                                    enabled = !isGenerating && imageHistory.isNotEmpty(),
                                    border = BorderStroke(
                                        1.dp,
                                        if (imageHistory.isNotEmpty()) StudioAccent else StudioBorder
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("video_pick_generated_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Collections,
                                        contentDescription = null,
                                        tint = if (imageHistory.isNotEmpty()) StudioAccent else StudioTextMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "AI Images (${imageHistory.size})",
                                        color = if (imageHistory.isNotEmpty()) StudioAccent else StudioTextMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Prompt Box
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Video Prompt",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = StudioTextPrimary
                        )
                        CompositionLocalProvider(
                            LocalLayoutDirection provides if (isUrduPrompt) LayoutDirection.Rtl else LayoutDirection.Ltr
                        ) {
                            OutlinedTextField(
                                value = prompt,
                                onValueChange = onPromptChange,
                                placeholder = {
                                    Text(
                                        text = "Write scene in Urdu, Roman Urdu, or English...",
                                        color = StudioTextMuted
                                    )
                                },
                                enabled = !isGenerating,
                                minLines = 3,
                                maxLines = 6,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = StudioBg,
                                    unfocusedContainerColor = StudioBg,
                                    focusedBorderColor = StudioNeon,
                                    unfocusedBorderColor = StudioBorder,
                                    focusedTextColor = StudioTextPrimary,
                                    unfocusedTextColor = StudioTextPrimary,
                                    cursorColor = StudioNeon
                                ),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    textAlign = if (isUrduPrompt) TextAlign.End else TextAlign.Start
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("video_prompt_input")
                            )
                        }
                    }
                }

                // Ratio Selector (default 9:16)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Aspect Ratio",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "${aspectRatio.label} • ${aspectRatio.widthHd}×${aspectRatio.heightHd}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = StudioNeon
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(VideoAspectRatio.ALL_RATIOS) { ratio ->
                                val selected = aspectRatio == ratio
                                Surface(
                                    color = if (selected) StudioNeon else StudioBg,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) StudioNeon else StudioBorder
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !isGenerating) { onSelectRatio(ratio) }
                                        .testTag("ratio_chip_${ratio.label.replace(':', '_')}")
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = ratio.label,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 13.sp,
                                            color = if (selected) StudioOnPrimary else StudioTextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Duration Slider + Quick Buttons (3..10s, default 5s)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Timer,
                                    contentDescription = null,
                                    tint = StudioNeon,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Exact Duration",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StudioTextPrimary
                                )
                            }
                            Surface(
                                color = StudioNeon.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${durationSec}.0s",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = StudioNeon,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Slider(
                            value = durationSec.toFloat(),
                            onValueChange = { onSelectDuration(it.roundToInt()) },
                            valueRange = VideoGeneratorViewModel.MIN_DURATION_SEC.toFloat()..VideoGeneratorViewModel.MAX_DURATION_SEC.toFloat(),
                            steps = (VideoGeneratorViewModel.MAX_DURATION_SEC - VideoGeneratorViewModel.MIN_DURATION_SEC) - 1,
                            enabled = !isGenerating,
                            colors = SliderDefaults.colors(
                                thumbColor = StudioNeon,
                                activeTrackColor = StudioNeon,
                                inactiveTrackColor = StudioBorder,
                                activeTickColor = StudioOnPrimary,
                                inactiveTickColor = StudioTextMuted
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_duration_slider")
                        )

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items((VideoGeneratorViewModel.MIN_DURATION_SEC..VideoGeneratorViewModel.MAX_DURATION_SEC).toList()) { sec ->
                                val selected = durationSec == sec
                                Surface(
                                    color = if (selected) StudioNeon else StudioBg,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) StudioNeon else StudioBorder
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !isGenerating) { onSelectDuration(sec) }
                                        .testTag("duration_button_${sec}s")
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${sec}s",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 13.sp,
                                            color = if (selected) StudioOnPrimary else StudioTextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Fast Mode + Auto Voice & Script Card (Phase 4)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Fast Mode (تیز رفتار)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StudioTextPrimary
                                )
                                Text(
                                    text = "Races top free engines • 3s poll • no provider watermark",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                            Switch(
                                checked = fastMode,
                                onCheckedChange = { if (!isGenerating) onToggleFastMode(it) },
                                enabled = !isGenerating,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = StudioNeon,
                                    checkedTrackColor = StudioNeon.copy(alpha = 0.4f),
                                    disabledCheckedThumbColor = StudioNeon,
                                    disabledCheckedTrackColor = StudioNeon.copy(alpha = 0.4f),
                                    disabledCheckedBorderColor = StudioNeon,
                                    disabledUncheckedThumbColor = StudioTextSecondary,
                                    disabledUncheckedTrackColor = StudioSurfaceElevated,
                                    disabledUncheckedBorderColor = StudioBorder
                                ),
                                modifier = Modifier.testTag("video_fast_mode_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto Voice + Urdu Script (آواز)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StudioTextPrimary
                                )
                                Text(
                                    text = "Generates voice & script in parallel, merges with video",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                            Switch(
                                checked = autoVoiceEnabled,
                                onCheckedChange = { if (!isGenerating) onToggleAutoVoice(it) },
                                enabled = !isGenerating,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = StudioNeon,
                                    checkedTrackColor = StudioNeon.copy(alpha = 0.4f),
                                    disabledCheckedThumbColor = StudioNeon,
                                    disabledCheckedTrackColor = StudioNeon.copy(alpha = 0.4f),
                                    disabledCheckedBorderColor = StudioNeon,
                                    disabledUncheckedThumbColor = StudioTextSecondary,
                                    disabledUncheckedTrackColor = StudioSurfaceElevated,
                                    disabledUncheckedBorderColor = StudioBorder
                                ),
                                modifier = Modifier.testTag("video_auto_voice_switch")
                            )
                        }

                        AnimatedVisibility(visible = autoVoiceEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Language",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = StudioTextSecondary
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(VoiceLanguage.entries) { lang ->
                                        val selected = voiceLanguage == lang
                                        Surface(
                                            color = if (selected) StudioNeon else StudioBg,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, if (selected) StudioNeon else StudioBorder),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .height(48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = !isGenerating) { onSelectVoiceLanguage(lang) }
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Text(
                                                    text = lang.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (selected) StudioOnPrimary else StudioTextPrimary
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = "Character Voice",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = StudioTextSecondary
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(StudioVoice.entries) { voice ->
                                        val selected = selectedVoice == voice
                                        Surface(
                                            color = if (selected) StudioAccent else StudioBg,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, if (selected) StudioNeon else StudioBorder),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .height(48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = !isGenerating) { onSelectVoice(voice) }
                                        ) {
                                            Column(
                                                verticalArrangement = Arrangement.Center,
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Text(
                                                    text = voice.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (selected) StudioOnPrimary else StudioTextPrimary
                                                )
                                                Text(
                                                    text = voice.characterHint,
                                                    fontSize = 10.sp,
                                                    color = if (selected) StudioOnPrimary.copy(alpha = 0.85f) else StudioTextMuted
                                                )
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = dialogueText,
                                    onValueChange = onDialogueChange,
                                    label = { Text("Dialogue (empty = AI writes Urdu script)") },
                                    placeholder = { Text("Rabbit: السلام علیکم!\nCat: کیا حال ہے؟", color = StudioTextMuted) },
                                    minLines = 2,
                                    maxLines = 4,
                                    enabled = !isGenerating,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = StudioBg,
                                        unfocusedContainerColor = StudioBg,
                                        focusedBorderColor = StudioNeon,
                                        unfocusedBorderColor = StudioBorder,
                                        focusedTextColor = StudioTextPrimary,
                                        unfocusedTextColor = StudioTextPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("video_dialogue_input")
                                )

                                OutlinedButton(
                                    onClick = onPreviewVoice,
                                    enabled = !isGenerating && !isPreviewingVoice,
                                    border = BorderStroke(1.dp, StudioNeon),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("video_preview_voice_button")
                                ) {
                                    if (isPreviewingVoice) {
                                        CircularProgressIndicator(
                                            color = StudioNeon,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Preparing Voice...", color = StudioNeon)
                                    } else {
                                        Icon(
                                            imageVector = if (isPlayingVoicePreview) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                                            contentDescription = null,
                                            tint = if (isPlayingVoicePreview) StudioError else StudioNeon,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isPlayingVoicePreview) "Stop Preview" else "Listen Voice Preview (سنیں)",
                                            color = if (isPlayingVoicePreview) StudioError else StudioNeon
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Generate / Progress / Cancel Controls
                item {
                    if (!isGenerating) {
                        NeonActionButton(
                            text = if (autoVoiceEnabled) "Generate ${durationSec}s Video + Voice" else "Generate ${durationSec}s Video",
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = onGenerate,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("generate_video_button")
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(StudioPanel)
                                .border(1.dp, StudioNeon.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = StudioNeon,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(36.dp)
                            )
                            val displayStatus = statusText.ifBlank { SharedVideoService.URDU_STATUS_GENERATING }
                            val isRtlStatus = containsUrduOrArabic(displayStatus)
                            CompositionLocalProvider(
                                LocalLayoutDirection provides if (isRtlStatus) LayoutDirection.Rtl else LayoutDirection.Ltr
                            ) {
                                Text(
                                    text = displayStatus,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StudioTextPrimary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("video_generating_status")
                                )
                            }
                            Text(
                                text = "${progressPercent.coerceIn(0, 100)}% • ${formatElapsed(elapsedSeconds)}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioNeon,
                                modifier = Modifier.testTag("video_elapsed_time")
                            )
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { (progressPercent.coerceIn(0, 100) / 100f) },
                                color = StudioNeon,
                                trackColor = StudioBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .testTag("video_progress_bar")
                            )
                            OutlinedButton(
                                onClick = onCancel,
                                border = BorderStroke(1.dp, StudioError),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("cancel_video_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    tint = StudioError,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Cancel", color = StudioError, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Error Banner (Urdu-only, zero provider names or raw API errors)
                if (!errorMessage.isNullOrBlank() && !isGenerating) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(StudioError.copy(alpha = 0.08f))
                                .border(1.dp, StudioError.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = StudioError,
                                    modifier = Modifier.size(20.dp)
                                )
                                val displayError = errorMessage.ifBlank { SharedVideoService.URDU_ERROR_FAILED }
                                val isRtlError = containsUrduOrArabic(displayError)
                                CompositionLocalProvider(
                                    LocalLayoutDirection provides if (isRtlError) LayoutDirection.Rtl else LayoutDirection.Ltr
                                ) {
                                    Text(
                                        text = displayError,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StudioTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            NeonActionButton(
                                text = "Retry",
                                icon = Icons.Rounded.Refresh,
                                onClick = onRetry,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("retry_video_button")
                            )
                        }
                    }
                }

                // Resume unfinished download saved in History without regenerating the video
                if (pendingDownload != null && !isGenerating) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(StudioPanel)
                                .border(1.dp, StudioNeon.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Unfinished Video Download (${pendingDownload.providerName})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "Video is already generated. Resume download without regenerating.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )
                            NeonActionButton(
                                text = "Resume Download",
                                icon = Icons.Rounded.Download,
                                onClick = onResumeDownload,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("resume_video_download_button")
                            )
                        }
                    }
                }

                // Result Video Card
                if (resultVideo != null && resultVideo.file.exists() && !isGenerating) {
                    item {
                        ResultVideoCard(
                            result = resultVideo,
                            voiceRetryMessage = voiceRetryMessage,
                            isRetryingVoice = isRetryingVoice,
                            onRetryVoiceOnly = onRetryVoiceOnly,
                            onSave = onSaveToGallery,
                            onShare = onShare,
                            onMakeAgain = onMakeAgain,
                            onOpenChangeDuration = { showChangeDurationDialog = true }
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(20.dp)) }
            }
        }
    }

    if (showHistoryPicker) {
        GeneratedImagePickerDialog(
            images = imageHistory,
            onDismiss = { showHistoryPicker = false },
            onSelect = { path ->
                showHistoryPicker = false
                onSelectGeneratedImage(path)
            }
        )
    }

    if (showChangeDurationDialog) {
        ChangeDurationDialog(
            currentSec = resultVideo?.durationSec ?: durationSec,
            onDismiss = { showChangeDurationDialog = false },
            onConfirm = { newSec ->
                showChangeDurationDialog = false
                onChangeDurationAndRegenerate(newSec)
            }
        )
    }
}

@Composable
private fun ResultVideoCard(
    result: GeneratedVideoResult,
    voiceRetryMessage: String?,
    isRetryingVoice: Boolean,
    onRetryVoiceOnly: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onMakeAgain: () -> Unit,
    onOpenChangeDuration: () -> Unit
) {
    val playerAspect = (result.ratio.widthHd.toFloat() / result.ratio.heightHd.toFloat()).coerceIn(0.55f, 1.85f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(StudioPanel)
            .border(1.dp, StudioSuccess.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = StudioSuccess,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Video Ready",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = StudioTextPrimary
                )
            }
            Text(
                text = "${result.durationSec}.0s • ${result.ratio.label}",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = StudioNeon,
                modifier = Modifier.testTag("video_result_meta")
            )
        }

        // In-app Video Player (TextureView-backed Media3 ExoPlayer)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(playerAspect)
                .clip(RoundedCornerShape(12.dp))
                .background(StudioSurfaceElevated)
                .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                .testTag("video_result_player"),
            contentAlignment = Alignment.Center
        ) {
            SurfaceSafeVideoPlayer(
                file = result.file,
                isLooping = true,
                autoPlay = true,
                modifier = Modifier.fillMaxSize()
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (result.providerName.isNotBlank()) {
                Text(
                    text = buildString {
                        append("Made by ").append(result.providerName)
                        if (result.modelName.isNotBlank()) append(" (").append(result.modelName).append(")")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioSuccess,
                    modifier = Modifier.testTag("video_result_provider")
                )
            }
            if (result.hasVoiceAudio && result.voiceSource.isNotBlank()) {
                Text(
                    text = "Audio verified • ${result.voiceSource}",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioNeon
                )
            }
            Text(
                text = result.fileName,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                color = StudioTextSecondary
            )
        }

        if (!voiceRetryMessage.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioError.copy(alpha = 0.12f))
                    .border(1.dp, StudioError.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = voiceRetryMessage,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioTextPrimary
                )
                OutlinedButton(
                    onClick = onRetryVoiceOnly,
                    enabled = !isRetryingVoice,
                    border = BorderStroke(1.dp, StudioNeon),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("retry_voice_only_button")
                ) {
                    if (isRetryingVoice) {
                        CircularProgressIndicator(
                            color = StudioNeon,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Voice retry ho rahi hai...", color = StudioNeon, fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = StudioNeon,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sirf Voice Dobara Try Karen", color = StudioNeon, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Action Buttons Row 1: Save to Gallery + Share
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NeonActionButton(
                text = "Save",
                icon = Icons.Rounded.Download,
                onClick = onSave,
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_video_gallery_button")
            )
            OutlinedButton(
                onClick = onShare,
                border = BorderStroke(1.dp, StudioNeon),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("share_video_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    tint = StudioNeon,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share", color = StudioNeon, fontWeight = FontWeight.SemiBold)
            }
        }

        // Action Buttons Row 2: Make Again + Change Duration
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onMakeAgain,
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("make_again_video_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = StudioTextPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Make Again", color = StudioTextPrimary, maxLines = 1)
            }
            OutlinedButton(
                onClick = onOpenChangeDuration,
                border = BorderStroke(1.dp, StudioAccent),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("change_duration_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = null,
                    tint = StudioAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Duration", color = StudioAccent, maxLines = 1)
            }
        }
    }
}

@Composable
private fun GeneratedImagePickerDialog(
    images: List<AiGeneratedImageRecord>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioBg,
        titleContentColor = StudioTextPrimary,
        title = { Text("Pick from AI Images", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(images.take(20), key = { it.id }) { rec ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                            .clickable { onSelect(rec.filePath) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = File(rec.filePath),
                            contentDescription = rec.originalPrompt,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(StudioSurface)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.originalPrompt.ifBlank { "Generated Image" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = StudioTextPrimary,
                                maxLines = 2
                            )
                            Text(
                                text = "${rec.sizeLabel} • ${rec.styleLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = StudioNeon)
            }
        }
    )
}

@Composable
private fun ChangeDurationDialog(
    currentSec: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var picked by remember { mutableIntStateOf(currentSec.coerceIn(3, 10)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioBg,
        titleContentColor = StudioTextPrimary,
        title = { Text("Change Duration", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Pick exact seconds (${picked}.0s) and regenerate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
                Slider(
                    value = picked.toFloat(),
                    onValueChange = { picked = it.roundToInt() },
                    valueRange = 3f..10f,
                    steps = 6,
                    colors = SliderDefaults.colors(
                        thumbColor = StudioNeon,
                        activeTrackColor = StudioNeon,
                        inactiveTrackColor = StudioBorder
                    )
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items((3..10).toList()) { sec ->
                        val selected = picked == sec
                        Surface(
                            color = if (selected) StudioNeon else StudioPanel,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (selected) StudioNeon else StudioBorder),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { picked = sec }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${sec}s",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) StudioOnPrimary else StudioTextPrimary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            NeonActionButton(
                text = "Regenerate ${picked}s",
                icon = Icons.Rounded.Refresh,
                onClick = { onConfirm(picked) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = StudioTextSecondary)
            }
        }
    )
}

private fun formatElapsed(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
