package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiImageSize
import com.example.ai.AiImageStyle
import com.example.ai.AiKeyStore
import com.example.ai.AiResult
import com.example.ai.ChatTurn
import com.example.ai.ImageLoadResult
import com.example.ai.ImageUploadHelper
import com.example.ai.PersonalAiClient
import com.example.ai.SavedAiKeys
import com.example.data.AiChatMessage
import com.example.data.AiChatSession
import com.example.data.AiGeneratedImageRecord
import com.example.data.AiLocalHistoryStore
import com.example.export.VideoExporter
import com.example.utils.containsUrduOrArabic
import kotlinx.coroutines.Dispatchers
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
    data object Connected : ConnectionTestState
    data class Failed(val message: String) : ConnectionTestState
}

data class AiErrorBanner(
    val message: String,
    val isKeyIssue: Boolean = false
)

class PersonalAiViewModel(application: Application) : AndroidViewModel(application) {

    private val keyStore = AiKeyStore(application)
    private val historyStore = AiLocalHistoryStore(application)

    private val _keys = MutableStateFlow(SavedAiKeys())
    val keys: StateFlow<SavedAiKeys> = _keys.asStateFlow()

    private val _geminiTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val geminiTestState: StateFlow<ConnectionTestState> = _geminiTestState.asStateFlow()

    private val _cloudflareTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val cloudflareTestState: StateFlow<ConnectionTestState> = _cloudflareTestState.asStateFlow()

    private val _settingsNotice = MutableStateFlow<String?>(null)
    val settingsNotice: StateFlow<String?> = _settingsNotice.asStateFlow()

    // AI Chat state
    private val _chatSessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val chatSessions: StateFlow<List<AiChatSession>> = _chatSessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _isChatSending = MutableStateFlow(false)
    val isChatSending: StateFlow<Boolean> = _isChatSending.asStateFlow()

    private val _chatError = MutableStateFlow<AiErrorBanner?>(null)
    val chatError: StateFlow<AiErrorBanner?> = _chatError.asStateFlow()

    private val _pendingChatImagePath = MutableStateFlow<String?>(null)
    val pendingChatImagePath: StateFlow<String?> = _pendingChatImagePath.asStateFlow()

    private val _isPreparingChatImage = MutableStateFlow(false)
    val isPreparingChatImage: StateFlow<Boolean> = _isPreparingChatImage.asStateFlow()

    // AI Image state
    private val _selectedSize = MutableStateFlow(AiImageSize.SHORT_9_16)
    val selectedSize: StateFlow<AiImageSize> = _selectedSize.asStateFlow()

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

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loadedKeys = keyStore.loadKeys()
            val loadedSessions = historyStore.loadChatSessions()
            val loadedImages = historyStore.loadImages()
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

