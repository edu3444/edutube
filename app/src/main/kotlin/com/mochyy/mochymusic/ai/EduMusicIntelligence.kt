package com.mochyy.mochymusic.ai

import android.content.Context
import com.mochyy.mochymusic.db.entities.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

/** Six core emotional moods for EduMusic Intelligence Pro's Mood Engine. */
enum class EduMood(
    val id: String,
    val emoji: String,
    val labelEs: String,
    val djMood: DjMood,
    val targetEnergy: Float,
    val bpmRange: ClosedFloatingPointRange<Float>,
    val keywords: Set<String>,
) {
    MELANCHOLIC(
        id = "melancholic",
        emoji = "🌧️",
        labelEs = "Melancólico",
        djMood = DjMood.RELAX,
        targetEnergy = 0.28f,
        bpmRange = 55f..95f,
        keywords = setOf("ballad", "sad", "acoustic", "piano", "soul", "indie", "blues", "folk", "slow"),
    ),
    ENERGETIC(
        id = "energetic",
        emoji = "⚡",
        labelEs = "Energético",
        djMood = DjMood.PARTY,
        targetEnergy = 0.88f,
        bpmRange = 115f..155f,
        keywords = setOf("dance", "edm", "electronic", "house", "pop", "reggaeton", "funk", "disco", "rock"),
    ),
    ROMANTIC(
        id = "romantic",
        emoji = "❤️",
        labelEs = "Romántico",
        djMood = DjMood.RELAX,
        targetEnergy = 0.40f,
        bpmRange = 65f..105f,
        keywords = setOf("love", "romance", "r&b", "soul", "pop", "latin", "ballad", "acoustic", "bolero"),
    ),
    RELAXED(
        id = "relaxed",
        emoji = "🌙",
        labelEs = "Relajado",
        djMood = DjMood.RELAX,
        targetEnergy = 0.22f,
        bpmRange = 55f..92f,
        keywords = setOf("chill", "ambient", "lofi", "lo-fi", "jazz", "acoustic", "sleep", "soft"),
    ),
    MOTIVATED(
        id = "motivated",
        emoji = "🔥",
        labelEs = "Motivado",
        djMood = DjMood.GYM,
        targetEnergy = 0.84f,
        bpmRange = 118f..175f,
        keywords = setOf("workout", "gym", "hip hop", "rap", "rock", "metal", "trap", "electronic", "latin"),
    ),
    FOCUSED(
        id = "focused",
        emoji = "🎧",
        labelEs = "Concentrado",
        djMood = DjMood.FOCUS,
        targetEnergy = 0.34f,
        bpmRange = 60f..108f,
        keywords = setOf("instrumental", "classical", "piano", "lofi", "lo-fi", "ambient", "soundtrack", "jazz"),
    ),
}

/** Real computed musical profile derived from track BPM, Camelot key, energy, genre and metadata. */
data class TrackMoodProfile(
    val title: String,
    val artist: String,
    val melancholyPct: Int,
    val emotionalIntensityPct: Int,
    val energyPct: Int,
    val acousticPct: Int,
    val bpm: Int?,
    val musicalKey: String?,
    val isMinorKey: Boolean,
)

object EduTrackAnalyzer {
    private val acousticMarkers = setOf("acoustic", "piano", "ballad", "folk", "classical", "jazz", "soul", "unplugged", "violin", "guitar", "cello")
    private val electronicMarkers = setOf("electronic", "edm", "house", "techno", "dubstep", "synth", "trap", "reggaeton", "club", "dance", "metal")
    private val sadMarkers = setOf("sad", "dark", "cry", "tears", "alone", "blue", "rain", "hurt", "goodbye", "broken", "triste", "dolor", "noche", "adios", "adiós")

