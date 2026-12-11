// AiFusionScreen.kt

package com.mochyy.mochymusic.ui.screens.ai

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigation.NavController
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ai.AiBudget
import com.mochyy.mochymusic.ai.AiConversation
import com.mochyy.mochymusic.ai.AiFusionService
import com.mochyy.mochymusic.ai.AiLibraryAnalyzer
import com.mochyy.mochymusic.ai.AiMessage
import com.mochyy.mochymusic.ai.AiPrefs
import com.mochyy.mochymusic.ai.AiProviders
import com.mochyy.mochymusic.ai.AiSubtitles
import com.mochyy.mochymusic.ai.AiTrack
import com.mochyy.mochymusic.ai.AiTurn
import com.mochyy.mochymusic.ai.AiVoiceAction
import com.mochyy.mochymusic.ai.AiVoiceCommands
import com.mochyy.mochymusic.ai.AiVoiceRecorder
import com.mochyy.mochymusic.ai.DjIntervention
import com.mochyy.mochymusic.ai.DjMood
import com.mochyy.mochymusic.ai.EduMood
import com.mochyy.mochymusic.ai.EduTrackAnalyzer
import com.mochyy.mochymusic.ai.MusicDnaEngine
import com.mochyy.mochymusic.ai.MusicDnaProfile
import com.mochyy.mochymusic.ai.TranslatedLyricsResult
import com.mochyy.mochymusic.ai.aiConfig
import com.mochyy.mochymusic.stems.StemChannel
import com.mochyy.mochymusic.stems.StemQuickMode
import com.mochyy.mochymusic.ui.screens.stems.EduStemStudioRoute
import com.mochyy.mochymusic.db.entities.Song
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.lyrics.LyricsTranslationHelper
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import com.mochyy.mochymusic.ui.screens.settings.AiFusionSettingsRoute
import com.mochyy.mochymusic.utils.rememberPreference
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

const val AiFusionRoute = "ai_fusion"

private enum class AiMode { Intelligence, Ask, Search, Playlist, Dj, Recommend, SpokenTranslate, Library }

/**
 * EduTube AI Hub: conversational assistant, smart search, playlist generator (with local save),
 * intelligent DJ with real BPM/Key harmony, personalized recommendations, artist & song info,
 * bilingual synced lyrics + SRT/VTT/LRC export, karaoke toggle, voice commands and spoken
 * translation (Groq Whisper + Groq LLM + Android TTS).
 */
