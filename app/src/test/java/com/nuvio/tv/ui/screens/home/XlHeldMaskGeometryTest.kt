package com.nuvio.tv.ui.screens.home

import org.junit.Assert.*
import org.junit.Test

class XlHeldMaskGeometryTest {

    @Test
    fun upperXlPosterIsNotClippedByHeldMask() {
        // Geometry reproduced from the device trace.
        assertEquals(
            658f to 954f,
            xlHeldMaskOutsideRow(
                435f to 954f,
                140f,
                658f,
                xlAboveOwner = true
            )
        )
    }

    @Test
    fun lowerXlPosterIsNotClippedByHeldMask() {
        assertEquals(
            100f to 300f,
            xlHeldMaskOutsideRow(
                100f to 600f,
                300f,
                818f,
                xlAboveOwner = false
            )
        )
    }

    @Test
    fun fullyCoveredMaskRetiresWithoutTranslating() {
        assertNull(
            xlHeldMaskOutsideRow(
                100f to 300f,
                0f,
                518f,
                xlAboveOwner = true
            )
        )
    }

    @Test
    fun nonIntersectingXlDoesNotChangeMask() {
        assertEquals(
            0f to 518f,
            xlHeldMaskOutsideRow(
                0f to 518f,
                600f,
                1118f,
                xlAboveOwner = false
            )
        )
    }

    @Test
    fun differentOwnerCannotAcquireInstantStationaryMask() {
        assertFalse(
            xlCanRetainHeldStationaryMask(
                false,
                0f to 518.4f,
                518.4f
            )
        )
    }

    @Test
    fun nearlyAlignedSameOwnerRetainsBand() {
        assertTrue(
            xlCanRetainHeldStationaryMask(
                true,
                16f to 534.4f,
                518.4f
            )
        )
    }

    @Test
    fun nearlyOffscreenMaskCannotBecomeFullHeight() {
        assertFalse(
            xlCanRetainHeldStationaryMask(
                true,
                -512f to 6f,
                518.4f
            )
        )
    }


    @Test
    fun heldLandingBelowContinueWatchingClearsItsPosters() {
        val shouldClear = xlRapidLandingClearsPredecessor(
            selectedIsXl = false,
            predecessorIsXl = false,
            predecessorIsPortrait = false,
            returningOrdinaryHero = false,
            heldContinueWatchingPredecessor = true
        )

        assertTrue(shouldClear)

        val plan = xlLandingPaintPlan(
            keys = listOf(
                "continue_watching",
                "destination",
                "following"
            ),
            gapsPx = listOf(0f, 0f, 0f),
            selectedIndex = 1,
            compressedFollowingIndex = null,
            ordinaryDestination = shouldClear,
            predecessorBottomAtCompactAnchorPx = 470f,
            overscanPx = 96f
        )

        assertTrue(plan.virtualClearancePx > 0f)

        assertEquals(
            -plan.virtualClearancePx,
            checkNotNull(plan.offsets["continue_watching"]),
            0f
        )

        assertEquals(
            0f,
            plan.offsets["destination"] ?: 0f,
            0f
        )

        assertEquals(
            0f,
            plan.offsets["following"] ?: 0f,
            0f
        )
    }

    @Test
    fun ordinaryTapPolicyRemainsUnchanged() {
        assertFalse(
            xlRapidLandingClearsPredecessor(
                selectedIsXl = false,
                predecessorIsXl = false,
                predecessorIsPortrait = false,
                returningOrdinaryHero = false
            )
        )
    }

    @Test
    fun heldXlDestinationDoesNotAcquireOrdinaryClearance() {
        assertFalse(
            xlRapidLandingClearsPredecessor(
                selectedIsXl = true,
                predecessorIsXl = false,
                predecessorIsPortrait = false,
                returningOrdinaryHero = false,
                heldContinueWatchingPredecessor = true
            )
        )
    }

}
