package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiKeyStore
import com.example.ai.AiResult
import com.example.ai.GeminiTtsClient
import com.example.ai.GeneratedVideoResult
import com.example.ai.ImageLoadResult
import com.example.ai.ImageUploadHelper
import com.example.ai.SharedVideoService
import com.example.ai.StudioVoice
import com.example.ai.VideoAspectRatio
import com.example.ai.VideoGenerationMode
import com.example.ai.VideoTrimmer
import com.example.ai.VoiceLanguage
import com.example.ai.WavPreviewPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class VideoGeneratorViewModel(application: Application) : AndroidViewModel(application) {

    private val keyStore = AiKeyStore(application)
    val voicePreviewPlayer = WavPreviewPlayer()

    private val _mode = MutableStateFlow(VideoGenerationMode.TEXT_TO_VIDEO)
    val mode: StateFlow<VideoGenerationMode> = _mode.asStateFlow()

    private val _prompt = MutableStateFlow("")
    val prompt: StateFlow<String> = _prompt.asStateFlow()

    private val _inputImagePath = MutableStateFlow<String?>(null)
    val inputImagePath: StateFlow<String?> = _inputImagePath.asStateFlow()

    private val _isPreparingImage = MutableStateFlow(false)
    val isPreparingImage: StateFlow<Boolean> = _isPreparingImage.asStateFlow()

    private val _aspectRatio = MutableStateFlow(VideoAspectRatio.DEFAULT)
    val aspectRatio: StateFlow<VideoAspectRatio> = _aspectRatio.asStateFlow()

    private val _durationSec = MutableStateFlow(DEFAULT_DURATION_SEC)
    val durationSec: StateFlow<Int> = _durationSec.asStateFlow()

    private val _fastMode = MutableStateFlow(true)
    val fastMode: StateFlow<Boolean> = _fastMode.asStateFlow()

    private val _autoVoiceEnabled = MutableStateFlow(false)
    val autoVoiceEnabled: StateFlow<Boolean> = _autoVoiceEnabled.asStateFlow()

    private val _dialogueText = MutableStateFlow("")
    val dialogueText: StateFlow<String> = _dialogueText.asStateFlow()

    private val _selectedVoice = MutableStateFlow(StudioVoice.AOEDE)
    val selectedVoice: StateFlow<StudioVoice> = _selectedVoice.asStateFlow()

    private val _voiceLanguage = MutableStateFlow(VoiceLanguage.URDU)
    val voiceLanguage: StateFlow<VoiceLanguage> = _voiceLanguage.asStateFlow()

    private val _isPreviewingVoice = MutableStateFlow(false)
    val isPreviewingVoice: StateFlow<Boolean> = _isPreviewingVoice.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    private val _statusText = MutableStateFlow("")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _resultVideo = MutableStateFlow<GeneratedVideoResult?>(null)
    val resultVideo: StateFlow<GeneratedVideoResult?> = _resultVideo.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private var generationJob: Job? = null
    private var timerJob: Job? = null
    private var previewFile: File? = null

    fun setMode(newMode: VideoGenerationMode) {
        _mode.value = newMode
        _errorMessage.value = null
    }

    fun setPrompt(text: String) {
        _prompt.value = text
    }

    fun setAspectRatio(ratio: VideoAspectRatio) {
        _aspectRatio.value = ratio
    }

    fun setDurationSec(seconds: Int) {
        _durationSec.value = seconds.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
    }

    fun setFastMode(enabled: Boolean) {
        _fastMode.value = enabled
    }

    fun setAutoVoiceEnabled(enabled: Boolean) {
        _autoVoiceEnabled.value = enabled
    }

    fun setDialogueText(text: String) {
        _dialogueText.value = text
    }

    fun setSelectedVoice(voice: StudioVoice) {
        _selectedVoice.value = voice
    }

    fun setVoiceLanguage(language: VoiceLanguage) {
        _voiceLanguage.value = language
    }

    fun clearInputImage() {
        _inputImagePath.value = null
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun previewVoice() {
        if (voicePreviewPlayer.playingId.value == "voice_preview") {
            voicePreviewPlayer.stop()
            return
        }
        if (_isPreviewingVoice.value) return
        val sampleText = _dialogueText.value.trim().ifBlank {
            when (_voiceLanguage.value) {
                VoiceLanguage.URDU -> "السلام علیکم! سلمان اے آئی ویڈیو اسٹوڈیو میں خوش آمدید۔"
                VoiceLanguage.HINDI -> "नमस्ते! सलमान एआई वीडियो स्टूडियो में आपका स्वागत है।"
                VoiceLanguage.ENGLISH -> "Welcome to Salman AI Video Studio. Your voice preview is ready."
            }
        }
        val keys = keyStore.loadKeys()
        val chosenVoice = _selectedVoice.value
        val chosenLang = _voiceLanguage.value

        viewModelScope.launch {
            _isPreviewingVoice.value = true
            try {
                val out = File(getApplication<Application>().cacheDir, "tts_preview_${UUID.randomUUID()}.wav")
                val res = GeminiTtsClient.synthesizeToWav(
                    context = getApplication(),
                    geminiApiKey = keys.geminiApiKey,
                    scriptText = sampleText,
                    defaultVoice = chosenVoice,
                    language = chosenLang,
                    outputFile = out
                )
                when (res) {
                    is AiResult.Success -> {
                        previewFile?.let { runCatching { it.delete() } }
                        previewFile = res.data.first
                        _actionMessage.value = "Playing preview (${res.data.second})"
                        voicePreviewPlayer.togglePlay("voice_preview", res.data.first)
                    }
                    is AiResult.Error -> {
                        _actionMessage.value = res.message
                    }
                }
            } finally {
                _isPreviewingVoice.value = false
            }
        }
    }

    fun attachGalleryImage(uri: Uri) {
        if (_isPreparingImage.value) return
        viewModelScope.launch {
            _isPreparingImage.value = true
            _errorMessage.value = null
            when (
                val res = ImageUploadHelper.loadAndPrepareImage(
                    context = getApplication(),
                    uri = uri,
                    folderName = "ai_video_inputs",
                    useCacheDir = true
                )
            ) {
                is ImageLoadResult.Success -> {
                    _inputImagePath.value = res.image.file.absolutePath
                    _mode.value = VideoGenerationMode.IMAGE_TO_VIDEO
                }
                is ImageLoadResult.Error -> {
                    _actionMessage.value = res.message
                }
            }
            _isPreparingImage.value = false
        }
    }

    fun selectGeneratedImage(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            _actionMessage.value = "Selected image file is unavailable"
            return
        }
        _inputImagePath.value = file.absolutePath
        _mode.value = VideoGenerationMode.IMAGE_TO_VIDEO
        _errorMessage.value = null
    }

    fun generateVideo() {
        if (_isGenerating.value) return
        val currentPrompt = _prompt.value.trim()
        val currentMode = _mode.value
        val currentImagePath = _inputImagePath.value
        val hasImage = !currentImagePath.isNullOrBlank() && File(currentImagePath).exists()

        if (currentMode == VideoGenerationMode.IMAGE_TO_VIDEO && !hasImage) {
            _actionMessage.value = "براہ کرم پہلے تصویر منتخب کریں"
            return
        }
        if (currentPrompt.isEmpty()) {
            _actionMessage.value = "براہ کرم ویڈیو کی تفصیل لکھیں"
            return
        }

        val targetRatio = _aspectRatio.value
        val targetSec = _durationSec.value.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
        val isFast = _fastMode.value
        val wantVoice = _autoVoiceEnabled.value
        val rawDialogue = _dialogueText.value.trim()
        val chosenVoice = _selectedVoice.value
        val chosenLang = _voiceLanguage.value
        val wantLogoWatermark = keyStore.isLogoWatermarkEnabled()
        val savedKeys = keyStore.loadKeys()
        val inputFile = if (currentMode == VideoGenerationMode.IMAGE_TO_VIDEO && !currentImagePath.isNullOrBlank()) {
            File(currentImagePath).takeIf { it.exists() }
        } else null

        generationJob?.cancel()
        timerJob?.cancel()
        voicePreviewPlayer.stop()

        _isGenerating.value = true
        _elapsedSeconds.value = 0
        _statusText.value = if (isFast) "Fast Mode: starting video + voice..." else SharedVideoService.URDU_STATUS_GENERATING
        _errorMessage.value = null
        _resultVideo.value = null

        timerJob = viewModelScope.launch {
            var sec = 0
            while (isActive) {
                delay(1_000L)
                sec++
                _elapsedSeconds.value = sec
            }
        }

        generationJob = viewModelScope.launch {
            try {
                val context = getApplication<Application>()
                val parallelOutcome = coroutineScope {
                    val videoDeferred = async {
                        SharedVideoService.generateVideo(
                            context = context,
                            keyStore = keyStore,
                            mode = currentMode,
                            userPrompt = currentPrompt,
                            ratio = targetRatio,
                            durationSec = targetSec,
                            inputImageFile = inputFile,
                            fastMode = isFast,
                            onProgress = { progressText -> _statusText.value = progressText }
                        )
                    }

                    val voiceDeferred = if (wantVoice) {
                        async {
                            val scriptToSpeak = if (rawDialogue.isNotEmpty()) {
                                rawDialogue
                            } else {
                                _statusText.value = "Writing Urdu script + generating video..."
                                val aiScript = SharedVideoService.generateQuickUrduScript(
                                    context = context,
                                    keys = savedKeys,
                                    videoPrompt = currentPrompt,
                                    durationSec = targetSec
                                ).ifBlank { currentPrompt }
                                _dialogueText.value = aiScript
                                aiScript
                            }
                            val wavOut = File(context.cacheDir, "voice_${UUID.randomUUID()}.wav")
                            val ttsRes = GeminiTtsClient.synthesizeToWav(
                                context = context,
                                geminiApiKey = savedKeys.geminiApiKey,
                                scriptText = scriptToSpeak,
                                defaultVoice = chosenVoice,
                                language = chosenLang,
                                outputFile = wavOut
                            )
                            Triple(scriptToSpeak, ttsRes, wavOut)
                        }
                    } else null

                    videoDeferred.await() to voiceDeferred?.await()
                }

                val (videoRes, voiceTriple) = parallelOutcome
                when (videoRes) {
                    is AiResult.Error -> {
                        voiceTriple?.third?.let { runCatching { it.delete() } }
                        _errorMessage.value = videoRes.message.ifBlank { SharedVideoService.URDU_ERROR_FAILED }
                    }
                    is AiResult.Success -> {
                        val baseVideo = videoRes.data
                        val scriptUsed = voiceTriple?.first.orEmpty()
                        val ttsRes = voiceTriple?.second
                        val voiceWav = if (ttsRes is AiResult.Success) ttsRes.data.first else null
                        val voiceSource = if (ttsRes is AiResult.Success) ttsRes.data.second else ""

                        if (wantVoice && voiceWav == null) {
                            val ttsErr = (ttsRes as? AiResult.Error)?.message ?: "Voice generation failed"
                            _errorMessage.value = "Voice failed — video not saved silently: $ttsErr"
                            return@launch
                        }

                        if (wantVoice || wantLogoWatermark) {
                            val mergedOut = File(baseVideo.file.parentFile, "final_${baseVideo.fileName}")
                            val mergeRes = VideoTrimmer.mergeVoiceAndLogoSinglePass(
                                context = context,
                                videoFile = baseVideo.file,
                                voiceWavFile = voiceWav,
                                targetDurationSec = baseVideo.durationSec,
                                addLogoWatermark = wantLogoWatermark,
                                outputFile = mergedOut,
                                onProgress = { _statusText.value = it }
                            )
                            voiceWav?.let { runCatching { it.delete() } }
                            when (mergeRes) {
                                is AiResult.Success -> {
                                    val finalFile = mergeRes.data
                                    val verifiedAudio = VideoTrimmer.hasAudioTrack(finalFile)
                                    _resultVideo.value = baseVideo.copy(
                                        file = finalFile,
                                        hasVoiceAudio = verifiedAudio,
                                        voiceSource = voiceSource,
                                        scriptUsed = scriptUsed
                                    )
                                }
                                is AiResult.Error -> {
                                    _errorMessage.value = mergeRes.message
                                }
                            }
                        } else {
                            _resultVideo.value = baseVideo
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _errorMessage.value = t.message?.takeIf { it.isNotBlank() } ?: SharedVideoService.URDU_ERROR_FAILED
            } finally {
                timerJob?.cancel()
                timerJob = null
                _isGenerating.value = false
                _statusText.value = ""
            }
        }
    }

    fun cancelGeneration() {
        generationJob?.cancel()
        generationJob = null
        timerJob?.cancel()
        timerJob = null
        _isGenerating.value = false
        _statusText.value = ""
        _elapsedSeconds.value = 0
    }

    fun makeAgain() {
        generateVideo()
    }

    fun changeDurationAndRegenerate(newSeconds: Int) {
        setDurationSec(newSeconds)
        generateVideo()
    }

    fun saveResultToGallery() {
        val result = _resultVideo.value ?: return
        viewModelScope.launch {
            val savedUri = withContext(Dispatchers.IO) {
                VideoTrimmer.saveVideoToGallery(getApplication(), result.file, result.fileName)
            }
            _actionMessage.value = if (savedUri != null) {
                "ویڈیو گیلری میں محفوظ ہو گئی (${result.fileName})"
            } else {
                "ویڈیو محفوظ نہیں ہو سکی"
            }
        }
    }

    fun shareResult() {
        val result = _resultVideo.value ?: return
        val ok = VideoTrimmer.shareVideo(getApplication(), result.file)
        if (!ok) {
            _actionMessage.value = "شیئر مینو نہیں کھل سکا"
        }
    }

    override fun onCleared() {
        cancelGeneration()
        voicePreviewPlayer.stop()
        previewFile?.let { runCatching { it.delete() } }
        super.onCleared()
    }

    companion object {
        const val MIN_DURATION_SEC = 3
        const val MAX_DURATION_SEC = 10
        const val DEFAULT_DURATION_SEC = 5
    }
}
