package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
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
import com.example.ui.screens.AiStudioScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.SalmanStudioTheme
import com.example.ui.theme.StudioBg
import com.example.viewmodel.StudioScreen
import com.example.viewmodel.StudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels
        configureAppCheck(this, intent)

        // STEP 2: Full edge-to-edge display
        enableEdgeToEdge()

        // STEP 3: Render Compose Studio UI
        setContent {
            SalmanStudioTheme {
                SalmanStudioApp()
            }
        }
    }
}

@Composable
fun SalmanStudioApp(viewModel: StudioViewModel = viewModel()) {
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
    val captionCues by viewModel.captionCues.collectAsStateWithLifecycle()

    val showExportSheet by viewModel.showExportSheet.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()

    val isAudioExtracting by viewModel.isAudioExtracting.collectAsStateWithLifecycle()
    var showAddAudioSheet by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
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
                            onOpenExport = viewModel::openExportSheet,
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
                        captionCues = captionCues,
                        onBack = viewModel::navigateBack,
                        onSelectTab = viewModel::selectAiTab,
                        onRunAutoEdit = viewModel::runAutoEdit,
                        onToggleDecision = viewModel::toggleDecisionAccepted,
                        onApplyAutoEdit = viewModel::applyAutoEditPlan,
                        onRunScript = viewModel::runScriptToVideo,
                        onApplyScript = viewModel::applyScriptScenes,
                        onRunCaptions = viewModel::runCaptionGenerator,
                        onApplyCaptions = viewModel::applyCaptionCues
                    )
                }
            }
        }
    }

    if (showAddAudioSheet) {
        AddAudioSheet(
            isExtracting = isAudioExtracting,
            onDismiss = { showAddAudioSheet = false },
            onPickMyMusic = { audioPickerLauncher.launch("audio/*") },
            onAddSoundEffect = viewModel::addSoundEffectClip,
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
            onExportMp4 = viewModel::exportMp4,
            onExportPng = viewModel::exportPngFrame,
            onExportSrt = viewModel::exportSrt,
            onExportJson = viewModel::exportProjectJson
        )
    }
}
