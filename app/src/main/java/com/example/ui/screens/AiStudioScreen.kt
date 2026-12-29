package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ai.AiImageSize
import com.example.ai.PreparedVideoAttachment
import com.example.ai.VideoUnderstandingHelper
import com.example.model.AiEditPlan
import com.example.model.AiEditStyle
import com.example.model.CaptionCue
import com.example.model.MediaAsset
import com.example.model.ScriptScenePlan
import com.example.model.VideoProject
import com.example.ui.components.NeonActionButton
import com.example.ui.components.StudioChip
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAccent
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioError
import com.example.ui.theme.StudioNeon
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioSuccess
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TrackTextColor
import com.example.ui.theme.UrduArabicFontFamily
import com.example.viewmodel.AiTaskState
import com.example.viewmodel.AiToolTab

@Composable
fun AiStudioScreen(
    project: VideoProject?,
    activeTab: AiToolTab,
    aiTaskState: AiTaskState,
    autoEditPlan: AiEditPlan?,
    scriptScenes: List<ScriptScenePlan>,
    scriptSceneAssets: Map<String, MediaAsset> = emptyMap(),
    captionCues: List<CaptionCue>,
    referenceVideo: PreparedVideoAttachment? = null,
    isPreparingReferenceVideo: Boolean = false,
    onAttachReferenceVideo: (Uri) -> Unit = {},
    onClearReferenceVideo: () -> Unit = {},
    onBack: () -> Unit,
    onSelectTab: (AiToolTab) -> Unit,
    onRunAutoEdit: (AiEditStyle, Int, String) -> Unit,
    onToggleDecision: (String) -> Unit,
    onApplyAutoEdit: () -> Unit,
    onRunScript: (String, String, Int) -> Unit,
    onGenerateSceneImages: (AiImageSize) -> Unit = {},
    onApplyScript: () -> Unit,
    onRunCaptions: (String, String, Boolean) -> Unit,
    onApplyCaptions: () -> Unit,
    onRetry: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    var selectedStyle by remember { mutableStateOf(AiEditStyle.CINEMATIC_REEL) }
    var targetDuration by remember { mutableIntStateOf(20) }
    var captionLang by remember { mutableStateOf("Bilingual (EN + UR)") }
    var scriptTopic by remember { mutableStateOf("") }
    var sceneImageRatio by remember { mutableStateOf(AiImageSize.SHORT_9_16) }
    var dialogueInput by remember { mutableStateOf("") }
    var attachFrame by remember { mutableStateOf(true) }

    val refVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachReferenceVideo(uri)
    }
    val fallbackRefVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onAttachReferenceVideo(uri)
    }
    val launchRefVideoPicker: () -> Unit = {
        runCatching {
            refVideoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }.onFailure {
            runCatching { fallbackRefVideoPicker.launch("video/*") }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .border(width = 0.5.dp, color = StudioBorder)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = StudioTextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("AI Video Studio", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = StudioTextPrimary)
                Text(
                    text = "Active project: ${project?.name ?: "Demo"} • Smart AI Routing",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioNeon
                )
            }
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = StudioNeon, modifier = Modifier.padding(end = 12.dp))
        }

        // Segmented Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiToolTab.entries.forEach { tab ->
                StudioChip(
                    label = tab.label,
                    selected = activeTab == tab,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.weight(1f).testTag("ai_tab_${tab.name.lowercase()}")
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Task status banner
            if (aiTaskState !is AiTaskState.Idle) {
                item {
                    when (aiTaskState) {
                        is AiTaskState.Loading -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(StudioSurface)
                                .border(1.dp, StudioNeon.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(color = StudioNeon, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(aiTaskState.label, style = MaterialTheme.typography.bodyMedium, color = StudioNeon)
                        }
                        is AiTaskState.Error -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(StudioError.copy(alpha = 0.14f))
                                .border(1.dp, StudioError, RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = aiTaskState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StudioTextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onRetry,
                                    modifier = Modifier.testTag("ai_studio_retry_button")
                                ) {
                                    Text("Retry", color = StudioNeon)
                                }
                            }
                            if (aiTaskState.debugDetails.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(StudioBg.copy(alpha = 0.85f))
                                        .border(0.5.dp, StudioBorder, RoundedCornerShape(8.dp))
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = aiTaskState.debugDetails,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = StudioTextSecondary
                                    )
                                }
                            }
                        }
                        is AiTaskState.Success -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(StudioSuccess.copy(alpha = 0.14f))
                                .border(1.dp, StudioSuccess, RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StudioSuccess)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(aiTaskState.message, style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                        }
                        AiTaskState.Idle -> Unit
                    }
                }
            }

            when (activeTab) {
                AiToolTab.AUTO_EDIT -> {
                    item {
                        Text("Editing Style", style = MaterialTheme.typography.titleMedium, color = StudioTextPrimary)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiEditStyle.entries.forEach { st ->
                                StudioChip(st.label, selected = selectedStyle == st, onClick = { selectedStyle = st })
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(selectedStyle.description, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                    }
                    item {
                        Text("Target Duration & Caption Language", style = MaterialTheme.typography.titleSmall, color = StudioTextPrimary)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(12, 20, 30, 45).forEach { sec ->
                                StudioChip("${sec}s", selected = targetDuration == sec, onClick = { targetDuration = sec }, accent = StudioAccent)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("English", "Urdu (اردو)", "Bilingual (EN + UR)").forEach { lang ->
                                StudioChip(lang, selected = captionLang == lang, onClick = { captionLang = lang }, accent = TrackTextColor)
                            }
                        }
                    }
                    item {
                        ReferenceVideoPickerRow(
                            video = referenceVideo,
                            isPreparing = isPreparingReferenceVideo,
                            onPick = launchRefVideoPicker,
                            onClear = onClearReferenceVideo,
                            testTagPrefix = "auto_edit"
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        NeonActionButton(
                            text = "Generate AI Auto Edit",
                            icon = Icons.Rounded.AutoFixHigh,
                            onClick = { onRunAutoEdit(selectedStyle, targetDuration, captionLang) },
                            enabled = aiTaskState !is AiTaskState.Loading && !isPreparingReferenceVideo,
                            modifier = Modifier.fillMaxWidth().testTag("run_auto_edit_button")
                        )
                    }
                    if (autoEditPlan != null) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(StudioPanel)
                                    .border(1.dp, StudioNeon.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(autoEditPlan.summary, style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                NeonActionButton(
                                    text = "Apply Selected Cuts to Timeline",
                                    icon = Icons.Rounded.PlayArrow,
                                    onClick = onApplyAutoEdit,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        items(autoEditPlan.decisions, key = { it.id }) { dec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(StudioPanel)
                                    .border(1.dp, if (dec.accepted) StudioNeon else StudioBorder, RoundedCornerShape(14.dp))
                                    .clickable { onToggleDecision(dec.id) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = if (dec.accepted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = "Toggle decision",
                                    tint = if (dec.accepted) StudioNeon else StudioTextMuted
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "${dec.assetName} • ${"%.1f".format(dec.duration)}s",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StudioTextPrimary
                                    )
                                    Text(dec.reason, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                                    Text(
                                        "FX: ${dec.suggestedEffect.label}  •  Trans: ${dec.suggestedTransition.label}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        color = StudioNeon
                                    )
                                    if (dec.caption.isNotBlank()) {
                                        Text(
                                            "\"${dec.caption}\"",
                                            fontFamily = UrduArabicFontFamily,
                                            fontSize = 12.sp,
                                            color = TrackTextColor
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                AiToolTab.SCRIPT_TO_VIDEO -> {
                    item {
                        OutlinedTextField(
                            value = scriptTopic,
                            onValueChange = { scriptTopic = it },
                            label = { Text("Topic or Video Script") },
                            placeholder = { Text("e.g. A fast promo reel showcasing AI video editing in Urdu & English") },
                            minLines = 3,
                            maxLines = 6,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = StudioNeon,
                                unfocusedBorderColor = StudioBorder,
                                focusedTextColor = StudioTextPrimary,
                                unfocusedTextColor = StudioTextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("English", "Urdu (اردو)", "Bilingual (EN + UR)").forEach { lang ->
                                StudioChip(lang, selected = captionLang == lang, onClick = { captionLang = lang }, accent = TrackTextColor)
                            }
                        }
                    }
                    item {
                        ReferenceVideoPickerRow(
                            video = referenceVideo,
                            isPreparing = isPreparingReferenceVideo,
                            onPick = launchRefVideoPicker,
                            onClear = onClearReferenceVideo,
                            testTagPrefix = "script"
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        NeonActionButton(
                            text = "Generate Storyboard Scenes",
                            icon = Icons.Rounded.MovieCreation,
                            onClick = { onRunScript(scriptTopic, captionLang, targetDuration) },
                            enabled = aiTaskState !is AiTaskState.Loading && !isPreparingReferenceVideo,
                            modifier = Modifier.fillMaxWidth().testTag("run_script_button")
                        )
                    }
                    if (scriptScenes.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Scene Image Ratio", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AiImageSize.GENERATE_OPTIONS.forEach { size ->
                                        StudioChip(
                                            label = size.label,
                                            selected = sceneImageRatio == size,
                                            onClick = { sceneImageRatio = size },
                                            accent = StudioAccent
                                        )
                                    }
                                }
                                NeonActionButton(
                                    text = if (scriptSceneAssets.isEmpty()) "Generate Scene Images" else "Regenerate Scene Images",
                                    icon = Icons.Rounded.AutoAwesome,
                                    onClick = { onGenerateSceneImages(sceneImageRatio) },
                                    enabled = aiTaskState !is AiTaskState.Loading,
                                    modifier = Modifier.fillMaxWidth().testTag("generate_scene_images_button")
                                )
                                NeonActionButton(
                                    text = "Build ${scriptScenes.size} Scenes on Timeline",
                                    icon = Icons.Rounded.PlayArrow,
                                    onClick = onApplyScript,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        items(scriptScenes, key = { it.id }) { scene ->
                            val hasImage = scriptSceneAssets.containsKey(scene.id)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(StudioPanel)
                                    .border(1.dp, if (hasImage) StudioSuccess.copy(alpha = 0.6f) else StudioBorder, RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (hasImage) "Scene ${scene.sceneNumber} • Image ready" else "Scene ${scene.sceneNumber}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (hasImage) StudioSuccess else StudioNeon
                                    )
                                    Text(
                                        "${"%.1f".format(scene.duration)}s • ${scene.musicMood}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        color = StudioTextMuted
                                    )
                                }
                                CompositionLocalProvider(LocalLayoutDirection provides if (scene.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                    Text(
                                        text = scene.narration,
                                        fontFamily = if (scene.rtl) UrduArabicFontFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                                        color = StudioTextPrimary,
                                        fontSize = 14.sp
                                    )
                                }
                                Text(
                                    text = "Visual: ${scene.visualPrompt}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                        }
                    }
                }

                AiToolTab.CAPTIONS -> {
                    item {
                        OutlinedTextField(
                            value = dialogueInput,
                            onValueChange = { dialogueInput = it },
                            label = { Text("Spoken Script / Dialogue Notes") },
                            placeholder = { Text("Paste dialogue or describe the clip to generate Urdu/English captions...") },
                            minLines = 3,
                            maxLines = 6,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = StudioNeon,
                                unfocusedBorderColor = StudioBorder,
                                focusedTextColor = StudioTextPrimary,
                                unfocusedTextColor = StudioTextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("English", "Urdu (اردو)", "Translate EN → UR", "Translate UR → EN").forEach { mode ->
                                StudioChip(mode, selected = captionLang == mode, onClick = { captionLang = mode }, accent = TrackTextColor)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Attach current video frame (Multimodal)", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                            Switch(
                                checked = attachFrame,
                                onCheckedChange = { attachFrame = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon)
                            )
                        }
                    }
                    item {
                        ReferenceVideoPickerRow(
                            video = referenceVideo,
                            isPreparing = isPreparingReferenceVideo,
                            onPick = launchRefVideoPicker,
                            onClear = onClearReferenceVideo,
                            testTagPrefix = "captions"
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        NeonActionButton(
                            text = "Generate Timecoded Captions",
                            icon = Icons.Rounded.Subtitles,
                            onClick = { onRunCaptions(dialogueInput, captionLang, attachFrame) },
                            enabled = aiTaskState !is AiTaskState.Loading && !isPreparingReferenceVideo,
                            modifier = Modifier.fillMaxWidth().testTag("run_captions_button")
                        )
                    }
                    if (captionCues.isNotEmpty()) {
                        item {
                            NeonActionButton(
                                text = "Add ${captionCues.size} Captions to Timeline",
                                icon = Icons.Rounded.PlayArrow,
                                onClick = onApplyCaptions,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        items(captionCues, key = { it.id }) { cue ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(StudioPanel)
                                    .border(1.dp, TrackTextColor.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${"%.1f".format(cue.startTime)}s",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = StudioNeon,
                                    modifier = Modifier.width(48.dp)
                                )
                                CompositionLocalProvider(LocalLayoutDirection provides if (cue.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                    Text(
                                        text = cue.text,
                                        fontFamily = if (cue.rtl) UrduArabicFontFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                                        color = StudioTextPrimary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferenceVideoPickerRow(
    video: PreparedVideoAttachment?,
    isPreparing: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
    testTagPrefix: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioPanel)
            .border(1.dp, if (video != null) StudioNeon.copy(alpha = 0.6f) else StudioBorder, RoundedCornerShape(12.dp))
            .clickable(enabled = !isPreparing && video == null, onClick = onPick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("${testTagPrefix}_ref_video_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when {
            isPreparing -> {
                CircularProgressIndicator(color = StudioNeon, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Text(
                    text = "Preparing reference video...",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioNeon,
                    modifier = Modifier.weight(1f)
                )
            }
            video != null -> {
                Box(
                    modifier = Modifier
                        .size(width = 52.dp, height = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioSurface),
                    contentAlignment = Alignment.Center
                ) {
                    if (video.thumbnailFile.exists()) {
                        AsyncImage(
                            model = video.thumbnailFile,
                            contentDescription = "Reference video thumbnail",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Rounded.Videocam, contentDescription = null, tint = StudioNeon)
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = VideoUnderstandingHelper.formatDurationMmSs(video.durationSec),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 8.sp,
                            color = Color.White
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Reference video attached",
                        style = MaterialTheme.typography.labelLarge,
                        color = StudioNeon,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${VideoUnderstandingHelper.formatDurationMmSs(video.durationSec)} • AI will match real video content",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("${testTagPrefix}_ref_video_clear")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove reference video",
                        tint = StudioTextSecondary
                    )
                }
            }
            else -> {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = "Attach reference video",
                    tint = StudioNeon,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Reference video (optional)",
                        style = MaterialTheme.typography.labelLarge,
                        color = StudioTextPrimary
                    )
                    Text(
                        text = "Attach a clip (≤ 3 min, ≤ 100MB) so AI matches real scenes & speech",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextMuted
                    )
                }
                TextButton(
                    onClick = onPick,
                    modifier = Modifier.testTag("${testTagPrefix}_ref_video_pick")
                ) {
                    Text("Attach", color = StudioNeon)
                }
            }
        }
    }
}

