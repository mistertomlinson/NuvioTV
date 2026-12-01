package com.nuvio.tv.core.tracking

import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

interface TrackingProgressProvider {
    val providerId: TrackingProviderId
    val isAuthenticated: Flow<Boolean>
    val allProgress: Flow<List<WatchProgress>>
    val remoteProgressLoaded: Flow<Boolean>

    /*
     * Optional identity stamp for providers whose in-memory projection is
     * profile-scoped.
     *
     * A non-null Flow means the provider supports profile stamping.
     * An emitted null means a profile handoff is currently in progress.
     */
    val projectionProfileId: Flow<Int?>?
        get() = null

    val nextUpSeeds: Flow<List<WatchProgress>>
    val watchedMovieIds: Flow<Set<String>>
    val ownsCompletedHistoryProjection: Boolean
        get() = false
    val watchedItems: Flow<List<WatchedItem>>
        get() = flowOf(emptyList())

    fun episodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>>
    fun airedEpisodeOrder(contentId: String): Flow<List<Pair<Int, Int>>>
    fun isWatched(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): Flow<Boolean>
    suspend fun watchedShowEpisodes(): Map<String, Set<Pair<Int, Int>>>
    suspend fun showIdSiblings(): Map<String, Set<String>>
    fun isWatchedByVideoId(videoId: String, episode: Int): Boolean = false
    suspend fun refresh(intent: TrackingRefreshIntent)
    suspend fun persistDurableProgress(progress: WatchProgress) = Unit
    suspend fun persistDurableProgressBatch(progressList: List<WatchProgress>) {
        progressList.forEach { progress -> persistDurableProgress(progress) }
    }
    suspend fun removeProgress(contentId: String, season: Int?, episode: Int?)
    suspend fun dismissNextUp(contentId: String, season: Int?, episode: Int?) = Unit
    fun applyOptimisticProgress(progress: WatchProgress, quiet: Boolean)
    fun applyOptimisticRemoval(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    )
    fun clearOptimisticRemoval(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    ) = Unit
    /*
     * Drop only a temporary optimistic playback/completion projection.
     *
     * This must not alter durable watched history, remote history, or
     * provider-level Next Up dismissal state.
     */
    fun clearOptimisticProgress(
        contentId: String,
        season: Int?,
        episode: Int?
    ) = Unit

    fun clearOptimistic()
    fun retainsLocalProgress(contentId: String): Boolean = false
    fun retainsLocalWatchedEpisode(item: WatchedItem): Boolean = false
    fun isHiddenFromProgress(contentId: String): Boolean
    fun continueWatchingCutoffEpochMs(daysCap: Int, nowEpochMs: Long): Long? = null
    fun shouldUseAsNextUpSeed(progress: WatchProgress, nowEpochMs: Long): Boolean =
        progress.isCompleted()

    /*
     * Provider-backed history may identify one show with a different external
     * ID than the addon/player used (for example TMDB locally and IMDb in the
     * provider projection). Resolve the parent to the ID already used by the
     * provider's Next Up seed before optimistic completion enters the shared
     * pipeline. Otherwise the stale provider seed and the fresh Player finale
     * can coexist as two different shows and an old cached Next Up can survive.
     *
     * Providers with stronger identity rules (Trakt) may override this.
     */
    suspend fun normalizeParentContentId(
        parentContentId: String,
        videoId: String?
    ): String {
        val siblings = showIdSiblings()
        if (siblings.isEmpty()) return parentContentId

        val providerSeedIds = nextUpSeeds.first().map(WatchProgress::contentId)
        return resolveProviderNextUpParentContentId(
            parentContentId = parentContentId,
            showIdSiblings = siblings,
            providerSeedContentIds = providerSeedIds
        )
    }

    suspend fun prepareNextUpSeed(progress: WatchProgress): WatchProgress
}

internal fun resolveProviderNextUpParentContentId(
    parentContentId: String,
    showIdSiblings: Map<String, Set<String>>,
    providerSeedContentIds: List<String>
): String {
    if (parentContentId.isBlank() || showIdSiblings.isEmpty()) return parentContentId

    val aliases = linkedSetOf<String>()

    fun addAlias(raw: String?) {
        val normalized = raw?.trim()?.lowercase()?.takeIf(String::isNotBlank) ?: return
        aliases.add(normalized)
        if (normalized.startsWith("imdb:")) {
            normalized.substringAfter(':').takeIf(String::isNotBlank)?.let(aliases::add)
        } else if (normalized.startsWith("tt")) {
            aliases.add("imdb:$normalized")
        }
    }

    addAlias(parentContentId)

    var changed: Boolean
    do {
        val before = aliases.size
        showIdSiblings.forEach { (contentId, siblings) ->
            val group = linkedSetOf<String>()

            fun addGroupAlias(raw: String?) {
                val normalized = raw?.trim()?.lowercase()?.takeIf(String::isNotBlank) ?: return
                group.add(normalized)
                if (normalized.startsWith("imdb:")) {
                    normalized.substringAfter(':').takeIf(String::isNotBlank)?.let(group::add)
                } else if (normalized.startsWith("tt")) {
                    group.add("imdb:$normalized")
                }
            }

            addGroupAlias(contentId)
            siblings.forEach(::addGroupAlias)

            if (group.any { it in aliases }) {
                group.forEach(::addAlias)
            }
        }
        changed = aliases.size != before
    } while (changed)

    return providerSeedContentIds.firstOrNull { providerContentId ->
        val normalized = providerContentId.trim().lowercase()
        normalized in aliases ||
            (normalized.startsWith("imdb:") && normalized.substringAfter(':') in aliases) ||
            (normalized.startsWith("tt") && "imdb:$normalized" in aliases)
    } ?: parentContentId
}