@Composable
fun AiFusionScreen(navController: NavController) {
    val context = LocalContext.current
    val app = context.applicationContext
    val entry = remember(app) {
        EntryPointAccessors.fromApplication(app, com.mochyy.mochymusic.di.AiFusionEntryPoint::class.java)
    }
    val service = remember(entry) { entry.aiFusionService() }
    val history = remember(entry) { entry.aiHistoryStore() }
    val speech = remember(entry) { entry.aiSpeechEngine() }
    val stemEngine = remember(entry) { entry.eduStemEngine() }
    val memoryEngine = remember(entry) { entry.musicMemoryEngine() }
    val budget = remember(app) { AiBudget(app) }
    val blockedArtists by memoryEngine.blockedArtists.collectAsState()
    val playerConnection = LocalPlayerConnection.current
    val songFlow = playerConnection?.currentSong ?: remember { flowOf<Song?>(null) }
    val currentSong by songFlow.collectAsState(initial = null)
    val scope = rememberCoroutineScope()

    val (spokenLang, onSpokenLang) = rememberPreference(AiPrefs.SpokenTargetLangKey, "Spanish")
    val (responseLang) = rememberPreference(AiPrefs.ResponseLanguageKey, AiPrefs.DefaultResponseLanguage)
    val (djHostVoice, onDjHostVoice) = rememberPreference(AiPrefs.DjHostVoiceKey, true)
    val (providerId) = rememberPreference(AiPrefs.ProviderKey, AiProviders.Groq.id)
    val activeProvider = remember(providerId) { AiProviders.of(providerId) }
    val engineBadge = if (activeProvider.isGemini) "GEMINI" else activeProvider.label.uppercase(Locale.getDefault())
    val isSpeaking by speech.isSpeaking.collectAsState()

    var conversation by remember { mutableStateOf(history.newConversation()) }
    var turns by remember { mutableStateOf<List<AiTurn>>(emptyList()) }
    var mode by remember { mutableStateOf(AiMode.Intelligence) }
    var selectedEduMood by remember { mutableStateOf(EduMood.MELANCHOLIC) }
    var dnaProfile by remember { mutableStateOf<MusicDnaProfile?>(null) }
    var dailyUsage by remember { mutableStateOf(0 to AiPrefs.DefaultBudget) }
    var monthlyUsage by remember { mutableStateOf(0 to AiPrefs.DefaultMonthlyBudget) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<Song>>(emptyList()) }
    var pendingTitle by remember { mutableStateOf("") }
    var lastTranslatedLyrics by remember { mutableStateOf<TranslatedLyricsResult?>(null) }
    var mood by remember { mutableStateOf(DjMood.DRIVE) }
    var minutes by remember { mutableIntStateOf(45) }
    var djLevel by remember { mutableStateOf(DjIntervention.BALANCED) }
    var needsSetup by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var languagePickerFor by remember { mutableStateOf<String?>(null) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var savedConversations by remember { mutableStateOf<List<AiConversation>>(emptyList()) }
    var libraryStats by remember { mutableStateOf<AiLibraryAnalyzer.LibraryStats?>(null) }
    var librarySummary by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { speech.stop() }
    }

    LaunchedEffect(Unit) {
        needsSetup = runCatching { service.availability() }.getOrNull() !is AiFusionService.Availability.Ready
        djLevel = runCatching { context.aiConfig().djLevel }.getOrDefault(DjIntervention.BALANCED)
        dailyUsage = runCatching { budget.used() }.getOrDefault(0 to AiPrefs.DefaultBudget)
        monthlyUsage = runCatching { budget.usedMonthly() }.getOrDefault(0 to AiPrefs.DefaultMonthlyBudget)
        val localTracks = runCatching { service.tracks() }.getOrDefault(emptyList())
        dnaProfile = MusicDnaEngine.build(localTracks)
        libraryStats = AiLibraryAnalyzer.analyze(localTracks)
    }

    LaunchedEffect(mode) {
        if (mode == AiMode.Library && libraryStats == null) {
            val localTracks = runCatching { service.tracks() }.getOrDefault(emptyList())
            libraryStats = AiLibraryAnalyzer.analyze(localTracks)
        }
        if (mode == AiMode.Intelligence) {
            dailyUsage = runCatching { budget.used() }.getOrDefault(0 to AiPrefs.DefaultBudget)
            monthlyUsage = runCatching { budget.usedMonthly() }.getOrDefault(0 to AiPrefs.DefaultMonthlyBudget)
        }
    }

    fun bpmOf(id: String): Float? = playerConnection?.cachedTrackAnalysis(id)?.bpm
        ?: playerConnection?.cachedTrackBpm(id)?.toFloat()

    fun keyOf(id: String): String? = playerConnection?.cachedTrackAnalysis(id)?.key

    fun addTurn(turn: AiTurn) {
        turns = turns + turn
        val snapshot = conversation
        snapshot.turns.clear()
        snapshot.turns.addAll(turns)
        scope.launch(Dispatchers.IO) { history.save(snapshot) }
    }

    fun fail(error: Throwable) {
        status = error.message ?: "Something went wrong"
    }

    fun play(songs: List<Song>, title: String) {
        val connection = playerConnection ?: return
        if (songs.isEmpty()) return
        connection.playQueue(ListQueue(title = title, items = songs.map { it.toMediaItem() }))
    }

    fun shareSubtitles(format: AiSubtitles.Format) {
        val tr = lastTranslatedLyrics ?: return
        val content = AiSubtitles.format(tr.original, tr.translated, format)
        if (content.isBlank()) return
        val title = currentSong?.song?.title?.ifBlank { "EduTube" } ?: "EduTube"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "$title.${format.ext}")
            putExtra(Intent.EXTRA_TEXT, content)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Export ${format.label}"))
        }
    }

    fun startDj(overrideMood: DjMood = mood, autoPlay: Boolean = false) {
        if (busy) return
        mood = overrideMood
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            val library = memoryEngine.filterBlockedSongs(runCatching { service.library() }.getOrDefault(emptyList()))
            val byId = library.associateBy { it.song.id }
            service.dj(
                mood = overrideMood,
                minutes = minutes,
                intervention = djLevel,
                songs = library,
                startId = currentSong?.song?.id,
                bpmOf = ::bpmOf,
                keyOf = ::keyOf,
            ).onSuccess { session ->
                val songs = session.tracks.mapNotNull { track -> byId[track.id] }
                pending = songs
                pendingTitle = "${overrideMood.label} · ${minutes} min"
                addTurn(
                    AiTurn(
                        role = "assistant",
                        text = session.note.ifBlank { session.tracks.joinToString("\n") { it.title } },
                        action = "dj",
                    ),
                )
                if (autoPlay && songs.isNotEmpty()) play(songs, pendingTitle)
                if (djHostVoice && session.tracks.isNotEmpty()) {
                    service.djHostScript(overrideMood, session.tracks).onSuccess { hostLine ->
                        addTurn(AiTurn(role = "assistant", text = hostLine, action = "dj host"))
                        speech.speak(hostLine, responseLang)
                    }
                }
                status = null
            }.onFailure(::fail)
            busy = false
        }
    }

    fun analyzeLibrary() {
        if (busy) return
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            service.libraryInsights()
                .onSuccess { (stats, summary) ->
                    libraryStats = stats
                    librarySummary = summary
                    addTurn(AiTurn(role = "assistant", text = summary, action = "library"))
                    status = null
                }
                .onFailure(::fail)
            busy = false
        }
    }

    fun loadSmartPlaylist(kind: String) {
        if (busy) return
        busy = true
        scope.launch {
            val (title, songs) = service.smartPlaylist(kind)
            pending = songs
            pendingTitle = title
            status = if (songs.isEmpty()) context.getString(R.string.ai_library_empty_smart) else null
            busy = false
        }
    }

    fun loadRecommendations(hint: String = "") {
        if (busy) return
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            service.recommendations(
                currentSong = currentSong,
                hint = hint,
                bpmOf = ::bpmOf,
                keyOf = ::keyOf,
            ).onSuccess { (note, rawSongs) ->
                val songs = memoryEngine.filterBlockedSongs(rawSongs)
                pending = songs
                pendingTitle = context.getString(R.string.ai_mode_recommend)
                val body = buildString {
                    if (note.isNotBlank()) append(note).append("\n\n")
                    append(songLines(songs.take(10)))
                }
                addTurn(AiTurn(role = "assistant", text = body, action = "recommend"))
                status = null
            }.onFailure(::fail)
            busy = false
        }
    }

    fun handleDirectSmartAction(action: AiVoiceAction): String? {
        return when (action) {
            AiVoiceAction.StemKaraoke -> {
                stemEngine.applyQuickMode(StemQuickMode.KARAOKE)
                "Modo Karaoke activado en EduStem Studio (voz atenuada en tiempo real)."
            }
            AiVoiceAction.StemAcapella -> {
                stemEngine.applyQuickMode(StemQuickMode.ACAPELLA)
                "Modo A capela activado en EduStem Studio (solo voz)."
            }
            AiVoiceAction.StemSoloVocals -> {
                stemEngine.toggleSolo(StemChannel.VOCALS)
                "Aislando voz en EduStem Studio."
            }
            AiVoiceAction.StemSoloDrums -> {
                stemEngine.toggleSolo(StemChannel.DRUMS)
                "Aislando batería en EduStem Studio."
            }
            AiVoiceAction.StemSoloBass -> {
                stemEngine.toggleSolo(StemChannel.BASS)
                "Aislando bajo en EduStem Studio."
            }
            AiVoiceAction.StemSoloPiano -> {
                stemEngine.toggleSolo(StemChannel.PIANO)
                "Aislando piano en EduStem Studio."
            }
            AiVoiceAction.StemSoloGuitar -> {
                stemEngine.toggleSolo(StemChannel.GUITAR)
                "Aislando guitarra en EduStem Studio."
            }
            AiVoiceAction.StemSoloOther -> {
                stemEngine.toggleSolo(StemChannel.OTHER)
                "Aislando otros instrumentos en EduStem Studio."
            }
            AiVoiceAction.StemReset -> {
                stemEngine.resetMix()
                "Mezcla restablecida a Original en EduStem Studio."
            }
            AiVoiceAction.BlockArtist -> {
                val artist = currentSong?.artists?.firstOrNull()?.name
                if (artist.isNullOrBlank()) {
                    "No hay ninguna canción sonando para bloquear su artista."
                } else {
                    memoryEngine.blockArtist(artist)
                    playerConnection?.seekToNext()
                    "Listo: $artist añadido a tu memoria de artistas bloqueados. No volveré a recomendarlo."
                }
            }
            else -> null
        }
    }

    fun generateMoodPlaylist(targetMood: EduMood) {
        if (busy) return
        selectedEduMood = targetMood
        memoryEngine.recordMoodChoice(targetMood)
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            val library = memoryEngine.filterBlockedSongs(runCatching { service.library() }.getOrDefault(emptyList()))
            val byId = library.associateBy { it.song.id }
            val tracks = library.map { song ->
                AiTrack(
                    id = song.song.id,
                    title = song.song.title,
                    artist = song.artists.joinToString { it.name },
                    genre = song.song.genre,
                    year = song.song.year,
                    durationMs = song.song.duration.toLong().coerceAtLeast(0L) * 1000L,
                    bpm = bpmOf(song.song.id),
                    key = keyOf(song.song.id),
                    energy = 0.5f,
                    liked = song.song.liked,
                    playedMs = song.song.totalPlayTime,
                    addedMs = 0L,
                )
            }
            val ranked = EduTrackAnalyzer.buildMoodPlaylist(tracks, targetMood, blockedArtists, limit = 25)
            val songs = ranked.mapNotNull { byId[it.id] }
            pending = songs
            pendingTitle = "${targetMood.emoji} ${targetMood.labelEs} · EduMusic Pro"
            if (songs.isNotEmpty()) {
                play(songs, pendingTitle)
                addTurn(
                    AiTurn(
                        role = "assistant",
                        text = "Playlist inteligente generada para estado ${targetMood.emoji} ${targetMood.labelEs} (${songs.size} canciones).\n\n${songLines(songs.take(8))}",
                        action = "mood",
                    ),
                )
                status = null
            } else {
                status = "No hay canciones disponibles en tu biblioteca para este estado de ánimo."
            }
            busy = false
        }
    }

    fun ask(text: String, forceMode: AiMode = mode) {
        if (text.isBlank() || busy) return
        addTurn(AiTurn(role = "user", text = text))
        input = ""
        val (parsedAction, _) = AiVoiceCommands.parse(text)
        val directMsg = handleDirectSmartAction(parsedAction)
        if (directMsg != null) {
            addTurn(AiTurn(role = "assistant", text = directMsg, action = "edustem"))
            status = null
            return
        }
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            val conversationHistory = turns
                .filter { it.role == "user" || it.role == "assistant" }
                .takeLast(10)
                .map { if (it.role == "user") AiMessage.user(it.text) else AiMessage.assistant(it.text) }
            val nowPlaying = currentSong?.let { "${it.song.title} — ${it.artists.joinToString { artist -> artist.name }}" }
            when (forceMode) {
                AiMode.Intelligence, AiMode.Ask, AiMode.SpokenTranslate, AiMode.Library -> service.assistant(text, conversationHistory, nowPlaying)
                    .onSuccess { answer ->
                        addTurn(AiTurn(role = "assistant", text = answer))
                        status = null
                    }
                    .onFailure(::fail)

                AiMode.Search -> service.search(text)
                    .onSuccess { pair ->
                        val matches = pair.second
                        val top = matches.take(20)
                        val summary = buildString {
                            append(matches.size)
                            pair.first.explanation?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                        }
                        addTurn(AiTurn(role = "assistant", text = if (top.isEmpty()) summary else summary + "\n\n" + songLines(top), action = "search"))
                        pending = top
                        pendingTitle = text
                        status = null
                    }
                    .onFailure(::fail)

                AiMode.Playlist -> service.playlist(text, size = 20, bpmOf = ::bpmOf, keyOf = ::keyOf)
                    .onSuccess { songs ->
                        pending = songs
                        pendingTitle = text
                        addTurn(AiTurn(role = "assistant", text = songLines(songs), action = "playlist"))
                        status = null
                    }
                    .onFailure(::fail)

                AiMode.Recommend -> service.recommendations(currentSong = currentSong, hint = text, bpmOf = ::bpmOf, keyOf = ::keyOf)
                    .onSuccess { (note, songs) ->
                        pending = songs
                        pendingTitle = text.ifBlank { context.getString(R.string.ai_mode_recommend) }
                        val body = if (note.isBlank()) songLines(songs) else "$note\n\n${songLines(songs.take(10))}"
                        addTurn(AiTurn(role = "assistant", text = body, action = "recommend"))
                        status = null
                    }
                    .onFailure(::fail)

                AiMode.Dj -> service.search(text)
                    .onSuccess { pair ->
                        pending = pair.second.take(20)
                        pendingTitle = text
                        addTurn(AiTurn(role = "assistant", text = songLines(pair.second.take(10)), action = "search"))
                        status = null
                    }
                    .onFailure(::fail)
            }
            busy = false
        }
    }

    fun tools(action: String, language: String? = null) {
        val song = currentSong
        if (song == null) {
            status = context.getString(R.string.ai_no_song)
            return
        }
        if (busy) return
        busy = true
        status = context.getString(R.string.ai_thinking)
        scope.launch {
            when (action) {
                "info" -> {
                    val lyrics = service.lyricsOf(song)
                    service.aboutSong(song, lyrics, bpm = bpmOf(song.song.id), key = keyOf(song.song.id))
                        .onSuccess {
                            addTurn(AiTurn(role = "assistant", text = it, action = "info"))
                            status = null
                        }
                        .onFailure(::fail)
                }
                "artist" -> {
                    val artistName = song.artists.joinToString(", ") { it.name }
                    service.aboutArtist(artistName)
                        .onSuccess {
                            addTurn(AiTurn(role = "assistant", text = it, action = "artist"))
                            status = null
                        }
                        .onFailure(::fail)
                }
                "analyse" -> {
                    val lyrics = service.lyricsOf(song)
                    if (lyrics.isNullOrBlank()) {
                        status = context.getString(R.string.ai_no_lyrics)
                    } else {
                        service.analyzeLyrics(song, lyrics)
                            .onSuccess {
                                addTurn(AiTurn(role = "assistant", text = it, action = "lyrics"))
                                status = null
                            }
                            .onFailure(::fail)
                    }
                }
                "translate" -> {
                    val lyrics = service.lyricsOf(song)
                    if (lyrics.isNullOrBlank()) {
                        status = context.getString(R.string.ai_no_lyrics)
                    } else {
                        service.translateLyricsAndSave(song, lyrics, language ?: spokenLang)
                            .onSuccess { result ->
                                lastTranslatedLyrics = result
                                addTurn(AiTurn(role = "assistant", text = result.bilingual, action = "translation"))
                                status = context.getString(R.string.ai_lyrics_saved_bilingual)
                            }
                            .onFailure(::fail)
                    }
                }
                "karaoke" -> {
                    LyricsTranslationHelper.triggerManualTranslation()
                    status = context.getString(R.string.ai_karaoke_enabled_hint)
                }
            }
            busy = false
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) status = context.getString(R.string.ai_mic_needed)
    }

    fun recordAndTranslateSpoken() {
        if (busy || listening) return
        if (!AiVoiceRecorder.hasPermission(context)) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        listening = true
        status = context.getString(R.string.ai_listening)
        scope.launch {
            val wav = withContext(Dispatchers.IO) { AiVoiceRecorder.recordWav(context, seconds = 10) }
            if (wav == null) {
                status = null
                listening = false
                return@launch
            }
            status = context.getString(R.string.ai_translating_speech)
            val result = service.translateSpoken(wav, spokenLang)
            listening = false
            result.onSuccess { tr ->
                addTurn(AiTurn(role = "user", text = tr.original))
                addTurn(AiTurn(role = "assistant", text = tr.translated, action = "voice → ${tr.targetLanguage}"))
                speech.speak(tr.translated, tr.targetLanguage)
                status = null
            }.onFailure(::fail)
        }
    }

    fun listen() {
        if (busy || listening) return
        if (mode == AiMode.SpokenTranslate) {
            recordAndTranslateSpoken()
            return
        }
        if (!AiVoiceRecorder.hasPermission(context)) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        listening = true
        status = context.getString(R.string.ai_listening)
        scope.launch {
            val wav = withContext(Dispatchers.IO) { AiVoiceRecorder.recordWav(context) }
            if (wav == null) {
                status = null
                listening = false
                return@launch
            }
            status = context.getString(R.string.ai_transcribing)
            val spoken = service.heard(wav)
            listening = false
            spoken.onSuccess { heard ->
                val (action, query) = AiVoiceCommands.parse(heard)
                when (action) {
                    AiVoiceAction.Play -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        if (query.isNotBlank()) {
                            busy = true
                            service.search(query)
                                .onSuccess { pair ->
                                    val matches = pair.second.take(20)
                                    pending = matches
                                    pendingTitle = query
                                    addTurn(AiTurn(role = "assistant", text = songLines(matches.take(10)), action = "search"))
                                    if (matches.isNotEmpty()) play(matches, query)
                                    status = null
                                }
                                .onFailure(::fail)
                            busy = false
                        }
                    }
                    AiVoiceAction.Gym -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        startDj(DjMood.GYM, autoPlay = true)
                    }
                    AiVoiceAction.Focus -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        startDj(DjMood.FOCUS, autoPlay = true)
                    }
                    AiVoiceAction.Relax -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        startDj(DjMood.RELAX, autoPlay = true)
                    }
                    AiVoiceAction.Drive -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        startDj(DjMood.DRIVE, autoPlay = true)
                    }
                    AiVoiceAction.Party -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        startDj(DjMood.PARTY, autoPlay = true)
                    }
                    AiVoiceAction.Karaoke -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        tools("karaoke")
                    }
                    AiVoiceAction.StemKaraoke,
                    AiVoiceAction.StemAcapella,
                    AiVoiceAction.StemSoloVocals,
                    AiVoiceAction.StemSoloDrums,
                    AiVoiceAction.StemSoloBass,
                    AiVoiceAction.StemSoloPiano,
                    AiVoiceAction.StemSoloGuitar,
                    AiVoiceAction.StemSoloOther,
                    AiVoiceAction.StemReset,
                    AiVoiceAction.BlockArtist -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        val msg = handleDirectSmartAction(action).orEmpty()
                        addTurn(AiTurn(role = "assistant", text = msg, action = "edustem"))
                        speech.speak(msg, responseLang)
                        status = null
                    }
                    AiVoiceAction.Translate -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        tools("translate", query.ifBlank { spokenLang })
                    }
                    AiVoiceAction.Recommend -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        loadRecommendations(query)
                    }
                    AiVoiceAction.Ask -> {
                        ask(query.ifBlank { heard }, forceMode = AiMode.Ask)
                    }
                    else -> {
                        addTurn(AiTurn(role = "user", text = heard))
                        executeVoice(action, playerConnection)
                        status = null
                    }
                }
            }.onFailure(::fail)
        }
    }

    SubSettingsScaffold(
        title = stringResource(R.string.ai_title),
        onBack = { navController.navigateUp() },
        titleBadge = {
            Text(
                text = engineBadge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ai_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        val list = history.list()
                        withContext(Dispatchers.Main) {
                            savedConversations = list
                            showHistoryDialog = true
                        }
                    }
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.history),
                    contentDescription = stringResource(R.string.ai_history_title),
                    modifier = Modifier.size(20.dp),
                )
            }
            TextButton(onClick = {
                conversation = history.newConversation()
                turns = emptyList()
                pending = emptyList()
                lastTranslatedLyrics = null
                status = null
            }) {
                Text(stringResource(R.string.ai_new_chat))
            }
            if (isSpeaking) {
                TextButton(onClick = { speech.stop() }) {
                    Text(stringResource(R.string.ai_stop_voice))
                }
            }
            IconButton(onClick = { navController.navigate(AiFusionSettingsRoute) }) {
                Icon(
                    painter = painterResource(R.drawable.settings),
                    contentDescription = stringResource(R.string.ai_open_settings),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (needsSetup) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        text = stringResource(R.string.ai_setup_needed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    TextButton(onClick = { navController.navigate(AiFusionSettingsRoute) }) {
                        Text(stringResource(R.string.ai_open_settings))
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeChip(stringResource(R.string.ai_mode_intelligence), mode == AiMode.Intelligence) { mode = AiMode.Intelligence }
            ModeChip(stringResource(R.string.ai_mode_ask), mode == AiMode.Ask) { mode = AiMode.Ask }
            ModeChip(stringResource(R.string.ai_mode_search), mode == AiMode.Search) { mode = AiMode.Search }
            ModeChip(stringResource(R.string.ai_mode_playlist), mode == AiMode.Playlist) { mode = AiMode.Playlist }
            ModeChip(stringResource(R.string.ai_mode_dj), mode == AiMode.Dj) { mode = AiMode.Dj }
            ModeChip(stringResource(R.string.ai_mode_recommend), mode == AiMode.Recommend) { mode = AiMode.Recommend }
            ModeChip(stringResource(R.string.ai_mode_spoken), mode == AiMode.SpokenTranslate) { mode = AiMode.SpokenTranslate }
            ModeChip(stringResource(R.string.ai_mode_library), mode == AiMode.Library) { mode = AiMode.Library }
        }

        if (mode == AiMode.Intelligence) {
            val currentTrackProfile = remember(currentSong) {
                currentSong?.let { s ->
                    EduTrackAnalyzer.analyze(
                        AiTrack(
                            id = s.song.id,
                            title = s.song.title,
                            artist = s.artists.joinToString { it.name },
                            genre = s.song.genre,
                            year = s.song.year,
                            durationMs = s.song.duration.toLong().coerceAtLeast(0L) * 1000L,
                            bpm = bpmOf(s.song.id),
                            key = keyOf(s.song.id),
                            energy = 0.5f,
                            liked = s.song.liked,
                            playedMs = s.song.totalPlayTime,
                            addedMs = 0L,
                        ),
                    )
                }
            }
            EduMusicIntelligenceProPanel(
                selectedMood = selectedEduMood,
                onSelectMood = { selectedEduMood = it },
                onGenerateMoodPlaylist = { generateMoodPlaylist(it) },
                trackProfile = currentTrackProfile,
                dna = dnaProfile,
                blockedArtists = blockedArtists,
                onBlockCurrentArtist = {
                    handleDirectSmartAction(AiVoiceAction.BlockArtist)?.let { msg ->
                        addTurn(AiTurn(role = "assistant", text = msg, action = "memory"))
                    }
                },
                onUnblockArtist = { memoryEngine.unblockArtist(it) },
                onActivateKaraoke = {
                    handleDirectSmartAction(AiVoiceAction.StemKaraoke)?.let { msg ->
                        addTurn(AiTurn(role = "assistant", text = msg, action = "edustem"))
                    }
                },
                onOpenEduStemStudio = { navController.navigate(EduStemStudioRoute) },
                dailyUsage = dailyUsage,
                monthlyUsage = monthlyUsage,
                busy = busy,
            )
        }

        if (mode == AiMode.Dj) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DjMood.entries.forEach { option ->
                    ModeChip(stringResource(moodLabel(option)), mood == option) { mood = option }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = { minutes = (minutes - 15).coerceAtLeast(15) }) { Text("−") }
                Text(stringResource(R.string.ai_minutes, minutes), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { minutes = (minutes + 15).coerceAtMost(180) }) { Text("+") }
                ModeChip(stringResource(R.string.ai_dj_host_short), djHostVoice) { onDjHostVoice(!djHostVoice) }
                Spacer(Modifier.weight(1f))
                Button(onClick = { startDj() }, enabled = !busy) {
                    Text(stringResource(R.string.ai_mode_dj))
                }
            }
        }

        if (mode == AiMode.Library) {
            val stats = libraryStats
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ai_library_stats_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (stats != null) {
                        Text(
                            text = stringResource(
                                R.string.ai_library_stats_line,
                                stats.totalSongs,
                                stats.likedSongs,
                                stats.listenedMinutes,
                                stats.unplayedCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (stats.topArtists.isNotEmpty()) {
                            Text(
                                text = "${stringResource(R.string.ai_library_top_artists)}: ${stats.topArtists.take(4).joinToString(", ") { "${it.first} (${it.second})" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (stats.topGenres.isNotEmpty()) {
                            Text(
                                text = "${stringResource(R.string.ai_library_top_genres)}: ${stats.topGenres.take(4).joinToString(", ") { it.first }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (stats.duplicates.isEmpty()) {
                            Text(
                                text = stringResource(R.string.ai_library_no_duplicates),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.ai_library_duplicates_found, stats.duplicates.size),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = stats.duplicates.take(4).joinToString(" · ") { "${it.displayTitle} (${it.tracks.size})" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!librarySummary.isNullOrBlank()) {
                        Text(
                            text = librarySummary.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = { analyzeLibrary() },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.ai_library_analyze_button))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { loadSmartPlaylist("favorites") }, enabled = !busy) {
                            Text(stringResource(R.string.ai_smart_favorites))
                        }
                        OutlinedButton(onClick = { loadSmartPlaylist("unplayed") }, enabled = !busy) {
                            Text(stringResource(R.string.ai_smart_unplayed))
                        }
                        OutlinedButton(onClick = { loadSmartPlaylist("top") }, enabled = !busy) {
                            Text(stringResource(R.string.ai_smart_top))
                        }
                    }
                }
            }
        }

        if (mode == AiMode.Recommend) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { loadRecommendations(input) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.ai_generate_recommendations))
                }
            }
        }

        if (mode == AiMode.SpokenTranslate) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ai_spoken_desc),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = { languagePickerFor = "spoken" }) {
                            Text("${stringResource(R.string.ai_spoken_output)}: $spokenLang")
                        }
                        Button(
                            onClick = { recordAndTranslateSpoken() },
                            enabled = !busy && !listening,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.mic),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.ai_record_translate))
                        }
                    }
                }
            }
        }

        for (turn in turns.takeLast(20)) {
            val langForTurn = if (turn.action?.startsWith("voice") == true) spokenLang else responseLang
            TurnBubble(
                turn = turn,
                defaultAction = "$engineBadge AI",
                onSpeak = {
                    if (isSpeaking) speech.stop() else speech.speak(turn.text, langForTurn)
                },
            )
        }

        if (lastTranslatedLyrics != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { shareSubtitles(AiSubtitles.Format.SRT) }) {
                    Text(stringResource(R.string.ai_export_srt))
                }
                OutlinedButton(onClick = { shareSubtitles(AiSubtitles.Format.VTT) }) {
                    Text(stringResource(R.string.ai_export_vtt))
                }
                OutlinedButton(onClick = { shareSubtitles(AiSubtitles.Format.LRC) }) {
                    Text(stringResource(R.string.ai_export_lrc))
                }
            }
        }

        if (pending.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(pendingTitle, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(songLines(pending.take(4)), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { play(pending, pendingTitle) }) {
                            Text(stringResource(R.string.ai_play_pending, pending.size))
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    service.savePlaylist(pendingTitle, pending)
                                        .onSuccess { savedName ->
                                            status = context.getString(R.string.ai_playlist_saved, savedName)
                                        }
                                        .onFailure(::fail)
                                }
                            },
                        ) {
                            Text(stringResource(R.string.ai_save_playlist))
                        }
                    }
                }
            }
        }

        currentSong?.let { song ->
            ToolsHeader(stringResource(R.string.ai_section_tools))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = { tools("info") }, enabled = !busy) { Text(stringResource(R.string.ai_song_info)) }
                TextButton(onClick = { tools("artist") }, enabled = !busy) { Text(stringResource(R.string.ai_artist_info)) }
                TextButton(onClick = { tools("analyse") }, enabled = !busy) { Text(stringResource(R.string.ai_lyrics_analyze)) }
                TextButton(onClick = { languagePickerFor = "lyrics" }, enabled = !busy) { Text(stringResource(R.string.ai_lyrics_translate)) }
                TextButton(onClick = { tools("karaoke") }, enabled = !busy) { Text(stringResource(R.string.ai_karaoke_mode)) }
            }
            Text(
                text = songName(song),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }

        val hint = when (mode) {
            AiMode.Intelligence, AiMode.Ask -> stringResource(R.string.ai_input_hint_ask)
            AiMode.Search -> stringResource(R.string.ai_input_hint_search)
            AiMode.Playlist, AiMode.Dj -> stringResource(R.string.ai_input_hint_playlist)
            AiMode.Recommend -> stringResource(R.string.ai_input_hint_recommend)
            AiMode.SpokenTranslate, AiMode.Library -> stringResource(R.string.ai_input_hint_ask)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) },
                maxLines = 4,
                shape = RoundedCornerShape(18.dp),
            )
            IconButton(onClick = { listen() }, enabled = !busy && !listening) {
                Icon(
                    painter = painterResource(R.drawable.mic),
                    contentDescription = stringResource(R.string.ai_listen),
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(
                onClick = {
                    when {
                        mode == AiMode.Dj && input.isBlank() -> startDj()
                        mode == AiMode.Recommend && input.isBlank() -> loadRecommendations()
                        else -> ask(input)
                    }
                },
                enabled = !busy && (input.isNotBlank() || mode == AiMode.Dj || mode == AiMode.Recommend),
            ) {
                Icon(
                    painter = painterResource(R.drawable.send_chat),
                    contentDescription = stringResource(R.string.ai_send),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        val message = status
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }

        Spacer(Modifier.height(150.dp))
    }

    val pickerTarget = languagePickerFor
    if (pickerTarget != null) {
        TranslationLanguageDialog(
            onDismiss = { languagePickerFor = null },
            onPick = { language ->
                languagePickerFor = null
                if (pickerTarget == "spoken") {
                    onSpokenLang(language)
                } else {
                    tools("translate", language)
                }
            },
        )
    }

    if (showHistoryDialog) {
        ConversationHistoryDialog(
            conversations = savedConversations,
            onDismiss = { showHistoryDialog = false },
            onSelect = { selected ->
                conversation = selected
                turns = selected.turns.toList()
                showHistoryDialog = false
            },
            onDelete = { id ->
                scope.launch(Dispatchers.IO) {
                    history.delete(id)
                    val refreshed = history.list()
                    withContext(Dispatchers.Main) { savedConversations = refreshed }
                }
            },
        )
    }
}

private fun songName(song: Song): String =
    "${song.song.title} — ${song.artists.joinToString { it.name }}"

private fun songLines(songs: List<Song>): String = songs.joinToString("\n") { songName(it) }

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun TurnBubble(turn: AiTurn, defaultAction: String, onSpeak: () -> Unit) {
    val fromUser = turn.role == "user"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            Column(Modifier.padding(12.dp)) {
                if (!fromUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = (turn.action ?: defaultAction).uppercase(Locale.getDefault()),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        IconButton(onClick = onSpeak, modifier = Modifier.size(28.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.volume_up),
                                contentDescription = stringResource(R.string.ai_speak_aloud),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
                Text(turn.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ToolsHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun TranslationLanguageDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val languages = listOf(
        "Spanish" to "Español",
        "English" to "English",
        "French" to "Français",
        "German" to "Deutsch",
        "Italian" to "Italiano",
        "Portuguese" to "Português",
        "Japanese" to "日本語",
        "Korean" to "한국어",
        "Chinese" to "中文",
    )
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    text = stringResource(R.string.ai_lyrics_translate),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                languages.forEach { pair ->
                    TextButton(onClick = { onPick(pair.first) }, modifier = Modifier.fillMaxWidth()) {
                        Text(pair.second, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationHistoryDialog(
    conversations: List<AiConversation>,
    onDismiss: () -> Unit,
    onSelect: (AiConversation) -> Unit,
    onDelete: (String) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 14.dp)) {
                Text(
                    text = stringResource(R.string.ai_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                if (conversations.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_history_empty),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(conversations, key = { it.id }) { convo ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(convo) }
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = convo.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onDelete(convo.id) }, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        painter = painterResource(R.drawable.close),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ voice

private fun executeVoice(action: AiVoiceAction, player: PlayerConnection?) {
    when (action) {
        AiVoiceAction.Pause -> player?.pause()
        AiVoiceAction.Resume -> player?.play()
        AiVoiceAction.Next -> player?.seekToNext()
        AiVoiceAction.Previous -> player?.seekToPrevious()
        AiVoiceAction.Shuffle -> player?.toggleShuffle()
        AiVoiceAction.Like -> player?.toggleLike()
        else -> Unit
    }
}

private fun moodLabel(mood: DjMood): Int = when (mood) {
    DjMood.GYM -> R.string.ai_mood_gym
    DjMood.FOCUS -> R.string.ai_mood_focus
    DjMood.RELAX -> R.string.ai_mood_relax
    DjMood.DRIVE -> R.string.ai_mood_drive
    DjMood.PARTY -> R.string.ai_mood_party
}
