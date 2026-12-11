package com.mochyy.mochymusic.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EduStemStateTest {

    @Test
    fun neutralStateWhenDisabled() {
        val state = EduStemState()
        assertTrue(state.isNeutral)
        StemChannel.entries.forEach { ch ->
            assertEquals(1f, state.effectiveGain(ch), 0.001f)
        }
    }

    @Test
    fun soloMutesAllOtherChannels() {
        val state = EduStemState(
            enabled = true,
            gains = listOf(1.2f, 1f, 1f, 1f, 1f, 1f),
            soloChannel = StemChannel.VOCALS,
            quickMode = StemQuickMode.ACAPELLA,
        )
        assertFalse(state.isNeutral)
        assertEquals(1.2f, state.effectiveGain(StemChannel.VOCALS), 0.001f)
        assertEquals(0f, state.effectiveGain(StemChannel.DRUMS), 0.001f)
        assertEquals(0f, state.effectiveGain(StemChannel.BASS), 0.001f)
        assertEquals(0f, state.effectiveGain(StemChannel.PIANO), 0.001f)
        assertEquals(0f, state.effectiveGain(StemChannel.GUITAR), 0.001f)
        assertEquals(0f, state.effectiveGain(StemChannel.OTHER), 0.001f)
    }

    @Test
    fun pitchFactorFollowsEqualTemperament() {
        assertEquals(1f, EduStemState(pitchSemitones = 0).pitchFactor, 0.001f)
        assertEquals(2f, EduStemState(pitchSemitones = 12).pitchFactor, 0.001f)
        assertEquals(0.5f, EduStemState(pitchSemitones = -12).pitchFactor, 0.001f)
    }
}
