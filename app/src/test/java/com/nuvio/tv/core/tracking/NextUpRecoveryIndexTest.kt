package com.nuvio.tv.core.tracking

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import org.junit.Assert.*
import org.junit.Test

class NextUpRecoveryIndexTest {
    private fun seed(time: Long = 10L) = WatchProgress(
        contentId = "tt101",
        contentType = "series",
        name = "Series",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "tt101:1:2",
        season = 1,
        episode = 2,
        episodeTitle = "Episode two",
        position = 100L,
        duration = 100L,
        lastWatched = time
    )

    private fun watched(
        id: String, season: Int, episode: Int, time: Long
    ) = WatchedItem(
        contentId = id,
        contentType = "series",
        title = "Episode",
        season = season,
        episode = episode,
        watchedAt = time
    )

    private val identities = linkedMapOf(
        "imdb:tt101" to setOf("tmdb:100"),
        "tmdb:100" to setOf("simkl:100"),
        "simkl:100" to setOf("__ambiguous__", "tmdb:999")
    )

    @Test fun `indexed recovery follows transitive unambiguous aliases`() {
        val history = listOf(
            watched("simkl:100", 2, 1, 30),
            watched("tmdb:999", 9, 1, 50),
            watched("tt101", 3, 1, 9),
            watched("tt101", 4, 1, 10),
            watched("tt101", 1, 1, 50),
            watched("tt101", 0, 12, 60)
        )

        val result = recoverProviderNextUpSeedsFromWatchedHistory(
            listOf(seed()), history, identities
        ).single()

        assertEquals(2, result.season)
        assertEquals(1, result.episode)
        assertEquals(30L, result.lastWatched)
        assertNull(result.episodeTitle)
        assertEquals("tt101", result.contentId)
    }

    @Test fun `older watched history cannot override a newer rewatch`() {
        val rewatch = seed(100)
        val history = listOf(
            watched("simkl:100", 6, 3, 99),
            watched("tmdb:999", 7, 1, 101)
        )

        assertEquals(
            listOf(rewatch),
            recoverProviderNextUpSeedsFromWatchedHistory(
                listOf(rewatch), history, identities
            )
        )
    }
}
