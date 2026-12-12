package com.mochyy.mochymusic.ui.screens.darkknight

import com.mochyy.mochymusic.ui.screens.arcreactor.ArcSwipeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkKnightTest {

    @Test
    fun resolvesAllSixDarkKnightEditions() {
        assertEquals(DarkKnightEdition.DARK_KNIGHT, DarkKnightEdition.of("dark_knight"))
        assertEquals(DarkKnightEdition.ARKHAM_KNIGHT, DarkKnightEdition.of("arkham_knight"))
        assertEquals(DarkKnightEdition.BATMAN_BEYOND, DarkKnightEdition.of("batman_beyond"))
        assertEquals(DarkKnightEdition.ARMORED_BATMAN, DarkKnightEdition.of("armored_batman"))
        assertEquals(DarkKnightEdition.WHITE_KNIGHT, DarkKnightEdition.of("white_knight"))
        assertEquals(DarkKnightEdition.HOLOGRAPHIC_BATMAN, DarkKnightEdition.of("holographic_batman"))
        assertTrue(DarkKnightEdition.HOLOGRAPHIC_BATMAN.isWireframe)
        assertFalse(DarkKnightEdition.DARK_KNIGHT.isWireframe)
        assertEquals(DarkKnightEdition.DARK_KNIGHT, DarkKnightEdition.of("unknown"))
    }

    @Test
    fun cyclesAllEightSmartEyeModes() {
        var mode = BatmanEyeMode.WHITE
        val seen = mutableSetOf<BatmanEyeMode>()
        repeat(BatmanEyeMode.entries.size) {
            seen += mode
            mode = mode.next()
        }
        assertEquals(BatmanEyeMode.entries.size, seen.size)
        assertEquals(BatmanEyeMode.WHITE, mode)
    }

    @Test
    fun classifiesDarkKnightSwipeDirections() {
        assertEquals(ArcSwipeDirection.RIGHT, DarkKnightGestures.classifySingleSwipe(120f, 15f))
        assertEquals(ArcSwipeDirection.LEFT, DarkKnightGestures.classifySingleSwipe(-120f, 10f))
        assertEquals(ArcSwipeDirection.UP, DarkKnightGestures.classifySingleSwipe(10f, -120f))
        assertEquals(ArcSwipeDirection.DOWN, DarkKnightGestures.classifySingleSwipe(-10f, 120f))
        assertEquals(ArcSwipeDirection.NONE, DarkKnightGestures.classifySingleSwipe(18f, 22f))
    }
}
