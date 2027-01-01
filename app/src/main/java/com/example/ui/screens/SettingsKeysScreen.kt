package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.ai.AiAttemptLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.SavedAiKeys
import com.example.ui.components.NeonActionButton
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
import com.example.viewmodel.ConnectionTestState

private const val GOOGLE_AI_STUDIO_URL = "https://aistudio.google.com/apikey"
private const val CLOUDFLARE_DASHBOARD_URL = "https://dash.cloudflare.com/"
private const val GROQ_CONSOLE_URL = "https://console.groq.com/keys"
private const val AGNES_API_KEYS_URL = "https://platform.agnes-ai.com/settings/apiKeys"
private const val BIGMODEL_API_KEYS_URL = "https://open.bigmodel.cn/usercenter/apikeys"
private const val CLOD_API_KEYS_URL = "https://app.clod.io"
private const val MAGIC_HOUR_API_KEYS_URL = "https://magichour.ai/developer"
private const val PIXABAY_API_KEYS_URL = "https://pixabay.com/api/docs/"
private const val FREESOUND_API_KEYS_URL = "https://freesound.org/apiv2/apply/"
private const val API_KEY_THREE_STEPS = "1. Sign in  2. Create API Key  3. Copy and paste it here, then Save and Test"

@Composable
fun SettingsKeysScreen(
    savedKeys: SavedAiKeys,
    geminiTestState: ConnectionTestState,
    cloudflareTestState: ConnectionTestState,
    groqTestState: ConnectionTestState = ConnectionTestState.Idle,
    agnesTestState: ConnectionTestState = ConnectionTestState.Idle,
    bigModelTestState: ConnectionTestState = ConnectionTestState.Idle,
    clodTestState: ConnectionTestState = ConnectionTestState.Idle,
    magicHourTestState: ConnectionTestState = ConnectionTestState.Idle,
    pixabayTestState: ConnectionTestState = ConnectionTestState.Idle,
    freesoundTestState: ConnectionTestState = ConnectionTestState.Idle,
    logoWatermarkEnabled: Boolean = true,
    debugMode: Boolean = false,
    attemptLogs: List<AiAttemptLog> = emptyList(),
    onToggleLogoWatermark: (Boolean) -> Unit = {},
    onToggleDebugMode: (Boolean) -> Unit = {},
    onClearAttemptLogs: () -> Unit = {},
    onBack: () -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onTestGemini: (String) -> Unit,
    onSaveCloudflareKeys: (String, String) -> Unit,
    onTestCloudflare: (String, String) -> Unit,
    onSaveGroqKey: (String) -> Unit = {},
    onTestGroq: (String) -> Unit = {},
    onSaveAgnesKey: (String) -> Unit = {},
    onTestAgnes: (String) -> Unit = {},
    onSaveBigModelKey: (String) -> Unit = {},
    onTestBigModel: (String) -> Unit = {},
    onSaveClodKey: (String) -> Unit = {},
    onTestClod: (String) -> Unit = {},
    onSaveMagicHourKey: (String) -> Unit = {},
    onTestMagicHour: (String) -> Unit = {},
    onSavePixabayKey: (String) -> Unit = {},
    onTestPixabay: (String) -> Unit = {},
    onSaveFreesoundKey: (String) -> Unit = {},
    onTestFreesound: (String) -> Unit = {}
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var geminiDraft by remember { mutableStateOf(savedKeys.geminiApiKey) }
    var cfAccountDraft by remember { mutableStateOf(savedKeys.cloudflareAccountId) }
    var cfTokenDraft by remember { mutableStateOf(savedKeys.cloudflareApiToken) }
    var groqDraft by remember { mutableStateOf(savedKeys.groqApiKey) }
    var agnesDraft by remember { mutableStateOf(savedKeys.agnesApiKey) }
    var bigModelDraft by remember { mutableStateOf(savedKeys.bigModelApiKey) }
    var clodDraft by remember { mutableStateOf(savedKeys.clodApiKey) }
    var magicHourDraft by remember { mutableStateOf(savedKeys.magicHourApiKey) }
    var pixabayDraft by remember { mutableStateOf(savedKeys.pixabayApiKey) }
    var freesoundDraft by remember { mutableStateOf(savedKeys.freesoundApiKey) }
    var showGeminiKey by remember { mutableStateOf(false) }
    var showCfToken by remember { mutableStateOf(false) }
    var showGroqKey by remember { mutableStateOf(false) }
    var showAgnesKey by remember { mutableStateOf(false) }
    var showBigModelKey by remember { mutableStateOf(false) }
    var showClodKey by remember { mutableStateOf(false) }
    var showMagicHourKey by remember { mutableStateOf(false) }
    var showPixabayKey by remember { mutableStateOf(false) }
    var showFreesoundKey by remember { mutableStateOf(false) }

    LaunchedEffect(savedKeys.geminiApiKey) {
        if (geminiDraft.isEmpty() && savedKeys.geminiApiKey.isNotEmpty()) {
            geminiDraft = savedKeys.geminiApiKey
        }
    }
    LaunchedEffect(savedKeys.cloudflareAccountId, savedKeys.cloudflareApiToken) {
        if (cfAccountDraft.isEmpty() && savedKeys.cloudflareAccountId.isNotEmpty()) {
            cfAccountDraft = savedKeys.cloudflareAccountId
        }
        if (cfTokenDraft.isEmpty() && savedKeys.cloudflareApiToken.isNotEmpty()) {
            cfTokenDraft = savedKeys.cloudflareApiToken
        }
    }
    LaunchedEffect(savedKeys.groqApiKey) {
        if (groqDraft.isEmpty() && savedKeys.groqApiKey.isNotEmpty()) {
            groqDraft = savedKeys.groqApiKey
        }
    }
    LaunchedEffect(savedKeys.agnesApiKey) {
        if (agnesDraft.isEmpty() && savedKeys.agnesApiKey.isNotEmpty()) {
            agnesDraft = savedKeys.agnesApiKey
        }
    }
    LaunchedEffect(savedKeys.bigModelApiKey) {
        if (bigModelDraft.isEmpty() && savedKeys.bigModelApiKey.isNotEmpty()) {
            bigModelDraft = savedKeys.bigModelApiKey
        }
    }
    LaunchedEffect(savedKeys.clodApiKey) {
        if (clodDraft.isEmpty() && savedKeys.clodApiKey.isNotEmpty()) {
            clodDraft = savedKeys.clodApiKey
        }
    }
    LaunchedEffect(savedKeys.magicHourApiKey) {
        if (magicHourDraft.isEmpty() && savedKeys.magicHourApiKey.isNotEmpty()) {
            magicHourDraft = savedKeys.magicHourApiKey
        }
    }
    LaunchedEffect(savedKeys.pixabayApiKey) {
        if (pixabayDraft.isEmpty() && savedKeys.pixabayApiKey.isNotEmpty()) {
            pixabayDraft = savedKeys.pixabayApiKey
        }
    }
    LaunchedEffect(savedKeys.freesoundApiKey) {
        if (freesoundDraft.isEmpty() && savedKeys.freesoundApiKey.isNotEmpty()) {
            freesoundDraft = savedKeys.freesoundApiKey
        }
    }

    fun openExternalUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("settings_back_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = StudioTextPrimary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Settings",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = StudioTextPrimary
                )
                Text(
                    text = "Personal API Keys (Saved Locally)",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioNeon
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Privacy notice
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(StudioSurface)
                        .border(1.dp, StudioNeon.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = StudioNeon,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Your keys are encrypted and stored only on this phone. They are never hardcoded or uploaded to any server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                }
            }

            // Compact provider status summary line
            item {
                val workingNames = buildList {
                    if (groqTestState is ConnectionTestState.Connected) add("Groq")
                    if (cloudflareTestState is ConnectionTestState.Connected) add("Cloudflare")
                    if (geminiTestState is ConnectionTestState.Connected) add("Gemini")
                    if (agnesTestState is ConnectionTestState.Connected) add("Agnes")
                    if (bigModelTestState is ConnectionTestState.Connected) add("BigModel")
                    if (clodTestState is ConnectionTestState.Connected) add("CLoD")
                    if (magicHourTestState is ConnectionTestState.Connected) add("Magic Hour")
                }
                val summaryText = when {
                    workingNames.isNotEmpty() -> "Working: ${workingNames.joinToString(", ")}"
                    else -> {
                        val saved = buildList {
                            if (savedKeys.hasGroqKey) add("Groq")
                            if (savedKeys.hasCloudflareKeys) add("Cloudflare")
                            if (savedKeys.hasGeminiKey) add("Gemini")
                            if (savedKeys.hasAgnesKey) add("Agnes")
                            if (savedKeys.hasBigModelKey) add("BigModel")
                            if (savedKeys.hasClodKey) add("CLoD")
                            if (savedKeys.hasMagicHourKey) add("Magic Hour")
                        }
                        if (saved.isEmpty()) "Providers: No keys saved yet"
                        else "Saved: ${saved.joinToString(", ")} • Tap Test Connection"
                    }
                }
                val statusColor = if (workingNames.isNotEmpty()) StudioSuccess else StudioTextSecondary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                        .testTag("providers_status_line"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (workingNames.isNotEmpty()) Icons.Rounded.CheckCircle else Icons.Rounded.Cloud,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor
                    )
                }
            }

            // Section 1: Gemini API Key
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioNeon.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Gemini API Key",
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "For AI Chat, Script & image prompt writing",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )
                        }
                    }

                    OutlinedTextField(
                        value = geminiDraft,
                        onValueChange = { geminiDraft = it },
                        label = { Text("Paste Gemini API Key") },
                        singleLine = true,
                        visualTransformation = if (showGeminiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showGeminiKey = !showGeminiKey }) {
                                Icon(
                                    imageVector = if (showGeminiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showGeminiKey) "Hide key" else "Show key",
                                    tint = StudioTextSecondary
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioNeon,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary,
                            focusedLabelColor = StudioNeon,
                            unfocusedLabelColor = StudioTextMuted
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gemini_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NeonActionButton(
                            text = "Save",
                            icon = Icons.Rounded.Save,
                            onClick = { onSaveGeminiKey(geminiDraft) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_gemini_key_button")
                        )
                        SecondaryActionButton(
                            text = "Test Connection",
                            isLoading = geminiTestState is ConnectionTestState.Testing,
                            onClick = { onTestGemini(geminiDraft) },
                            modifier = Modifier
                                .weight(1.2f)
                                .testTag("test_gemini_button")
                        )
                    }

                    ConnectionStatusBanner(state = geminiTestState)

                    GuideLinkButton(
                        text = "Free Key Kaise Lein (Google AI Studio)",
                        onClick = { openExternalUrl(GOOGLE_AI_STUDIO_URL) },
                        modifier = Modifier.testTag("gemini_guide_button")
                    )
                }
            }

            // Section 2: Cloudflare Workers AI
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Cloud, contentDescription = null, tint = StudioAccent, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cloudflare Workers AI",
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "For AI Image generation (Flux 1 Schnell)",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )
                        }
                    }

                    OutlinedTextField(
                        value = cfAccountDraft,
                        onValueChange = { cfAccountDraft = it },
                        label = { Text("Cloudflare Account ID") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioAccent,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary,
                            focusedLabelColor = StudioAccent,
                            unfocusedLabelColor = StudioTextMuted
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloudflare_account_input")
                    )

                    OutlinedTextField(
                        value = cfTokenDraft,
                        onValueChange = { cfTokenDraft = it },
                        label = { Text("Cloudflare API Token") },
                        singleLine = true,
                        visualTransformation = if (showCfToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showCfToken = !showCfToken }) {
                                Icon(
                                    imageVector = if (showCfToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showCfToken) "Hide token" else "Show token",
                                    tint = StudioTextSecondary
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioAccent,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary,
                            focusedLabelColor = StudioAccent,
                            unfocusedLabelColor = StudioTextMuted
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloudflare_token_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NeonActionButton(
                            text = "Save",
                            icon = Icons.Rounded.Save,
                            onClick = { onSaveCloudflareKeys(cfAccountDraft, cfTokenDraft) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_cloudflare_button")
                        )
                        SecondaryActionButton(
                            text = "Test Connection",
                            isLoading = cloudflareTestState is ConnectionTestState.Testing,
                            onClick = { onTestCloudflare(cfAccountDraft, cfTokenDraft) },
                            modifier = Modifier
                                .weight(1.2f)
                                .testTag("test_cloudflare_button")
                        )
                    }

                    ConnectionStatusBanner(state = cloudflareTestState)

                    GuideLinkButton(
                        text = "Free Key Kaise Lein (Cloudflare Dashboard)",
                        onClick = { openExternalUrl(CLOUDFLARE_DASHBOARD_URL) },
                        modifier = Modifier.testTag("cloudflare_guide_button")
                    )
                }
            }

            // Section 3: Groq API Key
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioNeon.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = StudioNeon, modifier = Modifier.size(20.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Groq API Key",
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "For fast AI Chat, Vision & Voice input (Whisper)",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioTextSecondary
                            )
                        }
                    }

                    OutlinedTextField(
                        value = groqDraft,
                        onValueChange = { groqDraft = it },
                        label = { Text("Groq API Key") },
                        singleLine = true,
                        visualTransformation = if (showGroqKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showGroqKey = !showGroqKey }) {
                                Icon(
                                    imageVector = if (showGroqKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showGroqKey) "Hide key" else "Show key",
                                    tint = StudioTextSecondary
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioNeon,
                            unfocusedBorderColor = StudioBorder,
                            focusedTextColor = StudioTextPrimary,
                            unfocusedTextColor = StudioTextPrimary,
                            focusedLabelColor = StudioNeon,
                            unfocusedLabelColor = StudioTextMuted
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("groq_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NeonActionButton(
                            text = "Save",
                            icon = Icons.Rounded.Save,
                            onClick = { onSaveGroqKey(groqDraft) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_groq_key_button")
                        )
                        SecondaryActionButton(
                            text = "Test Connection",
                            isLoading = groqTestState is ConnectionTestState.Testing,
                            onClick = { onTestGroq(groqDraft) },
                            modifier = Modifier
                                .weight(1.2f)
                                .testTag("test_groq_button")
                        )
                    }

                    ConnectionStatusBanner(state = groqTestState)

                    GuideLinkButton(
                        text = "Free Key Kaise Lein (Groq Console)",
                        onClick = { openExternalUrl(GROQ_CONSOLE_URL) },
                        modifier = Modifier.testTag("groq_guide_button")
                    )
                }
            }

            // Section 4: Video Generator API Keys (Agnes -> BigModel -> CLoD -> Magic Hour)
            item {
                VideoKeyCard(
                    title = "Agnes API Key",
                    subtitle = "agnes-video-2.5-flash (Main AI Video Generator)",
                    badgeText = "FREE",
                    badgeIsFree = true,
                    label = "Paste Agnes API Key",
                    draft = agnesDraft,
                    onDraftChange = { agnesDraft = it },
                    visible = showAgnesKey,
                    onToggleVisible = { showAgnesKey = !showAgnesKey },
                    testState = agnesTestState,
                    onSave = { onSaveAgnesKey(agnesDraft) },
                    onTest = { onTestAgnes(agnesDraft) },
                    onGetFreeKey = { openExternalUrl(AGNES_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "agnes"
                )
            }

            item {
                VideoKeyCard(
                    title = "BigModel (CogVideoX-Flash)",
                    subtitle = "cogvideox-flash (Backup AI Video Generator)",
                    badgeText = "FREE",
                    badgeIsFree = true,
                    label = "Paste BigModel API Key",
                    draft = bigModelDraft,
                    onDraftChange = { bigModelDraft = it },
                    visible = showBigModelKey,
                    onToggleVisible = { showBigModelKey = !showBigModelKey },
                    testState = bigModelTestState,
                    onSave = { onSaveBigModelKey(bigModelDraft) },
                    onTest = { onTestBigModel(bigModelDraft) },
                    onGetFreeKey = { openExternalUrl(BIGMODEL_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "bigmodel"
                )
            }

            item {
                VideoKeyCard(
                    title = "CLōD API Key",
                    subtitle = "Free video models only (Backup provider)",
                    badgeText = "FREE",
                    badgeIsFree = true,
                    label = "Paste CLōD API Key",
                    draft = clodDraft,
                    onDraftChange = { clodDraft = it },
                    visible = showClodKey,
                    onToggleVisible = { showClodKey = !showClodKey },
                    testState = clodTestState,
                    onSave = { onSaveClodKey(clodDraft) },
                    onTest = { onTestClod(clodDraft) },
                    onGetFreeKey = { openExternalUrl(CLOD_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "clod"
                )
            }

            item {
                VideoKeyCard(
                    title = "Magic Hour API Key",
                    subtitle = "Removed from auto generation (free tier adds watermark)",
                    badgeText = "Has Logo",
                    badgeIsFree = false,
                    label = "Paste Magic Hour API Key",
                    draft = magicHourDraft,
                    onDraftChange = { magicHourDraft = it },
                    visible = showMagicHourKey,
                    onToggleVisible = { showMagicHourKey = !showMagicHourKey },
                    testState = magicHourTestState,
                    onSave = { onSaveMagicHourKey(magicHourDraft) },
                    onTest = { onTestMagicHour(magicHourDraft) },
                    onGetFreeKey = { openExternalUrl(MAGIC_HOUR_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "magichour"
                )
            }

            // Section 5: Sound Library Free API Keys (Pixabay + Freesound)
            item {
                VideoKeyCard(
                    title = "Pixabay API Key (Music & SFX)",
                    subtitle = "Optional free key for Sound Library search inside Editor",
                    badgeText = "FREE",
                    badgeIsFree = true,
                    label = "Paste Pixabay API Key",
                    draft = pixabayDraft,
                    onDraftChange = { pixabayDraft = it },
                    visible = showPixabayKey,
                    onToggleVisible = { showPixabayKey = !showPixabayKey },
                    testState = pixabayTestState,
                    onSave = { onSavePixabayKey(pixabayDraft) },
                    onTest = { onTestPixabay(pixabayDraft) },
                    onGetFreeKey = { openExternalUrl(PIXABAY_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "pixabay"
                )
            }

            item {
                VideoKeyCard(
                    title = "Freesound API Key (Sound Effects)",
                    subtitle = "Optional free key for cartoon, nature & kids sound effects",
                    badgeText = "FREE",
                    badgeIsFree = true,
                    label = "Paste Freesound API Key",
                    draft = freesoundDraft,
                    onDraftChange = { freesoundDraft = it },
                    visible = showFreesoundKey,
                    onToggleVisible = { showFreesoundKey = !showFreesoundKey },
                    testState = freesoundTestState,
                    onSave = { onSaveFreesoundKey(freesoundDraft) },
                    onTest = { onTestFreesound(freesoundDraft) },
                    onGetFreeKey = { openExternalUrl(FREESOUND_API_KEYS_URL) },
                    stepsText = API_KEY_THREE_STEPS,
                    tagPrefix = "freesound"
                )
            }

            // App Logo Watermark toggle (70% bottom-right)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "App Logo Watermark (لوگو)",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "Adds small Salman AI logo bottom-right at 70% opacity on generated & exported videos.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }
                    Switch(
                        checked = logoWatermarkEnabled,
                        onCheckedChange = onToggleLogoWatermark,
                        colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon),
                        modifier = Modifier.testTag("settings_logo_watermark_switch")
                    )
                }
            }

            // Debug Mode toggle (off by default)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Debug Mode",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "When ON, show provider, model, HTTP status & error details below failures.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }
                    Switch(
                        checked = debugMode,
                        onCheckedChange = onToggleDebugMode,
                        colors = SwitchDefaults.colors(checkedThumbColor = StudioNeon),
                        modifier = Modifier.testTag("settings_debug_mode_switch")
                    )
                }
            }

            // Last AI Attempts (last 20)
            item {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Last AI Attempts (${attemptLogs.size})",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = StudioTextPrimary
                        )
                        if (attemptLogs.isNotEmpty()) {
                            TextButton(onClick = onClearAttemptLogs) {
                                Text("Clear", color = StudioNeon)
                            }
                        }
                    }
                    if (attemptLogs.isEmpty()) {
                        Text(
                            text = "No AI attempts logged yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextMuted
                        )
                    } else {
                        attemptLogs.take(20).forEach { entry ->
                            val isOk = entry.status == "200" || entry.status == "201"
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StudioSurface)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${entry.task} • ${entry.provider}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isOk) StudioSuccess else StudioTextPrimary
                                    )
                                    Text(
                                        text = "${entry.status} • ${timeFmt.format(Date(entry.timestampMs))}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        color = if (isOk) StudioSuccess else StudioError
                                    )
                                }
                                Text(
                                    text = buildString {
                                        append(entry.model)
                                        if (entry.mode.isNotBlank()) append(" • mode=").append(entry.mode)
                                        if (entry.extraInfo.isNotBlank()) append(" • ").append(entry.extraInfo)
                                    },
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    color = StudioTextMuted
                                )
                                if (debugMode && entry.requestBody.isNotBlank()) {
                                    Text(
                                        text = "Body: ${entry.requestBody}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        color = StudioTextMuted
                                    )
                                }
                                if (entry.errorSnippet.isNotBlank() && debugMode) {
                                    Text(
                                        text = entry.errorSnippet,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        color = StudioTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SecondaryActionButton(
    text: String,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StudioNeon.copy(alpha = 0.5f)),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = !isLoading, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = StudioNeon,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text("Testing...", style = MaterialTheme.typography.labelLarge, color = StudioNeon, maxLines = 1)
                }
            } else {
                Text(text, style = MaterialTheme.typography.labelLarge, color = StudioTextPrimary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ConnectionStatusBanner(state: ConnectionTestState) {
    when (state) {
        ConnectionTestState.Idle -> Unit
        ConnectionTestState.Testing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                CircularProgressIndicator(color = StudioNeon, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                Text("Checking connection...", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
            }
        }
        is ConnectionTestState.Connected -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioSuccess.copy(alpha = 0.16f))
                    .border(1.dp, StudioSuccess.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StudioSuccess, modifier = Modifier.size(18.dp))
                Text(
                    text = if (state.statusCode != null) "Working (${state.statusCode})" else "Working",
                    style = MaterialTheme.typography.labelLarge,
                    color = StudioSuccess
                )
            }
        }
        is ConnectionTestState.Failed -> {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioError.copy(alpha = 0.14f))
                    .border(1.dp, StudioError.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StudioError, modifier = Modifier.size(18.dp))
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextPrimary
                )
            }
        }
    }
}

