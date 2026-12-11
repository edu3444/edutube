// AiFusionSettingsScreen.kt

package com.mochyy.mochymusic.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigation.NavController
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ai.AiBudget
import com.mochyy.mochymusic.ai.AiModels
import com.mochyy.mochymusic.ai.AiPrefs
import com.mochyy.mochymusic.ai.AiProviders
import com.mochyy.mochymusic.ai.AiVoiceCatalog
import com.mochyy.mochymusic.ai.AiVoiceMode
import com.mochyy.mochymusic.ai.DjIntervention
import com.mochyy.mochymusic.constants.GeminiApiKey
import com.mochyy.mochymusic.constants.GroqApiKey
import com.mochyy.mochymusic.constants.OpenRouterApiKey
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import com.mochyy.mochymusic.ui.component.TextFieldDialog
import com.mochyy.mochymusic.ui.screens.ai.AiFusionRoute
import com.mochyy.mochymusic.utils.rememberPreference
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

const val AiFusionSettingsRoute = "ai_fusion_settings"

/**
 * Settings → Artificial Intelligence (Groq & Google Gemini Plug & Play).
 * Paste a Groq key, a Google Gemini key, or both: validates live, detects available models,
 * picks the optimal model per task, stores keys encrypted in Android Keystore, and wires synced
 * bilingual lyrics and all AI features automatically.
 */