    // --- API Key Settings ---
    fun saveGeminiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        val ok = keyStore.saveGeminiKey(trimmed)
        if (ok) {
            _keys.value = _keys.value.copy(geminiApiKey = trimmed)
            _geminiTestState.value = ConnectionTestState.Idle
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
            val res = PersonalAiClient.testGeminiConnection(getApplication(), keyToUse)
            _geminiTestState.value = when (res) {
                is AiResult.Success -> ConnectionTestState.Connected
                is AiResult.Error -> ConnectionTestState.Failed(res.message)
            }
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
            val res = PersonalAiClient.testCloudflareConnection(getApplication(), idToUse, tokenToUse)
            _cloudflareTestState.value = when (res) {
                is AiResult.Success -> ConnectionTestState.Connected
                is AiResult.Error -> ConnectionTestState.Failed(res.message)
            }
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

    fun sendChatMessage(rawText: String) {
        val attachedPath = _pendingChatImagePath.value
        val text = rawText.trim()
        if ((text.isEmpty() && attachedPath.isNullOrBlank()) || _isChatSending.value) return

        val key = _keys.value.geminiApiKey
        if (key.isBlank()) {
            _chatError.value = AiErrorBanner(
                message = "Gemini API key missing. Add it in Settings first.",
                isKeyIssue = true
            )
            return
        }

        _chatError.value = null
        val displayText = text.ifEmpty { "Describe this image." }
        val sessionId = _activeSessionId.value ?: run {
            val fresh = AiChatSession(title = "New Chat")
            _chatSessions.value = listOf(fresh) + _chatSessions.value
            _activeSessionId.value = fresh.id
            fresh.id
        }

        val currentSession = _chatSessions.value.firstOrNull { it.id == sessionId } ?: return
        val historyTurns = currentSession.messages.map { ChatTurn(it.role, it.text) }
        val userMsg = AiChatMessage(
            role = "user",
            text = displayText,
            isRtl = containsUrduOrArabic(displayText),
            imagePath = attachedPath
        )
        val newTitle = if (currentSession.messages.isEmpty()) {
            displayText.replace('\n', ' ').take(32).ifBlank { "New Chat" }
        } else currentSession.title

        if (attachedPath != null) {
            _pendingChatImagePath.value = null
        }

        updateSession(sessionId) { s ->
            s.copy(
                title = newTitle,
                messages = s.messages + userMsg,
                updatedAt = System.currentTimeMillis()
            )
        }

        val intent = PersonalAiClient.classifyChatIntent(text, hasImage = !attachedPath.isNullOrBlank())

        viewModelScope.launch {
            _isChatSending.value = true
            when (intent) {
                PersonalAiClient.ChatIntent.IMAGE_EDIT,
                PersonalAiClient.ChatIntent.IMAGE_GENERATE -> {
                    val imageBytes = if (!attachedPath.isNullOrBlank()) {
                        withContext(Dispatchers.IO) {
                            runCatching { File(attachedPath).readBytes() }.getOrNull()
                        }
                    } else null
                    val imgResult = PersonalAiClient.generateOrEditImageInChat(
                        context = getApplication(),
                        apiKey = key,
                        userPrompt = displayText,
                        imageBytes = imageBytes,
                        imageMimeType = "image/jpeg"
                    )
                    _isChatSending.value = false
                    when (imgResult) {
                        is AiResult.Success -> {
                            val payload = imgResult.data
                            val imgId = UUID.randomUUID().toString()
                            val savedFile = withContext(Dispatchers.IO) {
                                historyStore.saveImageFile(imgId, payload.bytes, payload.extension)
                            }
                            val replyText = if (intent == PersonalAiClient.ChatIntent.IMAGE_EDIT) {
                                "Here is your edited image."
                            } else {
                                "Here is your generated image."
                            }
                            val reply = AiChatMessage(
                                role = "model",
                                text = replyText,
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
                            _chatError.value = AiErrorBanner(imgResult.message, imgResult.isKeyIssue)
                        }
                    }
                }
                PersonalAiClient.ChatIntent.TEXT_CHAT -> {
                    val result = if (!attachedPath.isNullOrBlank()) {
                        val imageBytes = withContext(Dispatchers.IO) {
                            runCatching { File(attachedPath).readBytes() }.getOrDefault(ByteArray(0))
                        }
                        PersonalAiClient.sendGeminiChatWithImage(
                            context = getApplication(),
                            apiKey = key,
                            history = historyTurns,
                            userMessage = displayText,
                            imageBytes = imageBytes,
                            imageMimeType = "image/jpeg"
                        )
                    } else {
                        PersonalAiClient.sendGeminiChat(
                            context = getApplication(),
                            apiKey = key,
                            history = historyTurns,
                            userMessage = text
                        )
                    }
                    _isChatSending.value = false
                    when (result) {
                        is AiResult.Success -> {
                            val reply = AiChatMessage(
                                role = "model",
                                text = result.data,
                                isRtl = containsUrduOrArabic(result.data)
                            )
                            updateSession(sessionId) { s ->
                                s.copy(
                                    messages = s.messages + reply,
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                        }
                        is AiResult.Error -> {
                            _chatError.value = AiErrorBanner(result.message, result.isKeyIssue)
                        }
                    }
                }
            }
        }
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

    private fun updateSession(sessionId: String, transform: (AiChatSession) -> AiChatSession) {
        val updated = _chatSessions.value
            .map { if (it.id == sessionId) transform(it) else it }
            .sortedByDescending { it.updatedAt }
        _chatSessions.value = updated
        persistChats(updated)
    }

    private fun persistChats(sessions: List<AiChatSession>) {
        // Skip storing empty brand-new placeholder chats beyond the active one
        val toSave = sessions.filter { it.messages.isNotEmpty() }
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.saveChatSessions(toSave)
        }
    }

    // --- AI Image Generator ---
    fun selectSize(size: AiImageSize) {
        _selectedSize.value = size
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

    fun generateImage(rawDescription: String) {
        val description = rawDescription.trim()
        if (description.isEmpty()) {
            _imageError.value = AiErrorBanner("Please write an image description first.")
            return
        }
        if (_isGeneratingImage.value) return

        val savedKeys = _keys.value
        if (!savedKeys.hasGeminiKey) {
            _imageError.value = AiErrorBanner(
                message = "Gemini API key missing. Add it in Settings to convert your idea into a prompt.",
                isKeyIssue = true
            )
            return
        }

        // If the user attached their own image, edit it with Gemini (gemini-2.5-flash-image).
        // Otherwise fall straight through to the existing Cloudflare text-to-image code path unchanged.
        val editPath = _pendingEditImagePath.value
        if (!editPath.isNullOrBlank()) {
            val size = _selectedSize.value
            val style = _selectedStyle.value
            _imageError.value = null
            viewModelScope.launch {
                _isGeneratingImage.value = true
                _imageProgressStep.value = "Editing your image with Gemini..."
                val imageBytes = withContext(Dispatchers.IO) {
                    runCatching { File(editPath).readBytes() }.getOrDefault(ByteArray(0))
                }
                val editResult = PersonalAiClient.editImageWithGemini(
                    context = getApplication(),
                    apiKey = savedKeys.geminiApiKey,
                    userPrompt = description,
                    style = style,
                    size = size,
                    imageBytes = imageBytes,
                    imageMimeType = "image/jpeg"
                )
                when (editResult) {
                    is AiResult.Success -> {
                        val payload = editResult.data
                        val recordId = UUID.randomUUID().toString()
                        val file = withContext(Dispatchers.IO) {
                            historyStore.saveImageFile(recordId, payload.bytes, payload.extension)
                        }
                        val record = AiGeneratedImageRecord(
                            id = recordId,
                            originalPrompt = description,
                            expandedPrompt = "Edited image: $description (${style.label})",
                            styleLabel = "${style.label} Edit",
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
                        _actionMessage.value = "Image edited successfully"
                    }
                    is AiResult.Error -> {
                        _imageError.value = AiErrorBanner(editResult.message, editResult.isKeyIssue)
                    }
                }
                _isGeneratingImage.value = false
                _imageProgressStep.value = ""
            }
            return
        }
        if (!savedKeys.hasCloudflareKeys) {
            _imageError.value = AiErrorBanner(
                message = "Cloudflare Account ID or API Token missing. Add them in Settings first.",
                isKeyIssue = true
            )
            return
        }

        val size = _selectedSize.value
        val style = _selectedStyle.value
        _imageError.value = null

        viewModelScope.launch {
            _isGeneratingImage.value = true
            _imageProgressStep.value = "Preparing English prompt with Gemini..."

            val promptResult = PersonalAiClient.expandImagePromptWithGemini(
                context = getApplication(),
                apiKey = savedKeys.geminiApiKey,
                userDescription = description,
                style = style
            )
            val englishPrompt = when (promptResult) {
                is AiResult.Success -> promptResult.data
                is AiResult.Error -> {
                    _isGeneratingImage.value = false
                    _imageProgressStep.value = ""
                    _imageError.value = AiErrorBanner(promptResult.message, promptResult.isKeyIssue)
                    return@launch
                }
            }

            _imageProgressStep.value = "Generating ${size.shortLabel} ${style.label} image..."
            val imageResult = PersonalAiClient.generateCloudflareImage(
                context = getApplication(),
                accountId = savedKeys.cloudflareAccountId,
                apiToken = savedKeys.cloudflareApiToken,
                englishPrompt = englishPrompt,
                size = size
            )

            when (imageResult) {
                is AiResult.Success -> {
                    val payload = imageResult.data
                    val recordId = UUID.randomUUID().toString()
                    val file = withContext(Dispatchers.IO) {
                        historyStore.saveImageFile(recordId, payload.bytes, payload.extension)
                    }
                    val record = AiGeneratedImageRecord(
                        id = recordId,
                        originalPrompt = description,
                        expandedPrompt = englishPrompt,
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
                    _imageError.value = AiErrorBanner(imageResult.message, imageResult.isKeyIssue)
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
}