@Composable
private fun GuideLinkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioBorder),
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = StudioNeon,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = "Open website",
                tint = StudioNeon,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun VideoKeyCard(
    title: String,
    subtitle: String,
    badgeText: String,
    badgeIsFree: Boolean,
    label: String,
    draft: String,
    onDraftChange: (String) -> Unit,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    testState: ConnectionTestState,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onGetFreeKey: () -> Unit,
    stepsText: String,
    tagPrefix: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(StudioPanel)
            .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.MovieCreation, contentDescription = null, tint = StudioAccent, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = StudioTextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
                Surface(
                    color = if (badgeIsFree) StudioSuccess.copy(alpha = 0.14f) else StudioAccent.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(
                        1.dp,
                        if (badgeIsFree) StudioSuccess.copy(alpha = 0.5f) else StudioAccent.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.testTag("${tagPrefix}_tier_badge")
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (badgeIsFree) StudioSuccess else StudioAccent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = onToggleVisible) {
                    Icon(
                        imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (visible) "Hide key" else "Show key",
                        tint = StudioTextSecondary
                    )
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = StudioAccent,
                unfocusedBorderColor = StudioBorder,
                focusedTextColor = StudioTextPrimary,
                unfocusedTextColor = StudioTextPrimary,
                focusedLabelColor = StudioAccent,
                unfocusedLabelColor = StudioTextMuted
            ),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tagPrefix}_key_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NeonActionButton(
                text = "Save",
                icon = Icons.Rounded.Save,
                onClick = onSave,
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_${tagPrefix}_key_button")
            )
            SecondaryActionButton(
                text = "Test",
                isLoading = testState is ConnectionTestState.Testing,
                onClick = onTest,
                modifier = Modifier
                    .weight(1.2f)
                    .testTag("test_${tagPrefix}_button")
            )
        }

        ConnectionStatusBanner(state = testState)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GuideLinkButton(
                text = "Get Free API Key",
                onClick = onGetFreeKey,
                modifier = Modifier.testTag("${tagPrefix}_get_free_key_button")
            )
            Text(
                text = stepsText,
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}