/**
 * Repairs a stale provider Next Up seed from durable local episode completion.
 *
 * This exists specifically for process-restart recovery. The short-lived Player
 * bridge in WatchProgressRepository still owns live/replay arbitration while the
 * process is alive. Here we consider only completed episodes written strictly
 * after the provider seed and strictly later in episode order. That means old
 * watched history cannot hijack a newer rewatch seed.
 */
internal fun recoverProviderNextUpSeedsFromWatchedHistory(
    providerSeeds: List<WatchProgress>,
    watchedItems: List<WatchedItem>,
    showIdSiblings: Map<String, Set<String>>
): List<WatchProgress> {
    if (providerSeeds.isEmpty() || watchedItems.isEmpty()) return providerSeeds

    // Recovery inputs are immutable snapshots for this calculation.
    // Normalize each raw identity only once.
    val normalizedCache = HashMap<String?, Set<String>>()

    fun normalizedAliases(raw: String?): Set<String> =
        normalizedCache.getOrPut(raw) {
            val id = raw?.trim()?.lowercase()?.takeIf(String::isNotBlank)
                ?: return@getOrPut emptySet()
            buildSet {
                add(id)
                if (id.startsWith("imdb:")) {
                    id.substringAfter(':')
                        .takeIf(String::isNotBlank)?.let(::add)
                } else if (id.startsWith("tt")) {
                    add("imdb:$id")
                }
            }
        }

    // Index the existing identity graph without changing its rules.
    // Ambiguous groups still provide no cross-ID authority.
    val groups = ArrayList<Set<String>>()
    val groupsByAlias = HashMap<String, MutableList<Int>>()

    showIdSiblings.forEach { (groupId, siblings) ->
        if ("__ambiguous__" in siblings) return@forEach

        val group = buildSet {
            addAll(normalizedAliases(groupId))
            siblings.forEach { addAll(normalizedAliases(it)) }
        }

        val index = groups.size
        groups.add(group)
        group.forEach { alias ->
            groupsByAlias.getOrPut(alias) {
                mutableListOf()
            }.add(index)
        }
    }

    val seedAliases = HashMap<String, Set<String>>()

    fun aliasesFor(contentId: String): Set<String> =
        seedAliases.getOrPut(contentId) {
            val aliases = linkedSetOf<String>()
            val queue = ArrayDeque<String>()
            val visitedGroups = HashSet<Int>()

            fun enqueue(raw: String?) {
                normalizedAliases(raw).forEach { alias ->
                    if (aliases.add(alias)) queue.addLast(alias)
                }
            }

            enqueue(contentId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                groupsByAlias[current].orEmpty().forEach { index ->
                    if (visitedGroups.add(index)) {
                        groups[index].forEach(::enqueue)
                    }
                }
            }
            aliases
        }

    // Index eligible watched episodes once, rather than scanning
    // the entire watched history for every provider seed.
    val watchedByAlias =
        HashMap<String, MutableList<IndexedValue<WatchedItem>>>()

    watchedItems.withIndex().forEach { entry ->
        val watched = entry.value
        val isSeries =
            watched.contentType.equals("series", ignoreCase = true) ||
                watched.contentType.equals("tv", ignoreCase = true)

        if (isSeries && watched.season != null &&
            watched.episode != null && watched.season != 0) {
            normalizedAliases(watched.contentId).forEach { alias ->
                watchedByAlias.getOrPut(alias) {
                    mutableListOf()
                }.add(entry)
            }
        }
    }

    // Preserve the original maxWithOrNull ordering, including
    // first-in-history precedence for otherwise equal candidates.
    val recoveryOrder = compareBy<IndexedValue<WatchedItem>>(
        { it.value.season ?: -1 },
        { it.value.episode ?: -1 }
    ).thenBy { it.value.watchedAt }
        .thenByDescending { it.index }

    return providerSeeds.map { providerSeed ->
        val seedSeason = providerSeed.season
        val seedEpisode = providerSeed.episode
        val isSeries =
            providerSeed.contentType.equals("series", ignoreCase = true) ||
                providerSeed.contentType.equals("tv", ignoreCase = true)

        if (!isSeries || seedSeason == null || seedEpisode == null || seedSeason == 0) {
            return@map providerSeed
        }

        val aliases = aliasesFor(providerSeed.contentId)
        val recovered = aliases.asSequence()
            .flatMap { watchedByAlias[it].orEmpty().asSequence() }
            .filter { entry ->
                val watched = entry.value
                val season = requireNotNull(watched.season)
                val episode = requireNotNull(watched.episode)

                watched.watchedAt > providerSeed.lastWatched &&
                    (season > seedSeason ||
                        (season == seedSeason && episode > seedEpisode))
            }
            .maxWithOrNull(recoveryOrder)
            ?.value ?: return@map providerSeed

        providerSeed.copy(
            season = recovered.season,
            episode = recovered.episode,
            episodeTitle = null,
            lastWatched = recovered.watchedAt
        )
    }.sortedByDescending(WatchProgress::lastWatched)
}

