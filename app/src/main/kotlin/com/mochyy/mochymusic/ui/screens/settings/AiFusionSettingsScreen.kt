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
import com.mochyy.mochymusic.ai.DjIntervention
import com.mochyy.mochymusic.constants.OpenRouterApiKey
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import com.mochyy.mochymusic.ui.component.TextFieldDialog
import com.mochyy.mochymusic.ui.screens.ai.AiFusionRoute
import com.mochyy.mochymusic.utils.rememberPreference
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

const val AiFusionSettingsRoute = "ai_fusion_settings"

/**
 * Settings → Artificial Intelligence → Groq (Plug & Play).
 * Paste a Groq API key and tap Activate: validates automatically against
 * https://api.groq.com/openai/v1/models, detects all available models, selects the optimal model
 * per task, stores the key encrypted in Android Keystore, and unlocks every AI feature.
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

    val (enabled) = rememberPreference(AiPrefs.EnabledKey, false)
    val (providerId, onProviderId) = rememberPreference(AiPrefs.ProviderKey, AiProviders.Groq.id)
    val (baseUrl, onBaseUrl) = rememberPreference(AiPrefs.BaseUrlKey, "")
    val (chatModel, onChatModel) = rememberPreference(AiPrefs.ChatModelKey, "")
    val (fastModel) = rememberPreference(AiPrefs.FastModelKey, "")
    val (transcribeModel, onTranscribeModel) = rememberPreference(AiPrefs.TranscribeModelKey, "")
    val (accurateTranscribeModel) = rememberPreference(AiPrefs.AccurateTranscribeModelKey, "")
    val (modelsCache) = rememberPreference(AiPrefs.ModelsCacheKey, "")
    val (connectionState) = rememberPreference(AiPrefs.ConnectionStateKey, AiPrefs.StateDisconnected)
    val (connectionDetail) = rememberPreference(AiPrefs.ConnectionDetailKey, "")
    val (consent, onConsent) = rememberPreference(AiPrefs.ConsentKey, false)
    val (budget, onBudget) = rememberPreference(AiPrefs.BudgetKey, AiPrefs.DefaultBudget)
    val (djLevel, onDjLevel) = rememberPreference(AiPrefs.DjLevelKey, DjIntervention.BALANCED.id)
    val (spokenLang, onSpokenLang) = rememberPreference(AiPrefs.SpokenTargetLangKey, "Spanish")
    val (apiKey, onApiKey) = rememberPreference(OpenRouterApiKey, "")

    val provider = remember(providerId) { AiProviders.of(providerId) }
    val isConnected = enabled && consent && apiKey.isNotBlank() && connectionState == AiPrefs.StateConnected
    val detectedModels = remember(modelsCache) {
        modelsCache.split(',').map { it.trim() }.filter { it.isNotBlank() }
    }

    var keyDraft by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var editingKey by remember { mutableStateOf(false) }
    var validating by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var usedToday by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<AiDialog?>(null) }

    val budgetTracker = remember { AiBudget(app) }
    LaunchedEffect(budget, consent, isConnected) {
        usedToday = budgetTracker.used().first
    }

    val effectiveChat = chatModel.ifBlank { provider.chatModel.ifBlank { AiProviders.Groq.chatModel } }
    val effectiveFast = fastModel.ifBlank { effectiveChat }
    val effectiveTranscribe = transcribeModel.ifBlank { provider.transcribeModel.ifBlank { AiProviders.Groq.transcribeModel } }
    val effectiveAccurateTranscribe = accurateTranscribeModel.ifBlank { "whisper-large-v3" }

    fun activateWith(candidateKey: String) {
        val trimmed = candidateKey.trim()
        if (trimmed.isBlank()) {
            statusBanner = context.getString(R.string.ai_groq_paste_first)
            statusError = true
            return
        }
        validating = true
        statusBanner = context.getString(R.string.ai_groq_validating)
        statusError = false
        scope.launch {
            client.activateGroq(trimmed)
                .onSuccess { result ->
                    keyDraft = ""
                    editingKey = false
                    statusError = false
                    statusBanner = context.getString(
                        R.string.ai_groq_connected_summary,
                        result.availableModels.size,
                        result.selected.chatModel,
                    )
                }
                .onFailure { failure ->
                    statusError = true
                    statusBanner = failure.message ?: context.getString(R.string.ai_groq_validation_failed)
                }
            validating = false
        }
    }

    SubSettingsScaffold(
        title = stringResource(R.string.ai_settings_category),
        onBack = { navController.navigateUp() },
        titleBadge = {
            Text(
                text = "GROQ",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        // ---------------------------------------------------------------- Groq Plug & Play Hero Card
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
                // Header + live connection indicator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.sparks),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ai_groq_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    val dotColor = when {
                        validating -> MaterialTheme.colorScheme.tertiary
                        isConnected -> Color(0xFF22C55E)
                        connectionState == AiPrefs.StateError -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.outline
                    }
                    val badgeLabel = when {
                        validating -> stringResource(R.string.ai_status_validating)
                        isConnected -> stringResource(R.string.ai_status_connected)
                        connectionState == AiPrefs.StateError -> stringResource(R.string.ai_status_error)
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
                    text = stringResource(R.string.ai_groq_plug_and_play_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Key input + Activate button (shown when disconnected or when changing key)
                if (!isConnected || editingKey) {
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.ai_groq_key_label)) },
                        placeholder = { Text(stringResource(R.string.ai_groq_key_placeholder)) },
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
                        OutlinedButton(
                            onClick = {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotBlank()) keyDraft = pasted
                            },
                            enabled = !validating,
                        ) {
                            Text(stringResource(R.string.ai_paste_key))
                        }
                        TextButton(
                            onClick = { showKey = !showKey },
                            enabled = !validating,
                        ) {
                            Text(stringResource(if (showKey) R.string.ai_hide_key else R.string.ai_show_key))
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AiProviders.Groq.keyPage)))
                                }
                            },
                        ) {
                            Text(stringResource(R.string.ai_get_key))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { activateWith(keyDraft) },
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
                            Text(stringResource(R.string.ai_activate_button))
                        }
                        if (editingKey) {
                            OutlinedButton(
                                onClick = {
                                    editingKey = false
                                    keyDraft = ""
                                },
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
                    // Connected summary: auto-selected models + quick actions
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
                                text = stringResource(R.string.ai_auto_models_header, detectedModels.size.coerceAtLeast(1)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "${stringResource(R.string.ai_chat_model)}: $effectiveChat",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = "${stringResource(R.string.ai_fast_model)}: $effectiveFast",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = "${stringResource(R.string.ai_transcribe_model)}: $effectiveTranscribe / $effectiveAccurateTranscribe",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(R.string.ai_auto_failover_note),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                editingKey = true
                                keyDraft = ""
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            enabled = !validating,
                        ) {
                            Text(stringResource(R.string.ai_change_key))
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    client.disconnectGroq()
                                    editingKey = false
                                    keyDraft = ""
                                    statusError = false
                                    statusBanner = context.getString(R.string.ai_disconnected_done)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            enabled = !validating,
                        ) {
                            Text(stringResource(R.string.ai_disconnect))
                        }
                    }
                }

                // Live feedback banner
                val feedback = statusBanner ?: connectionDetail.takeIf { connectionState == AiPrefs.StateError && it.isNotBlank() }
                if (!feedback.isNullOrBlank()) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusError || connectionState == AiPrefs.StateError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        }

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
                        if (isConnected) R.string.ai_features_active_title else R.string.ai_features_ready_title,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.ai_features_list_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!isConnected) {
                    TextButton(onClick = { navController.navigate(AiFusionRoute) }) {
                        Text(stringResource(R.string.ai_open_assistant_offline))
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Optional Advanced Controls (collapsed by default)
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

        if (showAdvanced) {
            SettingsSection(
                stringResource(R.string.ai_section_provider),
                listOf(
                    linkItem(
                        key = "Refresh Groq models",
                        title = stringResource(R.string.ai_refresh_models),
                        value = if (detectedModels.isEmpty()) "-" else stringResource(R.string.ai_models_found, detectedModels.size),
                        icon = painterResource(R.drawable.refresh),
                        onClick = {
                            validating = true
                            scope.launch {
                                client.refreshConnection()
                                    .onSuccess { res ->
                                        statusError = false
                                        statusBanner = context.getString(R.string.ai_models_found, res.availableModels.size)
                                        dialog = AiDialog.Models(res.availableModels)
                                    }
                                    .onFailure { failure ->
                                        statusError = true
                                        statusBanner = context.getString(R.string.ai_models_failed, failure.message.orEmpty())
                                    }
                                validating = false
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
                                statusError = false
                                statusBanner = context.getString(R.string.ai_clear_cache_done)
                            }
                        },
                    ),
                    linkItem(
                        key = "Delete chat history",
                        title = stringResource(R.string.ai_clear_history),
                        icon = painterResource(R.drawable.clear_all),
                        onClick = {
                            history.clear()
                            statusError = false
                            statusBanner = context.getString(R.string.ai_clear_history_done)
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
                onProviderId(id)
                onChatModel("")
                onTranscribeModel("")
                onBaseUrl("")
                dialog = null
            },
        )

        AiDialog.Key -> TextFieldDialog(
            title = { Text(stringResource(R.string.ai_fusion_api_key)) },
            placeholder = { Text(stringResource(R.string.ai_key_hint)) },
            initialTextFieldValue = androidx.compose.ui.text.input.TextFieldValue(apiKey),
            autoFocus = true,
            onDone = { onApiKey(it.trim()) },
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

        AiDialog.ChatModel -> AiChoiceDialog(
            title = stringResource(R.string.ai_chat_model),
            options = AiModels.chat.map { it.first to "${it.first} — ${it.second}" },
            selected = effectiveChat,
            onDismiss = { dialog = null },
            onPick = { onChatModel(it); dialog = null },
        )

        AiDialog.TranscribeModel -> AiChoiceDialog(
            title = stringResource(R.string.ai_transcribe_model),
            options = AiModels.transcribe.map { it.first to "${it.first} — ${it.second}" },
            selected = effectiveTranscribe,
            onDismiss = { dialog = null },
            onPick = { onTranscribeModel(it); dialog = null },
        )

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
                if (AiModels.isAudio(id)) onTranscribeModel(id) else onChatModel(id)
                dialog = null
            },
        )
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
