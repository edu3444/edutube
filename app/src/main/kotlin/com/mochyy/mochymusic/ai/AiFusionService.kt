// AiFusionService.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.db.entities.LyricsEntity
import com.mochyy.mochymusic.db.entities.PlaylistEntity
import com.mochyy.mochymusic.db.entities.PlaylistSongMap
import com.mochyy.mochymusic.db.entities.Song
import com.mochyy.mochymusic.lyrics.LyricsHelper
import com.mochyy.mochymusic.models.toMediaMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

/** a session the dj worked out, with the line the assistant says before it starts */
data class DjSession(
    val tracks: List<AiTrack>,
    val note: String,
    val fromModel: Boolean,
)

/** result of translating lyrics with both original, translated and bilingual line-by-line display */
data class TranslatedLyricsResult(
    val original: String,
    val translated: String,
    val bilingual: String,
    val targetLanguage: String,
)

/** result of spoken speech transcription (Whisper) + translation (Groq LLM) */
data class SpokenTranslation(
    val original: String,
    val translated: String,
    val targetLanguage: String,
)

/**
 * The features on top of the Groq Plug & Play client: assistant, natural-language search,
 * personalized recommendations, playlists (with local DB save), DJ sets with BPM/key harmony,
 * song & artist info, lyrics analysis, bilingual translation + SRT/VTT/LRC export, voice commands
 * and spoken content translation.
 */
