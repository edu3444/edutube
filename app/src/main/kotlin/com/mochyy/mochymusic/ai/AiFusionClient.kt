// AiFusionClient.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import androidx.datastore.preferences.core.edit
import com.mochyy.mochymusic.constants.AiProviderKey
import com.mochyy.mochymusic.constants.GeminiApiKey
import com.mochyy.mochymusic.constants.GroqApiKey
import com.mochyy.mochymusic.constants.OpenRouterApiKey
import com.mochyy.mochymusic.constants.OpenRouterBaseUrlKey
import com.mochyy.mochymusic.constants.OpenRouterModelKey
import com.mochyy.mochymusic.constants.TranslateLyricsKey
import com.mochyy.mochymusic.utils.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** what went wrong, said the way the settings screen can show it */
class AiFailure(
    val kind: Kind,
    override val message: String,
    val retryAfterSeconds: Long? = null,
) : Exception(message) {
    enum class Kind { NoKey, NoConsent, Offline, InvalidKey, RateLimited, Budget, Server, BadAddress, BadReply, Unknown }

    val canRetry: Boolean get() = kind == Kind.RateLimited || kind == Kind.Server || kind == Kind.Offline
    val canFailoverModel: Boolean get() = kind == Kind.RateLimited || kind == Kind.BadAddress || kind == Kind.Server
}

/** Result of one-tap Plug & Play activation (Groq or Google Gemini). */
data class AiActivationResult(
    val availableModels: List<String>,
    val selected: SelectedAiModels,
)

typealias GroqActivationResult = AiActivationResult

/** Hints the smart router whether to prefer speed or reasoning quality. */
enum class AiTaskTier { Chat, Fast }

/**
 * The one client every AI feature goes through. Supports Groq and Google Gemini Plug & Play
 * (simultaneously or independently) with automatic key validation, live model detection,
 * per-task model routing, native Gemini audio transcription / Whisper, and automatic failover.
 */
