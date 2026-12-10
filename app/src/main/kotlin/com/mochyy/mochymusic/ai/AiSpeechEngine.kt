// AiSpeechEngine.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Complementary on-device speech synthesis engine (Android TextToSpeech) used for features Groq
 * does not handle directly, such as speaking translated content and reading assistant answers aloud.
 */
@Singleton
class AiSpeechEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    @Volatile
    private var pendingSpeak: Pair<String, Locale>? = null

    private fun ensureInit() {
        if (tts != null) return
        synchronized(this) {
            if (tts != null) return
            tts = TextToSpeech(context) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    val queued = pendingSpeak
                    pendingSpeak = null
                    if (queued != null) speakNow(queued.first, queued.second)
                }
            }
        }
    }

    fun speak(text: String, languageName: String = "") {
        val clean = text.trim()
        if (clean.isBlank()) return
        val locale = localeFor(languageName)
        if (ready && tts != null) {
            speakNow(clean, locale)
        } else {
            pendingSpeak = clean to locale
            ensureInit()
        }
    }

    fun stop() {
        pendingSpeak = null
        runCatching { tts?.stop() }
    }

    private fun speakNow(text: String, locale: Locale) {
        val engine = tts ?: return
        runCatching {
            val res = engine.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.getDefault()
            }
            engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, "edutube_ai_${System.currentTimeMillis()}")
        }
    }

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
            else -> Locale.getDefault()
        }
    }
}
