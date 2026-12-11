// AiFusion.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mochyy.mochymusic.constants.GeminiApiKey
import com.mochyy.mochymusic.constants.GroqApiKey
import com.mochyy.mochymusic.constants.OpenRouterApiKey
import com.mochyy.mochymusic.utils.dataStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One OpenAI-compatible service the assistant can talk to. Groq is the default Plug & Play engine
 * covering both chat (LLM) and Whisper speech transcription via https://api.groq.com/openai/v1.
 */
data class AiProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val chatModel: String,
    val transcribeModel: String,
    val keyPage: String,
) {
    val isGroq: Boolean get() = id == "groq"
    val isGemini: Boolean get() = id == "gemini"
    val isLocal: Boolean get() = id == "ollama"
}

object AiProviders {
    const val GROQ_BASE_URL = "https://api.groq.com/openai/v1"
    const val GEMINI_OPENAI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai"
    const val GEMINI_NATIVE_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

    val Groq = AiProvider(
        id = "groq",
        label = "Groq",
        baseUrl = GROQ_BASE_URL,
        chatModel = "openai/gpt-oss-20b",
        transcribeModel = "whisper-large-v3-turbo",
        keyPage = "https://console.groq.com/keys",
    )
    val Gemini = AiProvider(
        id = "gemini",
        label = "Google Gemini",
        baseUrl = GEMINI_OPENAI_BASE_URL,
        chatModel = "gemini-2.5-flash",
        transcribeModel = "gemini-2.5-flash",
        keyPage = "https://aistudio.google.com/apikey",
    )
    val OpenAI = AiProvider("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "whisper-1", "https://platform.openai.com/api-keys")
    val OpenRouter = AiProvider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", "whisper-1", "https://openrouter.ai/keys")
    val DeepSeek = AiProvider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", "whisper-1", "https://platform.deepseek.com/api_keys")
    val Ollama = AiProvider("ollama", "Ollama (Local)", "http://127.0.0.1:11434/v1", "llama3.2", "whisper-large-v3", "")
    val Mistral = AiProvider("mistral", "Mistral", "https://api.mistral.ai/v1", "mistral-small-latest", "whisper-large-v3", "https://console.mistral.ai/api-keys")

    /** a proxy the user runs themselves: the address is typed in settings and must be https */
    val Custom = AiProvider("custom", "Custom / proxy", "", "", "", "")

    val all = listOf(Groq, Gemini, OpenRouter, DeepSeek, Ollama, OpenAI, Mistral, Custom)

    fun of(id: String?): AiProvider = all.firstOrNull { it.id == id } ?: Groq

    /** the address a request should go to: the typed one wins, then the preset's */
    fun baseUrl(provider: AiProvider, typed: String): String {
        val clean = typed.trim().trimEnd('/')
        if (clean.isNotBlank()) return clean
        return provider.baseUrl.trimEnd('/')
    }
}

/** the models Groq documents today, shown before (and beside) the live list from /models */
object AiModels {
    val chat = listOf(
        "openai/gpt-oss-20b" to "Fast general model, ideal for assistant, lyrics and playlists",
        "llama-3.3-70b-versatile" to "Large Llama, strong writing, DJ and lyrics analysis",
        "openai/gpt-oss-120b" to "Stronger reasoning for complex queries",
        "llama-3.1-8b-instant" to "Smallest and fastest, for quick lookups",
    )

    val transcribe = listOf(
        "whisper-large-v3-turbo" to "Fast, low-latency transcription for voice commands",
        "whisper-large-v3" to "Higher accuracy transcription for songs and speech",
    )

    val geminiChat = listOf(
        "gemini-2.5-flash" to "Fast multimodal model, ideal for assistant, lyrics, DJ and voice",
        "gemini-2.5-pro" to "Deepest reasoning for complex analysis",
        "gemini-2.5-flash-lite" to "Ultra-fast, lightweight model for search and quick tasks",
        "gemini-2.0-flash" to "Stable fast fallback model",
    )

    fun isAudio(model: String): Boolean = model.contains("whisper", ignoreCase = true)

    fun labelOf(model: String): String = (chat + transcribe + geminiChat).firstOrNull { it.first == model }?.second ?: model
}

/** Automatic model routing and fallback selection from the provider's live /models list. */
data class SelectedAiModels(
    val chatModel: String,
    val fastModel: String,
    val transcribeModel: String,
    val accurateTranscribeModel: String,
    val chatFallbacks: List<String>,
    val transcribeFallbacks: List<String>,
)

object AiModelSelector {
    private val preferredChat = listOf(
        "openai/gpt-oss-20b",
        "llama-3.3-70b-versatile",
        "openai/gpt-oss-120b",
        "qwen/qwen3-32b",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "meta-llama/llama-4-maverick-17b-128e-instruct",
        "llama-3.1-8b-instant",
        "gemma2-9b-it",
    )

    private val preferredFast = listOf(
        "llama-3.1-8b-instant",
        "openai/gpt-oss-20b",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "llama-3.3-70b-versatile",
        "gemma2-9b-it",
    )

    private val preferredTranscribeFast = listOf(
        "whisper-large-v3-turbo",
        "whisper-large-v3",
        "distil-whisper-large-v3-en",
    )

    private val preferredTranscribeAccurate = listOf(
        "whisper-large-v3",
        "whisper-large-v3-turbo",
        "distil-whisper-large-v3-en",
    )