    fun analyze(track: AiTrack): TrackMoodProfile {
        val genre = track.genre.orEmpty().lowercase(Locale.ROOT)
        val title = track.title.lowercase(Locale.ROOT)
        val key = track.key?.trim().orEmpty()
        // Camelot wheel uses 'A' for minor keys, or standard notation 'm'/'min'
        val isMinor = key.endsWith("A", ignoreCase = true) ||
            key.endsWith("m") ||
            key.contains("min", ignoreCase = true)

        val bpm = track.bpm?.roundToInt()?.takeIf { it in 40..240 }
        val bpmNorm = bpm?.let { ((it - 55f) / 115f).coerceIn(0f, 1f) } ?: track.energy.coerceIn(0f, 1f)

        val energyScore = ((track.energy.coerceIn(0f, 1f) * 0.65f) + (bpmNorm * 0.35f)).coerceIn(0.05f, 0.99f)

        var acoustic = 0.55f - energyScore * 0.35f
        if (acousticMarkers.any { genre.contains(it) || title.contains(it) }) acoustic += 0.30f
        if (electronicMarkers.any { genre.contains(it) || title.contains(it) }) acoustic -= 0.32f
        val acousticScore = acoustic.coerceIn(0.08f, 0.96f)

        var melancholy = (1f - energyScore) * 0.58f + (if (isMinor) 0.24f else 0.04f)
        if (sadMarkers.any { title.contains(it) || genre.contains(it) }) melancholy += 0.18f
        if (acousticScore > 0.65f) melancholy += 0.08f
        val melancholyScore = melancholy.coerceIn(0.06f, 0.98f)

        val playEngagement = (track.playedMs / 1_800_000f).coerceIn(0f, 0.22f)
        val intensity = (0.42f + (if (isMinor) 0.14f else 0.06f) + abs(energyScore - 0.5f) * 0.45f +
            (if (track.liked) 0.12f else 0f) + playEngagement + melancholyScore * 0.15f)
            .coerceIn(0.15f, 0.98f)

        return TrackMoodProfile(
            title = track.title,
            artist = track.artist,
            melancholyPct = (melancholyScore * 100f).roundToInt(),
            emotionalIntensityPct = (intensity * 100f).roundToInt(),
            energyPct = (energyScore * 100f).roundToInt(),
            acousticPct = (acousticScore * 100f).roundToInt(),
            bpm = bpm,
            musicalKey = key.takeIf { it.isNotBlank() },
            isMinorKey = isMinor,
        )
    }

    /** Scores and ranks library tracks for a chosen EduMood while excluding blocked artists. */
    fun buildMoodPlaylist(
        tracks: List<AiTrack>,
        mood: EduMood,
        blockedArtists: Set<String>,
        limit: Int = 25,
    ): List<AiTrack> {
        val blockedLower = blockedArtists.map { it.lowercase(Locale.ROOT) }.toSet()
        val filtered = tracks.filterNot { t ->
            val artistLower = t.artist.lowercase(Locale.ROOT)
            blockedLower.any { b -> b.isNotBlank() && artistLower.contains(b) }
        }
        return filtered.sortedByDescending { t ->
            var score = 1f - abs(t.energy - mood.targetEnergy)
            val bpm = t.bpm
            if (bpm != null) {
                score += if (bpm in mood.bpmRange) 0.7f else (0.4f - abs(bpm - mood.bpmRange.start) / 120f).coerceAtLeast(0f)
            }
            val text = "${t.genre.orEmpty()} ${t.title}".lowercase(Locale.ROOT)
            if (mood.keywords.any { text.contains(it) }) score += 0.9f
            if (t.liked) score += 0.35f
            score
        }.take(limit)
    }
}