@Singleton
class AiFusionClient @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val budget = AiBudget(context)

    private val client = OkHttpClient.Builder()
        .dispatcher(com.mochyy.mochymusic.utils.AppProxy.dispatcher)
        .connectionPool(com.mochyy.mochymusic.utils.AppProxy.connectionPool)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private class Cached(val at: Long, val text: String)

    private val cache = object : LinkedHashMap<String, Cached>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean = size > 64
    }
    private val cacheMutex = Mutex()
    private val cacheTtlMs = 10 * 60 * 1000L

    // ---------------------------------------------------------------- plug & play groq & gemini

    /**
     * One-tap Groq Plug & Play setup:
     * 1. Validates the API key live against https://api.groq.com/openai/v1/models
     * 2. Detects every available model on the account
     * 3. Auto-selects the best chat, fast, and Whisper models
     * 4. Seals the key with Android Keystore (via SecretPreferences) and enables all AI + synced lyrics features
     */
    suspend fun activateGroq(rawApiKey: String): Result<AiActivationResult> = withContext(Dispatchers.IO) {
        runCatching {
            val key = rawApiKey.trim()
            if (key.isBlank()) {
                throw AiFailure(AiFailure.Kind.NoKey, "Paste your Groq API key first.")
            }
            if (!online()) {
                throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            }
            val models = fetchModels("${AiProviders.GROQ_BASE_URL}/models", key)
            val selected = AiModelSelector.selectForGroq(models)

            context.dataStore.edit { prefs ->
                // Encrypted locally via SecretPreferences (Android Keystore AES-256-GCM)
                prefs[GroqApiKey] = key
                prefs[OpenRouterApiKey] = key
                prefs[AiPrefs.EnabledKey] = true
                prefs[AiPrefs.ConsentKey] = true
                prefs[AiPrefs.ProviderKey] = AiProviders.Groq.id
                prefs[AiPrefs.BaseUrlKey] = ""
                prefs[AiPrefs.ChatModelKey] = selected.chatModel
                prefs[AiPrefs.FastModelKey] = selected.fastModel
                prefs[AiPrefs.TranscribeModelKey] = selected.transcribeModel
                prefs[AiPrefs.AccurateTranscribeModelKey] = selected.accurateTranscribeModel
                prefs[AiPrefs.ModelsCacheKey] = models.joinToString(",")
                prefs[AiPrefs.ConnectionStateKey] = AiPrefs.StateConnected
                prefs[AiPrefs.ConnectionDetailKey] = "${models.size} · ${selected.chatModel}"
                prefs[AiPrefs.LastValidatedAtKey] = System.currentTimeMillis()

                // Auto-wire EduTube's built-in bilingual synced lyrics translation to Groq
                prefs[AiProviderKey] = "Groq"
                prefs[OpenRouterBaseUrlKey] = ""
                prefs[OpenRouterModelKey] = selected.chatModel
                prefs[TranslateLyricsKey] = true
            }
            clearCache()
            AiActivationResult(availableModels = models, selected = selected)
        }.onFailure { error ->
            runCatching {
                context.dataStore.edit { prefs ->
                    prefs[AiPrefs.ConnectionStateKey] = AiPrefs.StateError
                    prefs[AiPrefs.ConnectionDetailKey] = error.message.orEmpty().take(160)
                }
            }
        }
    }

    /** Disconnects Groq, wipes its encrypted key, and falls back to Gemini if Gemini is connected. */
    suspend fun disconnectGroq() = withContext(Dispatchers.IO) {
        context.dataStore.edit { prefs ->
            prefs[GroqApiKey] = ""
            prefs[AiPrefs.EnabledKey] = false
            prefs[AiPrefs.ModelsCacheKey] = ""
            prefs[AiPrefs.ConnectionStateKey] = AiPrefs.StateDisconnected
            prefs[AiPrefs.ConnectionDetailKey] = ""
            prefs[AiPrefs.LastValidatedAtKey] = 0L

            val geminiKey = prefs[GeminiApiKey].orEmpty()
            val geminiReady = prefs[AiPrefs.GeminiEnabledKey] == true &&
                geminiKey.isNotBlank() &&
                prefs[AiPrefs.GeminiConnectionStateKey] == AiPrefs.StateConnected
            if (geminiReady) {
                val geminiModel = prefs[AiPrefs.GeminiChatModelKey].orEmpty().ifBlank { AiProviders.Gemini.chatModel }
                prefs[AiPrefs.ProviderKey] = AiProviders.Gemini.id
                prefs[AiPrefs.BaseUrlKey] = ""
                prefs[AiPrefs.ConsentKey] = true
                prefs[OpenRouterApiKey] = geminiKey
                prefs[AiProviderKey] = "Gemini"
                prefs[OpenRouterBaseUrlKey] = ""
                prefs[OpenRouterModelKey] = geminiModel
                prefs[TranslateLyricsKey] = true
            } else {
                prefs[OpenRouterApiKey] = ""
                prefs[AiPrefs.ConsentKey] = false
                prefs[TranslateLyricsKey] = false
            }
        }
        clearCache()
    }

    /**
     * One-tap Google Gemini Plug & Play setup:
     * 1. Validates the API key live against https://generativelanguage.googleapis.com/v1beta/models
     * 2. Detects available Gemini models supporting generateContent
     * 3. Auto-selects the best chat, fast, and multimodal audio models
     * 4. Seals the key with Android Keystore and wires synced bilingual lyrics + all AI features
     */
    suspend fun activateGemini(rawApiKey: String): Result<AiActivationResult> = withContext(Dispatchers.IO) {
        runCatching {
            val key = rawApiKey.trim()
            if (key.isBlank()) {
                throw AiFailure(AiFailure.Kind.NoKey, "Paste your Google Gemini API key first.")
            }
            if (!online()) {
                throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            }
            val models = fetchGeminiModels(key)
            val selected = AiModelSelector.selectForGemini(models)

            context.dataStore.edit { prefs ->
                prefs[GeminiApiKey] = key
                prefs[OpenRouterApiKey] = key
                prefs[AiPrefs.ProviderKey] = AiProviders.Gemini.id
                prefs[AiPrefs.BaseUrlKey] = ""
                prefs[AiPrefs.EnabledKey] = true
                prefs[AiPrefs.ConsentKey] = true
                prefs[AiPrefs.GeminiEnabledKey] = true
                prefs[AiPrefs.GeminiChatModelKey] = selected.chatModel
                prefs[AiPrefs.GeminiFastModelKey] = selected.fastModel
                prefs[AiPrefs.GeminiTranscribeModelKey] = selected.transcribeModel
                prefs[AiPrefs.GeminiModelsCacheKey] = models.joinToString(",")
                prefs[AiPrefs.GeminiConnectionStateKey] = AiPrefs.StateConnected
                prefs[AiPrefs.GeminiConnectionDetailKey] = "${models.size} · ${selected.chatModel}"
                prefs[AiPrefs.GeminiLastValidatedAtKey] = System.currentTimeMillis()

                // Auto-wire EduTube's built-in bilingual synced lyrics translation to Gemini
                prefs[AiProviderKey] = "Gemini"
                prefs[OpenRouterBaseUrlKey] = ""
                prefs[OpenRouterModelKey] = selected.chatModel
                prefs[TranslateLyricsKey] = true
            }
            clearCache()
            AiActivationResult(availableModels = models, selected = selected)
        }.onFailure { error ->
            runCatching {
                context.dataStore.edit { prefs ->
                    prefs[AiPrefs.GeminiConnectionStateKey] = AiPrefs.StateError
                    prefs[AiPrefs.GeminiConnectionDetailKey] = error.message.orEmpty().take(160)
                }
            }
        }
    }

    /** Disconnects Gemini, wipes its encrypted key, and falls back to Groq if Groq is connected. */
    suspend fun disconnectGemini() = withContext(Dispatchers.IO) {
        context.dataStore.edit { prefs ->
            prefs[GeminiApiKey] = ""
            prefs[AiPrefs.GeminiEnabledKey] = false
            prefs[AiPrefs.GeminiModelsCacheKey] = ""
            prefs[AiPrefs.GeminiConnectionStateKey] = AiPrefs.StateDisconnected
            prefs[AiPrefs.GeminiConnectionDetailKey] = ""
            prefs[AiPrefs.GeminiLastValidatedAtKey] = 0L

            val groqKey = prefs[GroqApiKey].orEmpty()
            val groqReady = groqKey.isNotBlank() && prefs[AiPrefs.ConnectionStateKey] == AiPrefs.StateConnected
            if (groqReady) {
                val groqModel = prefs[AiPrefs.ChatModelKey].orEmpty().ifBlank { AiProviders.Groq.chatModel }
                prefs[AiPrefs.ProviderKey] = AiProviders.Groq.id
                prefs[AiPrefs.BaseUrlKey] = ""
                prefs[AiPrefs.EnabledKey] = true
                prefs[AiPrefs.ConsentKey] = true
                prefs[OpenRouterApiKey] = groqKey
                prefs[AiProviderKey] = "Groq"
                prefs[OpenRouterBaseUrlKey] = ""
                prefs[OpenRouterModelKey] = groqModel
                prefs[TranslateLyricsKey] = true
            } else {
                prefs[OpenRouterApiKey] = ""
                prefs[AiPrefs.EnabledKey] = false
                prefs[AiPrefs.ConsentKey] = false
                prefs[TranslateLyricsKey] = false
            }
        }
        clearCache()
    }

    /** Switches active AI engine between connected providers ("groq" or "gemini") in one tap. */
    suspend fun switchActiveProvider(providerId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = AiProviders.of(providerId)
            context.dataStore.edit { prefs ->
                when (target.id) {
                    AiProviders.Gemini.id -> {
                        val key = prefs[GeminiApiKey].orEmpty()
                        if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Connect Google Gemini first.")
                        val model = prefs[AiPrefs.GeminiChatModelKey].orEmpty().ifBlank { AiProviders.Gemini.chatModel }
                        prefs[AiPrefs.ProviderKey] = AiProviders.Gemini.id
                        prefs[AiPrefs.BaseUrlKey] = ""
                        prefs[AiPrefs.GeminiEnabledKey] = true
                        prefs[AiPrefs.ConsentKey] = true
                        prefs[OpenRouterApiKey] = key
                        prefs[AiProviderKey] = "Gemini"
                        prefs[OpenRouterBaseUrlKey] = ""
                        prefs[OpenRouterModelKey] = model
                        prefs[TranslateLyricsKey] = true
                    }
                    AiProviders.Groq.id -> {
                        val key = prefs[GroqApiKey].orEmpty().ifBlank { prefs[OpenRouterApiKey].orEmpty() }
                        if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Connect Groq first.")
                        val model = prefs[AiPrefs.ChatModelKey].orEmpty().ifBlank { AiProviders.Groq.chatModel }
                        prefs[GroqApiKey] = key
                        prefs[AiPrefs.ProviderKey] = AiProviders.Groq.id
                        prefs[AiPrefs.BaseUrlKey] = ""
                        prefs[AiPrefs.EnabledKey] = true
                        prefs[AiPrefs.ConsentKey] = true
                        prefs[OpenRouterApiKey] = key
                        prefs[AiProviderKey] = "Groq"
                        prefs[OpenRouterBaseUrlKey] = ""
                        prefs[OpenRouterModelKey] = model
                        prefs[TranslateLyricsKey] = true
                    }
                    else -> {
                        prefs[AiPrefs.ProviderKey] = target.id
                    }
                }
            }
            clearCache()
        }
    }

    /** Re-validates the stored key and refreshes auto-selected models without needing to re-paste. */
    suspend fun refreshConnection(): Result<AiActivationResult> = withContext(Dispatchers.IO) {
        val config = context.aiConfig()
        val key = context.aiKey()
        if (key.isBlank()) {
            return@withContext Result.failure(AiFailure(AiFailure.Kind.NoKey, "No API key is saved yet."))
        }
        if (config.provider.isGemini) {
            return@withContext activateGemini(key)
        }
        if (config.provider.isGroq && config.baseUrl == AiProviders.GROQ_BASE_URL) {
            return@withContext activateGroq(key)
        }
        runCatching {
            val models = fetchModels(config.modelsUrl, key)
            val selected = AiModelSelector.selectForGroq(models)
            context.dataStore.edit { prefs ->
                prefs[AiPrefs.ModelsCacheKey] = models.joinToString(",")
                prefs[AiPrefs.ConnectionStateKey] = AiPrefs.StateConnected
                prefs[AiPrefs.ConnectionDetailKey] = "${models.size} · ${config.chatModel}"
                prefs[AiPrefs.LastValidatedAtKey] = System.currentTimeMillis()
            }
            AiActivationResult(availableModels = models, selected = selected)
        }
    }

    // ---------------------------------------------------------------- chat

    suspend fun chat(
        messages: List<AiMessage>,
        temperature: Float? = null,
        maxTokens: Int = 1200,
        json: Boolean = false,
        purpose: String = "chat",
        tier: AiTaskTier = AiTaskTier.Chat,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val config = context.aiConfig()
            val rawKey = context.aiKey()
            val key = if (config.provider.isLocal && rawKey.isBlank()) "ollama" else rawKey
            if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Activate Groq or Gemini AI in Settings → Artificial Intelligence first.")
            if (!config.consent || !config.enabled) throw AiFailure(AiFailure.Kind.NoConsent, "Activate Groq or Gemini AI in Settings → Artificial Intelligence first.")
            if (!config.provider.isLocal && !online()) throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            val url = config.chatUrl.toHttpUrlOrNull()
                ?: throw AiFailure(AiFailure.Kind.BadAddress, "The API address is not a valid URL.")
            if (!com.mochyy.mochymusic.api.TranslationProviders.allowsUrl(url)) {
                throw AiFailure(AiFailure.Kind.BadAddress, "The API address must use HTTPS (plain http only works for your own computer or home network).")
            }

            val candidates = config.chatCandidates(preferFast = tier == AiTaskTier.Fast)
                .ifEmpty { throw AiFailure(AiFailure.Kind.BadAddress, "No model is available for $purpose.") }

            val cacheKey = buildString {
                append(config.provider.id); append('\u0000')
                append(tier.name); append('\u0000'); append(temperature ?: config.temperature); append('\u0000')
                messages.forEach { append(it.role); append(':'); append(it.content); append('\u0000') }
            }
            cacheMutex.withLock {
                val hit = cache[cacheKey]
                if (hit != null && System.currentTimeMillis() - hit.at < cacheTtlMs) return@withContext Result.success(hit.text)
            }

            if (!budget.allow()) {
                throw AiFailure(AiFailure.Kind.Budget, "Today's AI request budget is used up. Raise it in AI settings or try tomorrow.")
            }

            var lastFailure: AiFailure? = null
            // Smart automatic model failover: tries up to 3 compatible models automatically on rate limit / deprecation
            for (model in candidates.take(3)) {
                val body = JSONObject().apply {
                    put("model", model)
                    put("messages", JSONArray().apply {
                        messages.forEach { m -> put(JSONObject().put("role", m.role).put("content", m.content)) }
                    })
                    put("temperature", (temperature ?: config.temperature).coerceIn(0f, 1.5f).toDouble())
                    put("max_tokens", maxTokens.coerceIn(64, 8000))
                    if (json) {
                        put("response_format", JSONObject().put("type", "json_object"))
                    }
                }
                try {
                    AiRateGate.pass()
                    budget.record()
                    val text = postWithRetry(url.toString(), key, body.toString(), purpose)
                    cacheMutex.withLock { cache[cacheKey] = Cached(System.currentTimeMillis(), text) }
                    if (model != candidates.first()) {
                        // Remember the healthy fallback model so subsequent calls succeed immediately
                        runCatching {
                            context.dataStore.edit { prefs ->
                                if (config.provider.isGemini) {
                                    if (tier == AiTaskTier.Fast) prefs[AiPrefs.GeminiFastModelKey] = model
                                    else {
                                        prefs[AiPrefs.GeminiChatModelKey] = model
                                        prefs[OpenRouterModelKey] = model
                                    }
                                } else {
                                    if (tier == AiTaskTier.Fast) prefs[AiPrefs.FastModelKey] = model
                                    else {
                                        prefs[AiPrefs.ChatModelKey] = model
                                        if (config.provider.isGroq) prefs[OpenRouterModelKey] = model
                                    }
                                }
                            }
                        }
                    }
                    return@runCatching text
                } catch (e: AiFailure) {
                    lastFailure = e
                    if (e.kind == AiFailure.Kind.InvalidKey || e.kind == AiFailure.Kind.Offline || !e.canFailoverModel) {
                        throw e
                    }
                }
            }
            throw lastFailure ?: AiFailure(AiFailure.Kind.Unknown, "The $purpose request failed.")
        }
    }

    /** one conversational turn built from the callers' own system prompt */
    suspend fun ask(system: String, turns: List<AiMessage>, maxTokens: Int = 1000): Result<String> =
        chat(listOf(AiMessage.system(system)) + turns, maxTokens = maxTokens, purpose = "assistant", tier = AiTaskTier.Chat)

    // ---------------------------------------------------------------- models

    /** the provider's own list, so "check availability" is a real call and not a hardcoded list */
    suspend fun listModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val config = context.aiConfig()
            val key = context.aiKey()
            if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Add an API key first.")
            if (!online()) throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            if (config.provider.isGemini) fetchGeminiModels(key) else fetchModels(config.modelsUrl, key)
        }
    }

    private suspend fun fetchGeminiModels(key: String): List<String> {
        val url = "${AiProviders.GEMINI_NATIVE_BASE_URL}/models".toHttpUrlOrNull()
            ?: throw AiFailure(AiFailure.Kind.BadAddress, "The Gemini models address is not valid.")
        AiRateGate.pass()
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", key)
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw failureFor(response.code, body, response.header("Retry-After"))
                val data = JSONObject(body).optJSONArray("models") ?: JSONArray()
                val out = LinkedHashSet<String>()
                for (i in 0 until data.length()) {
                    val obj = data.optJSONObject(i) ?: continue
                    val methods = obj.optJSONArray("supportedGenerationMethods")
                    val supportsGenerate = if (methods == null) {
                        true
                    } else {
                        (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                    }
                    if (!supportsGenerate) continue
                    val id = AiModelSelector.normalizeGeminiModelId(obj.optString("name"))
                    if (id.isNotBlank()) out += id
                }
                return out.sorted()
            }
        } catch (e: AiFailure) {
            throw e
        } catch (e: IOException) {
            throw AiFailure(AiFailure.Kind.Offline, "Could not reach ${url.host}: ${e.message ?: "network error"}")
        }
    }

    private suspend fun fetchModels(modelsUrl: String, key: String): List<String> {
        val url = modelsUrl.toHttpUrlOrNull()
            ?: throw AiFailure(AiFailure.Kind.BadAddress, "The API address is not a valid URL.")
        if (!com.mochyy.mochymusic.api.TranslationProviders.allowsUrl(url)) {
            throw AiFailure(AiFailure.Kind.BadAddress, "The API address must use HTTPS.")
        }
        AiRateGate.pass()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw failureFor(response.code, body, response.header("Retry-After"))
                val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
                return (0 until data.length()).mapNotNull { i ->
                    data.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }
                }.distinct().sorted()
            }
        } catch (e: AiFailure) {
            throw e
        } catch (e: IOException) {
            throw AiFailure(AiFailure.Kind.Offline, "Could not reach ${url.host}: ${e.message ?: "network error"}")
        }
    }

    // ---------------------------------------------------------------- speech

    /** uploads a finished wav and gets the words back; supports Groq Whisper and native Gemini multimodal audio with cross-provider fallback */
    suspend fun transcribe(
        wav: ByteArray,
        model: String = "",
        language: String? = null,
        prompt: String? = null,
        accurate: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val config = context.aiConfig()
            val rawKey = context.aiKey()
            val key = if (config.provider.isLocal && rawKey.isBlank()) "ollama" else rawKey
            if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Activate Groq or Gemini AI in Settings → Artificial Intelligence first.")
            if (!config.consent || !config.enabled) throw AiFailure(AiFailure.Kind.NoConsent, "Activate Groq or Gemini AI in Settings → Artificial Intelligence first.")
            if (!config.provider.isLocal && !online()) throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            if (!budget.allow()) throw AiFailure(AiFailure.Kind.Budget, "Today's AI request budget is used up.")

            if (config.provider.isGemini) {
                val candidates = buildList {
                    if (model.isNotBlank()) add(AiModelSelector.normalizeGeminiModelId(model))
                    config.transcribeCandidates(accurate).forEach { if (it !in this) add(it) }
                }
                return@runCatching try {
                    transcribeWithGemini(wav, candidates, key, language, prompt)
                } catch (geminiErr: AiFailure) {
                    val fallbackGroqKey = context.groqKey()
                    if (fallbackGroqKey.isNotBlank() && geminiErr.kind != AiFailure.Kind.Offline) {
                        val groqModels = AiModelSelector.selectForGroq(emptyList()).transcribeFallbacks
                        transcribeWithWhisper(
                            wav = wav,
                            transcribeUrl = "${AiProviders.GROQ_BASE_URL}/audio/transcriptions",
                            candidates = groqModels,
                            key = fallbackGroqKey,
                            language = language,
                            prompt = prompt,
                        )
                    } else {
                        throw geminiErr
                    }
                }
            }

            val candidates = buildList {
                if (model.isNotBlank()) add(model)
                config.transcribeCandidates(accurate).forEach { if (it !in this) add(it) }
            }
            try {
                transcribeWithWhisper(wav, config.transcribeUrl, candidates, key, language, prompt)
            } catch (whisperErr: AiFailure) {
                val fallbackGeminiKey = context.geminiKey()
                if (fallbackGeminiKey.isNotBlank() && whisperErr.kind != AiFailure.Kind.Offline) {
                    val geminiModels = AiModelSelector.selectForGemini(emptyList()).transcribeFallbacks
                    transcribeWithGemini(wav, geminiModels, fallbackGeminiKey, language, prompt)
                } else {
                    throw whisperErr
                }
            }
        }
    }

    private suspend fun transcribeWithWhisper(
        wav: ByteArray,
        transcribeUrl: String,
        candidates: List<String>,
        key: String,
        language: String?,
        prompt: String?,
    ): String {
        val url = transcribeUrl.toHttpUrlOrNull()
            ?: throw AiFailure(AiFailure.Kind.BadAddress, "The API address is not a valid URL.")
        if (!com.mochyy.mochymusic.api.TranslationProviders.allowsUrl(url)) {
            throw AiFailure(AiFailure.Kind.BadAddress, "The API address must use HTTPS.")
        }
        var lastFailure: AiFailure? = null
        for (candidate in candidates.take(2)) {
            val media = "audio/wav".toMediaType()
            val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "speech.wav", wav.toRequestBody(media))
                .addFormDataPart("model", candidate)
                .addFormDataPart("response_format", "json")
                .addFormDataPart("temperature", "0")
            if (!language.isNullOrBlank()) builder.addFormDataPart("language", language)
            if (!prompt.isNullOrBlank()) builder.addFormDataPart("prompt", prompt.take(220))

            try {
                AiRateGate.pass()
                budget.record()
                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $key")
                    .post(builder.build())
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw failureFor(response.code, body, response.header("Retry-After"))
                    return JSONObject(body).optString("text").trim()
                        .ifBlank { throw AiFailure(AiFailure.Kind.BadReply, "The transcription came back empty.") }
                }
            } catch (e: AiFailure) {
                lastFailure = e
                if (e.kind == AiFailure.Kind.InvalidKey || e.kind == AiFailure.Kind.Offline || !e.canFailoverModel) {
                    throw e
                }
            } catch (e: IOException) {
                throw AiFailure(AiFailure.Kind.Offline, "Could not reach ${url.host}: ${e.message ?: "network error"}")
            }
        }
        throw lastFailure ?: AiFailure(AiFailure.Kind.Unknown, "Transcription failed.")
    }

    private suspend fun transcribeWithGemini(
        wav: ByteArray,
        candidates: List<String>,
        key: String,
        language: String?,
        prompt: String?,
    ): String {
        val b64 = Base64.encodeToString(wav, Base64.NO_WRAP)
        val instruction = buildString {
            append("Transcribe this audio verbatim. Return ONLY the spoken words, with no commentary or quotes.")
            if (!language.isNullOrBlank()) append(" Language hint: $language.")
            if (!prompt.isNullOrBlank()) append(" Context: ${prompt.take(200)}")
        }
        var lastFailure: AiFailure? = null
        for (candidate in candidates.take(2)) {
            val cleanModel = AiModelSelector.normalizeGeminiModelId(candidate)
            val url = "${AiProviders.GEMINI_NATIVE_BASE_URL}/models/$cleanModel:generateContent".toHttpUrlOrNull()
                ?: throw AiFailure(AiFailure.Kind.BadAddress, "The Gemini transcription URL is invalid.")
            val payload = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", instruction))
                            put(JSONObject().put("inline_data", JSONObject().apply {
                                put("mime_type", "audio/wav")
                                put("data", b64)
                            }))
                        })
                    })
                })
                put("generationConfig", JSONObject().put("temperature", 0.0))
            }
            try {
                AiRateGate.pass()
                budget.record()
                val request = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", key)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw failureFor(response.code, body, response.header("Retry-After"))
                    val root = JSONObject(body)
                    val parts = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    val text = buildString {
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                                if (partText.isNotBlank()) append(partText)
                            }
                        }
                    }.trim()
                    if (text.isNotBlank()) return text
                    throw AiFailure(AiFailure.Kind.BadReply, "The Gemini transcription came back empty.")
                }
            } catch (e: AiFailure) {
                lastFailure = e
                if (e.kind == AiFailure.Kind.InvalidKey || e.kind == AiFailure.Kind.Offline || !e.canFailoverModel) {
                    throw e
                }
            } catch (e: IOException) {
                throw AiFailure(AiFailure.Kind.Offline, "Could not reach ${url.host}: ${e.message ?: "network error"}")
            }
        }
        throw lastFailure ?: AiFailure(AiFailure.Kind.Unknown, "Gemini transcription failed.")
    }

    /**
     * Synthesizes natural neural speech using Gemini TTS (24 kHz 16-bit mono PCM) when a Gemini key
     * is connected. Uses header x-goog-api-key and never exposes the key in the URL.
     */
    suspend fun synthesizeGeminiSpeech(
        text: String,
        voiceName: String = AiPrefs.DefaultGeminiVoice,
        languageName: String = AiPrefs.DefaultResponseLanguage,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = text.trim().take(1200)
            if (clean.isBlank()) throw AiFailure(AiFailure.Kind.BadReply, "Nothing to speak.")
            val key = context.geminiKey()
            if (key.isBlank()) throw AiFailure(AiFailure.Kind.NoKey, "Connect Google Gemini for neural voice.")
            if (!online()) throw AiFailure(AiFailure.Kind.Offline, "No internet connection right now.")
            if (!budget.allow()) throw AiFailure(AiFailure.Kind.Budget, "Today's AI request budget is used up.")

            val cachedModels = context.dataStore.data.first()[AiPrefs.GeminiModelsCacheKey].orEmpty()
                .split(',').map { it.trim() }.filter { it.isNotBlank() }
            val ttsModel = cachedModels.firstOrNull { it.equals("gemini-2.5-flash-preview-tts", ignoreCase = true) }
                ?: cachedModels.firstOrNull { it.contains("tts", ignoreCase = true) }
                ?: "gemini-2.5-flash-preview-tts"

            val url = "${AiProviders.GEMINI_NATIVE_BASE_URL}/models/$ttsModel:generateContent".toHttpUrlOrNull()
                ?: throw AiFailure(AiFailure.Kind.BadAddress, "Invalid Gemini TTS URL.")

            val payload = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(
                                JSONObject().put(
                                    "text",
                                    "Read aloud naturally and expressively in $languageName (speak only the text, no intro):\n$clean",
                                ),
                            )
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put("speechConfig", JSONObject().apply {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", voiceName.ifBlank { AiPrefs.DefaultGeminiVoice })
                            })
                        })
                    })
                })
            }

            AiRateGate.pass()
            budget.record()
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(jsonType))
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw failureFor(response.code, body, response.header("Retry-After"))
                val parts = JSONObject(body).optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                        val b64 = inline?.optString("data").orEmpty()
                        if (b64.isNotBlank()) {
                            return@runCatching Base64.decode(b64, Base64.DEFAULT)
                        }
                    }
                }
                throw AiFailure(AiFailure.Kind.BadReply, "Gemini TTS returned no audio.")
            }
        }
    }

    // ---------------------------------------------------------------- internals

    private suspend fun postWithRetry(url: String, key: String, body: String, purpose: String): String {
        var attempt = 0
        var last: AiFailure? = null
        while (attempt < 3) {
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $key")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(body.toRequestBody(jsonType))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (response.isSuccessful) return readReply(text)
                    val failure = failureFor(response.code, text, response.header("Retry-After"))
                    if (!failure.canRetry || response.code == 401 || response.code == 403) throw failure
                    last = failure
                }
            } catch (e: AiFailure) {
                throw e
            } catch (e: IOException) {
                last = AiFailure(AiFailure.Kind.Offline, "Could not reach ${url.substringAfter("://").substringBefore('/')}: ${e.message ?: "network error"}")
            }
            attempt++
            if (attempt < 3) {
                val wait = backoffMs(attempt, last?.retryAfterSeconds)
                delay(wait)
            }
        }
        throw last ?: AiFailure(AiFailure.Kind.Unknown, "The $purpose request failed.")
    }

    private fun readReply(text: String): String {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: throw AiFailure(AiFailure.Kind.BadReply, "The model reply wasn't JSON.")
        val error = root.optJSONObject("error")
        if (error != null) throw AiFailure(AiFailure.Kind.Server, error.optString("message").ifBlank { "The provider refused the request." })
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw AiFailure(AiFailure.Kind.BadReply, "The model sent no answer.")
        val message = choice.optJSONObject("message")
        val content = message?.optString("content").orEmpty().trim()
        if (content.isNotEmpty()) return content
        // gpt-oss on groq can put everything in a reasoning field and leave content empty
        val reasoning = message?.optString("reasoning").orEmpty().trim()
        if (reasoning.isNotEmpty()) return reasoning.substringAfterLast("</think>").trim().ifBlank { reasoning }
        val refusal = message?.optString("refusal").orEmpty().trim()
        if (refusal.isNotEmpty()) throw AiFailure(AiFailure.Kind.Server, refusal)
        throw AiFailure(AiFailure.Kind.BadReply, "The model sent an empty answer.")
    }

    private fun failureFor(code: Int, body: String, retryAfter: String?): AiFailure {
        val detail = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val seconds = retryAfter?.toLongOrNull()
        return when (code) {
            401, 403 -> AiFailure(AiFailure.Kind.InvalidKey, detail ?: "Invalid API key. Check it in Settings → Artificial Intelligence → Groq.")
            429 -> AiFailure(AiFailure.Kind.RateLimited, detail ?: "Rate limit reached. Switching or retrying automatically.", seconds)
            in 500..599 -> AiFailure(AiFailure.Kind.Server, detail ?: "The AI server had a temporary error (HTTP $code).", seconds)
            400, 404, 422 -> AiFailure(AiFailure.Kind.BadAddress, detail ?: "The provider rejected the request (HTTP $code).")
            else -> AiFailure(AiFailure.Kind.Unknown, detail ?: "The provider answered HTTP $code.")
        }
    }

    private fun backoffMs(attempt: Int, retryAfterSeconds: Long?): Long {
        if (retryAfterSeconds != null && retryAfterSeconds in 1..60) return retryAfterSeconds * 1000
        val base = 500L shl (attempt - 1).coerceIn(0, 4)
        return (base + (0..250).random()).coerceAtMost(8000)
    }

    private fun online(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ---------------------------------------------------------------- cache

    suspend fun clearCache() = cacheMutex.withLock { cache.clear() }
}
