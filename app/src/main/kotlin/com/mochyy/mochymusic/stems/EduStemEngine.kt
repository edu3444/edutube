package com.mochyy.mochymusic.stems

import android.content.Context
import android.os.Environment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow

enum class StemChannel(val index: Int, val labelEs: String, val labelEn: String) {
    VOCALS(0, "Voz", "Vocals"),
    DRUMS(1, "Batería", "Drums"),
    BASS(2, "Bajo", "Bass"),
    PIANO(3, "Piano", "Piano"),
    GUITAR(4, "Guitarra", "Guitar"),
    OTHER(5, "Otros instrumentos", "Other"),
}

enum class StemQuickMode {
    ORIGINAL,
    KARAOKE,
    ACAPELLA,
    CUSTOM,
}

enum class StemProcessingBackend {
    LOCAL_DSP,
    REMOTE_DEMUCS,
}

@Serializable
data class StemMixPreset(
    val name: String,
    val vocals: Float = 1f,
    val drums: Float = 1f,
    val bass: Float = 1f,
    val piano: Float = 1f,
    val guitar: Float = 1f,
    val other: Float = 1f,
)

data class EduStemState(
    val enabled: Boolean = false,
    val gains: List<Float> = listOf(1f, 1f, 1f, 1f, 1f, 1f),
    val soloChannel: StemChannel? = null,
    val quickMode: StemQuickMode = StemQuickMode.ORIGINAL,
    val pitchSemitones: Int = 0,
    val playbackSpeed: Float = 1f,
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    val loopEnabled: Boolean = false,
    val isRecordingWav: Boolean = false,
    val lastExportedWavPath: String? = null,
    val backend: StemProcessingBackend = StemProcessingBackend.LOCAL_DSP,
    val remoteDemucsUrl: String = "",
    val customPresets: List<StemMixPreset> = emptyList(),
) {
    fun effectiveGain(channel: StemChannel): Float {
        if (!enabled) return 1f
        val solo = soloChannel
        if (solo != null) {
            return if (solo == channel) gains[channel.index].coerceIn(0f, 1.5f) else 0f
        }
        return gains[channel.index].coerceIn(0f, 1.5f)
    }

    val isNeutral: Boolean
        get() = !enabled || (soloChannel == null && gains.all { kotlin.math.abs(it - 1f) < 0.01f })

    val pitchFactor: Float
        get() = 2.0.pow(pitchSemitones / 12.0).toFloat()
}