@Composable
fun AiFusionSettingsScreen(navController: NavController) {
    val context = LocalContext.current
    val app = context.applicationContext
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val entry = remember(app) {
        EntryPointAccessors.fromApplication(app, com.mochyy.mochymusic.di.AiFusionEntryPoint::class.java)
    }
    val client = remember(entry) { entry.aiFusionClient() }
    val history = remember(entry) { entry.aiHistoryStore() }
    val speech = remember(entry) { entry.aiSpeechEngine() }

    val (providerId, onProviderId) = rememberPreference(AiPrefs.ProviderKey, AiProviders.Groq.id)
    val (baseUrl, onBaseUrl) = rememberPreference(AiPrefs.BaseUrlKey, "")
    val (consent, onConsent) = rememberPreference(AiPrefs.ConsentKey, false)
    val (budget, onBudget) = rememberPreference(AiPrefs.BudgetKey, AiPrefs.DefaultBudget)
    val (djLevel, onDjLevel) = rememberPreference(AiPrefs.DjLevelKey, DjIntervention.BALANCED.id)
    val (spokenLang, onSpokenLang) = rememberPreference(AiPrefs.SpokenTargetLangKey, "Spanish")
    val (responseLang, onResponseLang) = rememberPreference(AiPrefs.ResponseLanguageKey, AiPrefs.DefaultResponseLanguage)
    val (voiceModeId, onVoiceModeId) = rememberPreference(AiPrefs.VoiceModeKey, AiVoiceMode.AUTO.id)
    val (geminiVoice, onGeminiVoice) = rememberPreference(AiPrefs.GeminiVoiceKey, AiPrefs.DefaultGeminiVoice)
    val (voiceRate, onVoiceRate) = rememberPreference(AiPrefs.VoiceRateKey, AiPrefs.DefaultVoiceRate)
    val (djHostVoice, onDjHostVoice) = rememberPreference(AiPrefs.DjHostVoiceKey, true)
    val (legacyApiKey, onLegacyApiKey) = rememberPreference(OpenRouterApiKey, "")

    // Groq state (preserves legacy OpenRouterApiKey if Groq was already configured before)
    val (groqEnabled) = rememberPreference(AiPrefs.EnabledKey, false)
    val (groqDedicatedKey) = rememberPreference(GroqApiKey, "")
    val (groqChatModel, onGroqChatModel) = rememberPreference(AiPrefs.ChatModelKey, "")
    val (groqFastModel) = rememberPreference(AiPrefs.FastModelKey, "")
    val (groqTranscribeModel, onGroqTranscribeModel) = rememberPreference(AiPrefs.TranscribeModelKey, "")
    val (groqAccurateTranscribeModel) = rememberPreference(AiPrefs.AccurateTranscribeModelKey, "")
    val (groqModelsCache) = rememberPreference(AiPrefs.ModelsCacheKey, "")
    val (groqConnState) = rememberPreference(AiPrefs.ConnectionStateKey, AiPrefs.StateDisconnected)
    val (groqConnDetail) = rememberPreference(AiPrefs.ConnectionDetailKey, "")

    // Google Gemini state
    val (geminiEnabled) = rememberPreference(AiPrefs.GeminiEnabledKey, false)
    val (geminiKey) = rememberPreference(GeminiApiKey, "")
    val (geminiChatModel, onGeminiChatModel) = rememberPreference(AiPrefs.GeminiChatModelKey, "")
    val (geminiFastModel) = rememberPreference(AiPrefs.GeminiFastModelKey, "")
    val (geminiTranscribeModel, onGeminiTranscribeModel) = rememberPreference(AiPrefs.GeminiTranscribeModelKey, "")
    val (geminiModelsCache) = rememberPreference(AiPrefs.GeminiModelsCacheKey, "")
    val (geminiConnState) = rememberPreference(AiPrefs.GeminiConnectionStateKey, AiPrefs.StateDisconnected)
    val (geminiConnDetail) = rememberPreference(AiPrefs.GeminiConnectionDetailKey, "")

    val effectiveGroqKey = groqDedicatedKey.ifBlank {
        if (providerId == AiProviders.Groq.id) legacyApiKey else ""
    }
    val isGroqConnected = groqEnabled && consent && effectiveGroqKey.isNotBlank() && groqConnState == AiPrefs.StateConnected
    val isGeminiConnected = geminiEnabled && consent && geminiKey.isNotBlank() && geminiConnState == AiPrefs.StateConnected
    val anyConnected = isGroqConnected || isGeminiConnected

    val groqModels = remember(groqModelsCache) {
        groqModelsCache.split(',').map { it.trim() }.filter { it.isNotBlank() }
    }
    val geminiModels = remember(geminiModelsCache) {
        geminiModelsCache.split(',').map { it.trim() }.filter { it.isNotBlank() }
    }

    val provider = remember(providerId) { AiProviders.of(providerId) }
    val activeModels = if (provider.isGemini) geminiModels else groqModels
    val effectiveChat = if (provider.isGemini) {
        geminiChatModel.ifBlank { AiProviders.Gemini.chatModel }
    } else {
        groqChatModel.ifBlank { provider.chatModel.ifBlank { AiProviders.Groq.chatModel } }
    }
    val effectiveTranscribe = if (provider.isGemini) {
        geminiTranscribeModel.ifBlank { AiProviders.Gemini.transcribeModel }
    } else {
        groqTranscribeModel.ifBlank { provider.transcribeModel.ifBlank { AiProviders.Groq.transcribeModel } }
    }

    var groqDraft by remember { mutableStateOf("") }
    var groqShowKey by remember { mutableStateOf(false) }
    var groqEditing by remember { mutableStateOf(false) }
    var groqValidating by remember { mutableStateOf(false) }
    var groqBanner by remember { mutableStateOf<String?>(null) }
    var groqError by remember { mutableStateOf(false) }

    var geminiDraft by remember { mutableStateOf("") }
    var geminiShowKey by remember { mutableStateOf(false) }
    var geminiEditing by remember { mutableStateOf(false) }
    var geminiValidating by remember { mutableStateOf(false) }
    var geminiBanner by remember { mutableStateOf<String?>(null) }
    var geminiError by remember { mutableStateOf(false) }

    var showAdvanced by remember { mutableStateOf(false) }
    var advancedStatus by remember { mutableStateOf<String?>(null) }
    var usedToday by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<AiDialog?>(null) }

    val budgetTracker = remember { AiBudget(app) }
    LaunchedEffect(budget, consent, isGroqConnected, isGeminiConnected) {
        usedToday = budgetTracker.used().first
    }

    fun activateGroq(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) {
            groqBanner = context.getString(R.string.ai_groq_paste_first)
            groqError = true
            return
        }
        groqValidating = true
        groqBanner = context.getString(R.string.ai_groq_validating)
        groqError = false
        scope.launch {
            client.activateGroq(trimmed)
                .onSuccess { result ->
                    groqDraft = ""
                    groqEditing = false
                    groqError = false
                    groqBanner = context.getString(
                        R.string.ai_groq_connected_summary,
                        result.availableModels.size,
                        result.selected.chatModel,
                    )
                }
                .onFailure { failure ->
                    groqError = true
                    groqBanner = failure.message ?: context.getString(R.string.ai_groq_validation_failed)
                }
            groqValidating = false
        }
    }

    fun activateGemini(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) {
            geminiBanner = context.getString(R.string.ai_gemini_paste_first)
            geminiError = true
            return
        }
        geminiValidating = true
        geminiBanner = context.getString(R.string.ai_gemini_validating)
        geminiError = false
        scope.launch {
            client.activateGemini(trimmed)
                .onSuccess { result ->
                    geminiDraft = ""
                    geminiEditing = false
                    geminiError = false
                    geminiBanner = context.getString(
                        R.string.ai_gemini_connected_summary,
                        result.availableModels.size,
                        result.selected.chatModel,
                    )
                }
                .onFailure { failure ->
                    geminiError = true
                    geminiBanner = failure.message ?: context.getString(R.string.ai_gemini_validation_failed)
                }
            geminiValidating = false
        }
    }

    SubSettingsScaffold(
        title = stringResource(R.string.ai_settings_category),
        onBack = { navController.navigateUp() },
        titleBadge = {
            Text(
                text = "GROQ · GEMINI",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        // ---------------------------------------------------------------- Top Hub + Active Switcher
        if (anyConnected) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { navController.navigate(AiFusionRoute) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.sparks),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ai_open_assistant))
                    }

                    if (isGroqConnected && isGeminiConnected) {
                        Text(
                            text = stringResource(R.string.ai_active_engine),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            EngineChoicePill(
                                label = "Groq",
                                active = providerId == AiProviders.Groq.id,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        client.switchActiveProvider(AiProviders.Groq.id)
                                        advancedStatus = context.getString(R.string.ai_switched_to, "Groq")
                                    }
                                },
                            )
                            EngineChoicePill(
                                label = "Google Gemini",
                                active = providerId == AiProviders.Gemini.id,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        client.switchActiveProvider(AiProviders.Gemini.id)
                                        advancedStatus = context.getString(R.string.ai_switched_to, "Google Gemini")
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Groq Plug & Play Card
        PlugAndPlayProviderCard(
            title = stringResource(R.string.ai_groq_section_title),
            description = stringResource(R.string.ai_groq_plug_and_play_desc),
            keyLabel = stringResource(R.string.ai_groq_key_label),
            keyPlaceholder = stringResource(R.string.ai_groq_key_placeholder),
            activateButtonLabel = stringResource(R.string.ai_activate_button),
            makeActiveLabel = stringResource(R.string.ai_use_groq),
            keyPageUrl = AiProviders.Groq.keyPage,
            isConnected = isGroqConnected,
            isActiveEngine = providerId == AiProviders.Groq.id,
            connState = groqConnState,
            connDetail = groqConnDetail,
            validating = groqValidating,
            editingKey = groqEditing,
            keyDraft = groqDraft,
            showKey = groqShowKey,
            detectedCount = groqModels.size,
            chatModel = groqChatModel.ifBlank { AiProviders.Groq.chatModel },
            fastModel = groqFastModel.ifBlank { groqChatModel.ifBlank { AiProviders.Groq.chatModel } },
            transcribeSummary = "${groqTranscribeModel.ifBlank { AiProviders.Groq.transcribeModel }} / ${groqAccurateTranscribeModel.ifBlank { "whisper-large-v3" }}",
            banner = groqBanner,
            isBannerError = groqError,
            onKeyDraftChange = { groqDraft = it },
            onPasteKey = {
                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                if (pasted.isNotBlank()) groqDraft = pasted
            },
            onToggleShowKey = { groqShowKey = !groqShowKey },
            onOpenKeyPage = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AiProviders.Groq.keyPage))) }
            },
            onActivate = { activateGroq(groqDraft) },
            onCancelEdit = { groqEditing = false; groqDraft = "" },
            onStartEdit = { groqEditing = true; groqDraft = "" },
            onMakeActive = {
                scope.launch {
                    client.switchActiveProvider(AiProviders.Groq.id)
                    groqBanner = context.getString(R.string.ai_switched_to, "Groq")
                    groqError = false
                }
            },
            onDisconnect = {
                scope.launch {
                    client.disconnectGroq()
                    groqEditing = false
                    groqDraft = ""
                    groqError = false
                    groqBanner = context.getString(R.string.ai_disconnected_done)
                }
            },
        )

        // ---------------------------------------------------------------- Google Gemini Plug & Play Card
        PlugAndPlayProviderCard(
            title = stringResource(R.string.ai_gemini_section_title),
            description = stringResource(R.string.ai_gemini_plug_and_play_desc),
            keyLabel = stringResource(R.string.ai_gemini_key_label),
            keyPlaceholder = stringResource(R.string.ai_gemini_key_placeholder),
            activateButtonLabel = stringResource(R.string.ai_gemini_activate_button),
            makeActiveLabel = stringResource(R.string.ai_use_gemini),
            keyPageUrl = AiProviders.Gemini.keyPage,
            isConnected = isGeminiConnected,
            isActiveEngine = providerId == AiProviders.Gemini.id,
            connState = geminiConnState,
            connDetail = geminiConnDetail,
            validating = geminiValidating,
            editingKey = geminiEditing,
            keyDraft = geminiDraft,
            showKey = geminiShowKey,
            detectedCount = geminiModels.size,
            chatModel = geminiChatModel.ifBlank { AiProviders.Gemini.chatModel },
            fastModel = geminiFastModel.ifBlank { geminiChatModel.ifBlank { AiProviders.Gemini.chatModel } },
            transcribeSummary = geminiTranscribeModel.ifBlank { AiProviders.Gemini.transcribeModel },
            banner = geminiBanner,
            isBannerError = geminiError,
            onKeyDraftChange = { geminiDraft = it },
            onPasteKey = {
                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                if (pasted.isNotBlank()) geminiDraft = pasted
            },
            onToggleShowKey = { geminiShowKey = !geminiShowKey },
            onOpenKeyPage = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AiProviders.Gemini.keyPage))) }
            },
            onActivate = { activateGemini(geminiDraft) },
            onCancelEdit = { geminiEditing = false; geminiDraft = "" },
            onStartEdit = { geminiEditing = true; geminiDraft = "" },
            onMakeActive = {
                scope.launch {
                    client.switchActiveProvider(AiProviders.Gemini.id)
                    geminiBanner = context.getString(R.string.ai_switched_to, "Google Gemini")
                    geminiError = false
                }
            },
            onDisconnect = {
                scope.launch {
                    client.disconnectGemini()
                    geminiEditing = false
                    geminiDraft = ""
                    geminiError = false
                    geminiBanner = context.getString(R.string.ai_gemini_disconnected_done)
                }
            },
        )

        // ---------------------------------------------------------------- Language & Natural Voice Section
        val voiceModeLabel = when (AiVoiceMode.of(voiceModeId)) {
            AiVoiceMode.AUTO -> stringResource(R.string.ai_voice_mode_auto)
            AiVoiceMode.GEMINI -> stringResource(R.string.ai_voice_mode_gemini)
            AiVoiceMode.ANDROID -> stringResource(R.string.ai_voice_mode_android)
        }
        val responseLangDisplay = AiVoiceCatalog.responseLanguages.firstOrNull { it.first == responseLang }?.second ?: responseLang
        val voiceRateDisplay = AiVoiceCatalog.speechRates.firstOrNull { kotlin.math.abs(it.first - voiceRate) < 0.05f }?.second
            ?: "${voiceRate}x"
        val voiceTestSample = stringResource(R.string.ai_voice_test_sample)

        SettingsSection(
            stringResource(R.string.ai_section_language_voice),
            listOf(
                linkItem(
                    key = "AI response language",
                    title = stringResource(R.string.ai_response_language),
                    value = responseLangDisplay,
                    icon = painterResource(R.drawable.translate),
                    onClick = { dialog = AiDialog.ResponseLanguage },
                ),
                linkItem(
                    key = "Natural voice engine",
                    title = stringResource(R.string.ai_voice_engine),
                    value = voiceModeLabel,
                    icon = painterResource(R.drawable.volume_up),
                    onClick = { dialog = AiDialog.VoiceMode },
                ),
                linkItem(
                    key = "Natural Gemini voice",
                    title = stringResource(R.string.ai_gemini_voice),
                    value = geminiVoice,
                    icon = painterResource(R.drawable.sparks),
                    onClick = { dialog = AiDialog.GeminiVoice },
                ),
                linkItem(
                    key = "Voice speed",
                    title = stringResource(R.string.ai_voice_speed),
                    value = voiceRateDisplay,
                    icon = painterResource(R.drawable.play),
                    onClick = { dialog = AiDialog.VoiceRate },
                ),
                switchItem(
                    key = "Voice DJ host",
                    title = stringResource(R.string.ai_dj_host_voice),
                    icon = painterResource(R.drawable.mic),
                    checked = djHostVoice,
                    onCheckedChange = onDjHostVoice,
                    description = stringResource(R.string.ai_dj_host_voice_desc),
                ),
                linkItem(
                    key = "Test natural voice",
                    title = stringResource(R.string.ai_voice_test),
                    icon = painterResource(R.drawable.volume_up),
                    onClick = { speech.speak(voiceTestSample, responseLang) },
                ),
            ),
        )

        // ---------------------------------------------------------------- Auto-enabled features overview
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(
                        if (anyConnected) R.string.ai_features_active_title else R.string.ai_features_ready_title,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.ai_features_list_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!anyConnected) {
                    TextButton(onClick = { navController.navigate(AiFusionRoute) }) {
                        Text(stringResource(R.string.ai_open_assistant_offline))
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Optional Advanced Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showAdvanced = !showAdvanced }
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.ai_advanced_options),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (showAdvanced) "▲" else "▼",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!advancedStatus.isNullOrBlank()) {
            Text(
                text = advancedStatus.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }

        if (showAdvanced) {
            SettingsSection(
                stringResource(R.string.ai_section_provider),
                listOf(
                    linkItem(
                        key = "Refresh detected models",
                        title = stringResource(R.string.ai_refresh_models),
                        value = if (activeModels.isEmpty()) "-" else stringResource(R.string.ai_models_found, activeModels.size),
                        icon = painterResource(R.drawable.refresh),
                        onClick = {
                            scope.launch {
                                client.refreshConnection()
                                    .onSuccess { res ->
                                        advancedStatus = context.getString(R.string.ai_models_found, res.availableModels.size)
                                        dialog = AiDialog.Models(res.availableModels)
                                    }
                                    .onFailure { failure ->
                                        advancedStatus = context.getString(R.string.ai_models_failed, failure.message.orEmpty())
                                    }
                            }
                        },
                    ),
                    linkItem(
                        key = "AI provider",
                        title = stringResource(R.string.ai_fusion_provider),
                        value = provider.label,
                        icon = painterResource(R.drawable.sparks),
                        onClick = { dialog = AiDialog.Provider },
                    ),
                    linkItem(
                        key = "API address",
                        title = stringResource(R.string.ai_fusion_base_url),
                        value = baseUrl.ifBlank { provider.baseUrl.ifBlank { "-" } },
                        icon = painterResource(R.drawable.network_node),
                        onClick = { dialog = AiDialog.BaseUrl },
                    ),
                    linkItem(
                        key = "Chat model",
                        title = stringResource(R.string.ai_chat_model),
                        value = effectiveChat,
                        icon = painterResource(R.drawable.chat_msg),
                        onClick = { dialog = AiDialog.ChatModel },
                    ),
                    linkItem(
                        key = "Transcription model",
                        title = stringResource(R.string.ai_transcribe_model),
                        value = effectiveTranscribe,
                        icon = painterResource(R.drawable.mic),
                        onClick = { dialog = AiDialog.TranscribeModel },
                    ),
                ),
            )

            SettingsSection(
                stringResource(R.string.ai_section_privacy),
                listOf(
                    linkItem(
                        key = "Spoken output language",
                        title = stringResource(R.string.ai_spoken_language),
                        value = spokenLang,
                        icon = painterResource(R.drawable.translate),
                        onClick = { dialog = AiDialog.SpokenLanguage },
                    ),
                    linkItem(
                        key = "DJ intervention",
                        title = stringResource(R.string.ai_dj_level),
                        value = DjIntervention.of(djLevel).label,
                        icon = painterResource(R.drawable.play),
                        onClick = { dialog = AiDialog.DjLevel },
                    ),
                    linkItem(
                        key = "Daily request budget",
                        title = stringResource(R.string.ai_budget),
                        value = stringResource(R.string.ai_budget_used, usedToday, budget),
                        icon = painterResource(R.drawable.star),
                        onClick = { dialog = AiDialog.Budget },
                    ),
                    switchItem(
                        key = "Send text and audio to the AI provider",
                        title = stringResource(R.string.ai_consent),
                        icon = painterResource(R.drawable.security),
                        checked = consent,
                        onCheckedChange = onConsent,
                        description = stringResource(R.string.ai_consent_desc),
                    ),
                    linkItem(
                        key = "Clear response cache",
                        title = stringResource(R.string.ai_clear_cache),
                        icon = painterResource(R.drawable.clear_all),
                        onClick = {
                            scope.launch {
                                client.clearCache()
                                advancedStatus = context.getString(R.string.ai_clear_cache_done)
                            }
                        },
                    ),
                    linkItem(
                        key = "Delete chat history",
                        title = stringResource(R.string.ai_clear_history),
                        icon = painterResource(R.drawable.clear_all),
                        onClick = {
                            history.clear()
                            advancedStatus = context.getString(R.string.ai_clear_history_done)
                        },
                    ),
                ),
            )
        }

        Spacer(Modifier.height(140.dp))
    }

    when (val open = dialog) {
        null -> Unit

        AiDialog.Provider -> AiChoiceDialog(
            title = stringResource(R.string.ai_fusion_provider),
            options = AiProviders.all.map { it.id to it.label },
            selected = providerId,
            onDismiss = { dialog = null },
            onPick = { id ->
                if (id == AiProviders.Groq.id || id == AiProviders.Gemini.id) {
                    scope.launch { client.switchActiveProvider(id) }
                } else {
                    onProviderId(id)
                    onGroqChatModel("")
                    onGroqTranscribeModel("")
                    onBaseUrl("")
                }
                dialog = null
            },
        )

        AiDialog.Key -> TextFieldDialog(
            title = { Text(stringResource(R.string.ai_fusion_api_key)) },
            placeholder = { Text(stringResource(R.string.ai_key_hint)) },
            initialTextFieldValue = androidx.compose.ui.text.input.TextFieldValue(legacyApiKey),
            autoFocus = true,
            onDone = { onLegacyApiKey(it.trim()) },
            onDismiss = { dialog = null },
        )

        AiDialog.BaseUrl -> TextFieldDialog(
            title = { Text(stringResource(R.string.ai_fusion_base_url)) },
            placeholder = { Text(provider.baseUrl) },
            initialTextFieldValue = androidx.compose.ui.text.input.TextFieldValue(baseUrl),
            keyboardType = KeyboardType.Uri,
            isInputValid = { true },
            onDone = { onBaseUrl(it.trim()) },
            onDismiss = { dialog = null },
        )

        AiDialog.ChatModel -> {
            val chatList = if (provider.isGemini) AiModels.geminiChat else AiModels.chat
            AiChoiceDialog(
                title = stringResource(R.string.ai_chat_model),
                options = chatList.map { it.first to "${it.first} — ${it.second}" },
                selected = effectiveChat,
                onDismiss = { dialog = null },
                onPick = { picked ->
                    if (provider.isGemini) onGeminiChatModel(picked) else onGroqChatModel(picked)
                    dialog = null
                },
            )
        }

        AiDialog.TranscribeModel -> {
            val audioList = if (provider.isGemini) AiModels.geminiChat else AiModels.transcribe
            AiChoiceDialog(
                title = stringResource(R.string.ai_transcribe_model),
                options = audioList.map { it.first to "${it.first} — ${it.second}" },
                selected = effectiveTranscribe,
                onDismiss = { dialog = null },
                onPick = { picked ->
                    if (provider.isGemini) onGeminiTranscribeModel(picked) else onGroqTranscribeModel(picked)
                    dialog = null
                },
            )
        }

        AiDialog.SpokenLanguage -> AiChoiceDialog(
            title = stringResource(R.string.ai_spoken_language),
            options = listOf(
                "Spanish" to "Español",
                "English" to "English",
                "French" to "Français",
                "German" to "Deutsch",
                "Italian" to "Italiano",
                "Portuguese" to "Português",
                "Japanese" to "日本語",
                "Korean" to "한국어",
                "Chinese" to "中文",
            ),
            selected = spokenLang,
            onDismiss = { dialog = null },
            onPick = { onSpokenLang(it); dialog = null },
        )

        AiDialog.Budget -> TextFieldDialog(
            title = { Text(stringResource(R.string.ai_budget)) },
            initialTextFieldValue = androidx.compose.ui.text.input.TextFieldValue(budget.toString()),
            keyboardType = KeyboardType.Number,
            isInputValid = { it.toIntOrNull()?.let { value -> value in 0..10_000 } == true },
            onDone = { onBudget(it.toIntOrNull() ?: AiPrefs.DefaultBudget) },
            onDismiss = { dialog = null },
        )

        AiDialog.DjLevel -> AiChoiceDialog(
            title = stringResource(R.string.ai_dj_level),
            options = DjIntervention.entries.map { it.id to "${it.label} — ${it.description}" },
            selected = djLevel,
            onDismiss = { dialog = null },
            onPick = { onDjLevel(it); dialog = null },
        )

        is AiDialog.Models -> AiChoiceDialog(
            title = stringResource(R.string.ai_check_models),
            options = open.ids.map { it to it },
            selected = effectiveChat,
            onDismiss = { dialog = null },
            onPick = { id ->
                if (provider.isGemini) {
                    onGeminiChatModel(id)
                } else if (AiModels.isAudio(id)) {
                    onGroqTranscribeModel(id)
                } else {
                    onGroqChatModel(id)
                }
                dialog = null
            },
        )

        AiDialog.ResponseLanguage -> AiChoiceDialog(
            title = stringResource(R.string.ai_response_language),
            options = AiVoiceCatalog.responseLanguages,
            selected = responseLang,
            onDismiss = { dialog = null },
            onPick = { onResponseLang(it); dialog = null },
        )

        AiDialog.VoiceMode -> AiChoiceDialog(
            title = stringResource(R.string.ai_voice_engine),
            options = listOf(
                AiVoiceMode.AUTO.id to stringResource(R.string.ai_voice_mode_auto),
                AiVoiceMode.GEMINI.id to stringResource(R.string.ai_voice_mode_gemini),
                AiVoiceMode.ANDROID.id to stringResource(R.string.ai_voice_mode_android),
            ),
            selected = voiceModeId,
            onDismiss = { dialog = null },
            onPick = { onVoiceModeId(it); dialog = null },
        )

        AiDialog.GeminiVoice -> AiChoiceDialog(
            title = stringResource(R.string.ai_gemini_voice),
            options = AiVoiceCatalog.geminiVoices,
            selected = geminiVoice,
            onDismiss = { dialog = null },
            onPick = { onGeminiVoice(it); dialog = null },
        )

        AiDialog.VoiceRate -> AiChoiceDialog(
            title = stringResource(R.string.ai_voice_speed),
            options = AiVoiceCatalog.speechRates.map { it.first.toString() to it.second },
            selected = voiceRate.toString(),
            onDismiss = { dialog = null },
            onPick = { picked ->
                picked.toFloatOrNull()?.let(onVoiceRate)
                dialog = null
            },
        )
    }
}