    private val excludedTokens = listOf(
        "whisper",
        "guard",
        "tts",
        "orpheus",
        "playai",
        "moderation",
        "embed",
        "rerank",
        "safeguard",
        "allam",
    )

    fun isAudioModel(id: String): Boolean = id.contains("whisper", ignoreCase = true)

    fun isChatCandidate(id: String): Boolean {
        val lower = id.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return false
        return excludedTokens.none { lower.contains(it) }
    }

    /**
     * Picks the best available models for every EduTube AI task from the live list returned by
     * GET /models, plus ordered fallback chains so rate limits or deprecations recover automatically.
     */
    fun selectForGroq(available: List<String>): SelectedAiModels {
        val clean = available.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val chatPool = clean.filter(::isChatCandidate)
        val audioPool = clean.filter(::isAudioModel)

        fun rank(pool: List<String>, preferences: List<String>, defaultModel: String): List<String> {
            val ranked = LinkedHashSet<String>()
            preferences.forEach { pref ->
                pool.firstOrNull { it.equals(pref, ignoreCase = true) }?.let { ranked += it }
            }
            pool.forEach { ranked += it }
            if (ranked.isEmpty()) ranked += defaultModel
            return ranked.toList()
        }

        val chatChain = rank(chatPool, preferredChat, AiProviders.Groq.chatModel)
        val fastChain = rank(chatPool, preferredFast, chatChain.first())
        val transcribeFastChain = rank(audioPool, preferredTranscribeFast, "whisper-large-v3-turbo")
        val transcribeAccurateChain = rank(audioPool, preferredTranscribeAccurate, "whisper-large-v3")

        return SelectedAiModels(
            chatModel = chatChain.first(),
            fastModel = fastChain.first(),
            transcribeModel = transcribeFastChain.first(),
            accurateTranscribeModel = transcribeAccurateChain.first(),
            chatFallbacks = chatChain,
            transcribeFallbacks = transcribeFastChain,
        )
    }

    private val preferredGeminiChat = listOf(
        "gemini-2.5-flash",
        "gemini-2.5-pro",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-flash-lite",
        "gemini-1.5-flash",
        "gemini-1.5-pro",
    )

    private val preferredGeminiFast = listOf(
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-2.0-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash",
    )

    private val preferredGeminiAudio = listOf(
        "gemini-2.5-flash",
        "gemini-2.0-flash",
        "gemini-2.5-pro",
        "gemini-1.5-flash",
    )

    private val geminiExcludedTokens = listOf(
        "embedding",
        "aqa",
        "imagen",
        "veo",
        "lyria",
        "tts",
        "bison",
        "gecko",
        "learnlm",
        "robotics",
        "computer-use",
        "live",
        "native-audio-dialog",
        "exp-image-generation",
        "image-generation",
        "image-preview",
    )

    fun normalizeGeminiModelId(raw: String): String = raw.trim().removePrefix("models/")

    fun isGeminiChatCandidate(id: String): Boolean {
        val lower = normalizeGeminiModelId(id).lowercase(Locale.ROOT)
        if (!lower.startsWith("gemini")) return false
        return geminiExcludedTokens.none { lower.contains(it) }
    }

