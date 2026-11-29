package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class XlReversibleMotionTest {
    @Test fun explicitReverseDiscardsOnlyAbandonedMomentum() {
        for (velocity in listOf(0f, 80f, 2400f, -80f, -2400f)) {
            assertEquals(velocity, xlRetargetVelocity(velocity, 0), 0f)
            for (direction in listOf(-1, 1)) {
                val result = xlRetargetVelocity(velocity, direction)
                assertTrue(result * direction >= 0f)
                assertEquals(if (velocity * direction < 0f) 0f else velocity, result, 0f)
            }
        }
    }

    @Test fun reversalDurationTracksTheRemainingAlpha() {
        for (alpha in listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)) {
            assertEquals((300 * alpha).toInt(), xlReversalDurationMs(300, alpha, 0f))
            assertEquals((300 * (1f - alpha)).toInt(), xlReversalDurationMs(300, alpha, 1f))
        }
        assertEquals(0, xlReversalDurationMs(0, 0.5f, 0f))
    }

    @Test fun coupledReturnRetracesBothLegsAtAllInterruptionPhases() {
        val phase = XlCoupledExitPhase(1, 497f, 507f, 410f, 308f)
        for (elapsed in listOf(40f, 80f, 160f, 250f, 300f, 320f, 400f, 528f, 600f)) {
            phase.elapsedMs = elapsed
            phase.splitElapsedMs = if (elapsed < 300f) -1f else elapsed - 300f
            val initialShared = phase.sharedAt(0f)
            val initialGap = phase.splitAt(0f)
            val total = phase.travelAt(0f)
            assertTrue(phase.canRetrace(-total))
            assertFalse(phase.canRetrace(total))
            var lastShared = initialShared
            var lastGap = initialGap
            var lastTravel = total
            // Every sampled reverse frame follows the same forward curves.
            for (i in 0..100) {
                val rewind = phase.rewindDurationMs * i / 100f
                val shared = phase.sharedAt(rewind)
                val split = phase.splitAt(rewind)
                val travel = phase.travelAt(rewind)
                assertTrue(shared <= lastShared + 0.01f)
                assertTrue(split <= lastGap + 0.01f)
                assertTrue(travel <= lastTravel + 0.01f)
                assertEquals(shared, travel - split, 0.01f)
                lastShared = shared
                lastGap = split
                lastTravel = travel
            }
            assertEquals(0f, lastShared, 0.01f)
            assertEquals(0f, lastGap, 0.01f)
            assertEquals(0f, lastTravel, 0.01f)
        }
    }

    @Test fun retracingBeforeDelayedSeparationSkipsIdleTime() {
        val phase = XlCoupledExitPhase(1, 497f, 507f, 410f, 308f)
        phase.elapsedMs = 550f
        assertEquals(410f, phase.rewindDurationMs, 0f)
        assertEquals(497f, phase.travelAt(0f), 0.01f)
        assertEquals(0f, phase.travelAt(410f), 0.01f)
    }

    @Test fun reversingCoupledExitPreservesAllPreviouslyTranslatedFollowers() {
        val returnMotion = XlVerticalMotion(2, "XL", 0.dp, 0.dp, -200f,
            compact = false, secondaryGap = XlGapMotion("Portrait", 100.dp, 0.dp),
            itemAnchor = XlScrollItemAnchor(1, 0), fixedReturnFollowerMeasurement = true,
            followerEndExclusiveIndex = 5, carryWholeFollowerSuffix = true)
        for (index in 1..4) {
            assertEquals(-120f, xlFixedOrdinarySuffixTranslationPx(
                returnMotion, index, if (index > 3) 3 else 0, -120f), 0f)
        }
        assertEquals(0f, xlFixedOrdinarySuffixTranslationPx(returnMotion, 0, -1, -120f), 0f)
        assertEquals(0f, xlFixedOrdinarySuffixTranslationPx(returnMotion, 5, 3, -120f), 0f)
    }
}
