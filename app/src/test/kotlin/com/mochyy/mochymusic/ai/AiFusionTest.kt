// AiFusionTest.kt

package com.mochyy.mochymusic.ai

import com.mochyy.mochymusic.crossmix.Harmony
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-logic unit tests for the Groq Plug & Play AI layer: model auto-selection & failover,
 * subtitle generation (SRT/VTT/LRC), JSON parsing, voice commands, DJ ordering, and WAV encoding.
 */
class AiFusionTest {

    // -- Groq automatic model selection -----------------------------------------------------

    @Test
    fun `groq model selector picks preferred chat, fast, and whisper models while filtering non-chat`() {
        val liveGroqModels = listOf(
            "llama-guard-3-8b",
            "playai-tts",
            "whisper-large-v3",
            "whisper-large-v3-turbo",
            "llama-3.1-8b-instant",
            "llama-3.3-70b-versatile",
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
        )
        val selected = AiModelSelector.selectForGroq(liveGroqModels)
        assertEquals("openai/gpt-oss-20b", selected.chatModel)
        assertEquals("llama-3.1-8b-instant", selected.fastModel)
        assertEquals("whisper-large-v3-turbo", selected.transcribeModel)
        assertEquals("whisper-large-v3", selected.accurateTranscribeModel)
        assertTrue(selected.chatFallbacks.contains("llama-3.3-70b-versatile"))
        assertFalse(selected.chatFallbacks.contains("llama-guard-3-8b"))
        assertFalse(selected.chatFallbacks.contains("playai-tts"))
        assertFalse(selected.chatFallbacks.contains("whisper-large-v3"))
    }

    @Test
    fun `groq model selector gracefully handles future or unknown models`() {
        val futureModels = listOf("groq-future-chat-90b", "whisper-large-v4")
        val selected = AiModelSelector.selectForGroq(futureModels)
        assertEquals("groq-future-chat-90b", selected.chatModel)
        assertEquals("groq-future-chat-90b", selected.fastModel)
        assertEquals("whisper-large-v4", selected.transcribeModel)
        assertEquals("whisper-large-v4", selected.accurateTranscribeModel)
    }

    // -- Gemini automatic model selection ---------------------------------------------------

    @Test
    fun `gemini model selector strips prefix, chooses optimal models, and filters non-chat`() {
        val liveGeminiModels = listOf(
            "models/text-embedding-004",
            "models/imagen-3.0-generate-002",
            "models/veo-2.0-generate-001",
            "models/aqa",
            "models/gemini-2.5-flash-preview-tts",
            "models/gemini-2.0-flash",
            "models/gemini-2.5-flash-lite",
            "models/gemini-2.5-flash",
            "models/gemini-2.5-pro",
        )
        val selected = AiModelSelector.selectForGemini(liveGeminiModels)
        assertEquals("gemini-2.5-flash", selected.chatModel)
        assertEquals("gemini-2.5-flash-lite", selected.fastModel)
        assertEquals("gemini-2.5-flash", selected.transcribeModel)
        assertTrue(selected.chatFallbacks.contains("gemini-2.5-pro"))
        assertFalse(selected.chatFallbacks.contains("text-embedding-004"))
        assertFalse(selected.chatFallbacks.contains("imagen-3.0-generate-002"))
        assertFalse(selected.chatFallbacks.contains("veo-2.0-generate-001"))
        assertFalse(selected.chatFallbacks.contains("aqa"))
        assertFalse(selected.chatFallbacks.contains("gemini-2.5-flash-preview-tts"))
    }

    @Test
    fun `gemini model selector gracefully handles future gemini models`() {
        val futureModels = listOf("models/gemini-3.5-flash")
        val selected = AiModelSelector.selectForGemini(futureModels)
        assertEquals("gemini-3.5-flash", selected.chatModel)
        assertEquals("gemini-3.5-flash", selected.fastModel)
        assertEquals("gemini-3.5-flash", selected.transcribeModel)
    }

    // -- Subtitles (SRT / VTT / LRC) --------------------------------------------------------