    /**
     * Picks the best available Gemini models from GET /v1beta/models for chat, fast lookups,
     * and native multimodal audio transcription, plus ordered fallback chains.
     */
    fun selectForGemini(available: List<String>): SelectedAiModels {
        val pool = available.map(::normalizeGeminiModelId).filter(::isGeminiChatCandidate).distinct()

        fun rank(preferences: List<String>, defaultModel: String): List<String> {
            val ranked = LinkedHashSet<String>()
            preferences.forEach { pref ->
                pool.firstOrNull { it.equals(pref, ignoreCase = true) }?.let { ranked += it }
            }
            pool.forEach { ranked += it }
            if (ranked.isEmpty()) ranked += defaultModel
            return ranked.toList()
        }

        val chatChain = rank(preferredGeminiChat, AiProviders.Gemini.chatModel)
        val fastChain = rank(preferredGeminiFast, chatChain.first())
        val audioChain = rank(preferredGeminiAudio, chatChain.first())

        return SelectedAiModels(
            chatModel = chatChain.first(),
            fastModel = fastChain.first(),
            transcribeModel = audioChain.first(),
            accurateTranscribeModel = chatChain.first(),
            chatFallbacks = chatChain,
            transcribeFallbacks = audioChain,
        )
    }
}

/**
 * Everything the assistant keeps in settings. Keys themselves stay in the existing Android Keystore
 * sealed AI key (SecretPreferences / SecretVault), so no secret is ever written in plain text.
 */
object AiPrefs {
    val EnabledKey = booleanPreferencesKey("aiFusionEnabled")
    val ProviderKey = stringPreferencesKey("aiFusionProvider")
    val BaseUrlKey = stringPreferencesKey("aiFusionBaseUrl")
    val ChatModelKey = stringPreferencesKey("aiFusionChatModel")
    val FastModelKey = stringPreferencesKey("aiFusionFastModel")
    val TranscribeModelKey = stringPreferencesKey("aiFusionTranscribeModel")
    val AccurateTranscribeModelKey = stringPreferencesKey("aiFusionAccurateTranscribeModel")
    val TemperatureKey = floatPreferencesKey("aiFusionTemperature")
    val ConsentKey = booleanPreferencesKey("aiFusionConsent")
    val DjLevelKey = stringPreferencesKey("aiFusionDjLevel")
    val ModelsCacheKey = stringPreferencesKey("aiFusionModelsCache")
    val ConnectionStateKey = stringPreferencesKey("aiFusionConnectionState")
    val ConnectionDetailKey = stringPreferencesKey("aiFusionConnectionDetail")
    val LastValidatedAtKey = longPreferencesKey("aiFusionLastValidatedAt")
    val GeminiEnabledKey = booleanPreferencesKey("aiFusionGeminiEnabled")
    val GeminiChatModelKey = stringPreferencesKey("aiFusionGeminiChatModel")
    val GeminiFastModelKey = stringPreferencesKey("aiFusionGeminiFastModel")
    val GeminiTranscribeModelKey = stringPreferencesKey("aiFusionGeminiTranscribeModel")
    val GeminiModelsCacheKey = stringPreferencesKey("aiFusionGeminiModelsCache")
    val GeminiConnectionStateKey = stringPreferencesKey("aiFusionGeminiConnectionState")
    val GeminiConnectionDetailKey = stringPreferencesKey("aiFusionGeminiConnectionDetail")
    val GeminiLastValidatedAtKey = longPreferencesKey("aiFusionGeminiLastValidatedAt")
    val SpokenTargetLangKey = stringPreferencesKey("aiFusionSpokenTargetLang")
    val ResponseLanguageKey = stringPreferencesKey("aiFusionResponseLanguage")
    val VoiceModeKey = stringPreferencesKey("aiFusionVoiceMode")
    val GeminiVoiceKey = stringPreferencesKey("aiFusionGeminiVoice")
    val AndroidVoiceNameKey = stringPreferencesKey("aiFusionAndroidVoiceName")
    val VoiceRateKey = floatPreferencesKey("aiFusionVoiceRate")
    val DjHostVoiceKey = booleanPreferencesKey("aiFusionDjHostVoice")
    val DayKey = stringPreferencesKey("aiFusionDay")
    val RequestsKey = intPreferencesKey("aiFusionRequests")
    val BudgetKey = intPreferencesKey("aiFusionDailyBudget")
    val MonthKey = stringPreferencesKey("aiFusionMonth")
    val MonthlyRequestsKey = intPreferencesKey("aiFusionMonthlyRequests")
    val MonthlyBudgetKey = intPreferencesKey("aiFusionMonthlyBudget")

    const val StateDisconnected = "disconnected"
    const val StateConnected = "connected"
    const val StateError = "error"

    const val DefaultTemperature = 0.6f
    const val DefaultBudget = 400
    const val DefaultMonthlyBudget = 3000
    const val DefaultResponseLanguage = "Spanish"
    const val DefaultGeminiVoice = "Aoede"
    const val DefaultVoiceRate = 1.0f
}

/** How the assistant speaks answers and DJ intros aloud. */
enum class AiVoiceMode(val id: String) {
    AUTO("auto"),
    GEMINI("gemini"),
    ANDROID("android");

