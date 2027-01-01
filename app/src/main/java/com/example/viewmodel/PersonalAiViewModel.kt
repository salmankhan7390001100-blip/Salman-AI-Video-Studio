package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiImageSize
import com.example.ai.AiImageStyle
import com.example.ai.AiKeyStore
import com.example.ai.AiResult
import com.example.ai.AiTaskType
import com.example.ai.AiVideoProviders
import com.example.ai.AudioRecorderHelper
import com.example.ai.ChatTurn
import com.example.ai.ImageLoadResult
import com.example.ai.ImageUploadHelper
import com.example.ai.AiAttemptLog
import com.example.ai.PersonalAiClient
import com.example.ai.PreparedVideoAttachment
import com.example.ai.ProviderTestLabel
import com.example.ai.SavedAiKeys
import com.example.ai.SharedAiService
import com.example.ai.TestConnectionResult
import com.example.ai.VideoPrepareResult
import com.example.ai.VideoUnderstandingHelper
import com.example.data.AiChatMessage
import com.example.data.AiChatSession
import com.example.data.AiGeneratedImageRecord
import com.example.data.AiLocalHistoryStore
import com.example.export.VideoExporter
import com.example.utils.containsUrduOrArabic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Connected(val statusCode: Int? = 200) : ConnectionTestState
    data class Failed(val message: String) : ConnectionTestState
}

data class AiErrorBanner(
    val message: String,
    val isKeyIssue: Boolean = false,
    val canRetry: Boolean = false,
    val debugDetails: String = ""
)

class PersonalAiViewModel(application: Application) : AndroidViewModel(application) {

    private val keyStore = AiKeyStore(application)
    private val historyStore = AiLocalHistoryStore(application)
    private val audioRecorder = AudioRecorderHelper(application)

    private val _keys = MutableStateFlow(SavedAiKeys())
    val keys: StateFlow<SavedAiKeys> = _keys.asStateFlow()

    private val _geminiTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val geminiTestState: StateFlow<ConnectionTestState> = _geminiTestState.asStateFlow()

    private val _cloudflareTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val cloudflareTestState: StateFlow<ConnectionTestState> = _cloudflareTestState.asStateFlow()

    private val _groqTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val groqTestState: StateFlow<ConnectionTestState> = _groqTestState.asStateFlow()

    private val _agnesTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val agnesTestState: StateFlow<ConnectionTestState> = _agnesTestState.asStateFlow()

    private val _bigModelTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val bigModelTestState: StateFlow<ConnectionTestState> = _bigModelTestState.asStateFlow()

    private val _clodTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val clodTestState: StateFlow<ConnectionTestState> = _clodTestState.asStateFlow()

    private val _magicHourTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val magicHourTestState: StateFlow<ConnectionTestState> = _magicHourTestState.asStateFlow()

    private val _settingsNotice = MutableStateFlow<String?>(null)
    val settingsNotice: StateFlow<String?> = _settingsNotice.asStateFlow()

    private val _debugMode = MutableStateFlow(false)
    val debugMode: StateFlow<Boolean> = _debugMode.asStateFlow()

    private val _logoWatermarkEnabled = MutableStateFlow(true)
    val logoWatermarkEnabled: StateFlow<Boolean> = _logoWatermarkEnabled.asStateFlow()

    private val _pixabayTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val pixabayTestState: StateFlow<ConnectionTestState> = _pixabayTestState.asStateFlow()

    private val _freesoundTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val freesoundTestState: StateFlow<ConnectionTestState> = _freesoundTestState.asStateFlow()

    private val _attemptLogs = MutableStateFlow<List<AiAttemptLog>>(emptyList())
    val attemptLogs: StateFlow<List<AiAttemptLog>> = _attemptLogs.asStateFlow()

    // AI Chat state
    private val _chatSessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val chatSessions: StateFlow<List<AiChatSession>> = _chatSessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _isChatSending = MutableStateFlow(false)
    val isChatSending: StateFlow<Boolean> = _isChatSending.asStateFlow()

    private val _chatProgressLabel = MutableStateFlow("Thinking...")
    val chatProgressLabel: StateFlow<String> = _chatProgressLabel.asStateFlow()

    private val _chatError = MutableStateFlow<AiErrorBanner?>(null)
    val chatError: StateFlow<AiErrorBanner?> = _chatError.asStateFlow()

    private val _pendingChatImagePath = MutableStateFlow<String?>(null)
    val pendingChatImagePath: StateFlow<String?> = _pendingChatImagePath.asStateFlow()

    private val _isPreparingChatImage = MutableStateFlow(false)
    val isPreparingChatImage: StateFlow<Boolean> = _isPreparingChatImage.asStateFlow()

    private val _pendingChatVideo = MutableStateFlow<PreparedVideoAttachment?>(null)
    val pendingChatVideo: StateFlow<PreparedVideoAttachment?> = _pendingChatVideo.asStateFlow()

    private val _isPreparingChatVideo = MutableStateFlow(false)
    val isPreparingChatVideo: StateFlow<Boolean> = _isPreparingChatVideo.asStateFlow()

    private val _isRecordingVoice = MutableStateFlow(false)
    val isRecordingVoice: StateFlow<Boolean> = _isRecordingVoice.asStateFlow()

    private val _isTranscribingVoice = MutableStateFlow(false)
    val isTranscribingVoice: StateFlow<Boolean> = _isTranscribingVoice.asStateFlow()

