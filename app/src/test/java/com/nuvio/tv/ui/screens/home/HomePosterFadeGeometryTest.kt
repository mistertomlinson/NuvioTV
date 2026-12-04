package com.nuvio.tv.ui.screens.home

import org.junit.Assert.*
import org.junit.Test

class HomePosterFadeGeometryTest {

    @Test
    fun fullyOffscreenMaskNeedsNoPosterClip() {
        assertNull(
            posterFadeGeometry(
                -600f, -200f, -160f,
                300f, 96f
            )
        )
        assertNull(
            posterFadeGeometry(
                400f, 900f, 940f,
                300f, 96f
            )
        )
    }

    @Test
    fun fullyCoveredRowNeedsNoDrawing() {
        assertSame(
            hiddenPoster,
            posterFadeGeometry(
                -100f, 500f, 540f,
                300f, 96f
            )
        )
    }

    @Test
    fun visibleFeatherPreservesOriginalBounds() {
        assertEquals(
            PosterFadeGeometry(50f, 150f, 190f),
            posterFadeGeometry(
                50f, 150f, 190f,
                300f, 96f
            )
        )
    }

    @Test
    fun featherBelowRowDoesNotAllocateDrawingSurface() {
        val geometry = checkNotNull(
            posterFadeGeometry(
                100f, 450f, 490f,
                300f, 96f
            )
        )

        assertFalse(geometry.drawFeather)
        assertEquals(100f, geometry.top, 0f)
        assertEquals(396f, geometry.end, 0f)
    }

    @Test
    fun offscreenFeatherTravelDoesNotChangeGeometry() {
        assertEquals(
            posterFadeGeometry(
                100f, 450f, 490f,
                300f, 96f
            ),
            posterFadeGeometry(
                100f, 550f, 590f,
                300f, 96f
            )
        )
    }

    @Test
    fun focusedPosterOverhangRetainsFeather() {
        val geometry = checkNotNull(
            posterFadeGeometry(
                100f, 350f, 390f,
                300f, 96f
            )
        )

        assertTrue(geometry.drawFeather)
        assertEquals(350f, geometry.clearUntil, 0f)
        assertEquals(390f, geometry.end, 0f)
    }

    @Test
    fun offscreenUpperMaskEdgeIsCanonicalized() {
        assertEquals(
            posterFadeGeometry(
                -200f, 100f, 140f,
                300f, 96f
            ),
            posterFadeGeometry(
                -300f, 100f, 140f,
                300f, 96f
            )
        )
    }
}
