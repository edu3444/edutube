package com.mochyy.mochymusic.ui.screens.darkknight

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.ui.graphics.Color
import com.mochyy.mochymusic.ui.screens.arcreactor.ArcGestureClassifier
import com.mochyy.mochymusic.ui.screens.arcreactor.ArcSwipeDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** Six differentiated Batman cowl/armor editions with PBR-inspired tonal palettes. */
enum class DarkKnightEdition(
    val id: String,
    val label: String,
    val code: String,
    val bgTop: Color,
    val bgBottom: Color,
    val titaniumPrimary: Color,
    val titaniumDark: Color,
    val titaniumHighlight: Color,
    val carbonPlate: Color,
    val carbonWeave: Color,
    val metallicTrim: Color,
    val defaultEyeMode: BatmanEyeMode,
    val emblemGlow: Color,
    val hudAccent: Color,
    val isWireframe: Boolean = false,
) {
    DARK_KNIGHT(
        id = "dark_knight",
        label = "Dark Knight",
        code = "MK-DK // TITANIUM CARBON",
        bgTop = Color(0xFF07080C),
        bgBottom = Color(0xFF020305),
        titaniumPrimary = Color(0xFF1D2028),
        titaniumDark = Color(0xFF0A0C10),
        titaniumHighlight = Color(0xFF474E5E),
        carbonPlate = Color(0xFF14171D),
        carbonWeave = Color(0xFF282D38),
        metallicTrim = Color(0xFF6B7488),
        defaultEyeMode = BatmanEyeMode.WHITE,
        emblemGlow = Color(0xFF64B5F6),
        hudAccent = Color(0xFF7CC4FF),
    ),
    ARKHAM_KNIGHT(
        id = "arkham_knight",
        label = "Arkham Knight",
        code = "AK-V8 // TACTICAL MIL-SPEC",
        bgTop = Color(0xFF090D12),
        bgBottom = Color(0xFF030507),
        titaniumPrimary = Color(0xFF28303B),
        titaniumDark = Color(0xFF11151B),
        titaniumHighlight = Color(0xFF5D6C80),
        carbonPlate = Color(0xFF1B2129),
        carbonWeave = Color(0xFF343F4D),
        metallicTrim = Color(0xFF8395AD),
        defaultEyeMode = BatmanEyeMode.BLUE,
        emblemGlow = Color(0xFF00B0FF),
        hudAccent = Color(0xFF29B6F6),
    ),
    BATMAN_BEYOND(
        id = "batman_beyond",
        label = "Batman Beyond",
        code = "BB-39 // NEO-GOTHAM STEALTH",
        bgTop = Color(0xFF0B0406),
        bgBottom = Color(0xFF030204),
        titaniumPrimary = Color(0xFF121318),
        titaniumDark = Color(0xFF060609),
        titaniumHighlight = Color(0xFF333642),
        carbonPlate = Color(0xFF0D0E12),
        carbonWeave = Color(0xFF232530),
        metallicTrim = Color(0xFFB71C1C),
        defaultEyeMode = BatmanEyeMode.RED,
        emblemGlow = Color(0xFFFF1744),
        hudAccent = Color(0xFFFF3D57),
    ),
    ARMORED_BATMAN(
        id = "armored_batman",
        label = "Armored",
        code = "BVS-01 // HEAVY TITANIUM",
        bgTop = Color(0xFF0C0E12),
        bgBottom = Color(0xFF040507),
        titaniumPrimary = Color(0xFF434A54),
        titaniumDark = Color(0xFF1E2228),
        titaniumHighlight = Color(0xFF8C96A4),
        carbonPlate = Color(0xFF2E333B),
        carbonWeave = Color(0xFF525A66),
        metallicTrim = Color(0xFFB0BEC5),
        defaultEyeMode = BatmanEyeMode.WHITE,
        emblemGlow = Color(0xFFE0F7FA),
        hudAccent = Color(0xFFB0E0FF),
    ),
    WHITE_KNIGHT(
        id = "white_knight",
        label = "White Knight",
        code = "WK-07 // ARCTIC TITANIUM",
        bgTop = Color(0xFF0D1117),
        bgBottom = Color(0xFF05070A),
        titaniumPrimary = Color(0xFFD5DCE4),
        titaniumDark = Color(0xFF6B7785),
        titaniumHighlight = Color(0xFFFFFFFF),
        carbonPlate = Color(0xFFB7C2CE),
        carbonWeave = Color(0xFF8E9AA8),
        metallicTrim = Color(0xFF37474F),
        defaultEyeMode = BatmanEyeMode.GOLD,
        emblemGlow = Color(0xFFFFD54F),
        hudAccent = Color(0xFF80D8FF),
    ),
    HOLOGRAPHIC_BATMAN(
        id = "holographic_batman",
        label = "Holographic",
        code = "BATCOMPUTER // HOLO-MESH",
        bgTop = Color(0xFF020F1A),
        bgBottom = Color(0xFF01060B),
        titaniumPrimary = Color(0x3300E5FF),
        titaniumDark = Color(0x18004D66),
        titaniumHighlight = Color(0xFF00F0FF),
        carbonPlate = Color(0x2800B8D4),
        carbonWeave = Color(0x5500E5FF),
        metallicTrim = Color(0xFF80F8FF),
        defaultEyeMode = BatmanEyeMode.MUSIC_REACTIVE,
        emblemGlow = Color(0xFF00F0FF),
        hudAccent = Color(0xFF00F0FF),
        isWireframe = true,
    ),
    ;

    companion object {
        fun of(id: String?): DarkKnightEdition = entries.firstOrNull { it.id == id } ?: DARK_KNIGHT
    }
}