    private val _transcribedDraftText = MutableStateFlow<String?>(null)
    val transcribedDraftText: StateFlow<String?> = _transcribedDraftText.asStateFlow()

    // Remember last failed chat payload for Retry button
    private var lastFailedChatPrompt: String? = null
    private var lastFailedChatImagePath: String? = null
    private var lastFailedChatVideo: PreparedVideoAttachment? = null
    private var lastFailedChatSessionId: String? = null

    // AI Image state
    private val _selectedSize = MutableStateFlow(AiImageSize.SHORT_9_16)
    val selectedSize: StateFlow<AiImageSize> = _selectedSize.asStateFlow()

    private val _selectedEditSize = MutableStateFlow(AiImageSize.ORIGINAL)
    val selectedEditSize: StateFlow<AiImageSize> = _selectedEditSize.asStateFlow()

    private val _selectedStyle = MutableStateFlow(AiImageStyle.REAL_PHOTO)
    val selectedStyle: StateFlow<AiImageStyle> = _selectedStyle.asStateFlow()

    private val _isGeneratingImage = MutableStateFlow(false)
    val isGeneratingImage: StateFlow<Boolean> = _isGeneratingImage.asStateFlow()

    private val _imageProgressStep = MutableStateFlow("")
    val imageProgressStep: StateFlow<String> = _imageProgressStep.asStateFlow()

    private val _imageError = MutableStateFlow<AiErrorBanner?>(null)
    val imageError: StateFlow<AiErrorBanner?> = _imageError.asStateFlow()

    private val _imageHistory = MutableStateFlow<List<AiGeneratedImageRecord>>(emptyList())
    val imageHistory: StateFlow<List<AiGeneratedImageRecord>> = _imageHistory.asStateFlow()

    private val _activeImage = MutableStateFlow<AiGeneratedImageRecord?>(null)
    val activeImage: StateFlow<AiGeneratedImageRecord?> = _activeImage.asStateFlow()

    private val _pendingEditImagePath = MutableStateFlow<String?>(null)
    val pendingEditImagePath: StateFlow<String?> = _pendingEditImagePath.asStateFlow()

