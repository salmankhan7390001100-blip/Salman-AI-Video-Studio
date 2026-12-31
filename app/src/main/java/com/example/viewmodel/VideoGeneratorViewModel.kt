package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiKeyStore
import com.example.ai.AiResult
import com.example.ai.GeneratedVideoResult
import com.example.ai.ImageLoadResult
import com.example.ai.ImageUploadHelper
import com.example.ai.SharedVideoService
import com.example.ai.VideoAspectRatio
import com.example.ai.VideoGenerationMode
import com.example.ai.VideoTrimmer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class VideoGeneratorViewModel(application: Application) : AndroidViewModel(application) {

    private val keyStore = AiKeyStore(application)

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

    fun clearInputImage() {
        _inputImagePath.value = null
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun clearError() {
        _errorMessage.value = null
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
        val inputFile = if (currentMode == VideoGenerationMode.IMAGE_TO_VIDEO && !currentImagePath.isNullOrBlank()) {
            File(currentImagePath).takeIf { it.exists() }
        } else null

        generationJob?.cancel()
        timerJob?.cancel()

        _isGenerating.value = true
        _elapsedSeconds.value = 0
        _statusText.value = SharedVideoService.URDU_STATUS_GENERATING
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
                val res = SharedVideoService.generateVideo(
                    context = getApplication(),
                    keyStore = keyStore,
                    mode = currentMode,
                    userPrompt = currentPrompt,
                    ratio = targetRatio,
                    durationSec = targetSec,
                    inputImageFile = inputFile,
                    onProgress = { progressText -> _statusText.value = progressText }
                )
                when (res) {
                    is AiResult.Success -> {
                        _resultVideo.value = res.data
                        _errorMessage.value = null
                    }
                    is AiResult.Error -> {
                        _errorMessage.value = res.message.ifBlank { SharedVideoService.URDU_ERROR_FAILED }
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
        super.onCleared()
    }

    companion object {
        const val MIN_DURATION_SEC = 3
        const val MAX_DURATION_SEC = 10
        const val DEFAULT_DURATION_SEC = 5
    }
}