internal data class DurableNextUpRecoveryInputs(
    val providerSeeds: List<WatchProgress>,
    val watchedItems: List<WatchedItem>,
    val showIdSiblings: Map<String, Set<String>>
)

/*
 * This caches only a pure recovery calculation, not the final
 * Continue Watching / Next Up projection.
 *
 * No TTL, replayed Flow, persistent cache or optimistic-state cache.
 * Any difference in the complete recovery inputs invalidates reuse.
 */
internal class DurableNextUpRecoveryCache(
    private val recover: suspend (DurableNextUpRecoveryInputs) ->
        List<WatchProgress> = { input ->
        recoverProviderNextUpSeedsFromWatchedHistory(
            providerSeeds = input.providerSeeds,
            watchedItems = input.watchedItems,
            showIdSiblings = input.showIdSiblings
        )
    }
) {
    private data class Entry(
        val inputs: DurableNextUpRecoveryInputs,
        val result: List<WatchProgress>
    )

    private val mutex = Mutex()
    private var cached: Entry? = null

    suspend fun resolve(
        input: DurableNextUpRecoveryInputs
    ): List<WatchProgress> = withContext(Dispatchers.Default) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()

            // Retain independent snapshots, not mutable references
            // to the provider's collection containers.
            val snapshot = input.copy(
                providerSeeds = input.providerSeeds.toList(),
                watchedItems = input.watchedItems.toList(),
                showIdSiblings = input.showIdSiblings.mapValues {
                    it.value.toSet()
                }
            )

            cached?.takeIf {
                it.inputs == snapshot
            }?.let {
                return@withLock it.result
            }

            val result = recover(snapshot)

            // A superseded or cancelled request cannot publish or
            // populate the cache after its calculation completes.
            currentCoroutineContext().ensureActive()

            cached = Entry(snapshot, result)
            result
        }
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun observeDurableNextUpRecovery(
    providerSeeds: Flow<List<WatchProgress>>,
    watchedHistory: Flow<List<WatchedItem>>,
    showIdSiblings: suspend () -> Map<String, Set<String>>,
    cache: DurableNextUpRecoveryCache
): Flow<List<WatchProgress>> =
    combine(
        providerSeeds,
        watchedHistory
    ) { seeds, history ->
        seeds to history
    }.mapLatest { (seeds, history) ->
        val siblings = try {
            showIdSiblings()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            emptyMap()
        }

        cache.resolve(
            DurableNextUpRecoveryInputs(
                providerSeeds = seeds,
                watchedItems = history,
                showIdSiblings = siblings
            )
        )
    }.buffer(0).distinctUntilChanged()

private class DurableNextUpRecoveryTrackingProgressProvider(
    private val delegate: TrackingProgressProvider,
    watchedItemsPreferences: WatchedItemsPreferences
) : TrackingProgressProvider by delegate {

    // Separate cache for each provider wrapper.
    private val recoveryCache = DurableNextUpRecoveryCache()

    override val nextUpSeeds: Flow<List<WatchProgress>> =
        observeDurableNextUpRecovery(
            providerSeeds = delegate.nextUpSeeds,
            watchedHistory = watchedItemsPreferences.allItems,
            showIdSiblings = { delegate.showIdSiblings() },
            cache = recoveryCache
        )
}

@Singleton
class TrackingProgressProviderRegistry @Inject constructor(
    providers: Set<@JvmSuppressWildcards TrackingProgressProvider>,
    watchedItemsPreferences: WatchedItemsPreferences
) {
    private val rawProvidersById =
        providers.associateBy(TrackingProgressProvider::providerId)

    private val providersById =
        rawProvidersById.mapValues { (_, provider) ->
            DurableNextUpRecoveryTrackingProgressProvider(
                delegate = provider,
                watchedItemsPreferences = watchedItemsPreferences
            )
        }

    init {
        require(rawProvidersById.size == providers.size)
    }

    fun providers(): List<TrackingProgressProvider> =
        providersById.values.sortedBy(TrackingProgressProvider::providerId)

    fun provider(id: TrackingProviderId): TrackingProgressProvider? = providersById[id]
}

@Singleton
class TrackingHistoryWriterRegistry @Inject constructor(
    writers: Set<@JvmSuppressWildcards TrackingHistoryWriter>
) {
    private val writersById = writers.associateBy(TrackingHistoryWriter::providerId)

    init {
        require(writersById.size == writers.size)
    }

    fun writers(): List<TrackingHistoryWriter> =
        writersById.values.sortedBy { it.providerId.ordinal }

    fun writer(id: TrackingProviderId): TrackingHistoryWriter? = writersById[id]
}
