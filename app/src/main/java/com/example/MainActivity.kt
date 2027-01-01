package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.AspectRatioPreset
import com.example.model.MediaKind
import com.example.ui.components.AddAudioSheet
import com.example.ui.components.ExportSheet
import com.example.ui.components.PermissionRationaleKind
import com.example.ui.components.UrduPermissionDialog
import com.example.ui.screens.AiChatScreen
import com.example.ui.screens.AiImageScreen
import com.example.ui.screens.AiStudioScreen
import com.example.ui.screens.AiVideoGeneratorScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsKeysScreen
import com.example.ui.theme.SalmanStudioTheme
import com.example.ui.theme.StudioBg
import com.example.viewmodel.PersonalAiViewModel
import com.example.viewmodel.StudioScreen
import com.example.viewmodel.StudioViewModel
import com.example.viewmodel.VideoGeneratorViewModel
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 0: Install crash safety recorder so unexpected errors show on screen next launch
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                getSharedPreferences("salman_crash_guard", Context.MODE_PRIVATE)
                    .edit()
                    .putString("last_crash_msg", throwable.localizedMessage ?: throwable::class.java.simpleName)
                    .commit()
            }
            previousHandler?.uncaughtException(thread, throwable)
        }

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels
        configureAppCheck(this, intent)

        // STEP 2: Full edge-to-edge display with dark #0F0F1A status & navigation bars and light icons
        val darkBar = AndroidColor.parseColor("#0F0F1A")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(darkBar),
            navigationBarStyle = SystemBarStyle.dark(darkBar)
        )

        // STEP 3: Render Compose Studio UI with branded splash overlay
        setContent {
            SalmanStudioTheme {
                var showSplash by remember { mutableStateOf(true) }
                Box(modifier = Modifier.fillMaxSize()) {
                    SalmanStudioApp()
                    com.example.ui.components.SalmanSplashOverlay(
                        visible = showSplash,
                        onFinished = { showSplash = false }
                    )
                }
            }
        }
    }
}

