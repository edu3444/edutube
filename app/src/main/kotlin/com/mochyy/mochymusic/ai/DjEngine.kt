// DjEngine.kt

package com.mochyy.mochymusic.ai

import com.mochyy.mochymusic.crossmix.Harmony
import kotlin.math.abs

/** what a session is for; the profile decides which songs fit and in what order */
enum class DjMood(val id: String, val label: String, val prompt: String) {
    GYM("gym", "Gym", "high energy, driving tempo, 118-175 bpm, rock, electronic, hip hop, latin"),
    FOCUS("focus", "Focus", "steady and calm, little vocals, 55-105 bpm, ambient, lo-fi, classical, jazz"),
    RELAX("relax", "Relax", "soft and warm, 55-95 bpm, acoustic, soul, jazz, ambient"),
    DRIVE("drive", "Drive", "mid energy, 85-135 bpm, synthwave, pop, indie, classic rock"),
    PARTY("party", "Party", "very high energy, 105-140 bpm, house, reggaeton, pop, funk, disco"),
    ;

    companion object {
        fun of(id: String?): DjMood = entries.firstOrNull { it.id == id } ?: DRIVE
    }
}

/**
 * Builds a real running order from the library: tempo and key compatibility for the transitions,
 * an energy curve towards the mood's target, and play history so yesterday's set isn't repeated.
 * It is the fallback and the sanity check under the model's own picks, so a DJ session still works
 * without an API key and a model can never invent a song that isn't in the library.
 */
class DjEngine {
    private val targetEnergy = mapOf(
        DjMood.GYM to 0.82f,
        DjMood.FOCUS to 0.32f,
        DjMood.RELAX to 0.24f,
        DjMood.DRIVE to 0.6f,
        DjMood.PARTY to 0.88f,
    )

    private val targetBpm = mapOf(
        DjMood.GYM to 120f..180f,
        DjMood.FOCUS to 55f..105f,
        DjMood.RELAX to 55f..95f,
        DjMood.DRIVE to 85f..140f,
        DjMood.PARTY to 105f..140f,
    )

    private val moodGenres = mapOf(
        DjMood.GYM to setOf("rock", "metal", "electronic", "edm", "hip hop", "rap", "latin", "punk", "dance"),
        DjMood.FOCUS to setOf("ambient", "lo-fi", "lofi", "classical", "jazz", "instrumental", "piano", "chill"),
        DjMood.RELAX to setOf("acoustic", "soul", "jazz", "ambient", "folk", "r&b", "chill", "ballad"),
        DjMood.DRIVE to setOf("synthwave", "pop", "indie", "rock", "electronic", "alternative"),
        DjMood.PARTY to setOf("house", "techno", "reggaeton", "pop", "funk", "disco", "dance", "latin", "edm"),
    )

    /**
     * The whole set, in order. [startId] anchors the first song (the one playing now), [recentIds]
     * are today's plays, and [minutes] is the target length. Returns an empty list only when there
     * is nothing to play.
     */
    fun build(
        candidates: List<AiTrack>,
        mood: DjMood,
        minutes: Int,
        intervention: DjIntervention,
        startId: String? = null,
        recentIds: Set<String> = emptySet(),
    ): List<AiTrack> {
        if (candidates.isEmpty()) return emptyList()
        val pool = candidates.distinctBy { it.id }
        val budgetMs = minutes.coerceIn(5, 600) * 60_000L
        val target = targetEnergy[mood] ?: 0.6f
        val bpmRange = targetBpm[mood] ?: 80f..140f
        val genres = moodGenres[mood].orEmpty()

        fun energyScore(track: AiTrack): Float = 1f - abs(track.energy - target).coerceIn(0f, 1f)
        fun genreScore(track: AiTrack): Float {
            val genre = track.genre?.lowercase().orEmpty()
            if (genre.isBlank() || genres.isEmpty()) return 0.35f
            return if (genres.any { genre.contains(it) }) 1f else 0.1f
        }
        fun bpmScore(track: AiTrack): Float {
            val bpm = track.bpm ?: return 0.45f
            return when {
                bpm in bpmRange -> 1f
                bpm < bpmRange.start -> (1f - (bpmRange.start - bpm) / 60f).coerceIn(0f, 1f)
                else -> (1f - (bpm - bpmRange.endInclusive) / 60f).coerceIn(0f, 1f)
            }
        }
        fun baseScore(track: AiTrack): Float {
            var score = 2.4f * energyScore(track) + 1.6f * genreScore(track) + 1.4f * bpmScore(track)
            if (track.liked) score += 0.8f
            // played a lot overall is a good sign, but not the whole afternoon again
            score += (track.playedMs / 3_600_000.0).coerceAtMost(3.0).toFloat() * 0.25f
            if (track.id in recentIds) score -= if (intervention == DjIntervention.BOLD) 1.2f else 2.2f
            if (intervention == DjIntervention.BOLD) {
                // deep cuts: reward songs that have barely been played
                score += (1f - (track.playedMs / 1_800_000.0).coerceIn(0.0, 1.0)).toFloat() * 0.6f
            }
            return score
        }

        val chosen = ArrayList<AiTrack>(24)
        val remaining = pool.toMutableList()
        val start = startId?.let { id -> remaining.firstOrNull { it.id == id } }
            ?: remaining.maxByOrNull { baseScore(it) }
            ?: return emptyList()
        chosen += start
        remaining.removeAll { it.id == start.id }

        var totalMs = start.durationMs
        val artists = hashMapOf(start.artist.lowercase() to 1)

        while (remaining.isNotEmpty() && totalMs < budgetMs) {
            val current = chosen.last()
            val next = remaining.maxByOrNull { candidate ->
                val rank = when (intervention) {
                    // off/gentle keep the library's own energy spread: still mood-ranked, no key chaining
                    DjIntervention.OFF, DjIntervention.GENTLE -> baseScore(candidate) + 0.2f * transitionScore(current, candidate)
                    DjIntervention.BALANCED, DjIntervention.BOLD -> 1.4f * transitionScore(current, candidate) + baseScore(candidate)
                }
                val sameArtist = artists[candidate.artist.lowercase()] ?: 0
                rank - if (intervention == DjIntervention.GENTLE) sameArtist * 2.2f else sameArtist * 1.1f
            } ?: break
            chosen += next
            remaining.remove(next)
            totalMs += next.durationMs
            artists[next.artist.lowercase()] = (artists[next.artist.lowercase()] ?: 0) + 1
        }

        // a session that ran short because every song was played today still gets its length, wrapped
        if (totalMs < budgetMs && chosen.size < 5 && pool.size > chosen.size) {
            pool.filter { it.id !in chosen.map { c -> c.id } }
                .sortedByDescending { baseScore(it) }
                .forEach { track ->
                    if (totalMs >= budgetMs) return@forEach
                    chosen += track
                    totalMs += track.durationMs
                }
        }
        return chosen
    }