    companion object {
        fun of(id: String?): AiVoiceMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

object AiVoiceCatalog {
    val responseLanguages: List<Pair<String, String>> = listOf(
        "Spanish" to "Español",
        "English" to "English",
        "French" to "Français",
        "German" to "Deutsch",
        "Italian" to "Italiano",
        "Portuguese" to "Português",
    )

    val geminiVoices: List<Pair<String, String>> = listOf(
        "Aoede" to "Aoede — Cálida y natural",
        "Kore" to "Kore — Clara y expresiva",
        "Puck" to "Puck — Dinámica y cercana",
        "Zephyr" to "Zephyr — Suave y relajada",
        "Fenrir" to "Fenrir — Grave y locutor",
        "Charon" to "Charon — Profunda y serena",
    )

    val speechRates: List<Pair<Float, String>> = listOf(
        0.90f to "0.9x · Pausada",
        1.00f to "1.0x · Natural",
        1.10f to "1.1x · Ágil",
        1.20f to "1.2x · Rápida",
    )
}

/** how much the virtual dj is allowed to steer a session */
enum class DjIntervention(val id: String, val label: String, val description: String) {
    OFF("off", "Off", "Pick the songs myself, the assistant only talks"),
    GENTLE("gentle", "Gentle", "Suggest a few swaps, keep the running order close to the library"),
    BALANCED("balanced", "Balanced", "Order the whole session by tempo and key, keep the artist variety"),
    BOLD("bold", "Bold", "Full AI set: deep cuts, key-matched transitions and mood shifts");

    companion object {
        fun of(id: String?): DjIntervention = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

data class AiConfig(
    val enabled: Boolean,
    val provider: AiProvider,
    val baseUrl: String,
    val chatModel: String,
    val fastModel: String,
    val transcribeModel: String,
    val accurateTranscribeModel: String,
    val availableModels: List<String>,
    val temperature: Float,
    val consent: Boolean,
    val djLevel: DjIntervention,
    val budget: Int,
    val connectionState: String,
    val connectionDetail: String,
    val spokenTargetLanguage: String,
    val responseLanguage: String = AiPrefs.DefaultResponseLanguage,
    val voiceMode: AiVoiceMode = AiVoiceMode.AUTO,
    val geminiVoice: String = AiPrefs.DefaultGeminiVoice,
    val androidVoiceName: String = "",
    val voiceRate: Float = AiPrefs.DefaultVoiceRate,
    val djHostVoice: Boolean = true,
) {
    val chatUrl: String get() = "$baseUrl/chat/completions"
    val modelsUrl: String get() = "$baseUrl/models"
    val transcribeUrl: String get() = "$baseUrl/audio/transcriptions"

    /** Ordered chat models to try if the primary model hits rate limits or deprecation. */
    fun chatCandidates(preferFast: Boolean): List<String> {
        val primary = if (preferFast) fastModel else chatModel
        val secondary = if (preferFast) chatModel else fastModel
        val detected = when {
            provider.isGemini && availableModels.isNotEmpty() ->
                AiModelSelector.selectForGemini(availableModels).chatFallbacks
            provider.isGemini -> AiModels.geminiChat.map { it.first }
            availableModels.isNotEmpty() ->
                AiModelSelector.selectForGroq(availableModels).chatFallbacks
            else -> AiModels.chat.map { it.first }
        }
        return buildList {
            if (primary.isNotBlank()) add(primary)
            if (secondary.isNotBlank() && secondary !in this) add(secondary)
            detected.forEach { if (it.isNotBlank() && it !in this) add(it) }
        }
    }

    /** Ordered audio/Whisper models to try if the preferred transcription model fails or hits limits. */
    fun transcribeCandidates(accurate: Boolean): List<String> {
        val primary = if (accurate) accurateTranscribeModel else transcribeModel
        val secondary = if (accurate) transcribeModel else accurateTranscribeModel
        val detected = when {
            provider.isGemini && availableModels.isNotEmpty() ->
                AiModelSelector.selectForGemini(availableModels).transcribeFallbacks
            provider.isGemini -> AiModels.geminiChat.map { it.first }
            availableModels.isNotEmpty() ->
                AiModelSelector.selectForGroq(availableModels).transcribeFallbacks
            else -> AiModels.transcribe.map { it.first }
        }
        return buildList {
            if (primary.isNotBlank()) add(primary)
            if (secondary.isNotBlank() && secondary !in this) add(secondary)
            detected.forEach { if (it.isNotBlank() && it !in this) add(it) }
        }
    }
}

fun aiConfig(prefs: Preferences): AiConfig {
    val provider = AiProviders.of(prefs[AiPrefs.ProviderKey] ?: AiProviders.Groq.id)
    val base = AiProviders.baseUrl(provider, prefs[AiPrefs.BaseUrlKey].orEmpty())
    val chat = if (provider.isGemini) {
        prefs[AiPrefs.GeminiChatModelKey].orEmpty().ifBlank { AiProviders.Gemini.chatModel }
    } else {
        prefs[AiPrefs.ChatModelKey].orEmpty().ifBlank { provider.chatModel.ifBlank { AiProviders.Groq.chatModel } }
    }
    val fast = if (provider.isGemini) {
        prefs[AiPrefs.GeminiFastModelKey].orEmpty().ifBlank { chat }
    } else {
        prefs[AiPrefs.FastModelKey].orEmpty().ifBlank { chat }
    }
    val transcribe = if (provider.isGemini) {
        prefs[AiPrefs.GeminiTranscribeModelKey].orEmpty().ifBlank { AiProviders.Gemini.transcribeModel }
    } else {
        prefs[AiPrefs.TranscribeModelKey].orEmpty().ifBlank { provider.transcribeModel.ifBlank { AiProviders.Groq.transcribeModel } }
    }
    val accurateTranscribe = when {
        provider.isGemini -> chat
        provider.isGroq -> prefs[AiPrefs.AccurateTranscribeModelKey].orEmpty().ifBlank { "whisper-large-v3" }
        else -> transcribe
    }
    val rawModels = if (provider.isGemini) prefs[AiPrefs.GeminiModelsCacheKey].orEmpty() else prefs[AiPrefs.ModelsCacheKey].orEmpty()
    val cachedModels = rawModels
        .split(',')
        .map { it.trim() }
        .filter { it.isNotBlank() }
    val consent = prefs[AiPrefs.ConsentKey] ?: false
    val enabled = if (provider.isGemini) {
        prefs[AiPrefs.GeminiEnabledKey] ?: (prefs[AiPrefs.EnabledKey] ?: consent)
    } else {
        prefs[AiPrefs.EnabledKey] ?: consent
    }
    val connState = if (provider.isGemini) {
        prefs[AiPrefs.GeminiConnectionStateKey] ?: if (enabled && consent) AiPrefs.StateConnected else AiPrefs.StateDisconnected
    } else {
        prefs[AiPrefs.ConnectionStateKey] ?: if (enabled && consent) AiPrefs.StateConnected else AiPrefs.StateDisconnected
    }
    val connDetail = if (provider.isGemini) {
        prefs[AiPrefs.GeminiConnectionDetailKey].orEmpty()
    } else {
        prefs[AiPrefs.ConnectionDetailKey].orEmpty()
    }
    return AiConfig(
        enabled = enabled,
        provider = provider,
        baseUrl = base,
        chatModel = chat,
        fastModel = fast,
        transcribeModel = transcribe,
        accurateTranscribeModel = accurateTranscribe,
        availableModels = cachedModels,
        temperature = prefs[AiPrefs.TemperatureKey] ?: AiPrefs.DefaultTemperature,
        consent = consent,
        djLevel = DjIntervention.of(prefs[AiPrefs.DjLevelKey]),
        budget = prefs[AiPrefs.BudgetKey] ?: AiPrefs.DefaultBudget,
        connectionState = connState,
        connectionDetail = connDetail,
        spokenTargetLanguage = prefs[AiPrefs.SpokenTargetLangKey].orEmpty().ifBlank { "Spanish" },
        responseLanguage = prefs[AiPrefs.ResponseLanguageKey].orEmpty().ifBlank { AiPrefs.DefaultResponseLanguage },
        voiceMode = AiVoiceMode.of(prefs[AiPrefs.VoiceModeKey]),
        geminiVoice = prefs[AiPrefs.GeminiVoiceKey].orEmpty().ifBlank { AiPrefs.DefaultGeminiVoice },
        androidVoiceName = prefs[AiPrefs.AndroidVoiceNameKey].orEmpty(),
        voiceRate = (prefs[AiPrefs.VoiceRateKey] ?: AiPrefs.DefaultVoiceRate).coerceIn(0.8f, 1.3f),
        djHostVoice = prefs[AiPrefs.DjHostVoiceKey] ?: true,
    )
}

suspend fun Context.aiConfig(): AiConfig = aiConfig(dataStore.data.first())

/** Groq key stored in Android Keystore, falling back to the legacy shared key when Groq was configured earlier. */
suspend fun Context.groqKey(): String {
    val prefs = dataStore.data.first()
    val dedicated = prefs[GroqApiKey].orEmpty()
    if (dedicated.isNotBlank()) return dedicated
    val provider = prefs[AiPrefs.ProviderKey].orEmpty()
    return if (provider.isBlank() || provider == AiProviders.Groq.id) prefs[OpenRouterApiKey].orEmpty() else ""
}

/** Google Gemini API key stored encrypted in Android Keystore. */
suspend fun Context.geminiKey(): String = dataStore.data.first()[GeminiApiKey].orEmpty()

/** Returns the active provider's Android Keystore-sealed API key. */
suspend fun Context.aiKey(): String {
    val prefs = dataStore.data.first()
    return when (AiProviders.of(prefs[AiPrefs.ProviderKey] ?: AiProviders.Groq.id).id) {
        AiProviders.Gemini.id -> prefs[GeminiApiKey].orEmpty()
        AiProviders.Groq.id -> {
            val dedicated = prefs[GroqApiKey].orEmpty()
            if (dedicated.isNotBlank()) dedicated else prefs[OpenRouterApiKey].orEmpty()
        }
        else -> prefs[OpenRouterApiKey].orEmpty()
    }
}

/** a reply, either plain text or the JSON the feature asked for */
data class AiMessage(val role: String, val content: String) {
    companion object {
        fun system(text: String) = AiMessage("system", text)
        fun user(text: String) = AiMessage("user", text)
        fun assistant(text: String) = AiMessage("assistant", text)
    }
}

/** forgiving readers for what a model sends back: fences, prose around the JSON, stray commas */
object AiJson {
    fun text(raw: String): String = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    fun objectOf(raw: String): JSONObject? {
        val clean = text(raw)
        val start = clean.indexOf('{')
        val end = clean.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(clean.substring(start, end + 1)) }.getOrNull()
    }

    fun arrayOf(raw: String): JSONArray? {
        val clean = text(raw)
        val start = clean.indexOf('[')
        val end = clean.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        return runCatching { JSONArray(clean.substring(start, end + 1)) }.getOrNull()
    }

    /** ids out of [{"id": "abc"}, "abc", ...] */
    fun ids(raw: String): List<String> {
        val array = arrayOf(raw) ?: return emptyList()
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            when (val item = array.opt(i)) {
                is String -> out += item
                is JSONObject -> (item.optString("id").ifBlank { item.optString("songId") }).takeIf { it.isNotBlank() }?.let(out::add)
            }
        }
        return out
    }

    fun string(raw: String, key: String): String? = objectOf(raw)?.optString(key)?.takeIf { it.isNotBlank() }
}

/** Subtitle generator for SRT, VTT and LRC exports (monolingual or bilingual). */
object AiSubtitles {
    enum class Format(val ext: String, val label: String) {
        SRT("srt", "SRT"),
        VTT("vtt", "VTT"),
        LRC("lrc", "LRC"),
    }

    data class Cue(
        val startMs: Long,
        val endMs: Long,
        val original: String,
        val translated: String? = null,
    )

    private val lrcLineRegex = Regex("""^\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]\s*(.*)$""")

    fun parseCues(rawLyrics: String, translatedLyrics: String? = null): List<Cue> {
        val origLines = rawLyrics.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (origLines.isEmpty()) return emptyList()
        val transLines = translatedLyrics?.lines()?.map { stripTimestamp(it).trim() }.orEmpty()

        val stamped = origLines.mapIndexed { idx, line ->
            val match = lrcLineRegex.matchEntire(line)
            val ms = if (match != null) {
                val min = match.groupValues[1].toLongOrNull() ?: 0L
                val sec = match.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = match.groupValues[3]
                val fracMs = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                min * 60_000L + sec * 1_000L + fracMs
            } else {
                idx * 3_500L
            }
            val text = match?.groupValues?.get(4)?.trim() ?: line
            val translated = transLines.getOrNull(idx)?.takeIf { it.isNotBlank() && !it.equals(text, ignoreCase = true) }
            Triple(ms, text, translated)
        }

        return stamped.mapIndexed { idx, (start, text, translated) ->
            val nextStart = stamped.getOrNull(idx + 1)?.first
            val end = if (nextStart != null && nextStart > start) nextStart else start + 3_500L
            Cue(startMs = start, endMs = end, original = text, translated = translated)
        }
    }

    fun format(rawLyrics: String, translatedLyrics: String?, format: Format): String {
        val cues = parseCues(rawLyrics, translatedLyrics)
        if (cues.isEmpty()) return ""
        return when (format) {
            Format.SRT -> buildString {
                cues.forEachIndexed { idx, cue ->
                    append(idx + 1).append('\n')
                    append(srtTime(cue.startMs)).append(" --> ").append(srtTime(cue.endMs)).append('\n')
                    append(cue.original)
                    if (!cue.translated.isNullOrBlank()) append('\n').append(cue.translated)
                    append("\n\n")
                }
            }.trimEnd()

            Format.VTT -> buildString {
                append("WEBVTT\n\n")
                cues.forEach { cue ->
                    append(vttTime(cue.startMs)).append(" --> ").append(vttTime(cue.endMs)).append('\n')
                    append(cue.original)
                    if (!cue.translated.isNullOrBlank()) append('\n').append(cue.translated)
                    append("\n\n")
                }
            }.trimEnd()

            Format.LRC -> buildString {
                cues.forEach { cue ->
                    append(lrcTime(cue.startMs)).append(' ').append(cue.original)
                    if (!cue.translated.isNullOrBlank()) append(" / ").append(cue.translated)
                    append('\n')
                }
            }.trimEnd()
        }
    }

    private fun stripTimestamp(line: String): String =
        lrcLineRegex.matchEntire(line.trim())?.groupValues?.get(4) ?: line

    private fun srtTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val hours = total / 3_600_000
        val minutes = (total / 60_000) % 60
        val seconds = (total / 1_000) % 60
        val millis = total % 1_000
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    private fun vttTime(ms: Long): String = srtTime(ms).replace(',', '.')

    private fun lrcTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val minutes = total / 60_000
        val seconds = (total / 1_000) % 60
        val centis = (total % 1_000) / 10
        return String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, centis)
    }
}

/** a natural-language search turned into something the local library can answer */
data class AiSearchSpec(
    val keywords: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val moods: List<String> = emptyList(),
    val bpmMin: Int? = null,
    val bpmMax: Int? = null,
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val explanation: String? = null,
) {
    fun isEmpty(): Boolean = keywords.isEmpty() && genres.isEmpty() && moods.isEmpty() && bpmMin == null && bpmMax == null && yearFrom == null && yearTo == null

    companion object {
        fun parse(raw: String): AiSearchSpec {
            val json = AiJson.objectOf(raw) ?: return AiSearchSpec(keywords = AiJson.text(raw).split(',').map { it.trim() }.filter { it.isNotEmpty() }, explanation = null)
            fun listOf(key: String): List<String> {
                val array = json.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            fun intOf(key: String): Int? = if (json.has(key) && !json.isNull(key)) json.optInt(key).takeIf { it > 0 } else null
            return AiSearchSpec(
                keywords = listOf("keywords") + listOf("artists"),
                genres = listOf("genres"),
                moods = listOf("moods"),
                bpmMin = intOf("bpmMin"),
                bpmMax = intOf("bpmMax"),
                yearFrom = intOf("yearFrom"),
                yearTo = intOf("yearTo"),
                explanation = json.optString("explanation").takeIf { it.isNotBlank() },
            )
        }
    }
}

/** the daily + monthly request budget, so a runaway loop can't burn a free tier or API balance */
class AiBudget(private val context: Context) {
    private val mutex = Mutex()
    private val dayFormat = DateTimeFormatter.ISO_LOCAL_DATE
    private val monthFormat = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

    suspend fun used(): Pair<Int, Int> = mutex.withLock {
        val prefs = context.dataStore.data.first()
        val today = LocalDate.now().format(dayFormat)
        val used = if (prefs[AiPrefs.DayKey] == today) prefs[AiPrefs.RequestsKey] ?: 0 else 0
        used to (prefs[AiPrefs.BudgetKey] ?: AiPrefs.DefaultBudget)
    }

    suspend fun usedMonthly(): Pair<Int, Int> = mutex.withLock {
        val prefs = context.dataStore.data.first()
        val month = LocalDate.now().format(monthFormat)
        val used = if (prefs[AiPrefs.MonthKey] == month) prefs[AiPrefs.MonthlyRequestsKey] ?: 0 else 0
        used to (prefs[AiPrefs.MonthlyBudgetKey] ?: AiPrefs.DefaultMonthlyBudget)
    }

    suspend fun allow(cost: Int = 1): Boolean {
        val (usedDay, dayBudget) = used()
        if (dayBudget > 0 && usedDay + cost > dayBudget) return false
        val (usedMonth, monthBudget) = usedMonthly()
        if (monthBudget > 0 && usedMonth + cost > monthBudget) return false
        return true
    }

    suspend fun record(cost: Int = 1) = mutex.withLock {
        val now = LocalDate.now()
        val today = now.format(dayFormat)
        val month = now.format(monthFormat)
        context.dataStore.edit { prefs ->
            val usedDay = if (prefs[AiPrefs.DayKey] == today) prefs[AiPrefs.RequestsKey] ?: 0 else 0
            prefs[AiPrefs.DayKey] = today
            prefs[AiPrefs.RequestsKey] = usedDay + cost

            val usedMonth = if (prefs[AiPrefs.MonthKey] == month) prefs[AiPrefs.MonthlyRequestsKey] ?: 0 else 0
            prefs[AiPrefs.MonthKey] = month
            prefs[AiPrefs.MonthlyRequestsKey] = usedMonth + cost
        }
    }
}

/** one request at a time with a small gap, which keeps a fast tap-tap-tap from tripping a rate limit */
object AiRateGate {
    private val mutex = Mutex()
    private var lastAt = 0L
    const val MinGapMs = 350L

    suspend fun pass() = mutex.withLock {
        val wait = (lastAt + MinGapMs) - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        lastAt = System.currentTimeMillis()
    }
}

/** the words a voice/text command starts with, mapped to what the player, EduStem Studio or Memory should do */
enum class AiVoiceAction {
    Play, Pause, Resume, Next, Previous, Shuffle, Like,
    Party, Gym, Focus, Relax, Drive,
    Karaoke, Translate, Recommend,
    StemKaraoke, StemAcapella, StemSoloVocals, StemSoloDrums, StemSoloBass, StemSoloPiano, StemSoloGuitar, StemSoloOther, StemReset,
    BlockArtist,
    Ask, Unknown,
}

object AiVoiceCommands {
    private val ignore = setOf("hey", "ok", "okay", "oye", "please", "por", "favor", "edu", "edutube", "mochy", "a", "el", "la", "modo")

    /** strips the wake words and reads the first verb; the rest stays the query for a play command */
    fun parse(heard: String): Pair<AiVoiceAction, String> {
        val normalized = heard.trim().lowercase(Locale.ROOT)
            .replace(Regex("[¿?¡!.,;:]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return AiVoiceAction.Unknown to ""

        // Natural-language EduStem Studio & Memory Engine commands (work anywhere in the sentence)
        if ((normalized.contains("no vuelvas a recomendar") || normalized.contains("bloquea este artista") ||
                normalized.contains("bloquear artista") || normalized.contains("no recomiendes")) &&
            (normalized.contains("artista") || normalized.contains("cantante") || normalized.contains("este"))
        ) {
            return AiVoiceAction.BlockArtist to ""
        }
        if (normalized.contains("a capela") || normalized.contains("acapella") || normalized.contains("solo voz") || normalized.contains("solo la voz")) {
            return AiVoiceAction.StemAcapella to ""
        }
        if (normalized.contains("quita la voz") || normalized.contains("quitar la voz") ||
            normalized.contains("elimina la voz") || normalized.contains("activa el modo karaoke") ||
            normalized.contains("activar modo karaoke") || normalized.contains("activar karaoke") ||
            normalized.contains("activa karaoke")
        ) {
            return AiVoiceAction.StemKaraoke to ""
        }
        if (normalized.contains("aisla") || normalized.contains("aísla") || normalized.contains("aislar") ||
            normalized.contains("solo el") || normalized.contains("solo la") || normalized.contains("edustem")
        ) {
            when {
                normalized.contains("piano") -> return AiVoiceAction.StemSoloPiano to ""
                normalized.contains("guitarra") || normalized.contains("guitar") -> return AiVoiceAction.StemSoloGuitar to ""
                normalized.contains("bateria") || normalized.contains("batería") || normalized.contains("drums") -> return AiVoiceAction.StemSoloDrums to ""
                normalized.contains("bajo") || normalized.contains("bass") -> return AiVoiceAction.StemSoloBass to ""
                normalized.contains("voz") || normalized.contains("vocal") -> return AiVoiceAction.StemSoloVocals to ""
                normalized.contains("otros") || normalized.contains("instrumentos") -> return AiVoiceAction.StemSoloOther to ""
            }
        }
        if (normalized.contains("restablece mezcla") || normalized.contains("restablecer mezcla") || normalized.contains("mezcla original")) {
            return AiVoiceAction.StemReset to ""
        }

        val words = normalized.split(" ").filter { it.isNotBlank() }
        val spoken = words.dropWhile { it in ignore }
        if (spoken.isEmpty()) return AiVoiceAction.Unknown to ""
        val first = spoken.first()

        fun rest() = spoken.drop(1).joinToString(" ").trim()

        return when {
            first in setOf("play", "reproduce", "pon", "put", "start", "toca", "ponme") -> {
                val tail = rest()
                when {
                    tail.contains("party") || tail.contains("fiesta") -> AiVoiceAction.Party to ""
                    tail.contains("gym") || tail.contains("gimnasio") || tail.contains("entrenar") -> AiVoiceAction.Gym to ""
                    tail.contains("focus") || tail.contains("concentracion") || tail.contains("concentración") || tail.contains("estudiar") -> AiVoiceAction.Focus to ""
                    tail.contains("relax") || tail.contains("relajar") || tail.contains("dormir") || tail.contains("descanso") -> AiVoiceAction.Relax to ""
                    tail.contains("drive") || tail.contains("conducir") || tail.contains("coche") || tail.contains("carretera") -> AiVoiceAction.Drive to ""
                    tail.contains("karaoke") -> AiVoiceAction.StemKaraoke to ""
                    else -> AiVoiceAction.Play to tail
                }
            }
            first in setOf("pause", "pausa", "stop", "para", "detente") -> AiVoiceAction.Pause to ""
            first in setOf("resume", "continue", "continua", "continúa", "sigue", "reanuda") -> AiVoiceAction.Resume to ""
            first in setOf("next", "siguiente", "skip", "salta") -> AiVoiceAction.Next to ""
            first in setOf("previous", "anterior", "back", "atras", "atrás") -> AiVoiceAction.Previous to ""
            first in setOf("shuffle", "aleatorio", "mezcla") -> AiVoiceAction.Shuffle to ""
            first in setOf("like", "favorito", "me", "gusta") -> AiVoiceAction.Like to ""
            first in setOf("party", "fiesta") -> AiVoiceAction.Party to ""
            first in setOf("gym", "gimnasio", "entrenar") -> AiVoiceAction.Gym to ""
            first in setOf("focus", "concentracion", "concentración", "estudiar", "trabajo") -> AiVoiceAction.Focus to ""
            first in setOf("relax", "relajar", "dormir", "descanso") -> AiVoiceAction.Relax to ""
            first in setOf("drive", "conducir", "carretera", "viaje") -> AiVoiceAction.Drive to ""
            first in setOf("karaoke") -> AiVoiceAction.StemKaraoke to ""
            first in setOf("translate", "traduce", "traducir") -> AiVoiceAction.Translate to rest()
            first in setOf("recommend", "recomienda", "recomiéndame", "sugiere") -> AiVoiceAction.Recommend to rest()
            heard.trim().endsWith("?") -> AiVoiceAction.Ask to heard.trim()
            else -> AiVoiceAction.Ask to heard.trim()
        }
    }
}

/** a song as the assistant sees it: small enough to put 150 of them in a prompt */
data class AiTrack(
    val id: String,
    val title: String,
    val artist: String,
    val genre: String?,
    val year: Int?,
    val durationMs: Long,
    val bpm: Float?,
    val key: String?,
    val energy: Float,
    val liked: Boolean,
    val playedMs: Long,
    val addedMs: Long,
) {
    /** the one-line form the playlist prompts list candidates in */
    fun line(): String = buildString {
        append(id); append(" | "); append(title.take(90)); append(" | "); append(artist.take(60))
        append(" | "); append(genre.orEmpty().take(40).ifBlank { "-" })
        append(" | "); append(bpm?.let { it.toInt().toString() } ?: "-")
        append(" | "); append(key.orEmpty().ifBlank { "-" })
        append(" | "); append((energy * 100).toInt())
    }
}

/** Pure-Kotlin analyzer for Smart Library statistics and duplicate detection. */
object AiLibraryAnalyzer {
    data class DuplicateGroup(
        val key: String,
        val displayTitle: String,
        val tracks: List<AiTrack>,
    )

    data class LibraryStats(
        val totalSongs: Int,
        val likedSongs: Int,
        val totalMinutes: Long,
        val listenedMinutes: Long,
        val topArtists: List<Pair<String, Int>>,
        val topGenres: List<Pair<String, Int>>,
        val duplicates: List<DuplicateGroup>,
        val unplayedCount: Int,
    )

    private val tagInParensRegex = Regex("""\s*[\(\[](?:official[^\]\)]*|video[^\]\)]*|audio[^\]\)]*|lyric[^\]\)]*|remaster[^\]\)]*|feat\.?[^\]\)]*|ft\.?[^\]\)]*|live[^\]\)]*|explicit[^\]\)]*|hd|4k)[\)\]]""", RegexOption.IGNORE_CASE)
    private val nonWordRegex = Regex("""[^\p{L}\p{N}\s]""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun normalizeTitle(title: String): String {
        val stripped = title.trim()
            .replace(tagInParensRegex, " ")
            .lowercase(Locale.ROOT)
            .replace(nonWordRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()
        return stripped
    }

    fun findDuplicates(tracks: List<AiTrack>): List<DuplicateGroup> {
        val grouped = tracks.groupBy { track ->
            val normTitle = normalizeTitle(track.title)
            val primaryArtist = track.artist.split(',').firstOrNull().orEmpty().trim().lowercase(Locale.ROOT)
            normTitle to primaryArtist
        }
        return grouped.entries
            .filter { (key, list) -> key.first.isNotBlank() && list.size >= 2 }
            .map { (key, list) ->
                DuplicateGroup(
                    key = "${key.first}|${key.second}",
                    displayTitle = list.first().title,
                    tracks = list,
                )
            }
            .sortedByDescending { it.tracks.size }
    }

    fun analyze(tracks: List<AiTrack>): LibraryStats {
        val totalSongs = tracks.size
        val likedSongs = tracks.count { it.liked }
        val totalMinutes = tracks.sumOf { it.durationMs } / 60_000L
        val listenedMinutes = tracks.sumOf { it.playedMs } / 60_000L
        val topArtists = tracks
            .flatMap { it.artist.split(',') }
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown artist", ignoreCase = true) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value }
        val topGenres = tracks
            .mapNotNull { it.genre?.trim()?.takeIf { g -> g.isNotBlank() } }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value }
        val duplicates = findDuplicates(tracks)
        val unplayedCount = tracks.count { it.playedMs <= 0L }
        return LibraryStats(
            totalSongs = totalSongs,
            likedSongs = likedSongs,
            totalMinutes = totalMinutes,
            listenedMinutes = listenedMinutes,
            topArtists = topArtists,
            topGenres = topGenres,
            duplicates = duplicates,
            unplayedCount = unplayedCount,
        )
    }
}