    private val _isPreparingEditImage = MutableStateFlow(false)
    val isPreparingEditImage: StateFlow<Boolean> = _isPreparingEditImage.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private var lastFailedImagePrompt: String? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loadedKeys = keyStore.loadKeys()
            val loadedSessions = historyStore.loadChatSessions()
            val loadedImages = historyStore.loadImages()
            val loadedAttempts = historyStore.loadAttemptLogs()
            SharedAiService.attemptHistory.replaceAll(loadedAttempts)
            SharedAiService.onAttemptRecorded = { updated ->
                _attemptLogs.value = updated
                viewModelScope.launch(Dispatchers.IO) {
                    historyStore.saveAttemptLogs(updated)
                }
            }
            _attemptLogs.value = loadedAttempts
            _debugMode.value = keyStore.isDebugModeEnabled()
            _logoWatermarkEnabled.value = keyStore.isLogoWatermarkEnabled()
            _keys.value = loadedKeys
            if (loadedSessions.isEmpty()) {
                val starter = AiChatSession(title = "New Chat")
                _chatSessions.value = listOf(starter)
                _activeSessionId.value = starter.id
            } else {
                _chatSessions.value = loadedSessions
                _activeSessionId.value = loadedSessions.first().id
            }
            _imageHistory.value = loadedImages
            _activeImage.value = loadedImages.firstOrNull()
        }
    }

    fun setDebugMode(enabled: Boolean) {
        _debugMode.value = enabled
        keyStore.setDebugModeEnabled(enabled)
    }

    fun setLogoWatermarkEnabled(enabled: Boolean) {
        _logoWatermarkEnabled.value = enabled
        keyStore.setLogoWatermarkEnabled(enabled)
        _settingsNotice.value = if (enabled) "Video logo watermark ON (70% bottom-right)" else "Video logo watermark OFF"
    }

    fun savePixabayKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.savePixabayKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(pixabayApiKey = trimmed)
            _pixabayTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Pixabay key removed" else "Pixabay key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save Pixabay key safely"
        }
    }

    fun saveFreesoundKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveFreesoundKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(freesoundApiKey = trimmed)
            _freesoundTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Freesound key removed" else "Freesound key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save Freesound key safely"
        }
    }

    fun testPixabayConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.pixabayApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.pixabayApiKey) savePixabayKey(keyToUse)
        viewModelScope.launch {
            if (keyToUse.isBlank()) {
                _pixabayTestState.value = ConnectionTestState.Failed("Key missing")
                return@launch
            }
            _pixabayTestState.value = ConnectionTestState.Testing
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val url = "https://pixabay.com/api/?key=${java.net.URLEncoder.encode(keyToUse, "UTF-8")}&q=happy&per_page=3"
                    val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 10_000
                    }
                    val code = conn.responseCode
                    conn.disconnect()
                    code
                }.getOrNull()
            }
            _pixabayTestState.value = if (res in 200..299) ConnectionTestState.Connected(res)
            else ConnectionTestState.Failed("Check Pixabay API key (HTTP ${res ?: "ERR"})")
        }
    }

    fun testFreesoundConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.freesoundApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.freesoundApiKey) saveFreesoundKey(keyToUse)
        viewModelScope.launch {
            if (keyToUse.isBlank()) {
                _freesoundTestState.value = ConnectionTestState.Failed("Key missing")
                return@launch
            }
            _freesoundTestState.value = ConnectionTestState.Testing
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val url = "https://freesound.org/apiv2/search/text/?query=happy&token=${java.net.URLEncoder.encode(keyToUse, "UTF-8")}&page_size=1"
                    val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 10_000
                    }
                    val code = conn.responseCode
                    conn.disconnect()
                    code
                }.getOrNull()
            }
            _freesoundTestState.value = if (res in 200..299) ConnectionTestState.Connected(res)
            else ConnectionTestState.Failed("Check Freesound API key (HTTP ${res ?: "ERR"})")
        }
    }

    fun clearAttemptLogs() {
        SharedAiService.attemptHistory.clear()
        _attemptLogs.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.saveAttemptLogs(emptyList())
        }
    }

    private fun buildFriendlyError(rawDebug: String, canRetry: Boolean = true): AiErrorBanner =
        AiErrorBanner(
            message = SharedAiService.FRIENDLY_BUSY_MESSAGE,
            canRetry = canRetry,
            debugDetails = if (_debugMode.value) rawDebug.trim() else ""
        )

    fun clearSettingsNotice() {
        _settingsNotice.value = null
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun clearChatError() {
        _chatError.value = null
    }

    fun clearImageError() {
        _imageError.value = null
    }

    private fun mapTestResult(res: TestConnectionResult): ConnectionTestState = when (res.label) {
        ProviderTestLabel.WORKING -> ConnectionTestState.Connected(res.statusCode)
        ProviderTestLabel.KEY_MISSING,
        ProviderTestLabel.KEY_WRONG,
        ProviderTestLabel.SERVER_BUSY -> ConnectionTestState.Failed(res.displayText)
    }

    // --- API Key Settings ---
    fun saveGeminiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveGeminiKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(geminiApiKey = trimmed)
            _geminiTestState.value = ConnectionTestState.Idle
            SharedAiService.resetCooldown(com.example.ai.AiProvider.GEMINI)
            _settingsNotice.value = if (trimmed.isEmpty()) "Gemini key removed" else "Gemini key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save key safely on this device"
        }
    }

    fun testGeminiConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.geminiApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.geminiApiKey) {
            saveGeminiKey(keyToUse)
        }
        viewModelScope.launch {
            _geminiTestState.value = ConnectionTestState.Testing
            val res = SharedAiService.testGeminiDetailed(getApplication(), keyToUse)
            _geminiTestState.value = mapTestResult(res)
        }
    }

    fun saveCloudflareKeys(accountId: String, apiToken: String) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        val ok = keyStore.saveCloudflareKeys(cleanId, cleanToken)
        if (ok) {
            _keys.value = _keys.value.copy(
                cloudflareAccountId = cleanId,
                cloudflareApiToken = cleanToken
            )
            _cloudflareTestState.value = ConnectionTestState.Idle
            SharedAiService.resetCooldown(com.example.ai.AiProvider.CLOUDFLARE)
            _settingsNotice.value = if (cleanId.isEmpty() && cleanToken.isEmpty()) {
                "Cloudflare keys removed"
            } else {
                "Cloudflare keys saved on this phone"
            }
        } else {
            _settingsNotice.value = "Could not save Cloudflare keys safely on this device"
        }
    }

    fun testCloudflareConnection(draftAccountId: String, draftToken: String) {
        val idToUse = draftAccountId.trim().ifEmpty { _keys.value.cloudflareAccountId }
        val tokenToUse = draftToken.trim().ifEmpty { _keys.value.cloudflareApiToken }
        if (idToUse.isNotEmpty() && tokenToUse.isNotEmpty() &&
            (idToUse != _keys.value.cloudflareAccountId || tokenToUse != _keys.value.cloudflareApiToken)
        ) {
            saveCloudflareKeys(idToUse, tokenToUse)
        }
        viewModelScope.launch {
            _cloudflareTestState.value = ConnectionTestState.Testing
            val res = SharedAiService.testCloudflareDetailed(getApplication(), idToUse, tokenToUse)
            _cloudflareTestState.value = mapTestResult(res)
        }
    }

    fun saveGroqKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveGroqKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(groqApiKey = trimmed)
            _groqTestState.value = ConnectionTestState.Idle
            SharedAiService.resetCooldown(com.example.ai.AiProvider.GROQ)
            _settingsNotice.value = if (trimmed.isEmpty()) "Groq API key removed" else "Groq API key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save Groq API key safely on this device"
        }
    }

    fun testGroqConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.groqApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.groqApiKey) {
            saveGroqKey(keyToUse)
        }
        viewModelScope.launch {
            _groqTestState.value = ConnectionTestState.Testing
            val res = SharedAiService.testGroqDetailed(getApplication(), keyToUse)
            _groqTestState.value = mapTestResult(res)
        }
    }

    fun saveAgnesKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveAgnesKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(agnesApiKey = trimmed)
            _agnesTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Key removed" else "Key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save key safely on this device"
        }
    }

    fun testAgnesConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.agnesApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.agnesApiKey) {
            saveAgnesKey(keyToUse)
        }
        viewModelScope.launch {
            _agnesTestState.value = ConnectionTestState.Testing
            val res = AiVideoProviders.testAgnes(getApplication(), keyToUse)
            _agnesTestState.value = mapTestResult(res)
        }
    }

    fun saveBigModelKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveBigModelKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(bigModelApiKey = trimmed)
            _bigModelTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Key removed" else "Key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save key safely on this device"
        }
    }

    fun testBigModelConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.bigModelApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.bigModelApiKey) {
            saveBigModelKey(keyToUse)
        }
        viewModelScope.launch {
            _bigModelTestState.value = ConnectionTestState.Testing
            val res = AiVideoProviders.testBigModel(getApplication(), keyToUse)
            _bigModelTestState.value = mapTestResult(res)
        }
    }

    fun saveClodKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveClodKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(clodApiKey = trimmed)
            _clodTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Key removed" else "Key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save key safely on this device"
        }
    }

    fun testClodConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.clodApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.clodApiKey) {
            saveClodKey(keyToUse)
        }
        viewModelScope.launch {
            _clodTestState.value = ConnectionTestState.Testing
            val res = AiVideoProviders.testClod(getApplication(), keyToUse)
            _clodTestState.value = mapTestResult(res)
        }
    }

    fun saveMagicHourKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveMagicHourKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(magicHourApiKey = trimmed)
            _magicHourTestState.value = ConnectionTestState.Idle
            _settingsNotice.value = if (trimmed.isEmpty()) "Key removed" else "Key saved on this phone"
        } else {
            _settingsNotice.value = "Could not save key safely on this device"
        }
    }

    fun testMagicHourConnection(draftKey: String) {
        val keyToUse = draftKey.trim().ifEmpty { _keys.value.magicHourApiKey }
        if (keyToUse.isNotEmpty() && keyToUse != _keys.value.magicHourApiKey) {
            saveMagicHourKey(keyToUse)
        }
        viewModelScope.launch {
            _magicHourTestState.value = ConnectionTestState.Testing
            val res = AiVideoProviders.testMagicHour(getApplication(), keyToUse)
            _magicHourTestState.value = mapTestResult(res)
        }
    }

    // --- AI Chat ---
    fun newChat() {
        val current = _chatSessions.value.firstOrNull { it.id == _activeSessionId.value }
        if (current != null && current.messages.isEmpty()) {
            _chatError.value = null
            return
        }
        val fresh = AiChatSession(title = "New Chat")
        val updated = listOf(fresh) + _chatSessions.value
        _chatSessions.value = updated
        _activeSessionId.value = fresh.id
        _chatError.value = null
        persistChats(updated)
    }

    fun selectChatSession(sessionId: String) {
        if (_chatSessions.value.any { it.id == sessionId }) {
            _activeSessionId.value = sessionId
            _chatError.value = null
        }
    }

    fun deleteChatSession(sessionId: String) {
        val remaining = _chatSessions.value.filterNot { it.id == sessionId }
        val finalList = if (remaining.isEmpty()) listOf(AiChatSession(title = "New Chat")) else remaining
        _chatSessions.value = finalList
        if (_activeSessionId.value == sessionId) {
            _activeSessionId.value = finalList.first().id
        }
        persistChats(finalList)
    }

    fun attachChatImage(uri: Uri) {
        if (_isPreparingChatImage.value) return
        viewModelScope.launch {
            _isPreparingChatImage.value = true
            _chatError.value = null
            when (
                val result = ImageUploadHelper.loadAndPrepareImage(
                    context = getApplication(),
                    uri = uri,
                    folderName = "ai_chat_uploads",
                    useCacheDir = false
                )
            ) {
                is ImageLoadResult.Success -> {
                    _pendingChatVideo.value = null
                    _pendingChatImagePath.value = result.image.file.absolutePath
                }
                is ImageLoadResult.Error -> {
                    _chatError.value = AiErrorBanner(result.message)
                }
            }
            _isPreparingChatImage.value = false
        }
    }

    fun clearChatImage() {
        _pendingChatImagePath.value = null
    }

    fun attachChatVideo(uri: Uri) {
        if (_isPreparingChatVideo.value) return
        viewModelScope.launch {
            _isPreparingChatVideo.value = true
            _chatError.value = null
            when (val res = VideoUnderstandingHelper.prepareVideoFromUri(getApplication(), uri)) {
                is VideoPrepareResult.Success -> {
                    _pendingChatImagePath.value = null
                    _pendingChatVideo.value = res.video
                }
                is VideoPrepareResult.Error -> {
                    _chatError.value = AiErrorBanner(res.message)
                }
            }
            _isPreparingChatVideo.value = false
        }
    }

    fun clearChatVideo() {
        _pendingChatVideo.value = null
    }

    fun consumeTranscribedDraft() {
        _transcribedDraftText.value = null
    }

    fun reportVoicePermissionDenied() {
        _chatError.value = AiErrorBanner("Microphone permission is required for voice input.")
    }

    fun cancelVoiceRecording() {
        if (_isRecordingVoice.value || audioRecorder.isRecording) {
            audioRecorder.cancelRecording()
            _isRecordingVoice.value = false
        }
    }

    fun toggleVoiceRecording() {
        if (_isTranscribingVoice.value || _isChatSending.value) return
        if (_isRecordingVoice.value) {
            val recordedFile = audioRecorder.stopRecording()
            _isRecordingVoice.value = false
            if (recordedFile == null) {
                _chatError.value = AiErrorBanner("No audio recorded. Speak briefly, then tap stop.")
                return
            }
            val savedKeys = _keys.value
            viewModelScope.launch {
                _isTranscribingVoice.value = true
                _chatError.value = null
                try {
                    val res = SharedAiService.runTranscribe(
                        context = getApplication(),
                        keys = savedKeys,
                        audioFile = recordedFile
                    )
                    when (res) {
                        is AiResult.Success -> {
                            _transcribedDraftText.value = res.data
                        }
                        is AiResult.Error -> {
                            Log.w(TAG, "Voice transcription unavailable across providers")
                            _chatError.value = AiErrorBanner(res.message, canRetry = false)
                        }
                    }
                } finally {
                    withContext(Dispatchers.IO) {
                        runCatching { recordedFile.delete() }
                    }
                    _isTranscribingVoice.value = false
                }
            }
            return
        }

        if (!_keys.value.hasGroqKey && !_keys.value.hasCloudflareKeys) {
            _chatError.value = AiErrorBanner(
                message = "Add a Groq or Cloudflare key in Settings to use voice input.",
                isKeyIssue = true
            )
            return
        }
        _chatError.value = null
        val started = audioRecorder.startRecording()
        if (started.isSuccess) {
            _isRecordingVoice.value = true
        } else {
            val err = started.exceptionOrNull()?.message ?: "Could not start microphone."
            Log.e(TAG, "Audio recording failed to start: $err")
            _chatError.value = AiErrorBanner("Could not start microphone. Please try again.")
        }
    }

    fun retryLastChatMessage() {
        val prompt = lastFailedChatPrompt ?: return
        val imagePath = lastFailedChatImagePath
        val video = lastFailedChatVideo
        val sessionId = lastFailedChatSessionId ?: _activeSessionId.value ?: return
        if (_isChatSending.value) return
        dispatchChatTask(
            prompt = prompt,
            attachedPath = imagePath,
            attachedVideo = video,
            sessionId = sessionId,
            appendUserMessage = false
        )
    }

    fun sendChatMessage(rawText: String) {
        val attachedPath = _pendingChatImagePath.value
        val attachedVideo = _pendingChatVideo.value
        val text = rawText.trim()
        if ((text.isEmpty() && attachedPath.isNullOrBlank() && attachedVideo == null) || _isChatSending.value) return

        val displayText = when {
            text.isNotEmpty() -> text
            attachedVideo != null -> VideoUnderstandingHelper.DEFAULT_VIDEO_QUESTION
            else -> SharedAiService.DEFAULT_IMAGE_QUESTION
        }
        val sessionId = _activeSessionId.value ?: run {
            val fresh = AiChatSession(title = "New Chat")
            _chatSessions.value = listOf(fresh) + _chatSessions.value
            _activeSessionId.value = fresh.id
            fresh.id
        }

        if (attachedPath != null) _pendingChatImagePath.value = null
        if (attachedVideo != null) _pendingChatVideo.value = null

        dispatchChatTask(
            prompt = displayText,
            attachedPath = attachedPath,
            attachedVideo = attachedVideo,
            sessionId = sessionId,
            appendUserMessage = true
        )
    }

    private fun buildHistoryTurns(messages: List<AiChatMessage>): List<ChatTurn> =
        messages.map { msg ->
            val textWithContext = if (!msg.mediaContext.isNullOrBlank()) {
                "${msg.text}\n[Context: ${msg.mediaContext.take(600)}]"
            } else {
                msg.text
            }
            ChatTurn(msg.role, textWithContext)
        }

    private fun dispatchChatTask(
        prompt: String,
        attachedPath: String?,
        attachedVideo: PreparedVideoAttachment?,
        sessionId: String,
        appendUserMessage: Boolean
    ) {
        val savedKeys = _keys.value
        val currentSession = _chatSessions.value.firstOrNull { it.id == sessionId } ?: return
        val historyTurns = if (appendUserMessage) {
            buildHistoryTurns(currentSession.messages)
        } else {
            buildHistoryTurns(currentSession.messages.dropLast(1))
        }

        _chatError.value = null
        if (appendUserMessage) {
            val userMsg = AiChatMessage(
                role = "user",
                text = prompt,
                isRtl = containsUrduOrArabic(prompt),
                imagePath = attachedVideo?.thumbnailFile?.absolutePath?.takeIf { File(it).exists() } ?: attachedPath,
                videoPath = attachedVideo?.videoFile?.absolutePath,
                videoDurationSec = attachedVideo?.durationSec ?: 0
            )
            val newTitle = if (currentSession.messages.isEmpty()) {
                prompt.replace('\n', ' ').take(32).ifBlank { "New Chat" }
            } else currentSession.title

            updateSession(sessionId) { s ->
                s.copy(
                    title = newTitle,
                    messages = s.messages + userMsg,
                    updatedAt = System.currentTimeMillis()
                )
            }
        }

        // Video attachment path (Part C)
        if (attachedVideo != null) {
            viewModelScope.launch {
                _isChatSending.value = true
                _chatProgressLabel.value = "Video parh raha hoon..."
                val extracted = VideoUnderstandingHelper.extractFramesAndTranscript(
                    context = getApplication(),
                    videoFile = attachedVideo.videoFile,
                    keys = savedKeys
                )
                _chatProgressLabel.value = "Samajh raha hoon..."
                val res = SharedAiService.runVideoUnderstanding(
                    context = getApplication(),
                    keys = savedKeys,
                    history = historyTurns,
                    payload = extracted,
                    userQuestion = prompt
                )
                _isChatSending.value = false
                _chatProgressLabel.value = "Thinking..."
                when (res) {
                    is AiResult.Success -> {
                        lastFailedChatPrompt = null
                        lastFailedChatVideo = null
                        val contextMemo = buildString {
                            append("Video (${extracted.durationSec}s)")
                            if (extracted.transcript.isNotBlank()) {
                                append(" transcript: ").append(extracted.transcript.take(300))
                            }
                            append(" | Summary: ").append(res.data.take(300))
                        }
                        streamAssistantReply(
                            sessionId = sessionId,
                            fullText = res.data,
                            mediaContext = contextMemo
                        )
                    }
                    is AiResult.Error -> {
                        lastFailedChatPrompt = prompt
                        lastFailedChatImagePath = null
                        lastFailedChatVideo = attachedVideo
                        lastFailedChatSessionId = sessionId
                        _chatError.value = buildFriendlyError(res.rawErrorBody, canRetry = true)
                    }
                }
            }
            return
        }

        val intent = PersonalAiClient.classifyChatIntent(prompt, hasImage = !attachedPath.isNullOrBlank())

        viewModelScope.launch {
            _isChatSending.value = true
            _chatProgressLabel.value = if (!attachedPath.isNullOrBlank()) "Samajh raha hoon..." else "Thinking..."
            when (intent) {
                PersonalAiClient.ChatIntent.IMAGE_EDIT -> {
                    val imageBytes = if (!attachedPath.isNullOrBlank()) {
                        withContext(Dispatchers.IO) {
                            runCatching { File(attachedPath).readBytes() }.getOrDefault(ByteArray(0))
                        }
                    } else ByteArray(0)
                    val imgResult = SharedAiService.runImageEdit(
                        context = getApplication(),
                        keys = savedKeys,
                        prompt = prompt,
                        style = AiImageStyle.REAL_PHOTO,
                        size = AiImageSize.ORIGINAL,
                        inputImageBytes = imageBytes,
                        mimeType = "image/jpeg",
                        inChat = true
                    )
                    _isChatSending.value = false
                    _chatProgressLabel.value = "Thinking..."
                    when (imgResult) {
                        is AiResult.Success -> {
                            lastFailedChatPrompt = null
                            val (payload, _) = imgResult.data
                            val imgId = UUID.randomUUID().toString()
                            val savedFile = withContext(Dispatchers.IO) {
                                historyStore.saveImageFile(imgId, payload.bytes, payload.extension)
                            }
                            val reply = AiChatMessage(
                                role = "model",
                                text = "Here is your edited image.",
                                isRtl = false,
                                imagePath = savedFile.absolutePath
                            )
                            updateSession(sessionId) { s ->
                                s.copy(
                                    messages = s.messages + reply,
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                        }
                        is AiResult.Error -> {
                            lastFailedChatPrompt = prompt
                            lastFailedChatImagePath = attachedPath
                            lastFailedChatVideo = null
                            lastFailedChatSessionId = sessionId
                            _chatError.value = buildFriendlyError(imgResult.rawErrorBody, canRetry = true)
                        }
                    }
                }
                PersonalAiClient.ChatIntent.IMAGE_GENERATE -> {
                    val imgResult = SharedAiService.runImageGenerate(
                        context = getApplication(),
                        keys = savedKeys,
                        prompt = prompt,
                        style = AiImageStyle.REAL_PHOTO,
                        size = AiImageSize.SQUARE_1_1
                    )
                    _isChatSending.value = false
                    _chatProgressLabel.value = "Thinking..."
                    when (imgResult) {
                        is AiResult.Success -> {
                            lastFailedChatPrompt = null
                            val (payload, _) = imgResult.data
                            val imgId = UUID.randomUUID().toString()
                            val savedFile = withContext(Dispatchers.IO) {
                                historyStore.saveImageFile(imgId, payload.bytes, payload.extension)
                            }
                            val reply = AiChatMessage(
                                role = "model",
                                text = "Here is your generated image.",
                                isRtl = false,
                                imagePath = savedFile.absolutePath
                            )
                            updateSession(sessionId) { s ->
                                s.copy(
                                    messages = s.messages + reply,
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                        }
                        is AiResult.Error -> {
                            lastFailedChatPrompt = prompt
                            lastFailedChatImagePath = attachedPath
                            lastFailedChatVideo = null
                            lastFailedChatSessionId = sessionId
                            _chatError.value = buildFriendlyError(imgResult.rawErrorBody, canRetry = true)
                        }
                    }
                }
                PersonalAiClient.ChatIntent.TEXT_CHAT -> {
                    val result = if (!attachedPath.isNullOrBlank()) {
                        val imageBytes = withContext(Dispatchers.IO) {
                            runCatching { File(attachedPath).readBytes() }.getOrDefault(ByteArray(0))
                        }
                        SharedAiService.runVision(
                            context = getApplication(),
                            keys = savedKeys,
                            history = historyTurns,
                            question = prompt,
                            imageBytes = imageBytes,
                            mimeType = "image/jpeg",
                            applyAnswerPolish = true
                        )
                    } else {
                        SharedAiService.runTextTask(
                            context = getApplication(),
                            taskType = AiTaskType.CHAT,
                            keys = savedKeys,
                            history = historyTurns,
                            prompt = prompt
                        )
                    }
                    _isChatSending.value = false
                    _chatProgressLabel.value = "Thinking..."
                    when (result) {
                        is AiResult.Success -> {
                            lastFailedChatPrompt = null
                            streamAssistantReply(
                                sessionId = sessionId,
                                fullText = result.data,
                                mediaContext = if (!attachedPath.isNullOrBlank()) "Image description: ${result.data.take(400)}" else null
                            )
                        }
                        is AiResult.Error -> {
                            lastFailedChatPrompt = prompt
                            lastFailedChatImagePath = attachedPath
                            lastFailedChatVideo = null
                            lastFailedChatSessionId = sessionId
                            _chatError.value = buildFriendlyError(result.rawErrorBody, canRetry = true)
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        audioRecorder.cancelRecording()
        super.onCleared()
    }

    fun saveChatImageToGallery(imagePath: String) {
        viewModelScope.launch {
            val file = File(imagePath)
            if (!file.exists()) {
                _actionMessage.value = "Image file no longer exists"
                return@launch
            }
            val isPng = file.extension.equals("png", ignoreCase = true)
            val mimeType = if (isPng) "image/png" else "image/jpeg"
            val ext = if (isPng) "png" else "jpg"
            val displayName = "SalmanAI_Chat_${System.currentTimeMillis() % 1000000}.$ext"
            val savedUri = withContext(Dispatchers.IO) {
                VideoExporter.saveToGalleryWithUri(getApplication(), file, mimeType, displayName)
            }
            _actionMessage.value = if (savedUri != null) {
                "Saved to Gallery (Pictures/SalmanAI)"
            } else {
                "Could not save image to Gallery"
            }
        }
    }

    private suspend fun streamAssistantReply(
        sessionId: String,
        fullText: String,
        mediaContext: String? = null
    ) {
        val cleaned = fullText.trim()
        val isRtl = containsUrduOrArabic(cleaned)
        val msgId = UUID.randomUUID().toString()
        val words = cleaned.split(Regex("(?<=\\s+)"))
        if (words.size <= 3) {
            val reply = AiChatMessage(id = msgId, role = "model", text = cleaned, isRtl = isRtl, mediaContext = mediaContext)
            updateSession(sessionId) { s -> s.copy(messages = s.messages + reply, updatedAt = System.currentTimeMillis()) }
            return
        }
        val chunkSize = (words.size / 22).coerceIn(1, 6)
        val firstChunk = words.take(chunkSize).joinToString("")
        val initialReply = AiChatMessage(id = msgId, role = "model", text = firstChunk, isRtl = isRtl, mediaContext = mediaContext)
        updateSessionInMemory(sessionId) { s ->
            s.copy(messages = s.messages + initialReply, updatedAt = System.currentTimeMillis())
        }
        var shown = chunkSize
        while (shown < words.size) {
            delay(28L)
            shown = (shown + chunkSize).coerceAtMost(words.size)
            val partial = words.take(shown).joinToString("").trimEnd()
            updateSessionInMemory(sessionId) { s ->
                s.copy(
                    messages = s.messages.map { if (it.id == msgId) it.copy(text = partial) else it },
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
        // Persist once at the end with final complete text
        updateSession(sessionId) { s ->
            s.copy(
                messages = s.messages.map { if (it.id == msgId) it.copy(text = cleaned) else it },
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    private fun updateSessionInMemory(sessionId: String, transform: (AiChatSession) -> AiChatSession) {
        _chatSessions.value = _chatSessions.value
            .map { if (it.id == sessionId) transform(it) else it }
            .sortedByDescending { it.updatedAt }
    }

    private fun updateSession(sessionId: String, transform: (AiChatSession) -> AiChatSession) {
        val updated = _chatSessions.value
            .map { if (it.id == sessionId) transform(it) else it }
            .sortedByDescending { it.updatedAt }
        _chatSessions.value = updated
        persistChats(updated)
    }

    private fun persistChats(sessions: List<AiChatSession>) {
        val toSave = sessions.filter { it.messages.isNotEmpty() }
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.saveChatSessions(toSave)
        }
    }

    // --- AI Image Generator & Editor ---
    fun selectSize(size: AiImageSize) {
        if (_pendingEditImagePath.value != null) {
            _selectedEditSize.value = size
        } else {
            _selectedSize.value = size
        }
    }

    fun selectStyle(style: AiImageStyle) {
        _selectedStyle.value = style
    }

    fun selectActiveImage(record: AiGeneratedImageRecord) {
        _activeImage.value = record
    }

    fun attachEditImage(uri: Uri) {
        if (_isPreparingEditImage.value) return
        viewModelScope.launch {
            _isPreparingEditImage.value = true
            _imageError.value = null
            when (
                val result = ImageUploadHelper.loadAndPrepareImage(
                    context = getApplication(),
                    uri = uri,
                    folderName = "ai_edit_cache",
                    useCacheDir = true
                )
            ) {
                is ImageLoadResult.Success -> {
                    _pendingEditImagePath.value = result.image.file.absolutePath
                    _selectedEditSize.value = AiImageSize.ORIGINAL
                }
                is ImageLoadResult.Error -> {
                    _imageError.value = AiErrorBanner(result.message)
                }
            }
            _isPreparingEditImage.value = false
        }
    }

    fun clearEditImage() {
        _pendingEditImagePath.value = null
    }

    fun retryLastImageTask() {
        val prompt = lastFailedImagePrompt ?: return
        generateImage(prompt)
    }

    fun generateImage(rawDescription: String) {
        val description = rawDescription.trim()
        if (description.isEmpty()) {
            _imageError.value = AiErrorBanner("Please write an image description first.")
            return
        }
        if (_isGeneratingImage.value) return

        val savedKeys = _keys.value
        val style = _selectedStyle.value
        val editPath = _pendingEditImagePath.value
        _imageError.value = null
        lastFailedImagePrompt = description

        if (!editPath.isNullOrBlank()) {
            val editSize = _selectedEditSize.value
            viewModelScope.launch {
                _isGeneratingImage.value = true
                _imageProgressStep.value = "Editing your image..."
                val imageBytes = withContext(Dispatchers.IO) {
                    runCatching { File(editPath).readBytes() }.getOrDefault(ByteArray(0))
                }
                var translatedEditPrompt = description
                val editResult = SharedAiService.runImageEdit(
                    context = getApplication(),
                    keys = savedKeys,
                    prompt = description,
                    style = style,
                    size = editSize,
                    inputImageBytes = imageBytes,
                    mimeType = "image/jpeg",
                    inChat = false,
                    onTranslatedPrompt = { translatedEditPrompt = it }
                )
                when (editResult) {
                    is AiResult.Success -> {
                        lastFailedImagePrompt = null
                        val (payload, dims) = editResult.data
                        val recordId = UUID.randomUUID().toString()
                        val file = withContext(Dispatchers.IO) {
                            historyStore.saveImageFile(recordId, payload.bytes, payload.extension)
                        }
                        val record = AiGeneratedImageRecord(
                            id = recordId,
                            originalPrompt = description,
                            expandedPrompt = translatedEditPrompt,
                            styleLabel = "${style.label} Edit",
                            sizeLabel = editSize.label,
                            width = dims.first,
                            height = dims.second,
                            filePath = file.absolutePath,
                            mimeType = payload.mimeType
                        )
                        val updated = listOf(record) + _imageHistory.value
                        _imageHistory.value = updated
                        _activeImage.value = record
                        withContext(Dispatchers.IO) { historyStore.saveImagesMeta(updated) }
                        _actionMessage.value = "Image edited successfully"
                    }
                    is AiResult.Error -> {
                        _imageError.value = buildFriendlyError(editResult.rawErrorBody, canRetry = true)
                    }
                }
                _isGeneratingImage.value = false
                _imageProgressStep.value = ""
            }
            return
        }

        val size = _selectedSize.value
        viewModelScope.launch {
            _isGeneratingImage.value = true
            _imageProgressStep.value = "Creating your ${size.shortLabel} image..."

            val imageResult = SharedAiService.runImageGenerate(
                context = getApplication(),
                keys = savedKeys,
                prompt = description,
                style = style,
                size = size
            )

            when (imageResult) {
                is AiResult.Success -> {
                    lastFailedImagePrompt = null
                    val (payload, usedPrompt) = imageResult.data
                    val recordId = UUID.randomUUID().toString()
                    val file = withContext(Dispatchers.IO) {
                        historyStore.saveImageFile(recordId, payload.bytes, payload.extension)
                    }
                    val record = AiGeneratedImageRecord(
                        id = recordId,
                        originalPrompt = description,
                        expandedPrompt = usedPrompt,
                        styleLabel = style.label,
                        sizeLabel = size.label,
                        width = size.width,
                        height = size.height,
                        filePath = file.absolutePath,
                        mimeType = payload.mimeType
                    )
                    val updated = listOf(record) + _imageHistory.value
                    _imageHistory.value = updated
                    _activeImage.value = record
                    withContext(Dispatchers.IO) { historyStore.saveImagesMeta(updated) }
                    _actionMessage.value = "Image created successfully"
                }
                is AiResult.Error -> {
                    _imageError.value = buildFriendlyError(imageResult.rawErrorBody, canRetry = true)
                }
            }

            _isGeneratingImage.value = false
            _imageProgressStep.value = ""
        }
    }

    fun saveImageToGallery(record: AiGeneratedImageRecord) {
        viewModelScope.launch {
            val file = File(record.filePath)
            if (!file.exists()) {
                _actionMessage.value = "Image file no longer exists"
                return@launch
            }
            val ext = if (record.mimeType.contains("png")) "png" else "jpg"
            val displayName = "SalmanAI_${record.id.take(8)}.$ext"
            val savedUri = withContext(Dispatchers.IO) {
                VideoExporter.saveToGalleryWithUri(getApplication(), file, record.mimeType, displayName)
            }
            _actionMessage.value = if (savedUri != null) {
                "Saved to Gallery (Pictures/SalmanAI)"
            } else {
                "Could not save image to Gallery"
            }
        }
    }

    fun shareImage(record: AiGeneratedImageRecord) {
        val file = File(record.filePath)
        if (!file.exists()) {
            _actionMessage.value = "Image file no longer exists"
            return
        }
        runCatching {
            VideoExporter.shareFile(
                context = getApplication(),
                file = file,
                mimeType = record.mimeType,
                chooserTitle = "Share AI Image"
            )
        }.onFailure {
            _actionMessage.value = "Could not open share menu"
        }
    }

    fun deleteGeneratedImage(record: AiGeneratedImageRecord) {
        val updated = _imageHistory.value.filterNot { it.id == record.id }
        _imageHistory.value = updated
        if (_activeImage.value?.id == record.id) {
            _activeImage.value = updated.firstOrNull()
        }
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.deleteImageFile(record)
            historyStore.saveImagesMeta(updated)
        }
        _actionMessage.value = "Removed from history"
    }

    companion object {
        private const val TAG = "PersonalAiViewModel"
    }
}
