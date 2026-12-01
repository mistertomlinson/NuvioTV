package com.nuvio.tv.core.tracking

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DurableNextUpRecoveryCacheTest {

    private fun seed(time: Long = 100L) = WatchProgress(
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

    private fun watched(time: Long = 110L) = WatchedItem(
        contentId = "tmdb:101",
        contentType = "series",
        title = "Series",
        season = 1,
        episode = 3,
        watchedAt = time
    )

    private fun inputs() = DurableNextUpRecoveryInputs(
        providerSeeds = listOf(seed()),
        watchedItems = listOf(watched()),
        showIdSiblings = mapOf(
            "tt101" to setOf("tmdb:101")
        )
    )

    @Test
    fun `equal snapshots reuse recovery but changed inputs invalidate`() {
        runBlocking {
            val calls = AtomicInteger()
            val cache = DurableNextUpRecoveryCache { input ->
                calls.incrementAndGet()
                recoverProviderNextUpSeedsFromWatchedHistory(
                    input.providerSeeds,
                    input.watchedItems,
                    input.showIdSiblings
                )
            }

            val first = cache.resolve(inputs())
            val second = cache.resolve(inputs())

            assertEquals(1, calls.get())
            assertSame(first, second)
            assertEquals(3, first.single().episode)

            // Newer earlier-episode rewatch must not reuse the
            // previously recovered later episode.
            val rewatch = inputs().copy(
                providerSeeds = listOf(seed(200L))
            )

            val replay = cache.resolve(rewatch)

            assertEquals(2, calls.get())
            assertEquals(2, replay.single().episode)
            assertEquals(200L, replay.single().lastWatched)

            // New watched history must invalidate the result.
            val historyChanged = rewatch.copy(
                watchedItems = listOf(watched(210L))
            )

            assertEquals(
                3, cache.resolve(historyChanged).single().episode
            )
            assertEquals(3, calls.get())

            // Identity removal must also invalidate the result.
            val identityChanged = historyChanged.copy(
                showIdSiblings = emptyMap()
            )

            assertEquals(
                2, cache.resolve(identityChanged).single().episode
            )
            assertEquals(4, calls.get())
        }
    }

    @Test
    fun `simultaneous equal requests share one calculation`() {
        runBlocking {
            withTimeout(5000L) {
                val calls = AtomicInteger()
                val started = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()

                val cache = DurableNextUpRecoveryCache { input ->
                    calls.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    input.providerSeeds
                }

                val first = async {
                    cache.resolve(inputs())
                }

                started.await()

                val second = async {
                    cache.resolve(inputs())
                }

                release.complete(Unit)

                assertEquals(first.await(), second.await())
                assertEquals(1, calls.get())
            }
        }
    }

    @Test
    fun `superseded recovery cannot emit older progress`() {
        runBlocking {
            withTimeout(5000L) {
                val oldSeed = seed(100L)
                val newSeed = seed(200L)

                val seeds = MutableStateFlow(listOf(oldSeed))
                val history = MutableStateFlow(listOf(watched()))

                val oldStarted = CompletableDeferred<Unit>()
                val oldCancelled = CompletableDeferred<Unit>()

                val cache = DurableNextUpRecoveryCache { input ->
                    if (input.providerSeeds == listOf(oldSeed)) {
                        oldStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            oldCancelled.complete(Unit)
                        }
                    }

                    input.providerSeeds
                }

                val result = async {
                    observeDurableNextUpRecovery(
                        providerSeeds = seeds,
                        watchedHistory = history,
                        showIdSiblings = { emptyMap() },
                        cache = cache
                    ).first()
                }

                oldStarted.await()

                // Replace the input while the older request is
                // deliberately still running.
                seeds.value = listOf(newSeed)

                oldCancelled.await()

                assertEquals(listOf(newSeed), result.await())
            }
        }
    }
}