@Singleton
class AiFusionService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    private val client: AiFusionClient,
    private val lyricsHelper: LyricsHelper,
) {
    private val djEngine = DjEngine()

    // ---------------------------------------------------------------- library

    suspend fun library(): List<Song> = withContext(Dispatchers.IO) {
        database.songs(com.mochyy.mochymusic.constants.SongSortType.CREATE_DATE, descending = true).first()
    }

    suspend fun savePlaylist(name: String, songs: List<Song>): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (songs.isEmpty()) throw AiFailure(AiFailure.Kind.Unknown, "No songs to save.")
            val cleanName = name.trim().take(60).ifBlank { "EduTube AI" }
            val entity = PlaylistEntity(name = cleanName, isLocal = true, isEditable = true)
            database.query {
                insert(entity)
                songs.distinctBy { it.song.id }.forEachIndexed { idx, song ->
                    insert(
                        PlaylistSongMap(
                            playlistId = entity.id,
                            songId = song.song.id,
                            position = idx,
                        ),
                    )
                }
            }
            cleanName
        }
    }

    suspend fun tracks(
        songs: List<Song>? = null,
        bpmOf: (String) -> Float? = { null },
        keyOf: (String) -> String? = { null },
    ): List<AiTrack> = (songs ?: library()).map { song ->
        val entity = song.song
        AiTrack(
            id = entity.id,
            title = entity.title,
            artist = song.artists.joinToString(", ") { it.name }.ifBlank { entity.albumName ?: "Unknown artist" },
            genre = entity.genre,
            year = entity.year,
            durationMs = if (entity.duration > 0) entity.duration * 1000L else 210_000L,
            bpm = bpmOf(entity.id)?.takeIf { it > 0f },
            key = keyOf(entity.id),
            energy = energyOf(entity.genre),
            liked = entity.liked,
            playedMs = entity.totalPlayTime,
            addedMs = entity.inLibrary?.toInstant(ZoneOffset.UTC)?.toEpochMilli() ?: 0L,
        )
    }

    // ---------------------------------------------------------------- assistant

    private suspend fun responseLang(): String =
        runCatching { context.aiConfig().responseLanguage }.getOrDefault(AiPrefs.DefaultResponseLanguage)

    private fun systemPrompt(library: List<Song>, nowPlaying: String?, providerLabel: String = "Groq", responseLang: String = AiPrefs.DefaultResponseLanguage): String = buildString {
        append("You are EduTube's built-in music assistant on the user's phone, powered by $providerLabel. You know their library and the app's features. ")
        append("ALWAYS reply in natural, fluent $responseLang (unless the user explicitly asks for another language), in plain text without markdown asterisks, short and useful (under 140 words unless they ask for a list). ")
        append("Never invent songs, artists, albums, BPM values or lyrics: when you don't know, say so. ")
        append("The user can start a playlist, a DJ set, personalized recommendations, artist info, lyrics analysis, bilingual translation, karaoke or voice translation directly from this screen. ")
        append("Library: ${library.size} songs. ")
        val topGenres = library.mapNotNull { it.song.genre?.trim()?.lowercase()?.takeIf { g -> g.isNotBlank() } }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).joinToString(", ") { "${it.key} (${it.value})" }
        if (topGenres.isNotBlank()) append("Most common genres: $topGenres. ")
        val topArtists = library.flatMap { song -> song.artists.map { it.name } }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).joinToString(", ") { it.key }
        if (topArtists.isNotBlank()) append("Artists they have most of: $topArtists. ")
        if (!nowPlaying.isNullOrBlank()) append("Playing right now: $nowPlaying. ")
    }

    suspend fun assistant(question: String, history: List<AiMessage>, nowPlaying: String?, library: List<Song>? = null): Result<String> {
        val lib = library ?: this.library()
        val cfg = runCatching { context.aiConfig() }.getOrNull()
        val providerLabel = cfg?.provider?.label ?: "Groq"
        val lang = cfg?.responseLanguage ?: AiPrefs.DefaultResponseLanguage
        val turns = (history.takeLast(10) + AiMessage.user(question))
        return client.ask(systemPrompt(lib, nowPlaying, providerLabel, lang), turns, maxTokens = 900)
    }

    // ---------------------------------------------------------------- search

    suspend fun search(query: String, songs: List<Song>? = null): Result<Pair<AiSearchSpec, List<Song>>> = runCatching {
        val lib = songs ?: library()
        val lang = responseLang()
        val raw = client.chat(
            listOf(
                AiMessage.system(
                    "Turn a music search into a JSON filter. Answer ONLY with an object like " +
                        "{\"keywords\":[\"words from the title or artist\"],\"genres\":[\"genre\"],\"moods\":[\"calm\"]," +
                        "\"bpmMin\":0,\"bpmMax\":0,\"yearFrom\":0,\"yearTo\":0,\"explanation\":\"one short line in $lang\"}. " +
                        "Leave out what wasn't asked.",
                ),
                AiMessage.user(query),
            ),
            temperature = 0.1f,
            maxTokens = 300,
            json = true,
            purpose = "search",
            tier = AiTaskTier.Fast,
        ).getOrThrow()
        val spec = AiSearchSpec.parse(raw)
        spec to rank(lib, spec)
    }.recoverCatching { failure ->
        val lib = songs ?: library()
        val spec = AiSearchSpec(keywords = query.split(' ').filter { it.length > 2 }, explanation = "Búsqueda directa en la biblioteca")
        val matches = rank(lib, spec)
        if (matches.isEmpty()) throw failure
        spec to matches
    }

    private fun rank(songs: List<Song>, spec: AiSearchSpec): List<Song> {
        val words = spec.keywords.map { it.lowercase() }.filter { it.isNotBlank() }
        val genres = spec.genres.map { it.lowercase() }
        return songs.mapNotNull { song ->
            val title = song.song.title.lowercase()
            val artist = song.artists.joinToString(" ") { it.name }.lowercase()
            val genre = song.song.genre?.lowercase().orEmpty()
            var score = 0f
            words.forEach { word ->
                if (title.contains(word)) score += 3f
                if (artist.contains(word)) score += 2.5f
                if (genre.contains(word)) score += 1.2f
                val album = song.song.albumName?.lowercase().orEmpty()
                if (album.contains(word)) score += 1f
            }
            if (genres.isNotEmpty() && genres.any { genre.contains(it) }) score += 3f
            val year = song.song.year
            if (year != null && spec.yearFrom != null && year < spec.yearFrom) score -= 2f
            if (year != null && spec.yearTo != null && year > spec.yearTo) score -= 2f
            if (song.song.liked) score += 0.4f
            if (score > 0f) song to score else null
        }.sortedWith(compareByDescending<Pair<Song, Float>> { it.second }.thenByDescending { it.first.song.totalPlayTime })
            .take(80).map { it.first }
    }

    // ---------------------------------------------------------------- recommendations

    suspend fun recommendations(
        songs: List<Song>? = null,
        currentSong: Song? = null,
        hint: String = "",
        bpmOf: (String) -> Float? = { null },
        keyOf: (String) -> String? = { null },
    ): Result<Pair<String, List<Song>>> = runCatching {
        val lib = songs ?: library()
        val candidates = tracks(lib, bpmOf, keyOf).take(180)
        if (candidates.isEmpty()) throw AiFailure(AiFailure.Kind.Unknown, "Your library is empty.")
        val byId = lib.associateBy { it.song.id }
        val favorites = lib.filter { it.song.liked }.take(15).joinToString(", ") { "${it.song.title} (${it.artists.firstOrNull()?.name.orEmpty()})" }
        val mostPlayed = lib.sortedByDescending { it.song.totalPlayTime }.take(10).joinToString(", ") { it.song.title }
        val now = currentSong?.let { "${it.song.title} — ${it.artists.joinToString { a -> a.name }}" }.orEmpty()
        val digest = candidates.joinToString("\n") { it.line() }

        val lang = responseLang()
        val raw = client.chat(
            listOf(
                AiMessage.system(
                    "You are a personal music recommender. Pick 12 fresh, non-repetitive songs ONLY from the candidate list " +
                        "that match the listener's taste and context. Answer ONLY with JSON: " +
                        "{\"ids\":[\"id\",...],\"note\":\"two concise natural sentences in $lang explaining why these fit\"}.",
                ),
                AiMessage.user(
                    buildString {
                        if (hint.isNotBlank()) append("User preference right now: $hint\n")
                        if (now.isNotBlank()) append("Now playing: $now\n")
                        if (favorites.isNotBlank()) append("Liked songs: $favorites\n")
                        if (mostPlayed.isNotBlank()) append("Most played: $mostPlayed\n")
                        append("\nCandidates:\n").append(digest)
                    },
                ),
            ),
            temperature = 0.65f,
            maxTokens = 900,
            json = true,
            purpose = "recommendations",
            tier = AiTaskTier.Chat,
        ).getOrThrow()

        val picked = AiJson.ids(raw).distinct().mapNotNull { byId[it] }
        val note = AiJson.string(raw, "note").orEmpty()
        if (picked.isEmpty()) throw AiFailure(AiFailure.Kind.BadReply, "No matching recommendations returned.")
        note to picked
    }.recoverCatching { failure ->
        val lib = songs ?: library()
        val local = lib
            .sortedByDescending { (if (it.song.liked) 2 else 0) + (it.song.totalPlayTime / 60_000L).toInt() }
            .take(15)
            .shuffled()
            .take(12)
        if (local.isEmpty()) throw failure
        "" to local
    }

    // ---------------------------------------------------------------- playlist

    suspend fun playlist(
        request: String,
        size: Int,
        songs: List<Song>? = null,
        bpmOf: (String) -> Float? = { null },
        keyOf: (String) -> String? = { null },
    ): Result<List<Song>> = runCatching {
        val lib = songs ?: library()
        val candidates = tracks(lib, bpmOf, keyOf).take(220)
        if (candidates.isEmpty()) throw AiFailure(AiFailure.Kind.Unknown, "Your library is empty, so there is nothing to build a playlist from.")
        val byId = lib.associateBy { it.song.id }
        val digest = candidates.joinToString("\n") { it.line() }
        val lang = responseLang()
        val raw = client.chat(
            listOf(
                AiMessage.system(
                    "You are a music curator. Choose songs ONLY from the candidate list, which is 'id | title | artist | genre | bpm | key | energy 0-100'. " +
                        "Answer ONLY with {\"ids\":[\"id\",...],\"note\":\"one short line in $lang about the set\"}. Choose up to $size songs, no duplicates, in playing order.",
                ),
                AiMessage.user("Request: $request\n\nCandidates:\n$digest"),
            ),
            temperature = 0.55f,
            maxTokens = 1200,
            json = true,
            purpose = "playlist",
            tier = AiTaskTier.Chat,
        ).getOrThrow()
        val ids = AiJson.ids(raw)
        val picked = ArrayList<Song>(size)
        ids.forEach { id -> byId[id]?.let { song -> if (picked.none { it.song.id == id }) picked += song } }
        if (picked.isEmpty()) throw AiFailure(AiFailure.Kind.BadReply, "The curator answer had no songs from your library.")
        if (picked.size < size) {
            val spec = AiSearchSpec(keywords = request.split(' ').filter { it.length > 2 })
            rank(lib, spec).forEach { song -> if (picked.size < size && picked.none { it.song.id == song.song.id }) picked += song }
        }
        picked.take(size)
    }.recoverCatching { failure ->
        val lib = songs ?: library()
        val spec = AiSearchSpec(keywords = request.split(' ').filter { it.length > 2 })
        val local = rank(lib, spec)
        if (local.isEmpty()) throw failure
        local.shuffled().take(size.coerceAtLeast(5)).ifEmpty { local.take(size) }
    }

    // ---------------------------------------------------------------- dj

    suspend fun dj(
        mood: DjMood,
        minutes: Int,
        intervention: DjIntervention,
        songs: List<Song>? = null,
        startId: String? = null,
        bpmOf: (String) -> Float? = { null },
        keyOf: (String) -> String? = { null },
    ): Result<DjSession> = runCatching {
        val lib = songs ?: library()
        val candidates = tracks(lib, bpmOf, keyOf)
        if (candidates.isEmpty()) throw AiFailure(AiFailure.Kind.Unknown, "Your library is empty, so there is no set to build.")
        val recent = runCatching {
            database.recentlyPlayedSongs(limit = 40).first().map { it.song.id }.toSet()
        }.getOrDefault(emptySet())
        val planned = djEngine.build(candidates, mood, minutes, intervention, startId, recent)
        if (planned.isEmpty()) throw AiFailure(AiFailure.Kind.Unknown, "No songs fit that mood yet.")
        val lang = responseLang()
        if (intervention == DjIntervention.GENTLE || intervention == DjIntervention.OFF) {
            val note = djEngine.transitionNote(planned.first(), planned.getOrElse(1) { planned.first() }, lang)
            return@runCatching DjSession(planned, note, fromModel = false)
        }
        val plannedIds = planned.map { it.id }.toSet()
        val pool = candidates.filter { it.id in plannedIds }
        val digest = pool.joinToString("\n") { it.line() }
        val raw = runCatching {
            client.chat(
                listOf(
                    AiMessage.system(
                        "You are a DJ planning a ${mood.label.lowercase()} set of about $minutes minutes. " +
                            "Order the candidate songs (format 'id | title | artist | genre | bpm | key | energy 0-100') into a set that flows: " +
                            "keep tempo steps small, mix compatible keys, build or hold the energy the mood needs, avoid the same artist twice in a row. " +
                            "Use ONLY these ids. Answer ONLY with {\"ids\":[...],\"note\":\"two concise sentences in $lang on the set and its transitions\"}.",
                    ),
                    AiMessage.user("Mood brief: ${mood.prompt}\n\nCandidates:\n$digest"),
                ),
                temperature = 0.6f,
                maxTokens = 1100,
                json = true,
                purpose = "dj",
                tier = AiTaskTier.Chat,
            ).getOrThrow()
        }.getOrNull()

        val modelIds = raw?.let { AiJson.ids(it) }.orEmpty().filter { id -> planned.any { it.id == id } }
        val ordered = ArrayList<AiTrack>(planned.size)
        modelIds.distinct().forEach { id -> planned.firstOrNull { it.id == id }?.let { ordered += it } }
        planned.forEach { track -> if (ordered.none { it.id == track.id }) ordered += track }
        DjSession(
            tracks = ordered,
            note = raw?.let { AiJson.string(it, "note") } ?: djEngine.transitionNote(ordered.first(), ordered.getOrElse(1) { ordered.first() }, lang),
            fromModel = modelIds.isNotEmpty(),
        )
    }

    /** Generates a brief, lively radio DJ host presentation ready to be spoken aloud. */
    suspend fun djHostScript(mood: DjMood, tracks: List<AiTrack>): Result<String> = runCatching {
        val first = tracks.firstOrNull() ?: throw AiFailure(AiFailure.Kind.Unknown, "Empty DJ set.")
        val second = tracks.getOrNull(1)
        val lang = responseLang()
        val prompt = buildString {
            append("Mood: ${mood.label}. Tracks: ${tracks.size}. ")
            append("Opening track: ${first.title} by ${first.artist}")
            first.bpm?.let { append(" (${it.toInt()} BPM)") }
            append(". ")
            if (second != null) append("Next up: ${second.title} by ${second.artist}.")
        }
        client.chat(
            listOf(
                AiMessage.system(
                    "You are a warm, natural radio DJ host inside EduTube. Write a short spoken intro of 2 sentences maximum in $lang " +
                        "introducing the mood and the first track. Plain spoken text only, no markdown, no emojis, no quotes.",
                ),
                AiMessage.user(prompt),
            ),
            temperature = 0.7f,
            maxTokens = 220,
            purpose = "dj host",
            tier = AiTaskTier.Fast,
        ).getOrThrow()
    }.recoverCatching {
        val first = tracks.firstOrNull() ?: throw it
        val lang = responseLang()
        if (lang.equals("Spanish", ignoreCase = true) || lang.equals("Español", ignoreCase = true)) {
            "Arrancamos la sesión ${mood.label.lowercase()} con ${first.title} de ${first.artist}. ¡Sube el volumen!"
        } else {
            "Starting your ${mood.label.lowercase()} set with ${first.title} by ${first.artist}. Enjoy!"
        }
    }

    // ---------------------------------------------------------------- smart library

    suspend fun libraryInsights(songs: List<Song>? = null): Result<Pair<AiLibraryAnalyzer.LibraryStats, String>> = runCatching {
        val lib = songs ?: library()
        val trackList = tracks(lib)
        val stats = AiLibraryAnalyzer.analyze(trackList)
        val lang = responseLang()
        val facts = buildString {
            append("Total songs: ${stats.totalSongs}, Liked: ${stats.likedSongs}, Total duration: ${stats.totalMinutes} min, ")
            append("Total listened: ${stats.listenedMinutes} min, Unplayed: ${stats.unplayedCount}, ")
            append("Duplicate groups: ${stats.duplicates.size}. ")
            if (stats.topArtists.isNotEmpty()) {
                append("Top artists: ${stats.topArtists.joinToString(", ") { "${it.first} (${it.second})" }}. ")
            }
            if (stats.topGenres.isNotEmpty()) {
                append("Top genres: ${stats.topGenres.joinToString(", ") { "${it.first} (${it.second})" }}.")
            }
        }
        val summary = runCatching {
            client.chat(
                listOf(
                    AiMessage.system(
                        "You are a friendly music analyst. Summarize the listener's library profile in 3 concise sentences in $lang " +
                            "highlighting their dominant tastes, listening habits, and one fresh discovery tip. Plain text only, no markdown.",
                    ),
                    AiMessage.user(facts),
                ),
                temperature = 0.6f,
                maxTokens = 280,
                purpose = "library insights",
                tier = AiTaskTier.Fast,
            ).getOrThrow()
        }.getOrElse {
            if (lang.equals("Spanish", ignoreCase = true) || lang.equals("Español", ignoreCase = true)) {
                "Tienes ${stats.totalSongs} canciones (${stats.likedSongs} favoritas) y ${stats.listenedMinutes} minutos escuchados. " +
                    (stats.topArtists.firstOrNull()?.let { "Tu artista principal es ${it.first}. " } ?: "") +
                    "Tienes ${stats.unplayedCount} temas sin reproducir y ${stats.duplicates.size} posibles duplicados."
            } else {
                "You have ${stats.totalSongs} songs (${stats.likedSongs} liked) with ${stats.listenedMinutes} minutes listened. " +
                    "${stats.unplayedCount} unplayed tracks and ${stats.duplicates.size} duplicate groups detected."
            }
        }
        stats to summary
    }

    suspend fun smartPlaylist(kind: String, songs: List<Song>? = null): Pair<String, List<Song>> {
        val lib = songs ?: library()
        return when (kind) {
            "favorites" -> "Favoritas" to lib.filter { it.song.liked }.sortedByDescending { it.song.totalPlayTime }.take(30)
            "unplayed" -> "Por descubrir" to lib.filter { it.song.totalPlayTime <= 0L }.shuffled().take(25)
            else -> "Más escuchadas" to lib.sortedByDescending { it.song.totalPlayTime }.take(25)
        }
    }

    // ---------------------------------------------------------------- info, artists & lyrics

    suspend fun aboutSong(song: Song, lyrics: String? = null, bpm: Float? = null, key: String? = null): Result<String> {
        val facts = buildString {
            append("Title: ${song.song.title}\n")
            append("Artist: ${song.artists.joinToString(", ") { it.name }}\n")
            song.song.albumName?.let { append("Album: $it\n") }
            song.song.year?.let { append("Year: $it\n") }
            song.song.genre?.let { append("Genre: $it\n") }
            bpm?.let { append("Detected BPM: ${it.toInt()}\n") }
            key?.let { append("Detected Key: $it\n") }
            append("Duration: ${song.song.duration / 60}:${(song.song.duration % 60).toString().padStart(2, '0')}\n")
            append("Liked: ${song.song.liked}\n")
            if (!lyrics.isNullOrBlank()) append("\nLyrics (excerpt):\n${lyrics.take(2500)}\n")
        }
        val lang = responseLang()
        return client.chat(
            listOf(
                AiMessage.system(
                    "You are a musicologist writing for a listener. Explain the song's background, musical structure/mood, what the lyrics are about, " +
                        "and one detail worth noticing in the production. Use only facts you are confident about; when unsure, say what is uncertain. " +
                        "ALWAYS write in natural $lang, in short plain paragraphs, no markdown headings or asterisks.",
                ),
                AiMessage.user(facts),
            ),
            temperature = 0.5f,
            maxTokens = 800,
            purpose = "song info",
            tier = AiTaskTier.Chat,
        )
    }

    suspend fun aboutArtist(artistName: String, songs: List<Song>? = null): Result<String> {
        val lib = songs ?: library()
        val cleanArtist = artistName.trim()
        if (cleanArtist.isBlank()) {
            return Result.failure(AiFailure(AiFailure.Kind.BadReply, "No artist name available for this track."))
        }
        val inLibrary = lib.filter { song ->
            song.artists.any { it.name.equals(cleanArtist, ignoreCase = true) }
        }.take(12).joinToString(", ") { it.song.title }

        val lang = responseLang()
        return client.chat(
            listOf(
                AiMessage.system(
                    "You are a music historian and critic. Give a concise, engaging profile of the artist: origin, musical style, " +
                        "most influential eras/albums, and similar artists to explore. Be honest when uncertain and never fabricate discography. " +
                        "ALWAYS write in natural $lang, in short plain paragraphs, no markdown.",
                ),
                AiMessage.user(
                    buildString {
                        append("Artist: $cleanArtist\n")
                        if (inLibrary.isNotBlank()) append("Songs by this artist in the listener's library: $inLibrary\n")
                    },
                ),
            ),
            temperature = 0.5f,
            maxTokens = 800,
            purpose = "artist info",
            tier = AiTaskTier.Chat,
        )
    }

    suspend fun analyzeLyrics(song: Song, lyrics: String): Result<String> {
        if (lyrics.isBlank()) return Result.failure(AiFailure(AiFailure.Kind.BadReply, "There are no lyrics to analyse for this song."))
        val lang = responseLang()
        return client.chat(
            listOf(
                AiMessage.system(
                    "Analyse song lyrics. ALWAYS answer in natural $lang with these short labelled parts: Idioma / Language, Historia, Temas, " +
                        "Arco emocional, Tres versos clave (quoted), Contexto breve del artista si se conoce. " +
                        "Never quote lines that aren't in the text.",
                ),
                AiMessage.user("Song: ${song.song.title} — ${song.artists.joinToString(", ") { it.name }}\n\nLyrics:\n${lyrics.take(6000)}"),
            ),
            temperature = 0.4f,
            maxTokens = 1000,
            purpose = "lyrics analysis",
            tier = AiTaskTier.Chat,
        )
    }

    /** lyrics already kept on the phone, when there are any */
    suspend fun lyricsOf(song: Song): String? = runCatching {
        lyricsHelper.getLyrics(song.toMediaMetadata()).lyrics.takeIf { it.isNotBlank() }
    }.getOrNull()

    suspend fun translateLyrics(lyrics: String, targetLanguage: String): Result<String> {
        if (lyrics.isBlank()) return Result.failure(AiFailure(AiFailure.Kind.BadReply, "There is nothing to translate."))
        val lines = lyrics.lines().size
        return client.chat(
            listOf(
                AiMessage.system(
                    "Translate the following song lyrics into $targetLanguage. Keep EXACTLY the same number of lines ($lines), keep timestamps like [00:12.34] untouched, " +
                        "and answer with a JSON array of strings, one per line, nothing else. Keep the meaning and singability.",
                ),
                AiMessage.user(lyrics.take(6000)),
            ),
            temperature = 0.3f,
            maxTokens = 2500,
            json = false,
            purpose = "translation",
            tier = AiTaskTier.Chat,
        ).mapCatching { raw ->
            val array = AiJson.arrayOf(raw)
            if (array == null) raw else (0 until array.length()).joinToString("\n") { array.optString(it) }
        }
    }

    /** Translates lyrics, persists them locally in LyricsEntity for synced bilingual display, and builds bilingual output. */
    suspend fun translateLyricsAndSave(
        song: Song,
        rawLyrics: String,
        targetLanguage: String,
    ): Result<TranslatedLyricsResult> = translateLyrics(rawLyrics, targetLanguage).mapCatching { translated ->
        val origLines = rawLyrics.lines()
        val transLines = translated.lines()
        val bilingual = origLines.mapIndexed { idx, orig ->
            val tr = transLines.getOrNull(idx).orEmpty().trim()
            if (orig.isBlank()) ""
            else if (tr.isNotBlank() && !tr.equals(orig.trim(), ignoreCase = true)) "$orig\n→ $tr"
            else orig
        }.joinToString("\n")

        // Save locally to Room database so EduTube's synced lyrics & karaoke view has the translation cached
        withContext(Dispatchers.IO) {
            runCatching {
                val existing = database.lyrics(song.song.id).first()
                val updated = (existing ?: LyricsEntity(id = song.song.id, lyrics = rawLyrics, provider = "Groq AI")).copy(
                    translatedLyrics = translated,
                    translationLanguage = targetLanguage,
                    translationMode = "line",
                )
                database.query { upsert(updated) }
            }
        }

        TranslatedLyricsResult(
            original = rawLyrics,
            translated = translated,
            bilingual = bilingual,
            targetLanguage = targetLanguage,
        )
    }

    // ---------------------------------------------------------------- voice & spoken translation

    suspend fun heard(wav: ByteArray, language: String? = null): Result<String> = runCatching {
        client.transcribe(wav, language = language, accurate = false).getOrThrow()
    }

    /** Transcribes spoken audio using Whisper large-v3 and translates it into [targetLanguage] with Groq LLM. */
    suspend fun translateSpoken(wav: ByteArray, targetLanguage: String): Result<SpokenTranslation> = runCatching {
        val original = client.transcribe(wav, accurate = true).getOrThrow()
        val translated = client.chat(
            listOf(
                AiMessage.system(
                    "Translate the following spoken text naturally into $targetLanguage. " +
                        "Output ONLY the translation text, with no quotes, notes or explanations.",
                ),
                AiMessage.user(original),
            ),
            temperature = 0.25f,
            maxTokens = 800,
            purpose = "spoken translation",
            tier = AiTaskTier.Fast,
        ).getOrThrow().trim()
        SpokenTranslation(original = original, translated = translated, targetLanguage = targetLanguage)
    }

    // ---------------------------------------------------------------- helpers

    sealed interface Availability {
        data object Ready : Availability
        data class MissingKey(val page: String) : Availability
        data class MissingConsent(val page: String) : Availability
    }

    suspend fun availability(): Availability {
        val config = context.aiConfig()
        return when {
            context.aiKey().isBlank() -> Availability.MissingKey(config.provider.keyPage)
            !config.consent || !config.enabled -> Availability.MissingConsent(config.provider.keyPage)
            else -> Availability.Ready
        }
    }

    /** rough energy from the genre tag, 0..1; used when the analyser hasn't seen the song yet */
    fun energyOf(genre: String?): Float {
        val g = genre?.lowercase().orEmpty()
        if (g.isBlank()) return 0.5f
        val high = listOf("metal", "punk", "hardcore", "drum and bass", "dnb", "techno", "edm", "house", "dance", "reggaeton", "hip hop", "rap", "rock")
        val mid = listOf("pop", "indie", "alternative", "funk", "disco", "latin", "soul", "soundtrack")
        val low = listOf("ambient", "lo-fi", "lofi", "classical", "piano", "acoustic", "ballad", "chill", "jazz", "folk", "sleep")
        return when {
            high.any { g.contains(it) } -> 0.82f
            low.any { g.contains(it) } -> 0.28f
            mid.any { g.contains(it) } -> 0.6f
            else -> 0.5f
        }
    }

    /** a compact digest for showing what the assistant is working from */
    fun digest(songs: List<Song>): JSONObject = JSONObject().apply {
        put("songs", songs.size)
        put("liked", songs.count { it.song.liked })
        put("genres", songs.mapNotNull { it.song.genre }.distinct().size)
    }
}
