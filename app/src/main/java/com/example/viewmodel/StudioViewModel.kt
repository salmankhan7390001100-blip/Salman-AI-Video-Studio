package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.graphics.Bitmap
import com.example.ai.AiAttemptLog
import com.example.ai.AiImageSize
import com.example.ai.AiKeyStore
import com.example.ai.AiResult
import com.example.ai.AudioRecorderHelper
import com.example.ai.PreparedVideoAttachment
import com.example.ai.SavedAiKeys
import com.example.ai.SharedAiService
import com.example.ai.SoundLibraryClient
import com.example.ai.VideoPrepareResult
import com.example.ai.VideoUnderstandingHelper
import com.example.audio.AudioTools
import com.example.audio.SoundEffectPreset
import java.io.ByteArrayOutputStream
import com.example.data.ProjectJsonCodec
import com.example.data.StudioDatabase
import com.example.data.StudioRepository
import com.example.export.VideoExporter
import com.example.model.AiEditPlan
import com.example.model.AiEditStyle
import com.example.model.AspectRatioPreset
import com.example.model.BrandLogoSettings
import com.example.model.CaptionCue
import com.example.model.ClipFitMode
import com.example.model.ColorFilterPreset
import com.example.model.EffectPreset
import com.example.model.ExportResolution
import com.example.model.Keyframe
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.ProjectSettings
import com.example.model.ScriptScenePlan
import com.example.model.TextAnimation
import com.example.model.TextFontOption
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.TransitionType
import com.example.model.VideoProject
import com.example.model.defaultTracks
import com.example.utils.buildWaveformPeaks
import com.example.utils.compactMagneticTrack
import com.example.utils.containsUrduOrArabic
import com.example.utils.createStarterDemoProject
import com.example.utils.detectAspectRatio
import com.example.utils.generateSrtContent
import com.example.utils.reorderMainVideoClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "StudioViewModel"
private const val MAX_HISTORY = 30

enum class StudioScreen { HOME, EDITOR, AI_STUDIO, AI_CHAT, AI_IMAGE, AI_VIDEO, SETTINGS }
enum class EditorToolTab(val label: String) {
    MEDIA("Media"),
    EDIT("Edit"),
    TEXT("Text"),
    FX("FX"),
    TRANSFORM("Transform"),
    BRAND("Brand"),
    AI("AI")
}

enum class AiToolTab(val label: String) {
    AUTO_EDIT("Auto Edit"),
    SCRIPT_TO_VIDEO("Script"),
    CAPTIONS("Captions")
}

sealed interface AiTaskState {
    data object Idle : AiTaskState
    data class Loading(val label: String) : AiTaskState
    data class Error(val message: String, val debugDetails: String = "") : AiTaskState
    data class Success(val message: String) : AiTaskState
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Working(
        val progress: Float,
        val status: String,
        val etaText: String = "",
        val elapsedSec: Long = 0L,
        val thumbUriString: String? = null,
        val thumbDrawableRes: String? = null
    ) : ExportState
    data class Done(
        val file: File,
        val mimeType: String,
        val label: String,
        val galleryUri: Uri? = null,
        val savedToGallery: Boolean = false,
        val durationSec: Float = 0f,
        val fileSizeBytes: Long = file.length()
    ) : ExportState
    data class Error(val message: String) : ExportState
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: StudioRepository by lazy {
        StudioRepository(StudioDatabase.getInstance(application).projectDao())
    }
    private val keyStore: AiKeyStore by lazy { AiKeyStore(application) }
    private var lastAiRetryAction: (() -> Unit)? = null

    val projects: StateFlow<List<VideoProject>> = repository.projects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentScreen = MutableStateFlow(StudioScreen.HOME)
    val currentScreen: StateFlow<StudioScreen> = _currentScreen.asStateFlow()

    private val _activeProject = MutableStateFlow<VideoProject?>(null)
    val activeProject: StateFlow<VideoProject?> = _activeProject.asStateFlow()

    private val _selectedClipId = MutableStateFlow<String?>(null)
    val selectedClipId: StateFlow<String?> = _selectedClipId.asStateFlow()

    private val _activeToolTab = MutableStateFlow(EditorToolTab.MEDIA)
    val activeToolTab: StateFlow<EditorToolTab> = _activeToolTab.asStateFlow()

    private val _aiToolTab = MutableStateFlow(AiToolTab.AUTO_EDIT)
    val aiToolTab: StateFlow<AiToolTab> = _aiToolTab.asStateFlow()

    private val _playheadSec = MutableStateFlow(0f)
    val playheadSec: StateFlow<Float> = _playheadSec.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _timelineZoomPxPerSec = MutableStateFlow(64f)
    val timelineZoomPxPerSec: StateFlow<Float> = _timelineZoomPxPerSec.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    // AI Studio state
    private val _aiTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val aiTaskState: StateFlow<AiTaskState> = _aiTaskState.asStateFlow()

    private val _autoEditPlan = MutableStateFlow<AiEditPlan?>(null)
    val autoEditPlan: StateFlow<AiEditPlan?> = _autoEditPlan.asStateFlow()

    private val _scriptScenes = MutableStateFlow<List<ScriptScenePlan>>(emptyList())
    val scriptScenes: StateFlow<List<ScriptScenePlan>> = _scriptScenes.asStateFlow()

    private val _scriptSceneAssets = MutableStateFlow<Map<String, MediaAsset>>(emptyMap())
    val scriptSceneAssets: StateFlow<Map<String, MediaAsset>> = _scriptSceneAssets.asStateFlow()

    private val _captionCues = MutableStateFlow<List<CaptionCue>>(emptyList())
    val captionCues: StateFlow<List<CaptionCue>> = _captionCues.asStateFlow()

    private val _referenceVideo = MutableStateFlow<PreparedVideoAttachment?>(null)
    val referenceVideo: StateFlow<PreparedVideoAttachment?> = _referenceVideo.asStateFlow()

    private val _isPreparingReferenceVideo = MutableStateFlow(false)
    val isPreparingReferenceVideo: StateFlow<Boolean> = _isPreparingReferenceVideo.asStateFlow()

    // Export state
    private val _showExportSheet = MutableStateFlow(false)
    val showExportSheet: StateFlow<Boolean> = _showExportSheet.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private val undoStack = ArrayDeque<VideoProject>()
    private val redoStack = ArrayDeque<VideoProject>()
    private var playbackJob: Job? = null
    private var exportJob: Job? = null
    private var _isAudioExtracting = MutableStateFlow(false)
    val isAudioExtracting: StateFlow<Boolean> = _isAudioExtracting.asStateFlow()

    private val voiceOverRecorder = AudioRecorderHelper(application)
    private val _isRecordingVoiceOver = MutableStateFlow(false)
    val isRecordingVoiceOver: StateFlow<Boolean> = _isRecordingVoiceOver.asStateFlow()