/** Eight customizable smart LED eye modes. */
enum class BatmanEyeMode(
    val id: String,
    val label: String,
    val modeDesc: String,
    val baseColor: Color,
) {
    WHITE("white", "Blanco", "Clásico", Color(0xFFF5FAFF)),
    BLUE("blue", "Azul", "Detective", Color(0xFF00C8FF)),
    RED("red", "Rojo", "Combate", Color(0xFFFF2442)),
    PURPLE("purple", "Morado", "Nocturno", Color(0xFFC44DFF)),
    GOLD("gold", "Dorado", "Premium", Color(0xFFFFD54F)),
    GREEN("green", "Verde", "Tecnológico", Color(0xFF00E676)),
    RGB("rgb", "RGB", "Multicolor", Color(0xFF00F0FF)),
    MUSIC_REACTIVE("reactive", "Audio", "Music Reactive", Color(0xFF40C4FF)),
    ;

    fun next(): BatmanEyeMode {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    fun resolveColor(rgbPhase: Float, bass: Float, vocal: Float, high: Float): Color {
        return when (this) {
            RGB -> Color.hsv((rgbPhase * 360f) % 360f, 0.88f, 1f)
            MUSIC_REACTIVE -> {
                val hue = (205f - bass * 145f + high * 60f + vocal * 25f).let { ((it % 360f) + 360f) % 360f }
                val sat = (0.65f + (bass + high) * 0.25f).coerceIn(0.55f, 1f)
                Color.hsv(hue, sat, 1f)
            }
            else -> baseColor
        }
    }

    companion object {
        fun of(id: String?): BatmanEyeMode = entries.firstOrNull { it.id == id } ?: WHITE
    }
}

/** Persistent user settings for Dark Knight Player. */
data class DarkKnightSettings(
    val edition: DarkKnightEdition = DarkKnightEdition.DARK_KNIGHT,
    val eyeMode: BatmanEyeMode = BatmanEyeMode.WHITE,
    val eyeIntensity: Float = 0.85f,
    val pulseSpeed: Float = 1.0f,
    val glowRadius: Float = 1.0f,
    val mechanicalSfx: Boolean = true,
    val powerSaver: Boolean = false,
)

object DarkKnightPrefs {
    private const val PREFS_NAME = "edutube_dark_knight"

    fun load(context: Context): DarkKnightSettings {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return DarkKnightSettings(
            edition = DarkKnightEdition.of(p.getString("edition", null)),
            eyeMode = BatmanEyeMode.of(p.getString("eye_mode", null)),
            eyeIntensity = p.getFloat("eye_intensity", 0.85f).coerceIn(0.2f, 1.0f),
            pulseSpeed = p.getFloat("pulse_speed", 1.0f).coerceIn(0.4f, 2.5f),
            glowRadius = p.getFloat("glow_radius", 1.0f).coerceIn(0.3f, 1.6f),
            mechanicalSfx = p.getBoolean("mechanical_sfx", true),
            powerSaver = p.getBoolean("power_saver", false),
        )
    }

    fun save(context: Context, s: DarkKnightSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("edition", s.edition.id)
            .putString("eye_mode", s.eyeMode.id)
            .putFloat("eye_intensity", s.eyeIntensity)
            .putFloat("pulse_speed", s.pulseSpeed)
            .putFloat("glow_radius", s.glowRadius)
            .putBoolean("mechanical_sfx", s.mechanicalSfx)
            .putBoolean("power_saver", s.powerSaver)
            .apply()
    }
}

/** Synthesized low-latency mechanical servo & pneumatic latch SFX using PCM AudioTrack. */
object DarkKnightServoSfx {
    fun play(opening: Boolean) {
        Thread({
            runCatching {
                val sampleRate = 22050
                val durationMs = if (opening) 340 else 280
                val count = (sampleRate * durationMs) / 1000
                val pcm = ShortArray(count)
                for (i in 0 until count) {
                    val t = i.toFloat() / sampleRate
                    val progress = i.toFloat() / count
                    val freq = if (opening) 95f + progress * 240f else 280f - progress * 195f
                    val servo = sin(2.0 * PI * freq * t).toFloat()
                    val harmonic = sin(2.0 * PI * (freq * 2.15f) * t).toFloat() * 0.35f
                    val latchClick = if (abs(progress - 0.12f) < 0.03f || abs(progress - 0.88f) < 0.03f) {
                        sin(2.0 * PI * 920.0 * t).toFloat() * 0.45f
                    } else 0f
                    val env = exp(-abs(progress - 0.5f) * 2.4f)
                    val sample = ((servo * 0.45f + harmonic + latchClick) * env * 0.32f).coerceIn(-0.9f, 0.9f)
                    pcm[i] = (sample * 32767f).toInt().toShort()
                }
                val bufBytes = pcm.size * 2
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(bufBytes)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 60L)
                track.stop()
                track.release()
            }
        }, "DarkKnightServoSfx").start()
    }
}

/** Pure gesture classifier helper for Dark Knight Player. */
object DarkKnightGestures {
    fun classifySingleSwipe(dx: Float, dy: Float): ArcSwipeDirection =
        ArcGestureClassifier.classifySwipe(dx, dy, thresholdPx = 72f)
}