    /** how well [next] follows [current]: key distance, tempo step and genre continuity, 0..7 */
    fun transitionScore(current: AiTrack, next: AiTrack): Float {
        var score = 0f
        val distance = Harmony.camelotDistance(current.key, next.key)
        score += when (distance) {
            0 -> 3f
            1 -> 1.8f
            2 -> 0.8f
            null -> 0.6f
            else -> 0f
        }
        val a = current.bpm
        val b = next.bpm
        if (a != null && b != null && a > 0f) {
            val ratio = abs(b - a) / a
            score += when {
                ratio <= 0.04f -> 2.4f
                ratio <= 0.09f -> 1.2f
                ratio <= 0.16f -> 0.4f
                else -> -0.6f
            }
        } else {
            score += 0.5f
        }
        val genreA = current.genre?.lowercase().orEmpty()
        val genreB = next.genre?.lowercase().orEmpty()
        if (genreA.isNotBlank() && genreA == genreB) score += 1f
        if (current.artist.equals(next.artist, ignoreCase = true)) score -= 2.2f
        return score.coerceIn(0f, 7f)
    }

    /** a short line for the assistant to say about the join, using the same numbers the order used */
    fun transitionNote(from: AiTrack, to: AiTrack, language: String = AiPrefs.DefaultResponseLanguage): String = buildString {
        val spanish = language.equals("Spanish", ignoreCase = true) ||
            language.equals("Español", ignoreCase = true) ||
            language.equals("es", ignoreCase = true)
        append(from.title).append(" → ").append(to.title).append(". ")
        val distance = Harmony.camelotDistance(from.key, to.key)
        if (from.key != null && to.key != null) {
            append(
                if (spanish) {
                    when {
                        distance == 0 -> "Misma tonalidad (${from.key}), mezcla perfecta. "
                        distance == 1 -> "Tonalidades vecinas (${from.key} → ${to.key}), transición armónica suave. "
                        distance == 2 -> "Dos pasos de distancia (${from.key} → ${to.key}); conviene una transición corta. "
                        else -> "Cambio de tonalidad (${from.key} → ${to.key}); mejor cortar al golpe de compás. "
                    }
                } else {
                    when {
                        distance == 0 -> "Same key (${from.key}), a seamless blend. "
                        distance == 1 -> "Neighbouring keys (${from.key} into ${to.key}), a safe harmonic mix. "
                        distance == 2 -> "Keys are two steps apart (${from.key} → ${to.key}); a short, percussive transition works best. "
                        else -> "Keys clash (${from.key} → ${to.key}); cut on a downbeat rather than blending. "
                    }
                },
            )
        }
        val a = from.bpm
        val b = to.bpm
        if (a != null && b != null && a > 0f) {
            val percent = ((b - a) / a * 100f)
            if (spanish) {
                append(if (abs(percent) <= 4f) "Ritmo clavado (${a.toInt()} → ${b.toInt()} BPM)." else "Cambio de ritmo ${"%+.1f".format(percent)}% (${a.toInt()} → ${b.toInt()} BPM).")
            } else {
                append(if (abs(percent) <= 4f) "Tempo matches (${a.toInt()} → ${b.toInt()} bpm)." else "Tempo moves ${"%+.1f".format(percent)}% (${a.toInt()} → ${b.toInt()} bpm).")
            }
        }
    }
}
