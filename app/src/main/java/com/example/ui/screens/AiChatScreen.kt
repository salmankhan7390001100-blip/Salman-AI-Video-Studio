package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.ChatTtsPlayer
import com.example.ui.components.SurfaceSafeVideoPlayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ai.PreparedVideoAttachment
import com.example.ai.VideoUnderstandingHelper
import com.example.ui.theme.JetBrainsMonoFontFamily
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.io.File
import com.example.data.AiChatMessage
import com.example.ui.components.PermissionRationaleKind
import com.example.ui.components.UrduPermissionDialog
import com.example.data.AiChatSession
import com.example.ui.theme.InterFontFamily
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
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.UrduArabicFontFamily
import com.example.utils.containsUrduOrArabic
import com.example.viewmodel.AiErrorBanner
import kotlinx.coroutines.delay

private data class QuickChatAction(val label: String, val promptPrefix: String)

private val QUICK_ACTIONS = listOf(
    QuickChatAction("Script Likho", "Write a 30-second engaging YouTube Short / Reel script about: "),
    QuickChatAction("Title Banao", "Give me 5 catchy viral video titles for: "),
    QuickChatAction("Hashtags", "Give me 15 trending hashtags for a video about: "),
    QuickChatAction("Caption", "Write an engaging social media caption with emojis for: ")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(
    sessions: List<AiChatSession>,
    activeSessionId: String?,
    isSending: Boolean,
    progressLabel: String = "Thinking...",
    errorBanner: AiErrorBanner?,
    hasGeminiKey: Boolean,
    hasAnyChatKey: Boolean = hasGeminiKey,
    attachedImagePath: String? = null,
    isPreparingImage: Boolean = false,
    attachedVideo: PreparedVideoAttachment? = null,
    isPreparingVideo: Boolean = false,
    isRecordingVoice: Boolean = false,
    isTranscribingVoice: Boolean = false,
    transcribedDraftText: String? = null,
    onAttachImage: (Uri) -> Unit = {},
    onClearAttachedImage: () -> Unit = {},
    onAttachVideo: (Uri) -> Unit = {},
    onClearAttachedVideo: () -> Unit = {},
    onToggleVoiceRecording: () -> Unit = {},
    onConsumeTranscribedDraft: () -> Unit = {},
    onVoicePermissionDenied: () -> Unit = {},
    onCancelVoiceRecording: () -> Unit = {},
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onSaveImage: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onDismissError: () -> Unit
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var inputText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showMicRationale by remember { mutableStateOf(false) }
    var copiedMessageId by remember { mutableStateOf<String?>(null) }
    var playingVideoPath by remember { mutableStateOf<String?>(null) }
    val ttsPlayer = remember(context) { ChatTtsPlayer(context) }
    val speakingMessageId by ttsPlayer.speakingMessageId.collectAsStateWithLifecycle()
    val chatImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }
    val fallbackChatImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }
    val chatVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachVideo(uri)
    }
    val fallbackChatVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onAttachVideo(uri)
    }
    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleVoiceRecording() else onVoicePermissionDenied()
    }

    LaunchedEffect(transcribedDraftText) {
        val draft = transcribedDraftText?.trim().orEmpty()
        if (draft.isNotEmpty()) {
            // Put transcribed text into input box so the user can review and press send manually (no auto-send)
            inputText = if (inputText.isBlank()) draft else "${inputText.trimEnd()} $draft"
            onConsumeTranscribedDraft()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onCancelVoiceRecording()
            ttsPlayer.release()
        }
    }

    val activeSession = remember(sessions, activeSessionId) {
        sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()
    }
    val messages = activeSession?.messages.orEmpty()
    val lastTextLength = messages.lastOrNull()?.text?.length ?: 0
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, lastTextLength, isSending) {
        if (messages.isNotEmpty() || isSending) {
            val totalItems = messages.size + if (isSending) 1 else 0
            listState.animateScrollToItem((totalItems - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(copiedMessageId) {
        if (copiedMessageId != null) {
            delay(1800)
            copiedMessageId = null
        }
    }

    fun copyText(message: AiChatMessage) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("AI Reply", message.text))
        copiedMessageId = message.id
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("ai_chat_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = StudioTextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Chat",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = StudioTextPrimary
                )
                Text(
                    text = "Urdu • Roman Urdu • English",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioNeon,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = { showHistorySheet = true },
                modifier = Modifier.testTag("ai_chat_history_button")
            ) {
                Icon(Icons.Rounded.History, contentDescription = "Chat history", tint = StudioTextSecondary)
            }
            IconButton(
                onClick = onNewChat,
                modifier = Modifier.testTag("ai_chat_new_button")
            ) {
                Icon(Icons.Rounded.AddComment, contentDescription = "New chat", tint = StudioNeon)
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("ai_chat_settings_button")
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = "API Settings", tint = StudioTextSecondary)
            }
        }

        // Quick action chips
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .padding(bottom = 10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(QUICK_ACTIONS) { action ->
                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, StudioNeon.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            val current = inputText.trim()
                            if (current.isNotEmpty() && !isSending) {
                                onSendMessage("${action.promptPrefix}$current")
                                inputText = ""
                            } else {
                                inputText = action.promptPrefix
                            }
                        }
                        .testTag("quick_chip_${action.label.lowercase().replace(' ', '_')}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = StudioTextPrimary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Key missing hint bar
        if (!hasAnyChatKey && errorBanner == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Add a Groq, Cloudflare, or Gemini API key in Settings to start chatting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioNeon,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenSettings) {
                    Text("Settings", color = StudioNeon, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Error banner (shows real debug details underneath ONLY when Debug Mode is ON)
        errorBanner?.let { banner ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioError.copy(alpha = 0.14f))
                    .border(1.dp, StudioError.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError, modifier = Modifier.size(18.dp))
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
                            modifier = Modifier.testTag("ai_chat_retry_button")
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
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = StudioTextSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioSurface)
                            .padding(8.dp)
                            .testTag("ai_chat_debug_details")
                    )
                }
            }
        }

        // Messages area
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp, start = 20.dp, end = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(StudioNeon.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(28.dp))
                        }
                        Text(
                            text = "Ask anything in Urdu, Roman Urdu, or English",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = StudioTextPrimary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Tap Script Likho, Title Banao, Hashtags, or Caption above for quick video ideas.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    ChatBubbleItem(
                        message = msg,
                        copied = copiedMessageId == msg.id,
                        isSpeaking = speakingMessageId == msg.id,
                        onCopy = { copyText(msg) },
                        onToggleSpeak = { ttsPlayer.toggleSpeak(msg.id, msg.text) },
                        onSaveImage = onSaveImage,
                        onPlayVideo = { path -> playingVideoPath = path }
                    )
                }
            }

            if (isSending) {
                item {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = StudioNeon, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Text(progressLabel, style = MaterialTheme.typography.bodyMedium, color = StudioTextSecondary)
                    }
                }
            }
        }

        // Attached image preview strip (shown only when user picks an image)
        if (!attachedImagePath.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioPanel)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AsyncImage(
                    model = File(attachedImagePath),
                    contentDescription = "Attached image preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, StudioNeon, RoundedCornerShape(10.dp))
                )
                Text(
                    text = "Image attached • ask anything about it",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioNeon,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onClearAttachedImage,
                    modifier = Modifier.testTag("ai_chat_remove_image_button")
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
                            contentDescription = "Remove attached image",
                            tint = StudioTextPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Attached video preview strip (shown when user picks a video)
        if (attachedVideo != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioPanel)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioSurface)
                        .border(1.dp, StudioNeon, RoundedCornerShape(10.dp))
                        .clickable { playingVideoPath = attachedVideo.videoFile.absolutePath },
                    contentAlignment = Alignment.Center
                ) {
                    if (attachedVideo.thumbnailFile.exists()) {
                        AsyncImage(
                            model = attachedVideo.thumbnailFile,
                            contentDescription = "Attached video preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA060913)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Video attached • ${VideoUnderstandingHelper.formatDurationMmSs(attachedVideo.durationSec)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioNeon,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Tap Send to analyze frames & audio",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextMuted,
                        maxLines = 1
                    )
                }
                IconButton(
                    onClick = onClearAttachedVideo,
                    modifier = Modifier.testTag("ai_chat_remove_video_button")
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
                            contentDescription = "Remove attached video",
                            tint = StudioTextPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Bottom input bar
        val canSend = (inputText.isNotBlank() || !attachedImagePath.isNullOrBlank() || attachedVideo != null) &&
            !isSending && !isPreparingImage && !isPreparingVideo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioPanel)
                .border(1.dp, StudioBorder)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(StudioSurface)
                    .border(1.dp, if (attachedImagePath != null) StudioNeon else StudioBorder, CircleShape)
                    .clickable(enabled = !isSending && !isPreparingImage && !isPreparingVideo) {
                        runCatching {
                            chatImagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }.onFailure {
                            runCatching { fallbackChatImagePicker.launch("image/*") }
                        }
                    }
                    .testTag("ai_chat_attach_image_button"),
                contentAlignment = Alignment.Center
            ) {
                if (isPreparingImage) {
                    CircularProgressIndicator(
                        color = StudioNeon,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Attach image from gallery",
                        tint = StudioNeon,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Video attach button (Part C)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(StudioSurface)
                    .border(1.dp, if (attachedVideo != null) StudioNeon else StudioBorder, CircleShape)
                    .clickable(enabled = !isSending && !isPreparingImage && !isPreparingVideo) {
                        runCatching {
                            chatVideoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        }.onFailure {
                            runCatching { fallbackChatVideoPicker.launch("video/*") }
                        }
                    }
                    .testTag("ai_chat_attach_video_button"),
                contentAlignment = Alignment.Center
            ) {
                if (isPreparingVideo) {
                    CircularProgressIndicator(
                        color = StudioNeon,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = "Attach video from gallery",
                        tint = StudioNeon,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    Text(
                        "Urdu / Roman / English likhein...",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                maxLines = 1,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = StudioNeon,
                    unfocusedBorderColor = StudioBorder,
                    focusedTextColor = StudioTextPrimary,
                    unfocusedTextColor = StudioTextPrimary,
                    focusedContainerColor = StudioSurface,
                    unfocusedContainerColor = StudioSurface
                ),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = if (containsUrduOrArabic(inputText)) UrduArabicFontFamily else InterFontFamily
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp, max = 56.dp)
                    .testTag("ai_chat_input")
            )

            // Groq Voice microphone button (records audio -> Whisper transcription into input box, never auto-sends)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isRecordingVoice) StudioError.copy(alpha = 0.2f) else StudioSurface)
                    .border(
                        1.dp,
                        when {
                            isRecordingVoice -> StudioError
                            isTranscribingVoice -> StudioNeon
                            else -> StudioBorder
                        },
                        CircleShape
                    )
                    .clickable(enabled = !isSending && !isTranscribingVoice) {
                        if (isRecordingVoice) {
                            onToggleVoiceRecording()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                onToggleVoiceRecording()
                            } else {
                                showMicRationale = true
                            }
                        }
                    }
                    .testTag("ai_chat_mic_button"),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isTranscribingVoice -> {
                        CircularProgressIndicator(
                            color = StudioNeon,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    isRecordingVoice -> {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop recording voice",
                            tint = StudioError,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Record voice message",
                            tint = StudioNeon,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (canSend) StudioNeon else StudioSurface)
                    .clickable(enabled = canSend) {
                        val toSend = inputText
                        inputText = ""
                        onSendMessage(toSend)
                    }
                    .testTag("ai_chat_send_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send message",
                    tint = if (canSend) StudioOnPrimary else StudioTextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = StudioPanel
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chat History",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = StudioTextPrimary
                    )
                    TextButton(onClick = {
                        onNewChat()
                        showHistorySheet = false
                    }) {
                        Text("+ New Chat", color = StudioNeon)
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        val selected = session.id == activeSession?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) StudioNeon.copy(alpha = 0.14f) else StudioSurface)
                                .border(1.dp, if (selected) StudioNeon else StudioBorder, RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectSession(session.id)
                                    showHistorySheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StudioTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${session.messages.size} messages",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextMuted
                                )
                            }
                            IconButton(onClick = { onDeleteSession(session.id) }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete chat",
                                    tint = StudioError.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
    if (showMicRationale) {
        UrduPermissionDialog(
            kind = PermissionRationaleKind.MICROPHONE,
            onAllow = {
                showMicRationale = false
                recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onDismiss = { showMicRationale = false }
        )
    }
    playingVideoPath?.let { path ->
        val file = File(path)
        if (file.exists()) {
            Dialog(
                onDismissRequest = { playingVideoPath = null },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(StudioBg)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    SurfaceSafeVideoPlayer(
                        file = file,
                        isLooping = false,
                        autoPlay = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                    )
                    IconButton(
                        onClick = { playingVideoPath = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(CircleShape)
                            .background(StudioPanel)
                            .border(1.dp, StudioBorder, CircleShape)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close video player", tint = StudioTextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: AiChatMessage,
    copied: Boolean,
    isSpeaking: Boolean,
    onCopy: () -> Unit,
    onToggleSpeak: () -> Unit,
    onSaveImage: (String) -> Unit,
    onPlayVideo: (String) -> Unit
) {
    val isUser = message.role == "user"
    val isRtl = message.isRtl || containsUrduOrArabic(message.text)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp
                    )
                )
                .background(if (isUser) StudioAccent.copy(alpha = 0.25f) else StudioPanel)
                .border(
                    1.dp,
                    if (isUser) StudioAccent.copy(alpha = 0.6f) else StudioBorder,
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp
                    )
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val videoPath = message.videoPath
            val hasExistingVideo = !videoPath.isNullOrBlank() && File(videoPath).exists()
            val imagePath = message.imagePath
            val hasExistingImage = !imagePath.isNullOrBlank() && File(imagePath).exists()
            if (hasExistingVideo) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioSurface)
                        .clickable { onPlayVideo(videoPath!!) }
                        .testTag("chat_video_bubble_thumbnail")
                ) {
                    if (hasExistingImage) {
                        AsyncImage(
                            model = File(imagePath!!),
                            contentDescription = "Attached video thumbnail",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color(0xB3060913)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play video",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    if (message.videoDurationSec > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xBB060913))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = VideoUnderstandingHelper.formatDurationMmSs(message.videoDurationSec),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = Color.White
                            )
                        }
                    }
                }
            } else if (hasExistingImage) {
                AsyncImage(
                    model = File(imagePath!!),
                    contentDescription = if (isUser) "Attached image" else "AI generated image",
                    contentScale = if (isUser) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isUser) 180.dp else 260.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
            CompositionLocalProvider(
                LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                Text(
                    text = message.text,
                    fontFamily = if (isRtl) UrduArabicFontFamily else InterFontFamily,
                    fontSize = if (isRtl) 16.sp else 14.sp,
                    lineHeight = if (isRtl) 26.sp else 20.sp,
                    color = StudioTextPrimary,
                    textAlign = if (isRtl) TextAlign.Right else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!isUser) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    if (hasExistingImage) {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSaveImage(imagePath!!) }
                                .testTag("save_chat_image_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Save image to gallery",
                                    tint = StudioNeon,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Save",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StudioTextPrimary
                                )
                            }
                        }
                    }
                    Surface(
                        color = if (isSpeaking) StudioAccent.copy(alpha = 0.25f) else StudioSurface,
                        shape = RoundedCornerShape(8.dp),
                        border = if (isSpeaking) BorderStroke(1.dp, StudioNeon) else null,
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleSpeak)
                            .testTag("listen_reply_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                contentDescription = if (isSpeaking) "Stop listening" else "Listen to reply",
                                tint = if (isSpeaking) StudioError else StudioNeon,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isSpeaking) "Stop" else "Sunain",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSpeaking) StudioTextPrimary else StudioTextSecondary
                            )
                        }
                    }
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCopy)
                            .testTag("copy_reply_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy reply",
                                tint = if (copied) StudioSuccess else StudioNeon,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (copied) "Copied" else "Copy",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (copied) StudioSuccess else StudioTextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}