@Composable
fun SalmanStudioApp(
    viewModel: StudioViewModel = viewModel(),
    personalAiViewModel: PersonalAiViewModel = viewModel(),
    videoGeneratorViewModel: VideoGeneratorViewModel = viewModel()
) {
    val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val selectedClipId by viewModel.selectedClipId.collectAsStateWithLifecycle()
    val playheadSec by viewModel.playheadSec.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val zoom by viewModel.timelineZoomPxPerSec.collectAsStateWithLifecycle()
    val activeToolTab by viewModel.activeToolTab.collectAsStateWithLifecycle()
    val aiToolTab by viewModel.aiToolTab.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val aiTaskState by viewModel.aiTaskState.collectAsStateWithLifecycle()
    val autoEditPlan by viewModel.autoEditPlan.collectAsStateWithLifecycle()
    val scriptScenes by viewModel.scriptScenes.collectAsStateWithLifecycle()
    val scriptSceneAssets by viewModel.scriptSceneAssets.collectAsStateWithLifecycle()
    val captionCues by viewModel.captionCues.collectAsStateWithLifecycle()
    val referenceVideo by viewModel.referenceVideo.collectAsStateWithLifecycle()
    val isPreparingReferenceVideo by viewModel.isPreparingReferenceVideo.collectAsStateWithLifecycle()

    val showExportSheet by viewModel.showExportSheet.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()

    val isAudioExtracting by viewModel.isAudioExtracting.collectAsStateWithLifecycle()
    val isRecordingVoiceOver by viewModel.isRecordingVoiceOver.collectAsStateWithLifecycle()
    var showAddAudioSheet by remember { mutableStateOf(false) }

    // Personal AI section state (local encrypted keys + chat + image generation)
    val savedAiKeys by personalAiViewModel.keys.collectAsStateWithLifecycle()
    val geminiTestState by personalAiViewModel.geminiTestState.collectAsStateWithLifecycle()
    val cloudflareTestState by personalAiViewModel.cloudflareTestState.collectAsStateWithLifecycle()
    val groqTestState by personalAiViewModel.groqTestState.collectAsStateWithLifecycle()
    val agnesTestState by personalAiViewModel.agnesTestState.collectAsStateWithLifecycle()
    val bigModelTestState by personalAiViewModel.bigModelTestState.collectAsStateWithLifecycle()
    val clodTestState by personalAiViewModel.clodTestState.collectAsStateWithLifecycle()
    val magicHourTestState by personalAiViewModel.magicHourTestState.collectAsStateWithLifecycle()
    val pixabayTestState by personalAiViewModel.pixabayTestState.collectAsStateWithLifecycle()
    val freesoundTestState by personalAiViewModel.freesoundTestState.collectAsStateWithLifecycle()
    val logoWatermarkEnabled by personalAiViewModel.logoWatermarkEnabled.collectAsStateWithLifecycle()
    val settingsNotice by personalAiViewModel.settingsNotice.collectAsStateWithLifecycle()
    val debugMode by personalAiViewModel.debugMode.collectAsStateWithLifecycle()
    val attemptLogs by personalAiViewModel.attemptLogs.collectAsStateWithLifecycle()
    val chatSessions by personalAiViewModel.chatSessions.collectAsStateWithLifecycle()
    val activeSessionId by personalAiViewModel.activeSessionId.collectAsStateWithLifecycle()
    val isChatSending by personalAiViewModel.isChatSending.collectAsStateWithLifecycle()
    val chatProgressLabel by personalAiViewModel.chatProgressLabel.collectAsStateWithLifecycle()
    val chatError by personalAiViewModel.chatError.collectAsStateWithLifecycle()
    val pendingChatImagePath by personalAiViewModel.pendingChatImagePath.collectAsStateWithLifecycle()
    val isPreparingChatImage by personalAiViewModel.isPreparingChatImage.collectAsStateWithLifecycle()
    val pendingChatVideo by personalAiViewModel.pendingChatVideo.collectAsStateWithLifecycle()
    val isPreparingChatVideo by personalAiViewModel.isPreparingChatVideo.collectAsStateWithLifecycle()
    val isRecordingVoice by personalAiViewModel.isRecordingVoice.collectAsStateWithLifecycle()
    val isTranscribingVoice by personalAiViewModel.isTranscribingVoice.collectAsStateWithLifecycle()
    val transcribedDraftText by personalAiViewModel.transcribedDraftText.collectAsStateWithLifecycle()
    val selectedImageSize by personalAiViewModel.selectedSize.collectAsStateWithLifecycle()
    val selectedEditSize by personalAiViewModel.selectedEditSize.collectAsStateWithLifecycle()
    val selectedImageStyle by personalAiViewModel.selectedStyle.collectAsStateWithLifecycle()
    val isGeneratingImage by personalAiViewModel.isGeneratingImage.collectAsStateWithLifecycle()
    val imageProgressStep by personalAiViewModel.imageProgressStep.collectAsStateWithLifecycle()
    val imageError by personalAiViewModel.imageError.collectAsStateWithLifecycle()
    val activeGeneratedImage by personalAiViewModel.activeImage.collectAsStateWithLifecycle()
    val imageHistory by personalAiViewModel.imageHistory.collectAsStateWithLifecycle()
    val pendingEditImagePath by personalAiViewModel.pendingEditImagePath.collectAsStateWithLifecycle()
    val isPreparingEditImage by personalAiViewModel.isPreparingEditImage.collectAsStateWithLifecycle()
    val aiActionMessage by personalAiViewModel.actionMessage.collectAsStateWithLifecycle()

    // AI Video Generator state
    val videoMode by videoGeneratorViewModel.mode.collectAsStateWithLifecycle()
    val videoPrompt by videoGeneratorViewModel.prompt.collectAsStateWithLifecycle()
    val videoInputImagePath by videoGeneratorViewModel.inputImagePath.collectAsStateWithLifecycle()
    val videoIsPreparingImage by videoGeneratorViewModel.isPreparingImage.collectAsStateWithLifecycle()
    val videoAspectRatio by videoGeneratorViewModel.aspectRatio.collectAsStateWithLifecycle()
    val videoDurationSec by videoGeneratorViewModel.durationSec.collectAsStateWithLifecycle()
    val videoFastMode by videoGeneratorViewModel.fastMode.collectAsStateWithLifecycle()
    val videoAutoVoice by videoGeneratorViewModel.autoVoiceEnabled.collectAsStateWithLifecycle()
    val videoDialogueText by videoGeneratorViewModel.dialogueText.collectAsStateWithLifecycle()
    val videoSelectedVoice by videoGeneratorViewModel.selectedVoice.collectAsStateWithLifecycle()
    val videoVoiceLanguage by videoGeneratorViewModel.voiceLanguage.collectAsStateWithLifecycle()
    val videoIsPreviewingVoice by videoGeneratorViewModel.isPreviewingVoice.collectAsStateWithLifecycle()
    val videoPlayingPreviewId by videoGeneratorViewModel.voicePreviewPlayer.playingId.collectAsStateWithLifecycle()
    val videoIsGenerating by videoGeneratorViewModel.isGenerating.collectAsStateWithLifecycle()
    val videoElapsedSeconds by videoGeneratorViewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val videoProgressPercent by videoGeneratorViewModel.progressPercent.collectAsStateWithLifecycle()
    val videoStatusText by videoGeneratorViewModel.statusText.collectAsStateWithLifecycle()
    val videoErrorMessage by videoGeneratorViewModel.errorMessage.collectAsStateWithLifecycle()
    val videoResult by videoGeneratorViewModel.resultVideo.collectAsStateWithLifecycle()
    val videoVoiceRetryMessage by videoGeneratorViewModel.voiceRetryMessage.collectAsStateWithLifecycle()
    val videoIsRetryingVoice by videoGeneratorViewModel.isRetryingVoice.collectAsStateWithLifecycle()
    val videoPendingDownload by videoGeneratorViewModel.pendingDownload.collectAsStateWithLifecycle()
    val videoActionMessage by videoGeneratorViewModel.actionMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(settingsNotice) {
        settingsNotice?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            personalAiViewModel.clearSettingsNotice()
        }
    }

    LaunchedEffect(aiActionMessage) {
        aiActionMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            personalAiViewModel.clearActionMessage()
        }
    }

    LaunchedEffect(videoActionMessage) {
        videoActionMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            videoGeneratorViewModel.clearActionMessage()
        }
    }

    // Zero-permission Android Photo Picker for up to 10 images & videos in selection order
    val visualPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importMediaUris(uris, MediaKind.VIDEO)
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.importMediaUri(uri, MediaKind.AUDIO)
    }

    val extractVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.extractAndAddAudioFromVideo(uri)
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    var showEditorMicRationale by remember { mutableStateOf(false) }
    var showExportNotifRationale by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("salman_crash_guard", Context.MODE_PRIVATE)
        val lastCrash = prefs.getString("last_crash_msg", null)
        if (!lastCrash.isNullOrBlank()) {
            prefs.edit().remove("last_crash_msg").apply()
            snackbarHostState.showSnackbar("App recovered from an error: $lastCrash")
        }
    }

    val autoEditPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.runInstantCapCutAutoEdit(uris)
    }

    val exportNotifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.openExportSheet()
    }

    val voiceOverMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceOverRecording()
        } else {
            viewModel.reportMicPermissionDenied()
        }
    }

    Scaffold(
        containerColor = StudioBg,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (screen) {
                StudioScreen.HOME -> {
                    HomeScreen(
                        projects = projects,
                        onOpenProject = viewModel::openProject,
                        onCreateProject = viewModel::createNewProject,
                        onLoadDemo = viewModel::loadDemoProject,
                        onImportQuickMedia = {
                            visualPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onOpenAiTool = { tab -> viewModel.openAiStudio(tab, null) },
                        onOpenAiChat = viewModel::openAiChat,
                        onOpenAiImage = viewModel::openAiImage,
                        onOpenAiVideo = viewModel::openAiVideo,
                        onOpenSettings = viewModel::openSettings,
                        onDuplicateProject = viewModel::duplicateProject,
                        onDeleteProject = viewModel::deleteProject
                    )
                }

                StudioScreen.EDITOR -> {
                    val proj = activeProject
                    if (proj == null) {
                        viewModel.navigateHome()
                    } else {
                        EditorScreen(
                            project = proj,
                            selectedClipId = selectedClipId,
                            playheadSec = playheadSec,
                            isPlaying = isPlaying,
                            zoomPxPerSec = zoom,
                            activeToolTab = activeToolTab,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onBack = viewModel::navigateBack,
                            onRenameProject = viewModel::renameActiveProject,
                            onCycleAspectRatio = {
                                val presets = AspectRatioPreset.entries
                                val next = presets[(presets.indexOf(proj.settings.aspectRatio) + 1) % presets.size]
                                viewModel.setAspectRatio(next)
                            },
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            onAutoEdit = {
                                runCatching {
                                    autoEditPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                }
                            },
                            onOpenExport = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    showExportNotifRationale = true
                                } else {
                                    viewModel.openExportSheet()
                                }
                            },
                            onTogglePlay = viewModel::togglePlayback,
                            onRewind = viewModel::rewindToStart,
                            onStepFrame = viewModel::stepFrame,
                            onSeek = viewModel::seekTo,
                            onPlaybackTimeSync = viewModel::onPlayerTimeSync,
                            onDisableHdOnError = { clipId ->
                                viewModel.selectClip(clipId)
                                viewModel.updateSelectedClip(recordHistory = false) { it.copy(hdEnhanced = false) }
                            },
                            onToggleSnap = viewModel::toggleSnap,
                            onSetZoom = viewModel::setTimelineZoom,
                            onSelectClip = viewModel::selectClip,
                            onMoveClip = { id, dt -> viewModel.moveClipBy(id, dt) },
                            onReorderVideoClip = viewModel::reorderVideoClip,
                            onToggleTrackMute = viewModel::toggleTrackMute,
                            onToggleTrackHidden = viewModel::toggleTrackHidden,
                            onToggleTrackLock = viewModel::toggleTrackLock,
                            onSelectToolTab = viewModel::selectToolTab,
                            onImportVisual = {
                                visualPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            onImportAudio = { showAddAudioSheet = true },
                            onAddDemoScene = viewModel::addDemoSceneClip,
                            onAppendAsset = { asset -> viewModel.appendAssetToTimeline(asset) },
                            onSplit = viewModel::splitSelectedOrActiveAtPlayhead,
                            onDuplicate = viewModel::duplicateSelectedClip,
                            onDelete = viewModel::deleteSelectedClip,
                            onAddText = viewModel::addTextClip,
                            onAddSticker = viewModel::addStickerClip,
                            isRecordingVoiceOver = isRecordingVoiceOver,
                            onToggleVoiceOverRecord = {
                                if (isRecordingVoiceOver) {
                                    viewModel.stopVoiceOverRecording()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        viewModel.startVoiceOverRecording()
                                    } else {
                                        showEditorMicRationale = true
                                    }
                                }
                            },
                            onUpdateClip = viewModel::updateSelectedClip,
                            onSetClipSpeed = viewModel::setSelectedClipSpeed,
                            onSetClipDuration = viewModel::setSelectedClipDuration,
                            onSetClipFitMode = viewModel::setSelectedClipFitMode,
                            onToggleHdEnhance = viewModel::toggleSelectedClipHdEnhance,
                            onAddKeyframe = viewModel::addKeyframeAtPlayhead,
                            onClearKeyframes = viewModel::clearSelectedKeyframes,
                            onUpdateBranding = viewModel::updateBranding
                        )
                    }
                }

                StudioScreen.AI_STUDIO -> {
                    AiStudioScreen(
                        project = activeProject,
                        activeTab = aiToolTab,
                        aiTaskState = aiTaskState,
                        autoEditPlan = autoEditPlan,
                        scriptScenes = scriptScenes,
                        scriptSceneAssets = scriptSceneAssets,
                        captionCues = captionCues,
                        referenceVideo = referenceVideo,
                        isPreparingReferenceVideo = isPreparingReferenceVideo,
                        onAttachReferenceVideo = viewModel::attachReferenceVideo,
                        onClearReferenceVideo = viewModel::clearReferenceVideo,
                        onBack = viewModel::navigateBack,
                        onSelectTab = viewModel::selectAiTab,
                        onRunAutoEdit = viewModel::runAutoEdit,
                        onToggleDecision = viewModel::toggleDecisionAccepted,
                        onApplyAutoEdit = viewModel::applyAutoEditPlan,
                        onRunScript = viewModel::runScriptToVideo,
                        onGenerateSceneImages = viewModel::generateImagesForScriptScenes,
                        onApplyScript = viewModel::applyScriptScenes,
                        onRunCaptions = viewModel::runCaptionGenerator,
                        onApplyCaptions = viewModel::applyCaptionCues,
                        onRetry = viewModel::retryLastAiTask
                    )
                }

                StudioScreen.AI_CHAT -> {
                    AiChatScreen(
                        sessions = chatSessions,
                        activeSessionId = activeSessionId,
                        isSending = isChatSending,
                        progressLabel = chatProgressLabel,
                        errorBanner = chatError,
                        hasGeminiKey = savedAiKeys.hasGeminiKey,
                        hasAnyChatKey = savedAiKeys.hasGroqKey || savedAiKeys.hasCloudflareKeys || savedAiKeys.hasGeminiKey,
                        attachedImagePath = pendingChatImagePath,
                        isPreparingImage = isPreparingChatImage,
                        attachedVideo = pendingChatVideo,
                        isPreparingVideo = isPreparingChatVideo,
                        isRecordingVoice = isRecordingVoice,
                        isTranscribingVoice = isTranscribingVoice,
                        transcribedDraftText = transcribedDraftText,
                        onAttachImage = personalAiViewModel::attachChatImage,
                        onClearAttachedImage = personalAiViewModel::clearChatImage,
                        onAttachVideo = personalAiViewModel::attachChatVideo,
                        onClearAttachedVideo = personalAiViewModel::clearChatVideo,
                        onToggleVoiceRecording = personalAiViewModel::toggleVoiceRecording,
                        onConsumeTranscribedDraft = personalAiViewModel::consumeTranscribedDraft,
                        onVoicePermissionDenied = personalAiViewModel::reportVoicePermissionDenied,
                        onCancelVoiceRecording = personalAiViewModel::cancelVoiceRecording,
                        onBack = viewModel::navigateBack,
                        onOpenSettings = viewModel::openSettings,
                        onNewChat = personalAiViewModel::newChat,
                        onSelectSession = personalAiViewModel::selectChatSession,
                        onDeleteSession = personalAiViewModel::deleteChatSession,
                        onSendMessage = personalAiViewModel::sendChatMessage,
                        onSaveImage = personalAiViewModel::saveChatImageToGallery,
                        onRetry = personalAiViewModel::retryLastChatMessage,
                        onDismissError = personalAiViewModel::clearChatError
                    )
                }

                StudioScreen.AI_IMAGE -> {
                    AiImageScreen(
                        selectedSize = if (pendingEditImagePath != null) selectedEditSize else selectedImageSize,
                        selectedStyle = selectedImageStyle,
                        isGenerating = isGeneratingImage,
                        progressStep = imageProgressStep,
                        errorBanner = imageError,
                        activeImage = activeGeneratedImage,
                        history = imageHistory,
                        hasAllKeys = savedAiKeys.hasGeminiKey || savedAiKeys.hasCloudflareKeys,
                        attachedImagePath = pendingEditImagePath,
                        isPreparingImage = isPreparingEditImage,
                        debugMode = debugMode,
                        onAttachImage = personalAiViewModel::attachEditImage,
                        onClearAttachedImage = personalAiViewModel::clearEditImage,
                        onBack = viewModel::navigateBack,
                        onOpenSettings = viewModel::openSettings,
                        onSelectSize = personalAiViewModel::selectSize,
                        onSelectStyle = personalAiViewModel::selectStyle,
                        onGenerate = personalAiViewModel::generateImage,
                        onSelectHistoryImage = personalAiViewModel::selectActiveImage,
                        onSaveToGallery = personalAiViewModel::saveImageToGallery,
                        onAddToTimeline = { record ->
                            viewModel.addGeneratedImageToTimeline(
                                file = File(record.filePath),
                                name = record.originalPrompt.ifBlank { "AI Image" },
                                width = record.width,
                                height = record.height,
                                mimeType = record.mimeType,
                                durationSec = 5f
                            )
                        },
                        onUseInVideo = { record ->
                            videoGeneratorViewModel.selectGeneratedImage(record.filePath)
                            viewModel.openAiVideo()
                        },
                        onShareImage = personalAiViewModel::shareImage,
                        onDeleteImage = personalAiViewModel::deleteGeneratedImage,
                        onRetry = personalAiViewModel::retryLastImageTask,
                        onDismissError = personalAiViewModel::clearImageError
                    )
                }

                StudioScreen.AI_VIDEO -> {
                    AiVideoGeneratorScreen(
                        mode = videoMode,
                        prompt = videoPrompt,
                        inputImagePath = videoInputImagePath,
                        isPreparingImage = videoIsPreparingImage,
                        aspectRatio = videoAspectRatio,
                        durationSec = videoDurationSec,
                        fastMode = videoFastMode,
                        autoVoiceEnabled = videoAutoVoice,
                        dialogueText = videoDialogueText,
                        selectedVoice = videoSelectedVoice,
                        voiceLanguage = videoVoiceLanguage,
                        isPreviewingVoice = videoIsPreviewingVoice,
                        isPlayingVoicePreview = videoPlayingPreviewId == "voice_preview",
                        isGenerating = videoIsGenerating,
                        elapsedSeconds = videoElapsedSeconds,
                        progressPercent = videoProgressPercent,
                        statusText = videoStatusText,
                        errorMessage = videoErrorMessage,
                        resultVideo = videoResult,
                        voiceRetryMessage = videoVoiceRetryMessage,
                        isRetryingVoice = videoIsRetryingVoice,
                        pendingDownload = videoPendingDownload,
                        imageHistory = imageHistory,
                        onBack = viewModel::navigateBack,
                        onModeChange = videoGeneratorViewModel::setMode,
                        onPromptChange = videoGeneratorViewModel::setPrompt,
                        onAttachGalleryImage = videoGeneratorViewModel::attachGalleryImage,
                        onSelectGeneratedImage = videoGeneratorViewModel::selectGeneratedImage,
                        onClearInputImage = videoGeneratorViewModel::clearInputImage,
                        onSelectRatio = videoGeneratorViewModel::setAspectRatio,
                        onSelectDuration = videoGeneratorViewModel::setDurationSec,
                        onToggleFastMode = videoGeneratorViewModel::setFastMode,
                        onToggleAutoVoice = videoGeneratorViewModel::setAutoVoiceEnabled,
                        onDialogueChange = videoGeneratorViewModel::setDialogueText,
                        onSelectVoice = videoGeneratorViewModel::setSelectedVoice,
                        onSelectVoiceLanguage = videoGeneratorViewModel::setVoiceLanguage,
                        onPreviewVoice = videoGeneratorViewModel::previewVoice,
                        onGenerate = videoGeneratorViewModel::generateVideo,
                        onCancel = videoGeneratorViewModel::cancelGeneration,
                        onRetry = videoGeneratorViewModel::makeAgain,
                        onRetryVoiceOnly = videoGeneratorViewModel::retryVoiceOnly,
                        onResumeDownload = videoGeneratorViewModel::resumePendingVideoDownload,
                        onSaveToGallery = videoGeneratorViewModel::saveResultToGallery,
                        onShare = videoGeneratorViewModel::shareResult,
                        onMakeAgain = videoGeneratorViewModel::makeAgain,
                        onChangeDurationAndRegenerate = videoGeneratorViewModel::changeDurationAndRegenerate
                    )
                }

                StudioScreen.SETTINGS -> {
                    SettingsKeysScreen(
                        savedKeys = savedAiKeys,
                        geminiTestState = geminiTestState,
                        cloudflareTestState = cloudflareTestState,
                        groqTestState = groqTestState,
                        agnesTestState = agnesTestState,
                        bigModelTestState = bigModelTestState,
                        clodTestState = clodTestState,
                        magicHourTestState = magicHourTestState,
                        pixabayTestState = pixabayTestState,
                        freesoundTestState = freesoundTestState,
                        logoWatermarkEnabled = logoWatermarkEnabled,
                        debugMode = debugMode,
                        attemptLogs = attemptLogs,
                        onToggleLogoWatermark = personalAiViewModel::setLogoWatermarkEnabled,
                        onToggleDebugMode = personalAiViewModel::setDebugMode,
                        onClearAttemptLogs = personalAiViewModel::clearAttemptLogs,
                        onBack = viewModel::navigateBack,
                        onSaveGeminiKey = personalAiViewModel::saveGeminiKey,
                        onTestGemini = personalAiViewModel::testGeminiConnection,
                        onSaveCloudflareKeys = personalAiViewModel::saveCloudflareKeys,
                        onTestCloudflare = personalAiViewModel::testCloudflareConnection,
                        onSaveGroqKey = personalAiViewModel::saveGroqKey,
                        onTestGroq = personalAiViewModel::testGroqConnection,
                        onSaveAgnesKey = personalAiViewModel::saveAgnesKey,
                        onTestAgnes = personalAiViewModel::testAgnesConnection,
                        onSaveBigModelKey = personalAiViewModel::saveBigModelKey,
                        onTestBigModel = personalAiViewModel::testBigModelConnection,
                        onSaveClodKey = personalAiViewModel::saveClodKey,
                        onTestClod = personalAiViewModel::testClodConnection,
                        onSaveMagicHourKey = personalAiViewModel::saveMagicHourKey,
                        onTestMagicHour = personalAiViewModel::testMagicHourConnection,
                        onSavePixabayKey = personalAiViewModel::savePixabayKey,
                        onTestPixabay = personalAiViewModel::testPixabayConnection,
                        onSaveFreesoundKey = personalAiViewModel::saveFreesoundKey,
                        onTestFreesound = personalAiViewModel::testFreesoundConnection
                    )
                }
            }
        }
    }

    if (showAddAudioSheet) {
        AddAudioSheet(
            isExtracting = isAudioExtracting,
            pixabayApiKey = savedAiKeys.pixabayApiKey,
            freesoundApiKey = savedAiKeys.freesoundApiKey,
            onDismiss = { showAddAudioSheet = false },
            onPickMyMusic = { audioPickerLauncher.launch("audio/*") },
            onAddSoundEffect = viewModel::addSoundEffectClip,
            onAddLibraryAudio = { file, title, durSec, vol ->
                viewModel.addAudioFileClip(file, title, durSec, vol)
            },
            onPickVideoToExtract = {
                extractVideoLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            }
        )
    }

    if (showExportSheet && activeProject != null) {
        ExportSheet(
            project = activeProject!!,
            exportState = exportState,
            onDismiss = viewModel::closeExportSheet,
            onCancelExport = viewModel::cancelExport,
            onSaveToGallery = viewModel::saveExportedToGallery,
            onExportMp4 = viewModel::exportMp4,
            onExportPng = viewModel::exportPngFrame,
            onExportSrt = viewModel::exportSrt,
            onExportJson = viewModel::exportProjectJson
        )
    }

    if (showEditorMicRationale) {
        UrduPermissionDialog(
            kind = PermissionRationaleKind.MICROPHONE,
            onAllow = {
                showEditorMicRationale = false
                voiceOverMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onDismiss = { showEditorMicRationale = false }
        )
    }

    if (showExportNotifRationale) {
        UrduPermissionDialog(
            kind = PermissionRationaleKind.NOTIFICATIONS,
            onAllow = {
                showExportNotifRationale = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    exportNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.openExportSheet()
                }
            },
            onDismiss = {
                showExportNotifRationale = false
                viewModel.openExportSheet()
            }
        )
    }
}
