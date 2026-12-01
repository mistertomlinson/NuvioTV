package com.nuvio.tv.data.trailer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerRangeValidationTest {

    @Test
    fun audioValidationCoversKnownLaterChunkFailure() {
        val ranges = trailerValidationRanges(
            1_500_000L,
            audio = true
        )

        assertTrue(
            ranges.contains(
                TrailerProbeRange(917504L, 983039L)
            )
        )

        assertTrue(ranges.size <= 3)
        assertTrue(ranges.all { it.start > 0L })
        assertTrue(ranges.all { it.endInclusive < 1_500_000L })
        assertEquals(
            ranges.size,
            ranges.distinct().size
        )
    }

    @Test
    fun videoChecksNextPlaybackChunkBoundary() {
        val ranges = trailerValidationRanges(
            24L * 1024L * 1024L,
            audio = false
        )

        assertEquals(
            listOf(
                TrailerProbeRange(
                    10485760L,
                    10486783L
                )
            ),
            ranges
        )
    }

    @Test
    fun acceptsOnlyTheRequestedContentRange() {
        val requested =
            TrailerProbeRange(917504L, 983039L)

        assertTrue(
            trailerContentRangeMatches(
                "bytes 917504-983039/1500000",
                requested
            )
        )

        assertFalse(
            trailerContentRangeMatches(
                "bytes 0-65535/1500000",
                requested
            )
        )

        assertFalse(
            trailerContentRangeMatches(
                "bytes 917504-920000/1500000",
                requested
            )
        )

        assertFalse(
            trailerContentRangeMatches(
                null,
                requested
            )
        )
    }

    @Test
    fun tinyStreamsDoNotGenerateInvalidRanges() {
        assertTrue(
            trailerValidationRanges(
                1L,
                audio = true
            ).isEmpty()
        )

        val ranges =
            trailerValidationRanges(
                70000L,
                audio = true
            )

        assertTrue(
            ranges.all {
                it.start <= it.endInclusive &&
                    it.endInclusive < 70000L
            }
        )
    }
}