    @Test
    fun `subtitles export valid srt, vtt and bilingual lrc from synced lyrics`() {
        val raw = "[00:12.50]Hello world\n[00:16.00]Second line"
        val translated = "Hola mundo\nSegunda línea"

        val srt = AiSubtitles.format(raw, translated, AiSubtitles.Format.SRT)
        assertTrue(srt.contains("00:00:12,500 --> 00:00:16,000"))
        assertTrue(srt.contains("Hello world\nHola mundo"))

        val vtt = AiSubtitles.format(raw, translated, AiSubtitles.Format.VTT)
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:12.500 --> 00:00:16.000"))

        val lrc = AiSubtitles.format(raw, translated, AiSubtitles.Format.LRC)
        assertTrue(lrc.contains("[00:12.50] Hello world / Hola mundo"))
    }

    // -- replies ----------------------------------------------------------------------------

    @Test
    fun `json is found under fences and prose`() {
        val fenced = "```json\n{\"ids\":[\"a\",\"b\"]}\n```"
        assertEquals(listOf("a", "b"), AiJson.ids(fenced))

        val chatty = "Sure, here is the set: {\"ids\":[{\"id\":\"x\"},\"y\"]} — enjoy."
        assertEquals(listOf("x", "y"), AiJson.ids(chatty))

        assertNull(AiJson.objectOf("no json at all"))
    }

    @Test
    fun `search spec reads every field and tolerates a missing one`() {
        val spec = AiSearchSpec.parse(
            """{"keywords":["rain","night"],"genres":["lo-fi"],"moods":["calm"],"bpmMin":70,"bpmMax":95,"explanation":"quiet songs for rain"}""",
        )
        assertEquals(listOf("rain", "night"), spec.keywords)
        assertEquals(listOf("lo-fi"), spec.genres)
        assertEquals(70, spec.bpmMin)
        assertEquals("quiet songs for rain", spec.explanation)

        val plain = AiSearchSpec.parse("something like Bonobo")
        assertEquals(listOf("something like Bonobo"), plain.keywords)
        assertNull(plain.bpmMin)
    }

    // -- voice ------------------------------------------------------------------------------

    @Test
    fun `voice commands are read in english and spanish`() {
        assertEquals(AiVoiceAction.Pause, AiVoiceCommands.parse("pause the music").first)
        assertEquals(AiVoiceAction.Next, AiVoiceCommands.parse("siguiente canción").first)
        assertEquals(AiVoiceAction.Play, AiVoiceCommands.parse("hey edutube play Bohemian Rhapsody").first)
        assertEquals("bohemian rhapsody", AiVoiceCommands.parse("hey edutube play Bohemian Rhapsody").second)
        assertEquals(AiVoiceAction.Gym, AiVoiceCommands.parse("pon modo gimnasio").first)
        assertEquals(AiVoiceAction.Karaoke, AiVoiceCommands.parse("pon karaoke").first)
        assertEquals(AiVoiceAction.Recommend, AiVoiceCommands.parse("recomiéndame rock").first)
        assertEquals(AiVoiceAction.Ask, AiVoiceCommands.parse("what is this album about?").first)
        assertEquals(AiVoiceAction.Unknown, AiVoiceCommands.parse("   ").first)
    }

    // -- dj ---------------------------------------------------------------------------------

    private fun track(
        id: String,
        artist: String = "Artist $id",
        genre: String = "house",
        bpm: Float = 124f,
        key: String = "A minor",
        energy: Float = 0.8f,
        minutes: Int = 4,
    ) = AiTrack(
        id = id,
        title = "Song $id",
        artist = artist,
        genre = genre,
        year = 2020,
        durationMs = minutes * 60_000L,
        bpm = bpm,
        key = key,
        energy = energy,
        liked = false,
        playedMs = 0L,
        addedMs = 0L,
    )

    @Test
    fun `camelot distances match the wheel`() {
        assertEquals(0, Harmony.camelotDistance("A minor", "A minor"))
        assertEquals(1, Harmony.camelotDistance("A minor", "C major"))
        assertEquals(1, Harmony.camelotDistance("A minor", "E minor"))
        assertNotNull(Harmony.camelotDistance("A minor", "F# major"))
    }