    init {
        viewModelScope.launch {
            if (repository.countProjects() == 0) {
                repository.saveProject(createStarterDemoProject())
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    private fun postStatus(msg: String) {
        _statusMessage.value = msg
    }

    fun reportMicPermissionDenied() {
        postStatus("Microphone permission is required for voice-over recording")
    }

    // --- Navigation ---
    fun openProject(project: VideoProject) {
        pausePlayback()
        undoStack.clear()
        redoStack.clear()
        updateHistoryFlags()
        val compacted = project.copy(clips = compactMagneticTrack(project.clips))
        _activeProject.value = compacted
        _selectedClipId.value = compacted.clips.firstOrNull { it.kind == TrackKind.VIDEO }?.id
            ?: compacted.clips.firstOrNull()?.id
        _playheadSec.value = 0f
        _currentScreen.value = StudioScreen.EDITOR
    }

    fun openAiStudio(initialTab: AiToolTab = AiToolTab.AUTO_EDIT, project: VideoProject? = null) {
        pausePlayback()
        if (project != null) {
            _activeProject.value = project
        } else if (_activeProject.value == null) {
            val target = projects.value.firstOrNull() ?: createStarterDemoProject()
            _activeProject.value = target
            viewModelScope.launch { repository.saveProject(target) }
        }
        _aiToolTab.value = initialTab
        _aiTaskState.value = AiTaskState.Idle
        _currentScreen.value = StudioScreen.AI_STUDIO
    }

    private var screenBeforeSettings: StudioScreen = StudioScreen.HOME

    fun openAiChat() {
        pausePlayback()
        _currentScreen.value = StudioScreen.AI_CHAT
    }

    fun openAiImage() {
        pausePlayback()
        _currentScreen.value = StudioScreen.AI_IMAGE
    }

    fun openAiVideo() {
        pausePlayback()
        _currentScreen.value = StudioScreen.AI_VIDEO
    }

    fun openSettings() {
        pausePlayback()
        val cur = _currentScreen.value
        if (cur != StudioScreen.SETTINGS) {
            screenBeforeSettings = cur
        }
        _currentScreen.value = StudioScreen.SETTINGS
    }

    fun navigateBack() {
        pausePlayback()
        when (_currentScreen.value) {
            StudioScreen.SETTINGS -> {
                _currentScreen.value = screenBeforeSettings
            }
            StudioScreen.AI_CHAT, StudioScreen.AI_IMAGE, StudioScreen.AI_VIDEO -> {
                _currentScreen.value = StudioScreen.HOME
            }
            StudioScreen.AI_STUDIO -> {
                _currentScreen.value = if (_activeProject.value != null) StudioScreen.EDITOR else StudioScreen.HOME
            }
            StudioScreen.EDITOR -> {
                _currentScreen.value = StudioScreen.HOME
            }
            StudioScreen.HOME -> Unit
        }
    }

    fun navigateHome() {
        pausePlayback()
        _currentScreen.value = StudioScreen.HOME
    }

    fun selectToolTab(tab: EditorToolTab) {
        if (tab == EditorToolTab.AI) {
            openAiStudio(AiToolTab.AUTO_EDIT, _activeProject.value)
        } else {
            _activeToolTab.value = tab
        }
    }

    fun selectAiTab(tab: AiToolTab) {
        _aiToolTab.value = tab
        _aiTaskState.value = AiTaskState.Idle
    }

    // --- Project CRUD ---
    fun createNewProject(name: String, aspectRatio: AspectRatioPreset) {
        val project = VideoProject(
            name = name.trim().ifBlank { "Untitled Project" },
            settings = ProjectSettings(aspectRatio = aspectRatio),
            tracks = defaultTracks(),
            mediaAssets = emptyList(),
            clips = emptyList()
        )
        viewModelScope.launch {
            repository.saveProject(project)
            openProject(project)
            postStatus("Created \"${project.name}\"")
        }
    }

    fun loadDemoProject() {
        val demo = createStarterDemoProject().copy(
            id = UUID.randomUUID().toString(),
            name = "STV Showcase Reel"
        )
        viewModelScope.launch {
            repository.saveProject(demo)
            openProject(demo)
            postStatus("Loaded demo showcase project")
        }
    }

    fun duplicateProject(project: VideoProject) {
        val copy = project.copy(
            id = UUID.randomUUID().toString(),
            name = "${project.name} Copy",
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        viewModelScope.launch {
            repository.saveProject(copy)
            postStatus("Duplicated \"${project.name}\"")
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repository.deleteProject(projectId)
            if (_activeProject.value?.id == projectId) {
                _activeProject.value = null
                _currentScreen.value = StudioScreen.HOME
            }
            postStatus("Project deleted")
        }
    }

    fun renameActiveProject(newName: String) {
        val clean = newName.trim().ifBlank { return }
        mutateProject { it.copy(name = clean) }
    }

    fun setAspectRatio(preset: AspectRatioPreset) {
        mutateProject { it.copy(settings = it.settings.copy(aspectRatio = preset)) }
    }

    fun setFps(fps: Int) {
        mutateProject { it.copy(settings = it.settings.copy(fps = fps)) }
    }

    fun toggleSnap() {
        mutateProject(recordHistory = false) {
            it.copy(settings = it.settings.copy(snapEnabled = !it.settings.snapEnabled))
        }
    }

    fun updateBranding(transform: (BrandLogoSettings) -> BrandLogoSettings) {
        mutateProject(recordHistory = false) { it.copy(branding = transform(it.branding)) }
    }

    // --- History ---
    private fun mutateProject(recordHistory: Boolean = true, transform: (VideoProject) -> VideoProject) {
        val current = _activeProject.value ?: return
        val rawUpdated = transform(current)
        val compactedClips = compactMagneticTrack(rawUpdated.clips)
        val updated = rawUpdated.copy(
            clips = compactedClips,
            updatedAt = System.currentTimeMillis()
        )
        if (recordHistory) {
            undoStack.addLast(current)
            if (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
            redoStack.clear()
            updateHistoryFlags()
        }
        _activeProject.value = updated
        val maxDur = updated.totalDurationSec
        if (_playheadSec.value > maxDur) {
            _playheadSec.value = maxDur
        }
        viewModelScope.launch { repository.saveProject(updated) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _activeProject.value ?: return
        redoStack.addLast(current)
        val prev = undoStack.removeLast()
        _activeProject.value = prev
        if (prev.clips.none { it.id == _selectedClipId.value }) {
            _selectedClipId.value = prev.clips.firstOrNull()?.id
        }
        updateHistoryFlags()
        viewModelScope.launch { repository.saveProject(prev) }
        postStatus("Undid last change")
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _activeProject.value ?: return
        undoStack.addLast(current)
        val next = redoStack.removeLast()
        _activeProject.value = next
        if (next.clips.none { it.id == _selectedClipId.value }) {
            _selectedClipId.value = next.clips.firstOrNull()?.id
        }
        updateHistoryFlags()
        viewModelScope.launch { repository.saveProject(next) }
        postStatus("Redid change")
    }

    private fun updateHistoryFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    // --- Playback ---
    fun togglePlayback() {
        if (_isPlaying.value) pausePlayback() else startPlayback()
    }

    private fun hasActiveRealVideoAt(sec: Float): Boolean {
        val proj = _activeProject.value ?: return false
        val clip = proj.clips.firstOrNull {
            it.kind == TrackKind.VIDEO && sec >= it.startTime && sec < it.endTime
        } ?: return false
        val asset = proj.mediaAssets.firstOrNull { it.id == clip.assetId } ?: return false
        return asset.kind == MediaKind.VIDEO && asset.uriString.isNotBlank()
    }

    private fun startPlayback() {
        val proj = _activeProject.value ?: return
        val total = proj.totalDurationSec
        if (total <= 0.05f) return
        if (_playheadSec.value >= total - 0.04f) {
            _playheadSec.value = 0f
        }
        _isPlaying.value = true
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            val stepMs = 33L
            var lastNs = System.nanoTime()
            while (_isPlaying.value) {
                delay(stepMs)
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                lastNs = nowNs
                // When a real video clip is active, ExoPlayer drives the playhead position directly
                // so audio, video frames, and playhead stay locked together without fighting seeks.
                if (hasActiveRealVideoAt(_playheadSec.value)) {
                    continue
                }
                val maxDur = _activeProject.value?.totalDurationSec ?: 0f
                val next = _playheadSec.value + dt
                if (next >= maxDur) {
                    _playheadSec.value = maxDur
                    _isPlaying.value = false
                    break
                } else {
                    _playheadSec.value = next
                }
            }
        }
    }

    /** Called by ExoPlayer during active video playback to keep timeline & playhead in exact sync. */
    fun onPlayerTimeSync(sec: Float, reachedEnd: Boolean = false) {
        val total = _activeProject.value?.totalDurationSec ?: 0f
        val clamped = if (sec.isFinite()) sec.coerceIn(0f, total.coerceAtLeast(0f)) else 0f
        if (_isPlaying.value && !reachedEnd && clamped < _playheadSec.value && (_playheadSec.value - clamped) < 0.6f) {
            return
        }
        _playheadSec.value = clamped
        if (reachedEnd || (total > 0.05f && clamped >= total - 0.02f)) {
            pausePlayback()
            _playheadSec.value = total
        }
    }

    fun pausePlayback() {
        _isPlaying.value = false
        playbackJob?.cancel()
        playbackJob = null
    }

    fun seekTo(sec: Float) {
        val total = _activeProject.value?.totalDurationSec ?: 0f
        _playheadSec.value = if (sec.isFinite()) sec.coerceIn(0f, total.coerceAtLeast(0f)) else 0f
    }

    fun rewindToStart() {
        pausePlayback()
        _playheadSec.value = 0f
    }

    fun stepFrame(forward: Boolean) {
        pausePlayback()
        val fps = (_activeProject.value?.settings?.fps ?: 30).coerceAtLeast(1)
        val delta = 1f / fps
        seekTo(_playheadSec.value + if (forward) delta else -delta)
    }

    fun setTimelineZoom(pxPerSec: Float) {
        _timelineZoomPxPerSec.value = pxPerSec.coerceIn(28f, 160f)
    }

    // --- Media Import ---
    fun importMediaUri(uri: Uri, fallbackKind: MediaKind): Job =
        importMediaUris(listOf(uri), fallbackKind)

    fun importMediaUris(uris: List<Uri>, fallbackKind: MediaKind): Job {
        return viewModelScope.launch {
            if (uris.isEmpty()) return@launch
            postStatus(
                if (uris.size == 1) "Importing media..."
                else "Importing ${uris.size} files in order..."
            )
            val app = getApplication<Application>()
            val importedAssets = mutableListOf<MediaAsset>()
            var failedCount = 0

            for (uri in uris) {
                runCatching {
                    app.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val asset = withContext(Dispatchers.IO) {
                    runCatching { copyAndInspectUri(uri, fallbackKind) }
                        .onFailure { Log.e(TAG, "Failed to import URI: $uri", it) }
                        .getOrNull()
                }
                if (asset != null) {
                    importedAssets.add(asset)
                } else {
                    failedCount++
                }
            }

            if (importedAssets.isEmpty()) {
                postStatus("Could not import selected media")
                return@launch
            }

            val current = _activeProject.value
            val firstVisual = importedAssets.firstOrNull { it.kind != MediaKind.AUDIO }
            val autoAspect = firstVisual?.let { detectAspectRatio(it.width, it.height) }

            if (current == null) {
                val tracks = defaultTracks()
                val clips = compactMagneticTrack(buildSequentialClips(tracks, emptyList(), importedAssets))
                val firstAsset = importedAssets.first()
                val created = VideoProject(
                    name = firstAsset.name.substringBeforeLast('.').take(24).ifBlank { "New Studio Edit" },
                    settings = ProjectSettings(aspectRatio = autoAspect ?: AspectRatioPreset.PORTRAIT_9_16),
                    mediaAssets = importedAssets,
                    tracks = tracks,
                    clips = clips
                )
                repository.saveProject(created)
                openProject(created)
                _selectedClipId.value = clips.firstOrNull()?.id
                _playheadSec.value = 0f
            } else {
                val hasExistingVideo = current.clips.any { it.kind == TrackKind.VIDEO }
                val newClips = buildSequentialClips(current.tracks, current.clips, importedAssets)
                mutateProject { proj ->
                    val nextSettings = if (!hasExistingVideo && autoAspect != null) {
                        proj.settings.copy(aspectRatio = autoAspect)
                    } else proj.settings
                    proj.copy(
                        settings = nextSettings,
                        mediaAssets = proj.mediaAssets + importedAssets,
                        clips = proj.clips + newClips
                    )
                }
                val placedFirst = _activeProject.value?.clips?.firstOrNull { c -> c.id == newClips.firstOrNull()?.id }
                if (placedFirst != null) {
                    _selectedClipId.value = placedFirst.id
                    seekTo(placedFirst.startTime)
                }
            }

            val suffix = if (failedCount > 0) " ($failedCount failed)" else ""
            postStatus(
                if (importedAssets.size == 1) "Imported ${importedAssets.first().name}$suffix"
                else "Imported ${importedAssets.size} clips in order$suffix"
            )
        }
    }

    /**
     * One-tap CapCut-style Auto Edit:
     * Imports multiple selected images & videos in order, trims each clip evenly to match
     * the music beat, applies rotating transitions/effects/filters, generates and attaches
     * a real background music track, adds opening/closing captions, and starts preview playback.
     */
    fun runInstantCapCutAutoEdit(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try {
                pausePlayback()
                postStatus("Auto Edit: importing ${uris.size} clips...")
                val app = getApplication<Application>()
                val importedAssets = mutableListOf<MediaAsset>()
                for (uri in uris) {
                    runCatching {
                        app.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val asset = withContext(Dispatchers.IO) {
                        runCatching { copyAndInspectUri(uri, MediaKind.VIDEO) }
                            .onFailure { Log.e(TAG, "Auto Edit import failed: $uri", it) }
                            .getOrNull()
                    }
                    if (asset != null && asset.kind != MediaKind.AUDIO) {
                        importedAssets.add(asset)
                    }
                }
                if (importedAssets.isEmpty()) {
                    postStatus("Auto Edit: no readable images or videos were selected")
                    return@launch
                }

                postStatus("Auto Edit: matching beat, adding transitions, filters & music...")
                val transitions = listOf(
                    TransitionType.CROSSFADE,
                    TransitionType.ZOOM,
                    TransitionType.SLIDE_LEFT,
                    TransitionType.DISSOLVE
                )
                val effects = listOf(EffectPreset.ZOOM_IN, EffectPreset.ZOOM_OUT, EffectPreset.CINEMATIC)
                val filters = listOf(
                    ColorFilterPreset.BRIGHT,
                    ColorFilterPreset.WARM,
                    ColorFilterPreset.VIVID
                )
                val beatDurationSec = when {
                    importedAssets.size >= 6 -> 2.2f
                    importedAssets.size >= 4 -> 2.8f
                    else -> 3.4f
                }

                val currentProj = _activeProject.value
                val tracks = currentProj?.tracks ?: defaultTracks()
                val videoTrack = tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: defaultTracks().first()
                val textTrack = tracks.firstOrNull { it.kind == TrackKind.TEXT }
                val audioTrack = tracks.firstOrNull { it.kind == TrackKind.AUDIO }

                val builtClips = mutableListOf<TimelineClip>()
                var cursorSec = 0f
                importedAssets.forEachIndexed { idx, asset ->
                    val maxSrc = if (asset.kind == MediaKind.VIDEO) asset.durationSec.coerceAtLeast(1.2f) else beatDurationSec
                    val clipDur = if (asset.kind == MediaKind.VIDEO) minOf(beatDurationSec, maxSrc).coerceAtLeast(1.0f) else beatDurationSec
                    builtClips.add(
                        TimelineClip(
                            trackId = videoTrack.id,
                            kind = TrackKind.VIDEO,
                            name = asset.name.take(20),
                            assetId = asset.id,
                            startTime = cursorSec,
                            duration = clipDur,
                            sourceDuration = clipDur,
                            effect = effects[idx % effects.size],
                            colorFilter = filters[idx % filters.size],
                            transitionIn = if (idx == 0) TransitionType.NONE else transitions[idx % transitions.size],
                            transitionDuration = 0.5f,
                            volume = 0.35f,
                            muted = false
                        )
                    )
                    cursorSec += clipDur
                }
                val totalSec = cursorSec.coerceAtLeast(3f)

                val allAssets = mutableListOf<MediaAsset>()
                allAssets.addAll(importedAssets)

                // Generate a real playable beat-matched WAV song for the full Auto Edit length
                if (audioTrack != null) {
                    val musicFile = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = File(app.filesDir, "auto_edit_music").apply { mkdirs() }
                            val wavFile = File(dir, "auto_beat_${System.currentTimeMillis()}.wav")
                            val bytes = SoundLibraryClient.generateCategoryToneWavBytes(
                                presetId = "happy_bounce",
                                durationSec = totalSec.coerceIn(2f, 30f)
                            )
                            wavFile.writeBytes(bytes)
                            wavFile
                        }.getOrNull()
                    }
                    if (musicFile != null && musicFile.exists()) {
                        val musicAsset = MediaAsset(
                            id = UUID.randomUUID().toString(),
                            name = "Happy Morning Beat",
                            kind = MediaKind.AUDIO,
                            uriString = Uri.fromFile(musicFile).toString(),
                            mimeType = "audio/wav",
                            sizeBytes = musicFile.length(),
                            durationSec = totalSec,
                            width = 0,
                            height = 0,
                            waveformPeaks = buildWaveformPeaks(musicFile.name.hashCode())
                        )
                        allAssets.add(musicAsset)
                        builtClips.add(
                            TimelineClip(
                                trackId = audioTrack.id,
                                kind = TrackKind.AUDIO,
                                name = "Auto Beat Music",
                                assetId = musicAsset.id,
                                accentHex = 0xFFF59E0B,
                                startTime = 0f,
                                duration = totalSec,
                                sourceDuration = totalSec,
                                volume = 0.85f,
                                fadeIn = 0.25f,
                                fadeOut = 0.6f
                            )
                        )
                    }
                }

                // Add crisp opening & closing captions
                if (textTrack != null) {
                    builtClips.add(
                        TimelineClip(
                            trackId = textTrack.id,
                            kind = TrackKind.TEXT,
                            name = "Auto Title",
                            accentHex = 0xFFA855F7,
                            startTime = 0.1f,
                            duration = minOf(2.4f, totalSec * 0.45f).coerceAtLeast(1.0f),
                            text = TextStyleConfig(
                                content = "Salman AI Studio",
                                font = TextFontOption.MONTSERRAT,
                                fontSizeSp = 22f,
                                colorHex = 0xFFFFFFFF,
                                animation = TextAnimation.POP,
                                yOffset = 0.28f
                            )
                        )
                    )
                    if (totalSec >= 5f) {
                        builtClips.add(
                            TimelineClip(
                                trackId = textTrack.id,
                                kind = TrackKind.TEXT,
                                name = "Auto Outro",
                                accentHex = 0xFFA855F7,
                                startTime = (totalSec - 2.2f).coerceAtLeast(2.6f),
                                duration = 2.0f,
                                text = TextStyleConfig(
                                    content = "Auto Edit Ready ✨",
                                    font = TextFontOption.INTER,
                                    fontSizeSp = 20f,
                                    colorHex = 0xFFFACC15,
                                    animation = TextAnimation.FADE,
                                    yOffset = 0.28f
                                )
                            )
                        )
                    }
                }

                val firstVisual = importedAssets.first()
                val autoAspect = detectAspectRatio(firstVisual.width, firstVisual.height)
                val updatedProject = if (currentProj == null) {
                    VideoProject(
                        name = "Auto Edit",
                        settings = ProjectSettings(aspectRatio = autoAspect),
                        mediaAssets = allAssets,
                        tracks = tracks,
                        clips = compactMagneticTrack(builtClips)
                    )
                } else {
                    currentProj.copy(
                        name = currentProj.name.ifBlank { "Auto Edit" },
                        settings = currentProj.settings.copy(aspectRatio = autoAspect),
                        mediaAssets = currentProj.mediaAssets + allAssets,
                        clips = compactMagneticTrack(builtClips),
                        updatedAt = System.currentTimeMillis()
                    )
                }

                repository.saveProject(updatedProject)
                _activeProject.value = updatedProject
                _selectedClipId.value = updatedProject.clips.firstOrNull { it.kind == TrackKind.VIDEO }?.id
                _playheadSec.value = 0f
                _currentScreen.value = StudioScreen.EDITOR
                _isPlaying.value = true
                postStatus("Auto Edit ready! Change song/effects anytime or tap Export.")
            } catch (t: Throwable) {
                Log.e(TAG, "Instant Auto Edit failed", t)
                postStatus("Auto Edit error: ${t.message ?: "Please try again"}")
            }
        }
    }

    fun addGeneratedImageToTimeline(
        file: File,
        name: String,
        width: Int,
        height: Int,
        mimeType: String,
        durationSec: Float = 5f
    ) {
        viewModelScope.launch {
            if (!file.exists()) {
                postStatus("Generated image file not found")
                return@launch
            }
            val asset = withContext(Dispatchers.IO) {
                runCatching {
                    val assetId = UUID.randomUUID().toString()
                    val ext = if (mimeType.contains("png")) "png" else "jpg"
                    val mediaDir = File(getApplication<Application>().filesDir, "media").apply { mkdirs() }
                    val destFile = File(mediaDir, "ai_clip_${assetId}.$ext")
                    file.inputStream().buffered().use { src ->
                        destFile.outputStream().buffered().use { dst -> src.copyTo(dst) }
                    }
                    MediaAsset(
                        id = assetId,
                        name = name.take(28).ifBlank { "AI Image" },
                        kind = MediaKind.IMAGE,
                        uriString = Uri.fromFile(destFile).toString(),
                        mimeType = mimeType,
                        sizeBytes = destFile.length(),
                        durationSec = durationSec,
                        width = width.coerceAtLeast(256),
                        height = height.coerceAtLeast(256)
                    )
                }.getOrNull()
            }
            if (asset == null) {
                postStatus("Could not add image to timeline")
                return@launch
            }

            val current = _activeProject.value
            val autoAspect = detectAspectRatio(asset.width, asset.height)
            if (current == null) {
                val tracks = defaultTracks()
                val clips = compactMagneticTrack(buildSequentialClips(tracks, emptyList(), listOf(asset)))
                val created = VideoProject(
                    name = asset.name.take(24).ifBlank { "AI Studio Edit" },
                    settings = ProjectSettings(aspectRatio = autoAspect),
                    mediaAssets = listOf(asset),
                    tracks = tracks,
                    clips = clips
                )
                repository.saveProject(created)
                openProject(created)
                _selectedClipId.value = clips.firstOrNull()?.id
                _playheadSec.value = 0f
            } else {
                val hasExistingVideo = current.clips.any { it.kind == TrackKind.VIDEO }
                val newClips = buildSequentialClips(current.tracks, current.clips, listOf(asset))
                mutateProject { proj ->
                    val nextSettings = if (!hasExistingVideo) {
                        proj.settings.copy(aspectRatio = autoAspect)
                    } else proj.settings
                    proj.copy(
                        settings = nextSettings,
                        mediaAssets = proj.mediaAssets + asset,
                        clips = proj.clips + newClips
                    )
                }
                val placed = _activeProject.value?.clips?.firstOrNull { it.id == newClips.firstOrNull()?.id }
                if (placed != null) {
                    _selectedClipId.value = placed.id
                    seekTo(placed.startTime)
                }
                _currentScreen.value = StudioScreen.EDITOR
            }
            postStatus("Added 5s AI image to timeline")
        }
    }

    private fun buildSequentialClips(
        tracks: List<com.example.model.TimelineTrack>,
        existingClips: List<TimelineClip>,
        assets: List<MediaAsset>,
        asOverlay: Boolean = false
    ): List<TimelineClip> {
        val endByTrackId = mutableMapOf<String, Float>()
        tracks.forEach { track ->
            endByTrackId[track.id] = existingClips
                .filter { it.trackId == track.id }
                .maxOfOrNull { it.endTime } ?: 0f
        }
        val result = mutableListOf<TimelineClip>()
        for (asset in assets) {
            val trackKind = when {
                asset.kind == MediaKind.AUDIO -> TrackKind.AUDIO
                asOverlay -> TrackKind.OVERLAY
                else -> TrackKind.VIDEO
            }
            val track = tracks.firstOrNull { it.kind == trackKind } ?: tracks.first()
            val startAt = endByTrackId[track.id] ?: 0f
            val accent = when (trackKind) {
                TrackKind.VIDEO -> 0xFF0EA5E9
                TrackKind.OVERLAY -> 0xFF10B981
                TrackKind.AUDIO -> 0xFFF59E0B
                TrackKind.TEXT -> 0xFFA855F7
            }
            val clipDuration = asset.durationSec.coerceIn(0.5f, 600f)
            val clip = TimelineClip(
                id = UUID.randomUUID().toString(),
                trackId = track.id,
                kind = trackKind,
                name = asset.name.substringBeforeLast('.').take(26),
                assetId = asset.id,
                accentHex = accent,
                startTime = startAt,
                duration = clipDuration,
                sourceDuration = clipDuration
            )
            result.add(clip)
            endByTrackId[track.id] = startAt + clipDuration
        }
        return result
    }

    private fun resolveExtension(mime: String, displayName: String, kind: MediaKind): String {
        val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.lowercase()
            ?.replace(Regex("[^a-z0-9]"), "")
            ?.take(8)
        if (!fromMime.isNullOrBlank()) return fromMime

        val fromName = displayName.substringAfterLast('.', "")
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .take(8)
        if (fromName.isNotBlank()) return fromName

        return when (kind) {
            MediaKind.VIDEO -> "mp4"
            MediaKind.AUDIO -> "mp3"
            MediaKind.IMAGE -> "jpg"
        }
    }

    private fun copyAndInspectUri(uri: Uri, fallbackKind: MediaKind): MediaAsset? {
        val app = getApplication<Application>()
        val cr = app.contentResolver
        val fileObj = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) File(uri.path!!) else null

        val mime = cr.getType(uri)
            ?: fileObj?.extension?.lowercase()?.takeIf { it.isNotBlank() }?.let { ext ->
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            }
            ?: when (fallbackKind) {
                MediaKind.VIDEO -> "video/mp4"
                MediaKind.AUDIO -> "audio/mpeg"
                MediaKind.IMAGE -> "image/jpeg"
            }

        val kind = when {
            mime.startsWith("video") -> MediaKind.VIDEO
            mime.startsWith("audio") -> MediaKind.AUDIO
            mime.startsWith("image") -> MediaKind.IMAGE
            else -> fallbackKind
        }

        var name = fileObj?.name?.takeIf { it.isNotBlank() }
            ?: "Imported ${kind.name.lowercase().replaceFirstChar { it.uppercase() }}"
        var size = fileObj?.length() ?: 0L

        if (fileObj == null) {
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
            }
        }

        val assetId = UUID.randomUUID().toString()
        val ext = resolveExtension(mime, name, kind)
        val mediaDir = File(app.filesDir, "media").apply { mkdirs() }
        val destFile = File(mediaDir, "clip_${assetId}.$ext")

        val copiedOk = runCatching {
            val input = if (fileObj != null) fileObj.inputStream() else cr.openInputStream(uri)
            if (input == null) {
                false
            } else {
                input.buffered().use { src ->
                    destFile.outputStream().buffered().use { dst ->
                        src.copyTo(dst)
                    }
                }
                destFile.exists() && destFile.length() > 0L
            }
        }.onFailure {
            Log.e(TAG, "Copy failed for $uri -> ${destFile.absolutePath}", it)
        }.getOrDefault(false)

        if (!copiedOk) {
            runCatching { if (destFile.exists()) destFile.delete() }
            return null
        }

        size = destFile.length()
        var durationSec = if (kind == MediaKind.IMAGE) 5f else 8f
        var width = 1920
        var height = 1080

        if (kind == MediaKind.VIDEO || kind == MediaKind.AUDIO) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(destFile.absolutePath)
                val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 8000L
                durationSec = if (durMs > 0L) (durMs / 1000f).coerceIn(0.5f, 3600f) else 8f
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: height
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rotation % 180 != 0) {
                    width = rawH
                    height = rawW
                } else {
                    width = rawW
                    height = rawH
                }
            }
            runCatching { retriever.release() }
        } else if (kind == MediaKind.IMAGE) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(destFile.absolutePath, opts)
                if (opts.outWidth > 0) width = opts.outWidth
                if (opts.outHeight > 0) height = opts.outHeight
            }
        }

        return MediaAsset(
            id = assetId,
            name = name,
            kind = kind,
            uriString = Uri.fromFile(destFile).toString(),
            mimeType = mime,
            sizeBytes = size,
            durationSec = durationSec,
            width = width,
            height = height,
            waveformPeaks = if (kind == MediaKind.AUDIO || kind == MediaKind.VIDEO) {
                buildWaveformPeaks("$assetId:$name".hashCode())
            } else emptyList()
        )
    }

    fun appendAssetToTimeline(asset: MediaAsset, asOverlay: Boolean = false) {
        val project = _activeProject.value ?: return
        val trackKind = when {
            asset.kind == MediaKind.AUDIO -> TrackKind.AUDIO
            asOverlay -> TrackKind.OVERLAY
            else -> TrackKind.VIDEO
        }
        val track = project.tracks.firstOrNull { it.kind == trackKind } ?: project.tracks.first()
        val endOnTrack = project.clips.filter { it.trackId == track.id }.maxOfOrNull { it.endTime } ?: 0f
        val accent = when (trackKind) {
            TrackKind.VIDEO -> 0xFF0EA5E9
            TrackKind.OVERLAY -> 0xFF10B981
            TrackKind.AUDIO -> 0xFFF59E0B
            TrackKind.TEXT -> 0xFFA855F7
        }
        val clip = TimelineClip(
            trackId = track.id,
            kind = trackKind,
            name = asset.name.substringBeforeLast('.').take(26),
            assetId = asset.id,
            accentHex = accent,
            startTime = endOnTrack,
            duration = asset.durationSec.coerceIn(0.5f, 600f),
            sourceDuration = asset.durationSec.coerceIn(0.5f, 600f)
        )
        mutateProject { it.copy(clips = it.clips + clip) }
        _selectedClipId.value = clip.id
        postStatus("Added \"${clip.name}\" to ${track.name}")
    }

    fun addDemoSceneClip(isStudio: Boolean) {
        val id = if (isStudio) "demo_studio" else "demo_city"
        val resName = if (isStudio) "img_demo_scene_studio_1798193459375" else "img_demo_scene_city_1798193459255"
        val name = if (isStudio) "Creator Studio Shot" else "Cyber Skyline Intro"
        val project = _activeProject.value ?: return
        val existing = project.mediaAssets.firstOrNull { it.id == id }
        val asset = existing ?: MediaAsset(
            id = id,
            name = name,
            kind = MediaKind.IMAGE,
            uriString = "",
            drawableResName = resName,
            mimeType = "image/jpeg",
            durationSec = 5f
        )
        if (existing == null) {
            mutateProject(recordHistory = false) { it.copy(mediaAssets = it.mediaAssets + asset) }
        }
        appendAssetToTimeline(asset)
    }

    // --- Clip Editing ---
    fun selectClip(clipId: String?) {
        _selectedClipId.value = clipId
    }

    fun getSelectedClip(): TimelineClip? =
        _activeProject.value?.clips?.firstOrNull { it.id == _selectedClipId.value }

    fun updateSelectedClip(recordHistory: Boolean = true, transform: (TimelineClip) -> TimelineClip) {
        val id = _selectedClipId.value ?: return
        mutateProject(recordHistory = recordHistory) { proj ->
            proj.copy(clips = proj.clips.map { if (it.id == id) transform(it) else it })
        }
    }

    fun addTextClip(content: String = "New Caption", rtl: Boolean = false) {
        val project = _activeProject.value ?: return
        val track = project.tracks.firstOrNull { it.kind == TrackKind.TEXT } ?: return
        val autoRtl = rtl || containsUrduOrArabic(content)
        val clip = TimelineClip(
            trackId = track.id,
            kind = TrackKind.TEXT,
            name = if (autoRtl) "Urdu Caption" else "Caption",
            accentHex = 0xFFA855F7,
            startTime = _playheadSec.value.coerceAtLeast(0f),
            duration = 4f,
            text = TextStyleConfig(
                content = content,
                font = if (autoRtl) TextFontOption.URDU_ARABIC else TextFontOption.MONTSERRAT,
                fontSizeSp = 22f,
                colorHex = if (autoRtl) 0xFF00D4FF else 0xFFFFFFFF,
                animation = TextAnimation.POP,
                rtl = autoRtl
            )
        )
        mutateProject { it.copy(clips = it.clips + clip) }
        _selectedClipId.value = clip.id
        _activeToolTab.value = EditorToolTab.TEXT
        postStatus(if (autoRtl) "Added Urdu RTL caption" else "Added text caption")
    }

    fun addStickerClip(emoji: String) {
        val project = _activeProject.value ?: return
        val track = project.tracks.firstOrNull { it.kind == TrackKind.TEXT } ?: return
        val clip = TimelineClip(
            trackId = track.id,
            kind = TrackKind.TEXT,
            name = "Sticker $emoji",
            accentHex = 0xFFA855F7,
            startTime = _playheadSec.value.coerceAtLeast(0f),
            duration = 3.5f,
            text = TextStyleConfig(
                content = emoji,
                font = TextFontOption.INTER,
                fontSizeSp = 36f,
                colorHex = 0xFFFFFFFF,
                showBackground = false,
                animation = TextAnimation.POP,
                rtl = false,
                yOffset = 0.0f
            )
        )
        mutateProject { it.copy(clips = it.clips + clip) }
        _selectedClipId.value = clip.id
        _activeToolTab.value = EditorToolTab.TEXT
        postStatus("Added sticker $emoji")
    }

    fun startVoiceOverRecording() {
        if (_activeProject.value == null) {
            postStatus("Open a project first to record voice-over")
            return
        }
        pausePlayback()
        voiceOverRecorder.startRecording()
            .onSuccess {
                _isRecordingVoiceOver.value = true
                postStatus("Recording voice-over... tap Stop when done")
            }
            .onFailure { err ->
                _isRecordingVoiceOver.value = false
                postStatus(err.message ?: "Could not start microphone recording")
            }
    }

    fun stopVoiceOverRecording() {
        val file = voiceOverRecorder.stopRecording()
        _isRecordingVoiceOver.value = false
        if (file == null || !file.exists() || file.length() == 0L) {
            postStatus("Voice-over was too short — try again")
            return
        }
        viewModelScope.launch {
            val permanentFile = withContext(Dispatchers.IO) {
                val outDir = File(getApplication<Application>().filesDir, "voiceovers").apply { mkdirs() }
                val dest = File(outDir, "vo_${System.currentTimeMillis()}.m4a")
                file.copyTo(dest, overwrite = true)
                file.delete()
                dest
            }
            val durSec = withContext(Dispatchers.IO) { probeAudioDurationSec(permanentFile) }
            addAudioFileClip(
                file = permanentFile,
                displayName = "Voice Over",
                durationSec = durSec.coerceIn(0.5f, 600f),
                volume = 1f,
                mimeType = "audio/mp4"
            )
        }
    }

    fun addAudioFileClip(
        file: File,
        displayName: String,
        durationSec: Float,
        volume: Float = 1f,
        mimeType: String = if (file.extension.lowercase() == "wav") "audio/wav" else "audio/mp4"
    ) {
        val proj = _activeProject.value ?: return
        val audioTrack = proj.tracks.firstOrNull { it.kind == TrackKind.AUDIO } ?: return
        val safeDur = durationSec.coerceIn(0.5f, 600f)
        val safeVol = volume.coerceIn(0f, 1.5f)
        val assetId = UUID.randomUUID().toString()
        val asset = MediaAsset(
            id = assetId,
            name = displayName,
            kind = MediaKind.AUDIO,
            uriString = Uri.fromFile(file).toString(),
            mimeType = mimeType,
            sizeBytes = file.length(),
            durationSec = safeDur,
            width = 0,
            height = 0,
            waveformPeaks = buildWaveformPeaks(assetId.hashCode())
        )
        val clip = TimelineClip(
            trackId = audioTrack.id,
            kind = TrackKind.AUDIO,
            name = displayName,
            assetId = asset.id,
            accentHex = 0xFFF59E0B,
            startTime = _playheadSec.value.coerceAtLeast(0f),
            duration = safeDur,
            sourceDuration = safeDur,
            volume = safeVol,
            muted = safeVol <= 0.01f
        )
        mutateProject { p ->
            p.copy(mediaAssets = p.mediaAssets + asset, clips = p.clips + clip)
        }
        _selectedClipId.value = clip.id
        postStatus("Added \"$displayName\" (${"%.1f".format(safeDur)}s) to Audio track")
    }

    private fun probeAudioDurationSec(file: File): Float {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 2000L
            (ms / 1000f).coerceAtLeast(0.5f)
        } catch (_: Throwable) {
            2.0f
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun splitSelectedOrActiveAtPlayhead() {
        val project = _activeProject.value ?: return
        val t = _playheadSec.value
        val candidate = project.clips.firstOrNull { it.id == _selectedClipId.value && t > it.startTime + 0.35f && t < it.endTime - 0.35f }
            ?: project.clips.firstOrNull { t > it.startTime + 0.35f && t < it.endTime - 0.35f }
        if (candidate == null) {
            postStatus("Move playhead inside a clip to split")
            return
        }
        val firstDur = t - candidate.startTime
        val secondDur = candidate.duration - firstDur
        val first = candidate.copy(duration = firstDur, sourceDuration = firstDur)
        val second = candidate.copy(
            id = UUID.randomUUID().toString(),
            name = "${candidate.name} Pt.2",
            startTime = t,
            duration = secondDur,
            sourceStart = candidate.sourceStart + firstDur * candidate.speed,
            sourceDuration = secondDur
        )
        mutateProject { p ->
            p.copy(clips = p.clips.flatMap { if (it.id == candidate.id) listOf(first, second) else listOf(it) })
        }
        _selectedClipId.value = second.id
        postStatus("Split clip at ${"%.1f".format(t)}s")
    }

    fun duplicateSelectedClip() {
        val selected = getSelectedClip() ?: return
        val dup = selected.copy(
            id = UUID.randomUUID().toString(),
            name = "${selected.name} Copy",
            startTime = selected.endTime + 0.1f
        )
        mutateProject { it.copy(clips = it.clips + dup) }
        _selectedClipId.value = dup.id
        postStatus("Duplicated clip")
    }

    fun setSelectedClipSpeed(newSpeed: Float) {
        val safeSpeed = newSpeed.coerceIn(0.25f, 3f)
        updateSelectedClip(recordHistory = false) { c ->
            val srcDur = c.sourceDuration.coerceAtLeast(0.5f)
            val nextDur = (srcDur / safeSpeed).coerceIn(0.35f, 600f)
            c.copy(speed = safeSpeed, duration = nextDur)
        }
    }

    fun setSelectedClipDuration(newDuration: Float) {
        val safeDur = newDuration.coerceIn(0.5f, 600f)
        updateSelectedClip(recordHistory = false) { c ->
            val nextSrc = (safeDur * c.speed).coerceAtLeast(0.5f)
            c.copy(duration = safeDur, sourceDuration = nextSrc)
        }
    }

    fun setSelectedClipFitMode(mode: ClipFitMode) {
        updateSelectedClip(recordHistory = true) { c -> c.copy(fitMode = mode) }
        postStatus("Clip framing: ${mode.label}")
    }

    fun toggleSelectedClipHdEnhance() {
        val current = getSelectedClip() ?: return
        val next = !current.hdEnhanced
        updateSelectedClip(recordHistory = true) { c -> c.copy(hdEnhanced = next) }
        postStatus(if (next) "HD Enhance ON — 1080p high-bitrate export ready" else "HD Enhance OFF")
    }

    fun addSoundEffectClip(preset: SoundEffectPreset) {
        val proj = _activeProject.value ?: return
        val audioTrack = proj.tracks.firstOrNull { it.kind == TrackKind.AUDIO } ?: return
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                AudioTools.ensureSfxFile(getApplication(), preset)
            }
            val assetId = "sfx_${preset.id}"
            val existingAsset = proj.mediaAssets.firstOrNull { it.id == assetId }
            val asset = existingAsset ?: MediaAsset(
                id = assetId,
                name = preset.title,
                kind = MediaKind.AUDIO,
                uriString = Uri.fromFile(file).toString(),
                mimeType = "audio/wav",
                sizeBytes = file.length(),
                durationSec = preset.durationSec,
                width = 0,
                height = 0,
                waveformPeaks = buildWaveformPeaks(preset.id.hashCode())
            )
            val startAt = _playheadSec.value.coerceAtLeast(0f)
            val clip = TimelineClip(
                trackId = audioTrack.id,
                kind = TrackKind.AUDIO,
                name = preset.title,
                assetId = asset.id,
                accentHex = 0xFFF59E0B,
                startTime = startAt,
                duration = preset.durationSec,
                sourceDuration = preset.durationSec,
                volume = 1f,
                muted = false
            )
            mutateProject { p ->
                val nextAssets = if (p.mediaAssets.any { it.id == asset.id }) p.mediaAssets else p.mediaAssets + asset
                p.copy(mediaAssets = nextAssets, clips = p.clips + clip)
            }
            _selectedClipId.value = clip.id
            postStatus("Added SFX \"${preset.title}\" to Audio track")
        }
    }

    fun extractAndAddAudioFromVideo(videoUri: Uri) {
        val proj = _activeProject.value ?: return
        val audioTrack = proj.tracks.firstOrNull { it.kind == TrackKind.AUDIO } ?: return
        viewModelScope.launch {
            _isAudioExtracting.value = true
            postStatus("Extracting audio from video...")
            val result = AudioTools.extractAudioFromVideo(getApplication(), videoUri)
            _isAudioExtracting.value = false
            result.onSuccess { extracted ->
                val assetId = UUID.randomUUID().toString()
                val asset = MediaAsset(
                    id = assetId,
                    name = extracted.displayName,
                    kind = MediaKind.AUDIO,
                    uriString = Uri.fromFile(extracted.file).toString(),
                    mimeType = "audio/mp4",
                    sizeBytes = extracted.file.length(),
                    durationSec = extracted.durationSec,
                    width = 0,
                    height = 0,
                    waveformPeaks = buildWaveformPeaks(assetId.hashCode())
                )
                val clip = TimelineClip(
                    trackId = audioTrack.id,
                    kind = TrackKind.AUDIO,
                    name = extracted.displayName,
                    assetId = asset.id,
                    accentHex = 0xFFF59E0B,
                    startTime = _playheadSec.value.coerceAtLeast(0f),
                    duration = extracted.durationSec.coerceIn(0.5f, 600f),
                    sourceDuration = extracted.durationSec.coerceIn(0.5f, 600f),
                    volume = 1f,
                    muted = false
                )
                mutateProject { p ->
                    p.copy(mediaAssets = p.mediaAssets + asset, clips = p.clips + clip)
                }
                _selectedClipId.value = clip.id
                postStatus("Extracted \"${extracted.displayName}\" to Audio track")
            }.onFailure { err ->
                Log.e(TAG, "Audio extraction failed", err)
                postStatus(err.message ?: "Could not extract audio from this video")
            }
        }
    }

    fun reorderVideoClip(clipId: String, targetIndex: Int) {
        mutateProject(recordHistory = true) { p ->
            p.copy(clips = reorderMainVideoClip(p.clips, clipId, targetIndex))
        }
        postStatus("Reordered clip")
    }

    fun deleteSelectedClip() {
        val id = _selectedClipId.value ?: return
        mutateProject { p -> p.copy(clips = p.clips.filterNot { it.id == id }) }
        _selectedClipId.value = _activeProject.value?.clips?.firstOrNull { it.kind == TrackKind.VIDEO }?.id
            ?: _activeProject.value?.clips?.firstOrNull()?.id
        postStatus("Clip deleted — gap closed")
    }

    fun moveClipBy(clipId: String, deltaSec: Float, recordHistory: Boolean = false) {
        val targetClip = _activeProject.value?.clips?.firstOrNull { it.id == clipId } ?: return
        // Magnetic rule: main VIDEO clips NEVER slide freely into random timestamps or gaps.
        if (targetClip.kind == TrackKind.VIDEO) return

        val snap = _activeProject.value?.settings?.snapEnabled ?: true
        mutateProject(recordHistory = recordHistory) { p ->
            p.copy(clips = p.clips.map { c ->
                if (c.id == clipId) {
                    var target = (c.startTime + deltaSec).coerceAtLeast(0f)
                    if (snap) {
                        val snapTargets = listOf(0f, _playheadSec.value) +
                            p.clips.filter { it.id != c.id }.flatMap { listOf(it.startTime, it.endTime) }
                        snapTargets.firstOrNull { kotlin.math.abs(it - target) < 0.18f }?.let { target = it }
                    }
                    c.copy(startTime = target)
                } else c
            })
        }
    }

    fun toggleTrackMute(trackId: String) {
        mutateProject(recordHistory = false) { p ->
            p.copy(tracks = p.tracks.map { if (it.id == trackId) it.copy(muted = !it.muted) else it })
        }
    }

    fun toggleTrackHidden(trackId: String) {
        mutateProject(recordHistory = false) { p ->
            p.copy(tracks = p.tracks.map { if (it.id == trackId) it.copy(hidden = !it.hidden) else it })
        }
    }

    fun toggleTrackLock(trackId: String) {
        mutateProject(recordHistory = false) { p ->
            p.copy(tracks = p.tracks.map { if (it.id == trackId) it.copy(locked = !it.locked) else it })
        }
    }

    fun addKeyframeAtPlayhead() {
        val clip = getSelectedClip() ?: return
        val localT = (_playheadSec.value - clip.startTime).coerceIn(0f, clip.duration)
        updateSelectedClip { c ->
            val scaleKf = Keyframe(time = localT, value = c.transform.scale)
            val rotKf = Keyframe(time = localT, value = c.transform.rotation)
            val opKf = Keyframe(time = localT, value = c.adjustments.opacity)
            c.copy(
                keyframes = c.keyframes.copy(
                    scale = (c.keyframes.scale.filter { kotlin.math.abs(it.time - localT) > 0.08f } + scaleKf).sortedBy { it.time },
                    rotation = (c.keyframes.rotation.filter { kotlin.math.abs(it.time - localT) > 0.08f } + rotKf).sortedBy { it.time },
                    opacity = (c.keyframes.opacity.filter { kotlin.math.abs(it.time - localT) > 0.08f } + opKf).sortedBy { it.time }
                )
            )
        }
        postStatus("Added keyframe at ${"%.1f".format(localT)}s")
    }

    fun clearSelectedKeyframes() {
        updateSelectedClip { it.copy(keyframes = com.example.model.KeyframeChannels()) }
        postStatus("Cleared keyframes")
    }

    // --- AI Studio Actions (All routed via SharedAiService) ---
    fun retryLastAiTask() {
        lastAiRetryAction?.invoke()
    }

    fun attachReferenceVideo(uri: Uri) {
        viewModelScope.launch {
            _isPreparingReferenceVideo.value = true
            _aiTaskState.value = AiTaskState.Idle
            val res = VideoUnderstandingHelper.prepareVideoFromUri(
                context = getApplication(),
                uri = uri,
                folderName = "ai_studio_refs"
            )
            _isPreparingReferenceVideo.value = false
            when (res) {
                is VideoPrepareResult.Success -> _referenceVideo.value = res.video
                is VideoPrepareResult.Error -> {
                    _aiTaskState.value = AiTaskState.Error(res.message)
                }
            }
        }
    }

    fun clearReferenceVideo() {
        _referenceVideo.value = null
    }

    private fun buildStudioError(
        friendlyMessage: String = SharedAiService.FRIENDLY_BUSY_MESSAGE,
        debugLogs: List<AiAttemptLog> = emptyList()
    ): AiTaskState.Error {
        val details = if (keyStore.isDebugModeEnabled() && debugLogs.isNotEmpty()) {
            SharedAiService.formatDebugReport(debugLogs)
        } else ""
        return AiTaskState.Error(friendlyMessage, details)
    }

    private suspend fun analyzeReferenceVideo(
        refVideo: PreparedVideoAttachment,
        keys: SavedAiKeys,
        question: String,
        collectedLogs: MutableList<AiAttemptLog>
    ): String {
        _aiTaskState.value = AiTaskState.Loading("Video parh raha hoon...")
        val payload = VideoUnderstandingHelper.extractFramesAndTranscript(
            context = getApplication(),
            videoFile = refVideo.videoFile,
            keys = keys
        )
        _aiTaskState.value = AiTaskState.Loading("Samajh raha hoon...")
        val summaryRes = SharedAiService.runVideoUnderstanding(
            context = getApplication(),
            keys = keys,
            payload = payload,
            userQuestion = question,
            onTaskAttempts = { logs -> collectedLogs.addAll(logs) }
        )
        val parts = mutableListOf<String>()
        if (payload.transcript.isNotBlank()) {
            parts += "Transcript: ${payload.transcript.trim()}"
        }
        if (summaryRes is AiResult.Success && summaryRes.data.isNotBlank()) {
            parts += "Visual & content summary (${payload.durationSec}s): ${summaryRes.data.trim()}"
        }
        return parts.joinToString("\n")
    }

    fun runAutoEdit(style: AiEditStyle, targetDurationSec: Int, captionLanguage: String) {
        val proj = _activeProject.value ?: return
        lastAiRetryAction = { runAutoEdit(style, targetDurationSec, captionLanguage) }
        viewModelScope.launch {
            _aiTaskState.value = AiTaskState.Loading("Crafting your ${style.label} edit...")
            val attemptLogs = mutableListOf<AiAttemptLog>()
            try {
                val keys = keyStore.loadKeys()
                val refVideo = _referenceVideo.value
                val refSummary = if (refVideo != null) {
                    analyzeReferenceVideo(
                        refVideo = refVideo,
                        keys = keys,
                        question = "Summarize what happens visually and verbally in each part of this video so we can plan accurate cuts, effects, and captions.",
                        collectedLogs = attemptLogs
                    )
                } else ""
                _aiTaskState.value = AiTaskState.Loading("Crafting your ${style.label} edit...")
                val res = SharedAiService.generateAutoEditPlan(
                    context = getApplication(),
                    keys = keys,
                    projectName = proj.name,
                    style = style,
                    assets = proj.mediaAssets,
                    targetDurationSec = targetDurationSec,
                    captionLanguage = captionLanguage,
                    referenceVideoSummary = refSummary,
                    onTaskAttempts = { logs -> attemptLogs.addAll(logs) }
                )
                when (res) {
                    is AiResult.Success -> {
                        lastAiRetryAction = null
                        _autoEditPlan.value = res.data
                        _aiTaskState.value = AiTaskState.Success("Generated ${res.data.decisions.size} smart editing decisions")
                    }
                    is AiResult.Error -> {
                        _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Auto Edit timed out", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Auto Edit failed", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            }
        }
    }

    fun toggleDecisionAccepted(decisionId: String) {
        val plan = _autoEditPlan.value ?: return
        _autoEditPlan.value = plan.copy(
            decisions = plan.decisions.map { if (it.id == decisionId) it.copy(accepted = !it.accepted) else it }
        )
    }

    fun applyAutoEditPlan() {
        val plan = _autoEditPlan.value ?: return
        val proj = _activeProject.value ?: return
        val accepted = plan.decisions.filter { it.accepted }
        if (accepted.isEmpty()) {
            postStatus("Select at least one edit decision")
            return
        }

        // Ensure demo assets exist if AI referenced them
        val extraAssets = mutableListOf<MediaAsset>()
        accepted.forEach { d ->
            if (proj.mediaAssets.none { it.id == d.assetId } && extraAssets.none { it.id == d.assetId }) {
                if (d.assetId == "demo_city") {
                    extraAssets += MediaAsset("demo_city", "Cyber Skyline Intro", MediaKind.IMAGE, "", "img_demo_scene_city_1798193459255", "image/jpeg", durationSec = 5f)
                } else if (d.assetId == "demo_studio") {
                    extraAssets += MediaAsset("demo_studio", "Creator Studio Shot", MediaKind.IMAGE, "", "img_demo_scene_studio_1798193459375", "image/jpeg", durationSec = 5f)
                }
            }
        }

        var cursor = 0f
        val newClips = mutableListOf<TimelineClip>()
        accepted.forEachIndexed { idx, d ->
            val vClip = TimelineClip(
                trackId = "track_video",
                kind = TrackKind.VIDEO,
                name = d.assetName.take(24),
                assetId = d.assetId,
                accentHex = if (idx % 2 == 0) 0xFF0EA5E9 else 0xFF0284C7,
                startTime = cursor,
                duration = d.duration,
                sourceStart = d.sourceStart,
                sourceDuration = d.duration,
                effect = d.suggestedEffect,
                transitionIn = d.suggestedTransition
            )
            newClips += vClip
            if (d.caption.isNotBlank()) {
                val rtl = containsUrduOrArabic(d.caption)
                newClips += TimelineClip(
                    trackId = "track_text",
                    kind = TrackKind.TEXT,
                    name = if (rtl) "Urdu AI Caption" else "AI Caption ${idx + 1}",
                    accentHex = 0xFFA855F7,
                    startTime = cursor + 0.15f,
                    duration = (d.duration - 0.3f).coerceAtLeast(1f),
                    text = TextStyleConfig(
                        content = d.caption,
                        font = if (rtl) TextFontOption.URDU_ARABIC else TextFontOption.MONTSERRAT,
                        fontSizeSp = 21f,
                        colorHex = 0xFFFFFFFF,
                        animation = TextAnimation.POP,
                        rtl = rtl
                    )
                )
            }
            cursor += d.duration
        }

        val audioClips = proj.clips.filter { it.kind == TrackKind.AUDIO }
        mutateProject {
            it.copy(
                mediaAssets = it.mediaAssets + extraAssets,
                clips = newClips + audioClips
            )
        }
        _selectedClipId.value = newClips.firstOrNull()?.id
        _playheadSec.value = 0f
        _currentScreen.value = StudioScreen.EDITOR
        postStatus("Applied AI Auto Edit (${accepted.size} clips)")
    }

    fun runScriptToVideo(topic: String, language: String, targetDurationSec: Int) {
        val hasRefVideo = _referenceVideo.value != null
        if (topic.isBlank() && !hasRefVideo) {
            _aiTaskState.value = AiTaskState.Error("Enter a video topic or attach a reference video first.")
            return
        }
        lastAiRetryAction = { runScriptToVideo(topic, language, targetDurationSec) }
        viewModelScope.launch {
            _aiTaskState.value = AiTaskState.Loading("Writing scenes & narration...")
            val attemptLogs = mutableListOf<AiAttemptLog>()
            try {
                val keys = keyStore.loadKeys()
                val refVideo = _referenceVideo.value
                val refSummary = if (refVideo != null) {
                    analyzeReferenceVideo(
                        refVideo = refVideo,
                        keys = keys,
                        question = "Describe the scenes, people, objects, actions, and spoken message of this video so we can write a matching script.",
                        collectedLogs = attemptLogs
                    )
                } else ""
                val effectiveTopic = topic.trim().ifBlank { "Write a script matching the attached reference video." }
                _aiTaskState.value = AiTaskState.Loading("Writing scenes & narration...")
                val res = SharedAiService.generateScriptScenes(
                    context = getApplication(),
                    keys = keys,
                    topic = effectiveTopic,
                    language = language,
                    targetDurationSec = targetDurationSec,
                    referenceVideoSummary = refSummary,
                    onTaskAttempts = { logs -> attemptLogs.addAll(logs) }
                )
                when (res) {
                    is AiResult.Success -> {
                        lastAiRetryAction = null
                        _scriptScenes.value = res.data
                        _scriptSceneAssets.value = emptyMap()
                        _aiTaskState.value = AiTaskState.Success("Generated ${res.data.size} storyboard scenes")
                    }
                    is AiResult.Error -> {
                        _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Script-to-Video timed out", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Script-to-Video failed", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            }
        }
    }

    fun generateImagesForScriptScenes(size: AiImageSize = AiImageSize.SHORT_9_16) {
        val scenes = _scriptScenes.value
        if (scenes.isEmpty()) return
        val effectiveSize = if (size == AiImageSize.ORIGINAL) AiImageSize.SHORT_9_16 else size
        lastAiRetryAction = { generateImagesForScriptScenes(effectiveSize) }
        viewModelScope.launch {
            val keys = keyStore.loadKeys()
            val generated = _scriptSceneAssets.value.toMutableMap()
            var createdCount = 0
            var skippedCount = 0

            scenes.forEachIndexed { idx, scene ->
                _aiTaskState.value = AiTaskState.Loading("Generating scene image ${idx + 1} of ${scenes.size}...")
                try {
                    val imgRes = SharedAiService.runImageGenerate(
                        context = getApplication(),
                        keys = keys,
                        prompt = scene.visualPrompt.ifBlank { scene.narration },
                        size = effectiveSize
                    )
                    when (imgRes) {
                        is AiResult.Success -> {
                            val (payload, _) = imgRes.data
                            val savedAsset = withContext(Dispatchers.IO) {
                                runCatching {
                                    val assetId = UUID.randomUUID().toString()
                                    val ext = payload.extension.ifBlank { "jpg" }
                                    val mediaDir = File(getApplication<Application>().filesDir, "media").apply { mkdirs() }
                                    val outFile = File(mediaDir, "scene_${scene.sceneNumber}_${assetId}.$ext")
                                    outFile.writeBytes(payload.bytes)
                                    MediaAsset(
                                        id = assetId,
                                        name = "Scene ${scene.sceneNumber}",
                                        kind = MediaKind.IMAGE,
                                        uriString = Uri.fromFile(outFile).toString(),
                                        mimeType = payload.mimeType,
                                        sizeBytes = outFile.length(),
                                        durationSec = scene.duration,
                                        width = effectiveSize.width,
                                        height = effectiveSize.height
                                    )
                                }.getOrNull()
                            }
                            if (savedAsset != null) {
                                generated[scene.id] = savedAsset
                                _scriptSceneAssets.value = generated.toMap()
                                createdCount++
                            } else {
                                skippedCount++
                            }
                        }
                        is AiResult.Error -> {
                            // Per-scene failure skips only that scene and keeps generating the rest
                            Log.w(TAG, "Scene ${scene.sceneNumber} image skipped: ${imgRes.message}")
                            skippedCount++
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Scene ${scene.sceneNumber} image error skipped", e)
                    skippedCount++
                }
            }

            if (createdCount > 0) {
                lastAiRetryAction = null
                val msg = if (skippedCount > 0) {
                    "Created $createdCount scene images ($skippedCount skipped)"
                } else {
                    "Created all $createdCount scene images"
                }
                _aiTaskState.value = AiTaskState.Success(msg)
            } else {
                _aiTaskState.value = AiTaskState.Error(SharedAiService.FRIENDLY_BUSY_MESSAGE)
            }
        }
    }

    fun applyScriptScenes() {
        val scenes = _scriptScenes.value
        val proj = _activeProject.value ?: return
        if (scenes.isEmpty()) return

        val sceneAssets = _scriptSceneAssets.value
        val addedAssets = mutableListOf<MediaAsset>()
        val colors = listOf(0xFF0EA5E9, 0xFF3B82F6, 0xFF6366F1, 0xFF06B6D4, 0xFF10B981, 0xFF8B5CF6)
        var cursor = proj.clips.filter { it.kind == TrackKind.VIDEO }.maxOfOrNull { it.endTime } ?: 0f
        val newClips = mutableListOf<TimelineClip>()
        scenes.forEachIndexed { i, scene ->
            val matchedAsset = sceneAssets[scene.id]
            if (matchedAsset != null && proj.mediaAssets.none { it.id == matchedAsset.id }) {
                addedAssets += matchedAsset
            }
            newClips += TimelineClip(
                trackId = "track_video",
                kind = TrackKind.VIDEO,
                name = "Scene ${scene.sceneNumber}",
                assetId = matchedAsset?.id,
                accentHex = colors[i % colors.size],
                startTime = cursor,
                duration = scene.duration,
                effect = if (i % 2 == 0) EffectPreset.ZOOM_IN else EffectPreset.CINEMATIC,
                colorFilter = ColorFilterPreset.VIVID,
                transitionIn = scene.suggestedTransition
            )
            if (scene.narration.isNotBlank()) {
                val rtl = scene.rtl || containsUrduOrArabic(scene.narration)
                newClips += TimelineClip(
                    trackId = "track_text",
                    kind = TrackKind.TEXT,
                    name = "Scene ${scene.sceneNumber} Caption",
                    accentHex = 0xFFA855F7,
                    startTime = cursor + 0.1f,
                    duration = (scene.duration - 0.2f).coerceAtLeast(1f),
                    text = TextStyleConfig(
                        content = scene.narration,
                        font = if (rtl) TextFontOption.URDU_ARABIC else TextFontOption.SPACE_GROTESK,
                        fontSizeSp = 20f,
                        colorHex = if (rtl) 0xFF00D4FF else 0xFFFFFFFF,
                        animation = TextAnimation.SLIDE_UP,
                        rtl = rtl
                    )
                )
            }
            cursor += scene.duration
        }
        mutateProject { it.copy(mediaAssets = it.mediaAssets + addedAssets, clips = it.clips + newClips) }
        _selectedClipId.value = newClips.firstOrNull()?.id
        _currentScreen.value = StudioScreen.EDITOR
        postStatus("Added ${scenes.size} scenes to timeline")
    }

    fun runCaptionGenerator(sourceText: String, languageMode: String, attachCurrentFrame: Boolean) {
        val proj = _activeProject.value ?: return
        val hasAudioAsset = proj.mediaAssets.any { it.kind == MediaKind.AUDIO && it.uriString.isNotBlank() }
        val refVideo = _referenceVideo.value
        if (sourceText.isBlank() && !hasAudioAsset && refVideo == null) {
            _aiTaskState.value = AiTaskState.Error("Enter dialogue text, attach a reference video, or add audio to generate captions.")
            return
        }
        lastAiRetryAction = { runCaptionGenerator(sourceText, languageMode, attachCurrentFrame) }
        viewModelScope.launch {
            _aiTaskState.value = AiTaskState.Loading("Generating timecoded captions...")
            val attemptLogs = mutableListOf<AiAttemptLog>()
            try {
                val keys = keyStore.loadKeys()
                var effectiveText = sourceText.trim()

                if (refVideo != null) {
                    val refSummary = analyzeReferenceVideo(
                        refVideo = refVideo,
                        keys = keys,
                        question = "Describe what is shown and spoken in this video so subtitles match the real video content.",
                        collectedLogs = attemptLogs
                    )
                    if (refSummary.isNotBlank()) {
                        effectiveText = if (effectiveText.isBlank()) refSummary else "$effectiveText\n\n$refSummary"
                    }
                }

                // If user left dialogue blank and project has an audio file, transcribe it via SharedAiService first.
                if (effectiveText.isEmpty() && hasAudioAsset) {
                    _aiTaskState.value = AiTaskState.Loading("Transcribing project audio...")
                    val audioAsset = proj.mediaAssets.firstOrNull { it.kind == MediaKind.AUDIO && it.uriString.isNotBlank() }
                    val audioFile = withContext(Dispatchers.IO) {
                        val uriStr = audioAsset?.uriString.orEmpty()
                        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return@withContext null
                        if (uri.scheme == "file" && uri.path != null) {
                            File(uri.path!!)
                        } else {
                            runCatching {
                                val tmp = File.createTempFile("caption_audio_", ".m4a", getApplication<Application>().cacheDir)
                                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                                    tmp.outputStream().use { output -> input.copyTo(output) }
                                }
                                if (tmp.length() > 0L) tmp else null
                            }.getOrNull()
                        }
                    }
                    if (audioFile != null && audioFile.exists() && audioFile.length() > 0L) {
                        val txRes = SharedAiService.runTranscribe(
                            context = getApplication(),
                            keys = keys,
                            audioFile = audioFile,
                            onTaskAttempts = { logs -> attemptLogs.addAll(logs) }
                        )
                        if (txRes is AiResult.Success) {
                            effectiveText = txRes.data
                        }
                        if (audioFile.parentFile == getApplication<Application>().cacheDir) {
                            runCatching { audioFile.delete() }
                        }
                    }
                    if (effectiveText.isEmpty()) {
                        _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
                        return@launch
                    }
                }

                _aiTaskState.value = AiTaskState.Loading("Generating timecoded captions...")
                val frameBytes = if (attachCurrentFrame) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val activeClip = proj.clips.firstOrNull {
                                it.kind == TrackKind.VIDEO && _playheadSec.value in it.startTime..it.endTime
                            } ?: proj.clips.firstOrNull { it.kind == TrackKind.VIDEO }
                            val asset = proj.mediaAssets.firstOrNull { it.id == activeClip?.assetId }
                            val bmp = VideoExporter.loadFrameBitmap(getApplication(), asset, 0.5f)
                            if (bmp != null) {
                                val out = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
                                bmp.recycle()
                                out.toByteArray()
                            } else null
                        }.getOrNull()
                    }
                } else null

                val res = SharedAiService.generateCaptions(
                    context = getApplication(),
                    keys = keys,
                    sourceText = effectiveText,
                    languageMode = languageMode,
                    totalDurationSec = proj.totalDurationSec.coerceAtLeast(8f),
                    frameBytes = frameBytes,
                    onTaskAttempts = { logs -> attemptLogs.addAll(logs) }
                )
                when (res) {
                    is AiResult.Success -> {
                        lastAiRetryAction = null
                        _captionCues.value = res.data
                        _aiTaskState.value = AiTaskState.Success("Generated ${res.data.size} timecoded captions")
                    }
                    is AiResult.Error -> {
                        _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Captions timed out", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Captions failed", e)
                _aiTaskState.value = buildStudioError(debugLogs = attemptLogs)
            }
        }
    }

    fun applyCaptionCues() {
        val cues = _captionCues.value
        if (cues.isEmpty()) return
        val newClips = cues.mapIndexed { idx, cue ->
            TimelineClip(
                trackId = "track_text",
                kind = TrackKind.TEXT,
                name = if (cue.rtl) "UR Caption ${idx + 1}" else "EN Caption ${idx + 1}",
                accentHex = 0xFFA855F7,
                startTime = cue.startTime,
                duration = cue.duration,
                text = TextStyleConfig(
                    content = cue.text,
                    font = if (cue.rtl) TextFontOption.URDU_ARABIC else TextFontOption.MONTSERRAT,
                    fontSizeSp = 21f,
                    colorHex = if (cue.rtl) 0xFF00D4FF else 0xFFFFFFFF,
                    animation = TextAnimation.FADE,
                    rtl = cue.rtl
                )
            )
        }
        mutateProject { it.copy(clips = it.clips + newClips) }
        _selectedClipId.value = newClips.firstOrNull()?.id
        _currentScreen.value = StudioScreen.EDITOR
        postStatus("Inserted ${newClips.size} captions onto timeline")
    }

    // --- Export Studio ---
    fun openExportSheet() {
        pausePlayback()
        pausePlayback()
        if (_exportState.value !is ExportState.Working) {
            _exportState.value = ExportState.Idle
        }
        _showExportSheet.value = true
    }

    fun closeExportSheet() {
        // Keep active export running in the background with notification so user can leave the screen
        if (_exportState.value is ExportState.Working) {
            postStatus("Export running in background — check notification")
        }
        _showExportSheet.value = false
    }

    fun cancelExport() {
        VideoExporter.cancelActiveExport()
        exportJob?.cancel()
        exportJob = null
        com.example.export.ExportNotificationHelper.cancel(getApplication())
        _exportState.value = ExportState.Idle
        postStatus("Export cancelled")
    }

    fun saveExportedToGallery() {
        val done = _exportState.value as? ExportState.Done ?: return
        if (!done.file.exists()) {
            postStatus("Export file not found")
            return
        }
        viewModelScope.launch {
            val savedUri = withContext(Dispatchers.IO) {
                VideoExporter.saveToGalleryWithUri(
                    context = getApplication(),
                    file = done.file,
                    mimeType = done.mimeType,
                    displayName = done.file.name
                )
            }
            if (savedUri != null) {
                _exportState.value = done.copy(galleryUri = savedUri, savedToGallery = true)
                postStatus("Saved to Gallery • Movies/SalmanAI")
            } else {
                postStatus("Could not save to Gallery")
            }
        }
    }

    fun exportMp4(
        resolution: ExportResolution,
        fps: Int,
        includeWatermark: Boolean,
        bitrateOverrideBps: Int = resolution.bitrateBps
    ) {
        val proj = _activeProject.value ?: return
        val compactedProj = proj.copy(clips = compactMagneticTrack(proj.clips))
        if (compactedProj.clips.none { it.kind == TrackKind.VIDEO || it.kind == TrackKind.OVERLAY }) {
            _exportState.value = ExportState.Error("Add at least one video or image clip before exporting.")
            return
        }
        val firstVideoClip = compactedProj.clips.filter { it.kind == TrackKind.VIDEO }.minByOrNull { it.startTime }
        val firstAsset = firstVideoClip?.let { c -> compactedProj.mediaAssets.firstOrNull { it.id == c.assetId } }
        val thumbUri = firstAsset?.uriString?.takeIf { it.isNotBlank() }
        val thumbRes = firstAsset?.drawableResName?.takeIf { it.isNotBlank() }

        val hasHdEnhanced = compactedProj.clips.any { it.hdEnhanced }
        val effectiveResolution = if (hasHdEnhanced && resolution.shortSidePx < ExportResolution.FHD_1080.shortSidePx) {
            ExportResolution.FHD_1080
        } else {
            resolution
        }
        val effectiveBitrate = if (hasHdEnhanced && bitrateOverrideBps < ExportResolution.HD_ENHANCED_BITRATE_BPS) {
            ExportResolution.HD_ENHANCED_BITRATE_BPS
        } else {
            bitrateOverrideBps
        }
        val appContext = getApplication<Application>()
        val startedAtMs = System.currentTimeMillis()
        var lastNotifAtMs = 0L

        VideoExporter.cancelActiveExport()
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _exportState.value = ExportState.Working(
                progress = 0f,
                status = if (hasHdEnhanced) "Starting 1080p HD Enhanced export..." else "Preparing hardware encoder...",
                etaText = "",
                elapsedSec = 0L,
                thumbUriString = thumbUri,
                thumbDrawableRes = thumbRes
            )
            com.example.export.ExportNotificationHelper.showProgress(appContext, proj.name, 0, "")
            try {
                val file = VideoExporter.exportWithMedia3Transformer(
                    context = appContext,
                    project = compactedProj,
                    resolution = effectiveResolution,
                    bitrateOverrideBps = effectiveBitrate,
                    fps = fps,
                    includeWatermark = includeWatermark,
                    onProgress = { prog, etaText, status ->
                        val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                        _exportState.value = ExportState.Working(
                            progress = prog,
                            status = status,
                            etaText = etaText,
                            elapsedSec = elapsed,
                            thumbUriString = thumbUri,
                            thumbDrawableRes = thumbRes
                        )
                        val now = System.currentTimeMillis()
                        if (now - lastNotifAtMs >= 750L || prog >= 0.99f) {
                            lastNotifAtMs = now
                            val pct = (prog.coerceIn(0f, 1f) * 100f).toInt()
                            com.example.export.ExportNotificationHelper.showProgress(appContext, proj.name, pct, etaText)
                        }
                    }
                )
                val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                _exportState.value = ExportState.Working(
                    progress = 0.99f,
                    status = "Saving to Gallery...",
                    etaText = "",
                    elapsedSec = elapsed,
                    thumbUriString = thumbUri,
                    thumbDrawableRes = thumbRes
                )
                val savedUri = withContext(Dispatchers.IO) {
                    VideoExporter.saveToGalleryWithUri(
                        context = appContext,
                        file = file,
                        mimeType = "video/mp4",
                        displayName = file.name
                    )
                }
                val sizeBytes = file.length()
                val label = if (savedUri != null) {
                    "Saved to Gallery • Movies/SalmanAI"
                } else {
                    "Exported MP4 (${com.example.utils.formatFileSize(sizeBytes)}) — tap Save or Share"
                }
                _exportState.value = ExportState.Done(
                    file = file,
                    mimeType = "video/mp4",
                    label = label,
                    galleryUri = savedUri,
                    savedToGallery = savedUri != null,
                    durationSec = compactedProj.totalDurationSec,
                    fileSizeBytes = sizeBytes
                )
                com.example.export.ExportNotificationHelper.showCompleted(appContext, proj.name, label)
            } catch (e: CancellationException) {
                VideoExporter.cancelActiveExport()
                com.example.export.ExportNotificationHelper.cancel(appContext)
                _exportState.value = ExportState.Idle
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "MP4 export failed", e)
                val detail = e.message?.takeIf { it.isNotBlank() }
                    ?: e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: e.javaClass.simpleName
                com.example.export.ExportNotificationHelper.showError(appContext, proj.name, detail)
                _exportState.value = ExportState.Error("Export failed: $detail")
            }
        }
    }

    fun exportPngFrame(includeWatermark: Boolean) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _exportState.value = ExportState.Working(0.5f, "Rendering preview frame...", "")
            try {
                val file = VideoExporter.renderPreviewPng(getApplication(), proj, _playheadSec.value, includeWatermark)
                val savedUri = withContext(Dispatchers.IO) {
                    VideoExporter.saveToGalleryWithUri(getApplication(), file, "image/png", file.name)
                }
                _exportState.value = ExportState.Done(
                    file = file,
                    mimeType = "image/png",
                    label = if (savedUri != null) "Saved to Gallery • Pictures/SalmanAI" else "PNG frame ready (${file.length() / 1024} KB)",
                    galleryUri = savedUri,
                    savedToGallery = savedUri != null
                )
            } catch (e: Exception) {
                Log.e(TAG, "PNG export failed", e)
                _exportState.value = ExportState.Error(e.localizedMessage ?: "PNG export failed")
            }
        }
    }

    fun exportSrt() {
        val proj = _activeProject.value ?: return
        val srt = generateSrtContent(proj.clips)
        if (srt.isBlank()) {
            _exportState.value = ExportState.Error("No text or caption clips on the timeline to export.")
            return
        }
        viewModelScope.launch {
            _exportState.value = ExportState.Working(0.6f, "Generating UTF-8 SRT subtitles...")
            try {
                val file = VideoExporter.exportSrtFile(getApplication(), proj.name, srt)
                _exportState.value = ExportState.Done(file, "application/x-subrip", "SRT subtitles ready (${file.name})")
            } catch (e: Exception) {
                Log.e(TAG, "SRT export failed", e)
                _exportState.value = ExportState.Error(e.localizedMessage ?: "SRT export failed")
            }
        }
    }

    fun exportProjectJson() {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _exportState.value = ExportState.Working(0.7f, "Packaging project bundle...")
            try {
                val json = ProjectJsonCodec.encodeProject(proj)
                val file = VideoExporter.exportJsonFile(getApplication(), proj.name, json)
                _exportState.value = ExportState.Done(file, "application/json", "Project bundle ready (${file.name})")
            } catch (e: Exception) {
                Log.e(TAG, "JSON export failed", e)
                _exportState.value = ExportState.Error(e.localizedMessage ?: "Project export failed")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        pausePlayback()
        voiceOverRecorder.cancelRecording()
        exportJob?.cancel()
    }
}
