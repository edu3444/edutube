package com.mochyy.mochymusic.ui.screens.arcreactor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcReactorTest {

    @Test
    fun resolvesAllFourArmorEditions() {
        assertEquals(ArcArmorEdition.MARK_85, ArcArmorEdition.of("mark85"))
        assertEquals(ArcArmorEdition.STEALTH, ArcArmorEdition.of("stealth"))
        assertEquals(ArcArmorEdition.SUPERIOR, ArcArmorEdition.of("superior"))
        assertEquals(ArcArmorEdition.HOLOGRAPHIC, ArcArmorEdition.of("holographic"))
        assertTrue(ArcArmorEdition.HOLOGRAPHIC.isWireframe)
        assertEquals(ArcArmorEdition.MARK_85, ArcArmorEdition.of("unknown"))
    }

    @Test
    fun classifiesForeheadCenterAndChinTapZones() {
        assertEquals(ArcTapZone.FOREHEAD, ArcGestureClassifier.classifyTapZone(120f, 1000f))
        assertEquals(ArcTapZone.CENTER, ArcGestureClassifier.classifyTapZone(520f, 1000f))
        assertEquals(ArcTapZone.CHIN, ArcGestureClassifier.classifyTapZone(780f, 1000f))
    }

    @Test
    fun classifiesAllFourSwipeDirections() {
        assertEquals(ArcSwipeDirection.RIGHT, ArcGestureClassifier.classifySwipe(140f, 20f))
        assertEquals(ArcSwipeDirection.LEFT, ArcGestureClassifier.classifySwipe(-140f, -15f))
        assertEquals(ArcSwipeDirection.UP, ArcGestureClassifier.classifySwipe(10f, -130f))
        assertEquals(ArcSwipeDirection.DOWN, ArcGestureClassifier.classifySwipe(-10f, 130f))
        assertEquals(ArcSwipeDirection.NONE, ArcGestureClassifier.classifySwipe(20f, 25f))
    }
}