    @Test
    fun `a dj set starts where told and never repeats a song`() {
        val engine = DjEngine()
        val tracks = (1..12).map { track("$it", artist = "Artist $it") }
        val set = engine.build(
            candidates = tracks,
            mood = DjMood.PARTY,
            minutes = 30,
            intervention = DjIntervention.BALANCED,
            startId = "7",
        )
        assertTrue(set.isNotEmpty())
        assertEquals("7", set.first().id)
        assertEquals(set.size, set.map { it.id }.distinct().size)
        assertTrue(set.size >= 5)
        assertTrue(set.sumOf { it.durationMs } <= 30 * 60_000L + 4 * 60_000L)
    }

    @Test
    fun `recent songs are pushed down the set`() {
        val engine = DjEngine()
        val tracks = (1..10).map { track("$it") }
        val recent = setOf("1", "2", "3")
        val set = engine.build(tracks, DjMood.GYM, minutes = 20, intervention = DjIntervention.BALANCED, recentIds = recent)
        assertTrue(set.first().id !in recent)
        assertNotNull(set.firstOrNull())
    }

    @Test
    fun `an empty library gives an empty set`() {
        assertTrue(DjEngine().build(emptyList(), DjMood.RELAX, 30, DjIntervention.OFF).isEmpty())
    }

    @Test
    fun `a prompt line carries the fields the model needs`() {
        val line = track("abc", artist = "Someone", genre = "techno", bpm = 130f, key = "G minor", energy = 0.9f).line()
        val parts = line.split(" | ")
        assertEquals("abc", parts[0])
        assertEquals("Song abc", parts[1])
        assertEquals("Someone", parts[2])
        assertEquals("techno", parts[3])
        assertEquals("130", parts[4])
        assertEquals("G minor", parts[5])
        assertEquals("90", parts[6])
    }

    // -- recorder ---------------------------------------------------------------------------

    @Test
    fun `wav header describes the pcm that follows`() {
        val pcm = ByteArray(1600) { 1 }
        val wav = AiVoiceRecorder.wav(pcm, sampleRate = 16_000, channels = 1, bits = 16)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("fmt ", String(wav, 12, 4))
        assertEquals("data", String(wav, 36, 4))
        val le = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(wav.size - 8, le.getInt(4))
        assertEquals(16_000, le.getInt(24))
        assertEquals(1, le.getShort(22).toInt())
        assertEquals(2, le.getShort(32).toInt())
        assertEquals(pcm.size, le.getInt(40))
    }

    // -- Spanish DJ transition notes & Smart Library analyzer -------------------------------

    @Test
    fun `dj transition note renders natural spanish when requested`() {
        val engine = DjEngine()
        val a = track("1", bpm = 124f, key = "A minor")
        val b = track("2", bpm = 125f, key = "C major")
        val note = engine.transitionNote(a, b, language = "Spanish")
        assertTrue(note.contains("Tonalidades vecinas"))
        assertTrue(note.contains("Ritmo clavado"))
    }

    @Test
    fun `smart library analyzer normalizes titles, finds duplicates, and computes stats`() {
        assertEquals("bohemian rhapsody", AiLibraryAnalyzer.normalizeTitle("Bohemian Rhapsody (Remastered 2011)"))
        assertEquals("blinding lights", AiLibraryAnalyzer.normalizeTitle("Blinding Lights [Official Video]"))

        val songs = listOf(
            track("1", artist = "Queen", genre = "Rock").copy(title = "Bohemian Rhapsody", liked = true, playedMs = 600_000L),
            track("2", artist = "Queen", genre = "Rock").copy(title = "Bohemian Rhapsody (Official Video)", liked = false, playedMs = 0L),
            track("3", artist = "Daft Punk", genre = "Electronic").copy(title = "One More Time", liked = true, playedMs = 300_000L),
        )
        val stats = AiLibraryAnalyzer.analyze(songs)
        assertEquals(3, stats.totalSongs)
        assertEquals(2, stats.likedSongs)
        assertEquals(1, stats.unplayedCount)
        assertEquals(15L, stats.listenedMinutes)
        assertEquals(1, stats.duplicates.size)
        assertEquals(2, stats.duplicates.first().tracks.size)
        assertEquals("Queen", stats.topArtists.first().first)
        assertEquals("Rock", stats.topGenres.first().first)
    }
}
