// AiSpeechEngine.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hybrid natural voice engine for EduTube AI:
 * 1) Gemini Neural TTS (when Gemini key is connected & mode is Auto/Gemini) producing warm 24 kHz audio
 * 2) Best available high-quality Neural/HD Android TextToSpeech voice as seamless offline/Groq fallback
 * Ducks music volume smoothly while speaking and restores focus immediately on completion or stop().
 */
@Singleton
class AiSpeechEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: AiFusionClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    @Volatile
    private var pendingAndroidSpeak: Triple<String, Locale, AiConfig>? = null
    @Volatile
    private var speakJob: Job? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private fun ensureInit() {
        if (tts != null) return
        synchronized(this) {
            if (tts != null) return
            tts = TextToSpeech(context) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.value = false
                            abandonAudioFocus()
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _isSpeaking.value = false
                            abandonAudioFocus()
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            _isSpeaking.value = false
                            abandonAudioFocus()
                        }
                    })
                    val queued = pendingAndroidSpeak
                    pendingAndroidSpeak = null
                    if (queued != null) speakAndroidNow(queued.first, queued.second, queued.third)
                }
            }
        }
    }

    fun speak(text: String, languageName: String = "") {
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return
        stop()

        speakJob = scope.launch {
            val config = runCatching { context.aiConfig() }.getOrNull()
            val targetLanguage = languageName.ifBlank { config?.responseLanguage ?: AiPrefs.DefaultResponseLanguage }
            val locale = localeFor(targetLanguage)
            val voiceMode = config?.voiceMode ?: AiVoiceMode.AUTO

            val canTryGemini = voiceMode != AiVoiceMode.ANDROID &&
                runCatching { context.geminiKey().isNotBlank() }.getOrDefault(false)

            if (canTryGemini) {
                val pcm = client.synthesizeGeminiSpeech(
                    text = clean,
                    voiceName = config?.geminiVoice ?: AiPrefs.DefaultGeminiVoice,
                    languageName = targetLanguage,
                ).getOrNull()

                if (pcm != null && pcm.size >= 64 && isActive) {
                    playPcm24kMono(pcm)
                    return@launch
                }
            }

            if (!isActive) return@launch
            withContext(Dispatchers.Main) {
                if (ready && tts != null) {
                    speakAndroidNow(clean, locale, config)
                } else {
                    pendingAndroidSpeak = Triple(clean, locale, config ?: defaultFallbackConfig())
                    ensureInit()
                }
            }
        }
    }

    fun stop() {
        speakJob?.cancel()
        speakJob = null
        pendingAndroidSpeak = null
        runCatching {
            activeTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
                track.release()
            }
        }
        activeTrack = null
        runCatching { tts?.stop() }
        abandonAudioFocus()
        _isSpeaking.value = false
    }

    private suspend fun playPcm24kMono(pcm: ByteArray) = withContext(Dispatchers.IO) {
        val sampleRate = 24_000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return@withContext
        }

        activeTrack = track
        requestDuckFocus()
        _isSpeaking.value = true
        try {
            track.play()
            var offset = 0
            val chunkSize = minBuf
            while (coroutineContext.isActive && offset < pcm.size) {
                val toWrite = minOf(chunkSize, pcm.size - offset)
                val written = track.write(pcm, offset, toWrite)
                if (written <= 0) break
                offset += written
            }
            if (coroutineContext.isActive) {
                runCatching { track.stop() }
            }
        } finally {
            activeTrack = null
            runCatching { track.release() }
            abandonAudioFocus()
            _isSpeaking.value = false
        }
    }

    private fun speakAndroidNow(text: String, locale: Locale, config: AiConfig?) {
        val engine = tts ?: return
        runCatching {
            val res = engine.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.getDefault()
            }
            pickBestAndroidVoice(engine, locale, config?.androidVoiceName.orEmpty())?.let { voice ->
                runCatching { engine.voice = voice }
            }
            val rate = (config?.voiceRate ?: AiPrefs.DefaultVoiceRate).coerceIn(0.8f, 1.3f)
            engine.setSpeechRate(rate)
            engine.setPitch(0.98f)
            requestDuckFocus()
            _isSpeaking.value = true
            engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, "edutube_ai_${System.currentTimeMillis()}")
        }.onFailure {
            _isSpeaking.value = false
            abandonAudioFocus()
        }
    }

    private fun pickBestAndroidVoice(engine: TextToSpeech, locale: Locale, preferredName: String): Voice? {
        val voices = runCatching { engine.voices }.getOrNull()?.toList().orEmpty()
        if (voices.isEmpty()) return null
        if (preferredName.isNotBlank()) {
            voices.firstOrNull { it.name == preferredName }?.let { return it }
        }
        val onlineNow = isOnline()
        return voices
            .filter { it.locale.language.equals(locale.language, ignoreCase = true) }
            .filter { onlineNow || !it.isNetworkConnectionRequired }
            .maxByOrNull { voice ->
                var score = 0
                if (voice.quality >= Voice.QUALITY_VERY_HIGH) score += 40
                else if (voice.quality >= Voice.QUALITY_HIGH) score += 25
                val lower = voice.name.lowercase(Locale.ROOT)
                if (lower.contains("neural") || lower.contains("studio") || lower.contains("wavenet") || lower.contains("network") || lower.contains("-x-")) {
                    score += 20
                }
                if (voice.locale.country.equals(locale.country, ignoreCase = true)) score += 12
                if (!voice.isNetworkConnectionRequired) score += 4
                score
            }
    }

    private fun requestDuckFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .build()
                focusRequest = req
                manager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { manager.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(null)
            }
        }
    }

    private fun isOnline(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun cleanForSpeech(raw: String): String = raw
        .replace(Regex("[*#`~_>]+"), " ")
        .replace("→", ", ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun defaultFallbackConfig(): AiConfig = AiConfig(
        enabled = false,
        provider = AiProviders.Groq,
        baseUrl = AiProviders.GROQ_BASE_URL,
        chatModel = AiProviders.Groq.chatModel,
        fastModel = AiProviders.Groq.chatModel,
        transcribeModel = AiProviders.Groq.transcribeModel,
        accurateTranscribeModel = "whisper-large-v3",
        availableModels = emptyList(),
        temperature = AiPrefs.DefaultTemperature,
        consent = false,
        djLevel = DjIntervention.BALANCED,
        budget = AiPrefs.DefaultBudget,
        connectionState = AiPrefs.StateDisconnected,
        connectionDetail = "",
        spokenTargetLanguage = AiPrefs.DefaultResponseLanguage,
    )

    companion object {
        fun localeFor(languageName: String): Locale = when (languageName.trim().lowercase(Locale.ROOT)) {
            "spanish", "español", "es" -> Locale("es", "ES")
            "english", "inglés", "ingles", "en" -> Locale.US
            "french", "français", "francés", "fr" -> Locale.FRANCE
            "german", "deutsch", "alemán", "de" -> Locale.GERMANY
            "italian", "italiano", "it" -> Locale.ITALY
            "portuguese", "português", "portugués", "pt" -> Locale("pt", "BR")
            "japanese", "日本語", "japonés", "ja" -> Locale.JAPAN
            "korean", "한국어", "coreano", "ko" -> Locale.KOREA
            "chinese", "中文", "chino", "zh" -> Locale.SIMPLIFIED_CHINESE
            else -> Locale("es", "ES")
        }
    }
}