/** Local persistent Memory Engine: remembers blocked artists and learned mood preferences. */
@Singleton
class MusicMemoryEngine @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("edutube_music_memory", Context.MODE_PRIVATE)

    private val _blockedArtists = MutableStateFlow(loadBlocked())
    val blockedArtists: StateFlow<Set<String>> = _blockedArtists.asStateFlow()

    private val _moodCounts = MutableStateFlow(loadMoodCounts())
    val moodCounts: StateFlow<Map<String, Int>> = _moodCounts.asStateFlow()

    private fun loadBlocked(): Set<String> =
        prefs.getStringSet("blocked_artists", emptySet())?.toSet().orEmpty()

    private fun loadMoodCounts(): Map<String, Int> =
        EduMood.entries.associate { it.id to prefs.getInt("mood_${it.id}", 0) }

    fun blockArtist(artistName: String): String? {
        val primary = artistName.split(',', '&', ';').firstOrNull()?.trim().orEmpty()
        if (primary.isBlank()) return null
        val updated = _blockedArtists.value + primary
        prefs.edit().putStringSet("blocked_artists", updated).apply()
        _blockedArtists.value = updated
        return primary
    }

    fun unblockArtist(artistName: String) {
        val updated = _blockedArtists.value.filterNot { it.equals(artistName, ignoreCase = true) }.toSet()
        prefs.edit().putStringSet("blocked_artists", updated).apply()
        _blockedArtists.value = updated
    }

    fun isBlocked(artistField: String?): Boolean {
        if (artistField.isNullOrBlank()) return false
        val lower = artistField.lowercase(Locale.ROOT)
        return _blockedArtists.value.any { b -> b.isNotBlank() && lower.contains(b.lowercase(Locale.ROOT)) }
    }

    fun filterBlockedSongs(songs: List<Song>): List<Song> {
        val blocked = _blockedArtists.value
        if (blocked.isEmpty()) return songs
        return songs.filterNot { song ->
            val names = song.artists.joinToString(", ") { it.name }
            isBlocked(names)
        }
    }

    fun recordMoodChoice(mood: EduMood) {
        val next = (_moodCounts.value[mood.id] ?: 0) + 1
        prefs.edit().putInt("mood_${mood.id}", next).apply()
        _moodCounts.value = _moodCounts.value + (mood.id to next)
    }

    fun favoriteMood(): EduMood? {
        val top = _moodCounts.value.maxByOrNull { it.value } ?: return null
        if (top.value <= 0) return null
        return EduMood.entries.firstOrNull { it.id == top.key }
    }
}

/** Music DNA + Context Engine computed from real library listening habits and local time of day. */
data class MusicDnaProfile(
    val archetype: String,
    val description: String,
    val avgEnergyPct: Int,
    val avgBpm: Int?,
    val discoveryPct: Int,
    val topArtists: List<String>,
    val topGenres: List<String>,
    val contextMood: EduMood,
    val contextReason: String,
)

object MusicDnaEngine {
    fun build(
        tracks: List<AiTrack>,
        now: LocalDateTime = LocalDateTime.now(),
    ): MusicDnaProfile {
        val stats = AiLibraryAnalyzer.analyze(tracks)
        val avgEnergy = if (tracks.isEmpty()) 0.5f else tracks.map { it.energy }.average().toFloat()
        val bpms = tracks.mapNotNull { it.bpm }
        val avgBpm = if (bpms.isEmpty()) null else bpms.average().roundToInt()
        val discoveryPct = if (tracks.isEmpty()) 0 else ((stats.unplayedCount.toFloat() / tracks.size) * 100f).roundToInt()

        val (archetype, description) = when {
            tracks.isEmpty() -> "Explorador Musical" to "Añade o escucha canciones para descubrir tu ADN musical real."
            avgEnergy >= 0.72f -> "Adrenalina Pura" to "Prefieres ritmos potentes, pulsos rápidos y sesiones llenas de energía."
            avgEnergy <= 0.36f -> "Alma Acústica" to "Disfrutas atmósferas íntimas, armonías suaves y música con carga emocional."
            discoveryPct >= 45 -> "Cazador de Joyas" to "Tu biblioteca está llena de pistas por explorar y nuevos sonidos."
            else -> "Melómano Equilibrado" to "Combinas temas intensos con momentos de calma y una gran variedad de géneros."
        }

        val hour = now.hour
        val isWeekend = now.dayOfWeek.value >= 5
        val (contextMood, contextReason) = when {
            hour in 6..10 -> EduMood.MOTIVATED to "Mañana · Ideal para arrancar el día con impulso"
            hour in 11..16 -> EduMood.FOCUSED to "Mediodía y tarde · Ritmo estable para concentrarte"
            hour in 17..20 && isWeekend -> EduMood.ENERGETIC to "Tarde de fin de semana · Sube la energía"
            hour in 17..20 -> EduMood.ROMANTIC to "Atardecer · Ambiente cálido para desconectar"
            hour in 21..23 && isWeekend -> EduMood.ENERGETIC to "Noche de fin de semana · Modo fiesta y ritmo"
            else -> EduMood.RELAXED to "Noche · Sonido tranquilo para descansar"
        }

        return MusicDnaProfile(
            archetype = archetype,
            description = description,
            avgEnergyPct = (avgEnergy * 100f).roundToInt(),
            avgBpm = avgBpm,
            discoveryPct = discoveryPct,
            topArtists = stats.topArtists.take(4).map { it.first },
            topGenres = stats.topGenres.take(4).map { it.first },
            contextMood = contextMood,
            contextReason = contextReason,
        )
    }
}
