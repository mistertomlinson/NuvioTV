package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XlHeldLandingIndexTest {

    @Test
    fun shortUpHoldRetainsReachedRow() {
        assertEquals(
            3,
            xlHeldLandingIndex(
                listOf(
                    2 to -880f,
                    3 to -15f,
                    4 to 477f
                ),
                focusedIndex = 3,
                direction = -1
            )
        )
    }

    @Test
    fun shortDownHoldRetainsReachedRow() {
        assertEquals(
            4,
            xlHeldLandingIndex(
                listOf(
                    3 to -481f,
                    4 to 15f,
                    5 to 393f
                ),
                focusedIndex = 4,
                direction = 1
            )
        )
    }

    @Test
    fun longerHoldCanAdvanceBeyondOriginalFocus() {
        assertEquals(
            6,
            xlHeldLandingIndex(
                listOf(
                    4 to -650f,
                    5 to -320f,
                    6 to 12f
                ),
                focusedIndex = 4,
                direction = 1
            )
        )
    }

    @Test
    fun offscreenFocusDoesNotRestrictLanding() {
        assertEquals(
            8,
            xlHeldLandingIndex(
                listOf(
                    7 to -300f,
                    8 to 10f,
                    9 to 340f
                ),
                focusedIndex = 3,
                direction = 1
            )
        )
    }

    @Test
    fun shortUpHoldCannotReturnToAbandonedRow() {
        assertEquals(
            3,
            xlHeldLandingIndex(
                listOf(
                    2 to -750f,
                    3 to -260f,
                    4 to 100f
                ),
                focusedIndex = 3,
                direction = -1
            )
        )
    }

    @Test
    fun missingGeometryUsesExistingFallback() {
        assertNull(
            xlHeldLandingIndex(
                listOf(3 to Float.POSITIVE_INFINITY),
                focusedIndex = 3,
                direction = -1
            )
        )
    }
}