@Composable
private fun EngineChoicePill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ) {
        Text(
            text = if (active) "✓ $label" else label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun PlugAndPlayProviderCard(
    title: String,
    description: String,
    keyLabel: String,
    keyPlaceholder: String,
    activateButtonLabel: String,
    makeActiveLabel: String,
    keyPageUrl: String,
    isConnected: Boolean,
    isActiveEngine: Boolean,
    connState: String,
    connDetail: String,
    validating: Boolean,
    editingKey: Boolean,
    keyDraft: String,
    showKey: Boolean,
    detectedCount: Int,
    chatModel: String,
    fastModel: String,
    transcribeSummary: String,
    banner: String?,
    isBannerError: Boolean,
    onKeyDraftChange: (String) -> Unit,
    onPasteKey: () -> Unit,
    onToggleShowKey: () -> Unit,
    onOpenKeyPage: () -> Unit,
    onActivate: () -> Unit,
    onCancelEdit: () -> Unit,
    onStartEdit: () -> Unit,
    onMakeActive: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.sparks),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }

                val dotColor = when {
                    validating -> MaterialTheme.colorScheme.tertiary
                    isConnected -> Color(0xFF22C55E)
                    connState == AiPrefs.StateError -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outline
                }
                val badgeLabel = when {
                    validating -> stringResource(R.string.ai_status_validating)
                    isConnected && isActiveEngine -> stringResource(R.string.ai_active_badge)
                    isConnected -> stringResource(R.string.ai_status_connected)
                    connState == AiPrefs.StateError -> stringResource(R.string.ai_status_error)
                    else -> stringResource(R.string.ai_status_disconnected)
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = dotColor.copy(alpha = 0.16f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = dotColor,
                        )
                    }
                }
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!isConnected || editingKey) {
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = onKeyDraftChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(keyLabel) },
                    placeholder = { Text(keyPlaceholder) },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !validating,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onPasteKey, enabled = !validating) {
                        Text(stringResource(R.string.ai_paste_key))
                    }
                    TextButton(onClick = onToggleShowKey, enabled = !validating) {
                        Text(stringResource(if (showKey) R.string.ai_hide_key else R.string.ai_show_key))
                    }
                    Spacer(Modifier.weight(1f))
                    if (keyPageUrl.isNotBlank()) {
                        TextButton(onClick = onOpenKeyPage) {
                            Text(stringResource(R.string.ai_get_key))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onActivate,
                        enabled = !validating && keyDraft.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (validating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(activateButtonLabel)
                    }
                    if (editingKey) {
                        OutlinedButton(
                            onClick = onCancelEdit,
                            enabled = !validating,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.ai_keystore_security_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_auto_models_header, detectedCount.coerceAtLeast(1)),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "${stringResource(R.string.ai_chat_model)}: $chatModel",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "${stringResource(R.string.ai_fast_model)}: $fastModel",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "${stringResource(R.string.ai_transcribe_model)}: $transcribeSummary",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = stringResource(R.string.ai_auto_failover_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!isActiveEngine) {
                    Button(
                        onClick = onMakeActive,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        enabled = !validating,
                    ) {
                        Text(makeActiveLabel)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onStartEdit,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        enabled = !validating,
                    ) {
                        Text(stringResource(R.string.ai_change_key))
                    }
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        enabled = !validating,
                    ) {
                        Text(stringResource(R.string.ai_disconnect))
                    }
                }
            }

            val feedback = banner ?: connDetail.takeIf { connState == AiPrefs.StateError && it.isNotBlank() }
            if (!feedback.isNullOrBlank()) {
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isBannerError || connState == AiPrefs.StateError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

private sealed interface AiDialog {
    data object Provider : AiDialog
    data object Key : AiDialog
    data object BaseUrl : AiDialog
    data object ChatModel : AiDialog
    data object TranscribeModel : AiDialog
    data object SpokenLanguage : AiDialog
    data object Budget : AiDialog
    data object DjLevel : AiDialog
    data object ResponseLanguage : AiDialog
    data object VoiceMode : AiDialog
    data object GeminiVoice : AiDialog
    data object VoiceRate : AiDialog
    data class Models(val ids: List<String>) : AiDialog
}

@Composable
private fun AiChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(vertical = 16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options, key = { it.first }) { (id, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(id) }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (id == selected) "✓  $label" else label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (id == selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
