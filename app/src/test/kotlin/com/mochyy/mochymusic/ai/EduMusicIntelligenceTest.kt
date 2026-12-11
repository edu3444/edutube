package com.mochyy.mochymusic.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class EduMusicIntelligenceTest {

    @Test
    fun parsesNaturalLanguageStemAndMemoryCommands() {
        assertEquals(AiVoiceAction.StemKaraoke, AiVoiceCommands.parse("Activa el modo karaoke").first)
        assertEquals(AiVoiceAction.StemAcapella, AiVoiceCommands.parse("Pon modo a capela").first)
        assertEquals(AiVoiceAction.StemSoloPiano, AiVoiceCommands.parse("Aísla el piano con EduStem Studio").first)
        assertEquals(AiVoiceAction.StemSoloGuitar, AiVoiceCommands.parse("Aisla la guitarra").first)
        assertEquals(AiVoiceAction.StemReset, AiVoiceCommands.parse("Restablece mezcla").first)
        assertEquals(AiVoiceAction.BlockArtist, AiVoiceCommands.parse("No vuelvas a recomendarme este artista").first)
    }

    @Test
    fun analyzesMelancholicVsEnergeticTracks() {
        val ballad = AiTrack(
            id = "1",
            title = "Love In The Dark",
            artist = "Adele",
            genre = "Ballad Piano",
            year = 2015,
            durationMs = 285_000,
            bpm = 74f,
            key = "8A",
            energy = 0.25f,
            liked = true,
            playedMs = 900_000,
            addedMs = 0L,
        )
        val club = AiTrack(
            id = "2",
            title = "Neon Club Drop",
            artist = "DJ Pulse",
            genre = "Electronic EDM",
            year = 2024,
            durationMs = 200_000,
            bpm = 132f,
            key = "9B",
            energy = 0.92f,
            liked = false,
            playedMs = 0L,
            addedMs = 0L,
        )

        val balladProfile = EduTrackAnalyzer.analyze(ballad)
        val clubProfile = EduTrackAnalyzer.analyze(club)

        assertTrue(balladProfile.melancholyPct > clubProfile.melancholyPct)
        assertTrue(balladProfile.acousticPct > clubProfile.acousticPct)
        assertTrue(clubProfile.energyPct > balladProfile.energyPct)
        assertTrue(balladProfile.isMinorKey)
    }

    @Test
    fun filtersBlockedArtistsInMoodPlaylistAndBuildsContextDna() {
        val t1 = AiTrack("1", "Track A", "Adele", "Ballad", 2015, 200_000, 75f, "8A", 0.3f, true, 120_000, 0L)
        val t2 = AiTrack("2", "Track B", "Blocked Singer", "Ballad", 2020, 200_000, 72f, "8A", 0.25f, true, 120_000, 0L)

        val playlist = EduTrackAnalyzer.buildMoodPlaylist(listOf(t1, t2), EduMood.MELANCHOLIC, setOf("Blocked Singer"))
        assertEquals(1, playlist.size)
        assertEquals("1", playlist.first().id)

        val morningDna = MusicDnaEngine.build(listOf(t1), LocalDateTime.of(2026, 12, 11, 8, 30))
        assertEquals(EduMood.MOTIVATED, morningDna.contextMood)
        assertEquals(AiProviders.DeepSeek.id, AiProviders.of("deepseek").id)
        assertTrue(AiProviders.of("ollama").isLocal)
    }
}