@Singleton
class EduStemEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences("edutube_stem_studio", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<EduStemState> = _state.asStateFlow()

    // Lock-free hot-path fields read directly by the audio render thread (zero allocations)
    @Volatile var activeForAudio: Boolean = false
        private set
    @Volatile var gainVocals: Float = 1f
        private set
    @Volatile var gainDrums: Float = 1f
        private set
    @Volatile var gainBass: Float = 1f
        private set
    @Volatile var gainPiano: Float = 1f
        private set
    @Volatile var gainGuitar: Float = 1f
        private set
    @Volatile var gainOther: Float = 1f
        private set

    // Real-time lock-free stem energy meters (0f..1f) written by audio thread, read by UI waveforms & ARC Reactor
    @Volatile var liveMetersEnabled: Boolean = false
    @Volatile var meterVocals: Float = 0f
    @Volatile var meterDrums: Float = 0f
    @Volatile var meterBass: Float = 0f
    @Volatile var meterPiano: Float = 0f
    @Volatile var meterGuitar: Float = 0f
    @Volatile var meterOther: Float = 0f

    // WAV recorder bridge
    @Volatile var wavRecorder: EduStemWavRecorder? = null
        private set

    val exportDir: File
        get() {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
            return File(base, "EduStemExports").apply { mkdirs() }
        }

    private fun loadInitialState(): EduStemState {
        val rawPresets = prefs.getString("custom_presets", null)
        val presets = rawPresets?.let {
            runCatching { json.decodeFromString<List<StemMixPreset>>(it) }.getOrDefault(emptyList())
        }.orEmpty()
        val remoteUrl = prefs.getString("remote_demucs_url", "").orEmpty()
        return EduStemState(
            remoteDemucsUrl = remoteUrl,
            customPresets = presets,
        )
    }

    private fun syncHotGains(s: EduStemState) {
        gainVocals = s.effectiveGain(StemChannel.VOCALS)
        gainDrums = s.effectiveGain(StemChannel.DRUMS)
        gainBass = s.effectiveGain(StemChannel.BASS)
        gainPiano = s.effectiveGain(StemChannel.PIANO)
        gainGuitar = s.effectiveGain(StemChannel.GUITAR)
        gainOther = s.effectiveGain(StemChannel.OTHER)
        activeForAudio = !s.isNeutral || s.isRecordingWav
    }

    fun setStemGain(channel: StemChannel, value: Float) {
        val clamped = value.coerceIn(0f, 1.5f)
        val cur = _state.value
        val nextGains = cur.gains.toMutableList().apply { this[channel.index] = clamped }
        val next = cur.copy(
            enabled = true,
            gains = nextGains,
            soloChannel = if (cur.soloChannel == channel) cur.soloChannel else null,
            quickMode = StemQuickMode.CUSTOM,
        )
        _state.value = next
        syncHotGains(next)
    }

    fun toggleSolo(channel: StemChannel) {
        val cur = _state.value
        val nextSolo = if (cur.soloChannel == channel) null else channel
        val next = cur.copy(
            enabled = true,
            soloChannel = nextSolo,
            quickMode = if (nextSolo == StemChannel.VOCALS) StemQuickMode.ACAPELLA else StemQuickMode.CUSTOM,
        )
        _state.value = next
        syncHotGains(next)
    }

    fun applyQuickMode(mode: StemQuickMode) {
        val cur = _state.value
        val next = when (mode) {
            StemQuickMode.ORIGINAL -> cur.copy(
                enabled = false,
                gains = listOf(1f, 1f, 1f, 1f, 1f, 1f),
                soloChannel = null,
                quickMode = StemQuickMode.ORIGINAL,
            )
            StemQuickMode.KARAOKE -> cur.copy(
                enabled = true,
                gains = listOf(0f, 1.05f, 1.05f, 1.05f, 1.05f, 1.05f),
                soloChannel = null,
                quickMode = StemQuickMode.KARAOKE,
            )
            StemQuickMode.ACAPELLA -> cur.copy(
                enabled = true,
                gains = listOf(1.25f, 0f, 0f, 0f, 0f, 0f),
                soloChannel = StemChannel.VOCALS,
                quickMode = StemQuickMode.ACAPELLA,
            )
            StemQuickMode.CUSTOM -> cur.copy(enabled = true, quickMode = StemQuickMode.CUSTOM)
        }
        _state.value = next
        syncHotGains(next)
    }

    fun resetMix() {
        val cur = _state.value
        val next = cur.copy(
            enabled = false,
            gains = listOf(1f, 1f, 1f, 1f, 1f, 1f),
            soloChannel = null,
            quickMode = StemQuickMode.ORIGINAL,
            pitchSemitones = 0,
            playbackSpeed = 1f,
            loopStartMs = null,
            loopEndMs = null,
            loopEnabled = false,
        )
        _state.value = next
        syncHotGains(next)
    }

    fun setPitchSemitones(semitones: Int) {
        _state.value = _state.value.copy(pitchSemitones = semitones.coerceIn(-6, 6))
    }

    fun setPlaybackSpeed(speed: Float) {
        _state.value = _state.value.copy(playbackSpeed = speed.coerceIn(0.5f, 2.0f))
    }

    fun setLoopStart(ms: Long) {
        val cur = _state.value
        val end = cur.loopEndMs?.takeIf { it > ms + 500L }
        _state.value = cur.copy(loopStartMs = ms.coerceAtLeast(0L), loopEndMs = end)
    }

    fun setLoopEnd(ms: Long) {
        val cur = _state.value
        val start = cur.loopStartMs ?: 0L
        if (ms > start + 500L) {
            _state.value = cur.copy(loopStartMs = start, loopEndMs = ms, loopEnabled = true)
        }
    }

    fun toggleLoop(enabled: Boolean) {
        val cur = _state.value
        if (enabled && (cur.loopStartMs == null || cur.loopEndMs == null)) return
        _state.value = cur.copy(loopEnabled = enabled)
    }

    fun clearLoop() {
        _state.value = _state.value.copy(loopStartMs = null, loopEndMs = null, loopEnabled = false)
    }

    fun saveCustomPreset(name: String) {
        val clean = name.trim().take(32)
        if (clean.isEmpty()) return
        val cur = _state.value
        val preset = StemMixPreset(
            name = clean,
            vocals = cur.effectiveGain(StemChannel.VOCALS),
            drums = cur.effectiveGain(StemChannel.DRUMS),
            bass = cur.effectiveGain(StemChannel.BASS),
            piano = cur.effectiveGain(StemChannel.PIANO),
            guitar = cur.effectiveGain(StemChannel.GUITAR),
            other = cur.effectiveGain(StemChannel.OTHER),
        )
        val updated = (cur.customPresets.filterNot { it.name.equals(clean, ignoreCase = true) } + preset).takeLast(12)
        prefs.edit().putString("custom_presets", json.encodeToString(updated)).apply()
        _state.value = cur.copy(customPresets = updated)
    }

    fun applyPreset(preset: StemMixPreset) {
        val cur = _state.value
        val next = cur.copy(
            enabled = true,
            gains = listOf(preset.vocals, preset.drums, preset.bass, preset.piano, preset.guitar, preset.other),
            soloChannel = null,
            quickMode = StemQuickMode.CUSTOM,
        )
        _state.value = next
        syncHotGains(next)
    }

    fun setBackend(backend: StemProcessingBackend, remoteUrl: String? = null) {
        val url = remoteUrl?.trim() ?: _state.value.remoteDemucsUrl
        prefs.edit().putString("remote_demucs_url", url).apply()
        _state.value = _state.value.copy(backend = backend, remoteDemucsUrl = url)
    }

    fun startWavExport(trackTitle: String): File {
        stopWavExport()
        val safeTitle = trackTitle.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { "EduStem_Mix" }
        val file = File(exportDir, "${safeTitle}_${System.currentTimeMillis()}.wav")
        val recorder = EduStemWavRecorder(file)
        wavRecorder = recorder
        val next = _state.value.copy(isRecordingWav = true)
        _state.value = next
        syncHotGains(next)
        return file
    }

    fun stopWavExport(): File? {
        val rec = wavRecorder
        wavRecorder = null
        val saved = rec?.finish()
        val next = _state.value.copy(
            isRecordingWav = false,
            lastExportedWavPath = saved?.absolutePath ?: _state.value.lastExportedWavPath,
        )
        _state.value = next
        syncHotGains(next)
        return saved
    }

    fun meterSnapshot(): FloatArray = floatArrayOf(
        meterVocals,
        meterDrums,
        meterBass,
        meterPiano,
        meterGuitar,
        meterOther,
    )
}
