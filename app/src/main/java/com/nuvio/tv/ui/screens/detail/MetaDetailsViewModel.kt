package com.nuvio.tv.ui.screens.detail

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.player.StreamAutoPlayPolicy
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.repository.ImdbEpisodeRatingsRepository
import com.nuvio.tv.data.repository.MDBListRepository
import com.nuvio.tv.data.repository.parseContentIds
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.ListMembershipChanges
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.StreamingOriginalsEditionId
import com.nuvio.tv.domain.model.MetaTrailer
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.util.buildCompletedSeriesEpisodeProgress
import com.nuvio.tv.ui.util.releasedRegularEpisodesForWatchedAction
import com.nuvio.tv.data.local.ProfileRewatchSessions
import com.nuvio.tv.data.local.RewatchSessionStore
import com.nuvio.tv.domain.rewatch.RewatchPhase
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.ReleaseReminderDataStore
import com.nuvio.tv.data.local.ReleaseReminderRecord
import com.nuvio.tv.data.local.ReleaseReminderStatus
import com.nuvio.tv.data.local.releaseReminderKey
import com.nuvio.tv.data.repository.TraktCommentsService
import com.nuvio.tv.data.repository.TrackingRatingCoordinator
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.MetaBehaviorHints
import com.nuvio.tv.domain.model.TraktCommentReview
import com.nuvio.tv.data.trailer.TrailerService
import com.nuvio.tv.core.util.isUnreleased
import java.time.LocalDate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Context
import com.nuvio.tv.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

private const val TAG = "MetaDetailsViewModel"

private const val DETAILS_FRESH_REWATCH_SEED_WINDOW_MS =
    3L * 60L * 1000L

internal fun resolveFreshRewatchSuccessor(
    contentIds: Set<String>,
    episodes: List<Video>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    fallbackProgressMap: Map<Pair<Int, Int>, WatchProgress>,
    nextUpSeeds: List<WatchProgress>,
    nowEpochMs: Long,
    maxAgeMs: Long = DETAILS_FRESH_REWATCH_SEED_WINDOW_MS
): Video? {
    if (contentIds.isEmpty() || episodes.isEmpty()) return null

    val normalizedIds =
        contentIds
            .asSequence()
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

    if (normalizedIds.isEmpty()) return null

    val freshSeed =
        nextUpSeeds
            .asSequence()
            .filter { seed ->
                seed.contentId.trim().lowercase() in normalizedIds &&
                    seed.season != null &&
                    seed.episode != null &&
                    seed.season != 0 &&
                    seed.isCompleted()
            }
            .filter { seed ->
                val ageMs = nowEpochMs - seed.lastWatched
                ageMs in 0L..maxAgeMs
            }
            .maxByOrNull(WatchProgress::lastWatched)
            ?: return null

    val seedSeason = freshSeed.season ?: return null
    val seedEpisode = freshSeed.episode ?: return null

    val seedIndex =
        episodes.indexOfFirst { video ->
            video.season == seedSeason &&
                video.episode == seedEpisode
        }

    if (seedIndex < 0) return null

    /*
     * Rewatch progression is sequential rather than "first unwatched".
     * Home intentionally shows the immediate successor even when that
     * successor was already watched.
     */
    val successor =
        episodes
            .drop(seedIndex + 1)
            .firstOrNull()
            ?: return null

    val successorSeason = successor.season ?: return null
    val successorEpisode = successor.episode ?: return null
    val successorKey = successorSeason to successorEpisode

    val successorAlreadyWatched =
        successorKey in watchedEpisodes ||
            fallbackProgressMap[successorKey]?.isCompleted() == true

    return successor.takeIf { successorAlreadyWatched }
}

@HiltViewModel
class MetaDetailsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val metaRepository: MetaRepository,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val tmdbService: TmdbService,
    private val tmdbMetadataService: TmdbMetadataService,
    private val imdbEpisodeRatingsRepository: ImdbEpisodeRatingsRepository,
    private val mdbListRepository: MDBListRepository,
    private val libraryRepository: LibraryRepository,
    private val watchProgressRepository: WatchProgressRepository,
    private val rewatchSessionStore: RewatchSessionStore,
    private val watchedItemsPreferences: WatchedItemsPreferences,
    private val trailerService: TrailerService,
    private val trailerSettingsDataStore: TrailerSettingsDataStore,
    private val traktSettingsDataStore: TraktSettingsDataStore,
    private val releaseReminderDataStore: ReleaseReminderDataStore,
    private val traktCommentsService: TraktCommentsService,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val trackingRatingCoordinator: TrackingRatingCoordinator,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    // Navigation may identify a verified first-party edition, but every
    // library/playback/watch-history lookup continues to use its base movie ID.
    private val requestedItemId: String = savedStateHandle["itemId"] ?: ""
    private val editionRoute = StreamingOriginalsEditionId.parse(requestedItemId)
    private val itemId: String = editionRoute?.canonicalId ?: requestedItemId
    private val itemType: String = savedStateHandle["itemType"] ?: ""
    private val preferredAddonBaseUrl: String? = savedStateHandle["addonBaseUrl"]

    /** Used only to bind an explicit details-episode click to its profile. */
    internal val activeRewatchProfileId: Int
        get() = profileManager.activeProfileId.value

    private val _uiState = MutableStateFlow(MetaDetailsUiState())
    val uiState: StateFlow<MetaDetailsUiState> = _uiState.asStateFlow()
    val effectiveAutoplayEnabled = playerSettingsDataStore.playerSettings
        .map(StreamAutoPlayPolicy::isEffectivelyEnabled)
        .distinctUntilChanged()

    /*
     * Match Home's canonical fallback-logo geometry exactly.
     *
     * Small/Large metadata sizing is configurable only in aggregate-platform
     * + full-width icon-row mode. Every other Home layout uses Large.
     */
    val fallbackTitleLogoLarge =
        combine(
            layoutPreferenceDataStore.aggregateStreamingPlatformsEnabled,
            layoutPreferenceDataStore.fullWidthIconRowEnabled,
            layoutPreferenceDataStore.heroMetadataLarge
        ) { aggregatePlatformsEnabled, fullWidthIconRowEnabled, heroMetadataLarge ->
            if (
                aggregatePlatformsEnabled &&
                fullWidthIconRowEnabled
            ) {
                heroMetadataLarge
            } else {
                true
            }
        }.distinctUntilChanged()

    private var idleTimerJob: Job? = null
    private var trailerFetchJob: Job? = null
    private var moreLikeThisJob: Job? = null
    private var collectionJob: Job? = null
    private var commentsJob: Job? = null
    private var commentsLoadMoreJob: Job? = null
    private var episodeRatingsJob: Job? = null
    private var nextToWatchJob: Job? = null
    private var rewatchSnapshot: ProfileRewatchSessions? = null
    private val authoritativeWatchedEpisodes =
        MutableStateFlow<Set<Pair<Int, Int>>>(emptySet())
    private val optimisticWatchedEpisodeOverrides =
        MutableStateFlow<Map<Pair<Int, Int>, Boolean>>(emptyMap())

    private var trailerDelayMs = 7000L
    private var trailerAutoplayEnabled = false
    private var trailerHasPlayed = false

    private var traktCommentsEnabled = false

    private var isPlayButtonFocused = false
    private var hideUnreleasedContent = false

    init {
        observeMetaViewSettings()
        observeTrailerAutoplaySettings()
        observeLibraryState()
        observeReleaseReminder()
        observeWatchProgress()
        observeRewatchSessions()
        observeWatchedEpisodes()
        observeMovieWatched()
        observeBlurUnwatchedEpisodes()
        observeHideUnreleasedContent()
        observeTraktCommentsAvailability()
        loadMeta()
    }

    private fun observeHideUnreleasedContent() {
        viewModelScope.launch {
            layoutPreferenceDataStore.hideUnreleasedContent
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    hideUnreleasedContent = enabled
                }
        }
    }

    private fun observeReleaseReminder() {
        viewModelScope.launch {
            releaseReminderDataStore.isReminderSet(itemId, itemType)
                .distinctUntilChanged()
                .collectLatest { isSet ->
                    _uiState.update { state ->
                        if (state.isReleaseReminderSet == isSet) state
                        else state.copy(isReleaseReminderSet = isSet)
                    }
                }
        }
    }

    private fun observeMetaViewSettings() {
        viewModelScope.launch {
            layoutPreferenceDataStore.detailPageTrailerButtonEnabled
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.trailerButtonEnabled == enabled) {
                            state
                        } else {
                            state.copy(trailerButtonEnabled = enabled)
                        }
                    }
                }
        }
    }

    private fun setTrailerPlaybackState(
        isPlaying: Boolean,
        showControls: Boolean,
        hideLogo: Boolean
    ) {
        _uiState.update { state ->
            if (state.isTrailerPlaying == isPlaying &&
                state.showTrailerControls == showControls &&
                state.hideLogoDuringTrailer == hideLogo
            ) {
                state
            } else {
                state.copy(
                    isTrailerPlaying = isPlaying,
                    showTrailerControls = showControls,
                    hideLogoDuringTrailer = hideLogo
                )
            }
        }
    }

    private fun updateNextToWatch(nextToWatch: NextToWatch) {
        _uiState.update { state ->
            if (state.nextToWatch == nextToWatch) return@update state
            val nextSeason = nextToWatch.nextSeason
            val meta = state.meta
            val shouldSwitchSeason = nextSeason != null &&
                nextSeason != state.selectedSeason &&
                meta != null &&
                state.seasons.contains(nextSeason)
            if (shouldSwitchSeason && meta != null && nextSeason != null) {
                state.copy(
                    nextToWatch = nextToWatch,
                    selectedSeason = nextSeason,
                    episodesForSeason = getEpisodesForSeason(meta.videos, nextSeason)
                )
            } else {
                state.copy(nextToWatch = nextToWatch)
            }
        }
    }

    private fun observeTrailerAutoplaySettings() {
        viewModelScope.launch {
            trailerSettingsDataStore.settings.collectLatest { settings ->
                trailerAutoplayEnabled = settings.enabled
                trailerDelayMs = settings.delaySeconds * 1000L
                if (!settings.enabled) {
                    idleTimerJob?.cancel()
                }
            }
        }
    }

    fun dismissWatchedRating() {
        _uiState.update { it.copy(showWatchedRatingOverlay = false) }
    }

    fun submitWatchedRating(rating: Int) {
        _uiState.update { it.copy(showWatchedRatingOverlay = false) }
        val meta = _uiState.value.meta ?: return
        viewModelScope.launch {
            runCatching {
                val media = buildTrackingMediaReference(
                    contentType = meta.apiType,
                    parentMetaId = itemId,
                    videoId = meta.imdbId,
                    title = meta.name,
                    releaseInfo = meta.releaseInfo
                )
                trackingRatingCoordinator.submit(media = media, rating = rating)
            }.onFailure { error ->
                android.util.Log.w(TAG, "Failed to submit watched rating: ${error.message}")
            }
        }
    }

    fun onEvent(event: MetaDetailsEvent) {
        when (event) {
            is MetaDetailsEvent.OnSeasonSelected -> selectSeason(event.season)
            is MetaDetailsEvent.OnEpisodeClick -> { /* Navigate to stream */ }
            MetaDetailsEvent.OnPlayClick -> { /* Start playback */ }
            MetaDetailsEvent.OnToggleLibrary -> toggleLibrary()
            MetaDetailsEvent.OnToggleReleaseReminder -> toggleReleaseReminder()
            MetaDetailsEvent.OnRetry -> loadMeta()
            MetaDetailsEvent.OnBackPress -> { /* Handle in screen */ }
            MetaDetailsEvent.OnUserInteraction -> handleUserInteraction()
            MetaDetailsEvent.OnPlayButtonFocused -> handlePlayButtonFocused()
            MetaDetailsEvent.OnTrailerButtonClick -> handleTrailerButtonClick()
            MetaDetailsEvent.OnTrailerEnded -> handleTrailerEnded()
            is MetaDetailsEvent.OnSharedTrailerSelected -> handleSharedTrailerSelected(event.trailer)
            MetaDetailsEvent.OnDismissSharedTrailer -> dismissSharedTrailerOverlay()
            MetaDetailsEvent.OnRetrySharedTrailer -> retrySharedTrailer()
            MetaDetailsEvent.OnToggleMovieWatched -> toggleMovieWatched()
            MetaDetailsEvent.OnToggleSeriesWatched -> toggleSeriesWatched()
            is MetaDetailsEvent.OnToggleEpisodeWatched -> toggleEpisodeWatched(event.video)
            is MetaDetailsEvent.OnMarkSeasonWatched -> markSeasonWatched(event.season)
            is MetaDetailsEvent.OnMarkSeasonUnwatched -> markSeasonUnwatched(event.season)
            is MetaDetailsEvent.OnMarkPreviousEpisodesWatched -> markPreviousEpisodesWatched(event.video)
            MetaDetailsEvent.OnLibraryLongPress -> openListPicker()
            is MetaDetailsEvent.OnPickerMembershipToggled -> togglePickerMembership(event.listKey)
            MetaDetailsEvent.OnPickerSave -> savePickerMembership()
            MetaDetailsEvent.OnPickerDismiss -> dismissListPicker()
            MetaDetailsEvent.OnRetryComments -> _uiState.value.meta?.let { loadComments(it, forceRefresh = true) }
            MetaDetailsEvent.OnLoadMoreComments -> loadMoreComments()
            is MetaDetailsEvent.OnCommentSelected -> openCommentOverlay(event.review)
            is MetaDetailsEvent.OnAdvanceCommentOverlay -> advanceCommentOverlay(event.direction)
            MetaDetailsEvent.OnDismissCommentOverlay -> dismissCommentOverlay()
            MetaDetailsEvent.OnClearMessage -> clearMessage()
        }
    }

    private fun observeLibraryState() {
        viewModelScope.launch {
            libraryRepository.sourceMode
                .distinctUntilChanged()
                .collectLatest { sourceMode ->
                    _uiState.update { state ->
                        if (state.librarySourceMode == sourceMode) {
                            state
                        } else {
                            state.copy(librarySourceMode = sourceMode)
                        }
                    }
                }
        }

        viewModelScope.launch {
            libraryRepository.listTabs
                .distinctUntilChanged()
                .collectLatest { tabs ->
                _uiState.update { state ->
                    val selectedMembership = state.pickerMembership
                    val filteredMembership = if (selectedMembership.isEmpty()) {
                        selectedMembership
                    } else {
                        tabs.associate { tab -> tab.key to (selectedMembership[tab.key] == true) }
                    }
                    if (state.libraryListTabs == tabs &&
                        state.pickerMembership == filteredMembership
                    ) {
                        state
                    } else {
                        state.copy(
                            libraryListTabs = tabs,
                            pickerMembership = filteredMembership
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            libraryRepository.isInWatchlist(itemId = itemId, itemType = itemType)
                .distinctUntilChanged()
                .collectLatest { inWatchlist ->
                    _uiState.update { state ->
                        if (state.isInLibrary == inWatchlist) {
                            state
                        } else {
                            state.copy(isInLibrary = inWatchlist)
                        }
                    }
                }
        }

        viewModelScope.launch {
            libraryRepository.isInWatchlist(itemId = itemId, itemType = itemType)
                .distinctUntilChanged()
                .collectLatest { inWatchlist ->
                    _uiState.update { state ->
                        if (state.isInWatchlist == inWatchlist) state else state.copy(isInWatchlist = inWatchlist)
                    }
                }
        }
    }

    private fun observeWatchProgress() {
        if (itemType.lowercase() == "movie") return
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                watchProgressRepository.getAllEpisodeProgress(itemId),
                optimisticWatchedEpisodeOverrides
            ) { progressMap, optimisticOverrides ->
                if (optimisticOverrides.none { (_, watched) -> !watched }) {
                    progressMap
                } else {
                    progressMap.filterKeys { coordinates ->
                        optimisticOverrides[coordinates] != false
                    }
                }
            }
                .distinctUntilChanged()
                .collectLatest { progressMap ->
                    _uiState.update { state ->
                        if (state.episodeProgressMap == progressMap) {
                            state
                        } else {
                            state.copy(episodeProgressMap = progressMap)
                        }
                    }
                    // Recalculate next to watch when progress changes
                    calculateNextToWatch()
                }
        }
    }

    private fun observeWatchedEpisodes() {
        if (itemType.lowercase() == "movie") return

        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                watchedItemsPreferences.getWatchedEpisodesForContent(itemId),
                authoritativeWatchedEpisodes,
                _uiState
                    .map { state ->
                        state.meta?.videos.orEmpty() to
                            state.episodeProgressMap
                    }
                    .distinctUntilChanged(),
                optimisticWatchedEpisodeOverrides
            ) { localWatched, remoteWatched, detailsSnapshot, optimisticOverrides ->
                val videos = detailsSnapshot.first
                val merged = (localWatched + remoteWatched).toMutableSet()

                // Simkl anime history may identify watched episodes through
                // the episode video ID rather than the parent series ID.
                for (video in videos) {
                    val season = video.season ?: continue
                    val episode = video.episode ?: continue
                    val key = season to episode

                    if (
                        key !in merged &&
                        watchProgressRepository.isWatchedByVideoId(
                            videoId = video.id,
                            episode = episode
                        )
                    ) {
                        merged += key
                    }
                }

                optimisticOverrides.forEach { (key, watched) ->
                    if (watched) {
                        merged += key
                    } else {
                        merged -= key
                    }
                }

                merged.toSet()
            }
                .distinctUntilChanged()
                .collectLatest { watchedSet ->
                    _uiState.update { state ->
                        if (state.watchedEpisodes == watchedSet) {
                            state
                        } else {
                            state.copy(watchedEpisodes = watchedSet)
                        }
                    }
                    calculateNextToWatch()
                }
        }
    }

    private suspend fun refreshAuthoritativeWatchedEpisodes(meta: Meta) {
        // Home's Next Up/New Season pipeline uses this complete show-history map.
        // Details previously used only local watched preferences, which can be
        // empty while Trakt is active.
        repeat(4) { attempt ->
            val allWatched = watchProgressRepository.getWatchedShowEpisodes()
            val siblingMap = watchProgressRepository.getShowIdSiblings()

            val directKeys = buildSet {
                itemId.trim().takeIf { it.isNotBlank() }?.let(::add)
                meta.id.trim().takeIf { it.isNotBlank() }?.let(::add)
                meta.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
            }

            val lookupKeys = buildSet {
                addAll(directKeys)
                directKeys.forEach { key ->
                    siblingMap[key]
                        .orEmpty()
                        .filterNot { it == "__ambiguous__" }
                        .forEach(::add)
                }
            }

            val watched = lookupKeys
                .flatMap { key -> allWatched[key].orEmpty() }
                .toSet()

            if (watched.isNotEmpty() || attempt == 3) {
                authoritativeWatchedEpisodes.value = watched
                return
            }

            // The Trakt watched-show snapshot may still be finishing its
            // cold-start load when Details opens.
            kotlinx.coroutines.delay(250L)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeMovieWatched() {
        if (itemType.lowercase() != "movie") return
        viewModelScope.launch {
            _uiState.map { it.meta?.imdbId?.takeIf { id -> id != itemId && id.isNotBlank() } }
                .distinctUntilChanged()
                .flatMapLatest { videoId ->
                    watchProgressRepository.isWatched(itemId, videoId = videoId)
                }
                .distinctUntilChanged()
                .collectLatest { watched ->
                _uiState.update { state ->
                    if (state.isMovieWatched == watched) state else state.copy(isMovieWatched = watched)
                }
            }
        }
    }

    private fun observeBlurUnwatchedEpisodes() {
        viewModelScope.launch {
            layoutPreferenceDataStore.blurUnwatchedEpisodes
                .distinctUntilChanged()
                .collectLatest { enabled ->
                _uiState.update { state ->
                    if (state.blurUnwatchedEpisodes == enabled) state else state.copy(blurUnwatchedEpisodes = enabled)
                }
            }
        }
    }

    private fun loadMeta() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = false,
                    episodeRatingsError = null,
                    mdbListEnabled = false,
                    mdbListRatings = null,
                    showMdbListImdb = false,
                    moreLikeThis = emptyList(),
                    comments = emptyList(),
                    commentsCurrentPage = 0,
                    commentsPageCount = 0,
                    isCommentsLoading = false,
                    isCommentsLoadingMore = false,
                    commentsError = null,
                    shouldShowCommentsSection = false,
                    selectedComment = null,
                    isSharedTrailerOverlayVisible = false,
                    isSharedTrailerLoading = false,
                    sharedTrailerUrl = null,
                    sharedTrailerAudioUrl = null,
                    sharedTrailerErrorMessage = null,
                    selectedSharedTrailer = null,
                    collection = emptyList(),
                    collectionName = null
                )
            }

            suspend fun fetchPreferredMeta(
                baseUrl: String,
                lookupId: String
            ): Meta? {
                return try {
                    when (
                        val result = metaRepository.getMeta(
                            addonBaseUrl = baseUrl,
                            type = itemType,
                            id = lookupId
                        ).first { it !is NetworkResult.Loading }
                    ) {
                        is NetworkResult.Success -> result.data
                        else -> null
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    null
                }
            }

            val preferred = preferredAddonBaseUrl?.takeIf { it.isNotBlank() }

            /*
             * The originating catalog is queried with its original ID solely
             * to recover release behavior hints. Its response is never promoted
             * to the complete Details model: catalog-oriented metadata can omit
             * episode videos and can contain sections the user's TMDB settings
             * intentionally disable.
             */
            val releaseHintsSourceDeferred = preferred?.let { baseUrl ->
                async {
                    fetchPreferredMeta(
                        baseUrl = baseUrl,
                        lookupId = requestedItemId
                    )
                }
            }

            suspend fun withReleaseHints(base: Meta): Meta =
                mergeReleaseBehaviorHints(
                    base = base,
                    releaseSource = releaseHintsSourceDeferred?.await()
                )

            suspend fun applyPrimaryMeta(primary: Meta) {
                val source = if (editionRoute != null) {
                    releaseHintsSourceDeferred?.await()
                } else null
                applyMetaWithEnrichment(withReleaseHints(primary), source)
            }

            val metaLookupId = resolveMetaLookupId(
                itemId = itemId,
                itemType = itemType
            )
            val preferExternal =
                layoutPreferenceDataStore.preferExternalMetaAddonDetail.first()

            suspend fun loadOriginalPreferredPrimary(): Meta? {
                // An edition sidecar is a catalog presentation, not a full
                // canonical metadata provider. Never promote it as primary.
                if (editionRoute != null) return null
                val baseUrl = preferred ?: return null

                /*
                 * A tmdb:* identifier that could not be converted to IMDb is
                 * still a valid Stremio metadata identifier. Do not promote
                 * the originating catalog's lightweight response to the full
                 * Details model in this one case. Let the normal all-addon
                 * lookup offer the raw ID to metadata addons first; the
                 * origin remains available later in that same fallback chain.
                 */
                if (isUnresolvedTmdbCatalogLookup(itemId, metaLookupId)) {
                    return null
                }

                return if (metaLookupId == itemId) {
                    releaseHintsSourceDeferred?.await()
                } else {
                    fetchPreferredMeta(
                        baseUrl = baseUrl,
                        lookupId = metaLookupId
                    )
                }
            }

            if (preferExternal) {
                // Preserve Nuvio's external-details preference. The origin
                // contributes release hints only after the primary model wins.
                metaRepository.getMetaFromAllAddons(
                    type = itemType,
                    id = metaLookupId
                ).collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            applyPrimaryMeta(result.data)
                        }

                        is NetworkResult.Error -> {
                            val preferredPrimary =
                                loadOriginalPreferredPrimary()
                            if (preferredPrimary != null) {
                                applyPrimaryMeta(preferredPrimary)
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        error = result.message
                                    )
                                }
                            }
                        }

                        NetworkResult.Loading -> {
                            _uiState.update { it.copy(isLoading = true) }
                        }
                    }
                }
            } else {
                // Restore the original primary-source lookup behavior. For a
                // tmdb:* catalog ID this uses the resolved metadata ID, while
                // the raw origin response remains only the release sidecar.
                val preferredPrimary = loadOriginalPreferredPrimary()
                if (preferredPrimary != null) {
                    applyPrimaryMeta(preferredPrimary)
                } else {
                    metaRepository.getMetaFromAllAddons(
                        type = itemType,
                        id = metaLookupId
                    ).collect { result ->
                        when (result) {
                            is NetworkResult.Success -> {
                                applyPrimaryMeta(result.data)
                            }

                            is NetworkResult.Error -> {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        error = result.message
                                    )
                                }
                            }

                            NetworkResult.Loading -> {
                                _uiState.update {
                                    it.copy(isLoading = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun mergeReleaseBehaviorHints(base: Meta, releaseSource: Meta?): Meta {
        val source = releaseSource?.behaviorHints ?: return base
        val hasReleaseSignals =
            source.comingSoon == true ||
                source.newSeason == true ||
                !source.releaseDate.isNullOrBlank() ||
                !source.releaseLabel.isNullOrBlank() ||
                !source.releaseYear.isNullOrBlank() ||
                source.upcomingSeason != null ||
                source.newSeasonNumber != null ||
                !source.newSeasonReleaseDate.isNullOrBlank()
        if (!hasReleaseSignals) return base

        val current = base.behaviorHints
        val merged = (current ?: MetaBehaviorHints()).copy(
            comingSoon = source.comingSoon ?: current?.comingSoon,
            releaseDate = source.releaseDate?.takeIf { it.isNotBlank() } ?: current?.releaseDate,
            releasePrecision = source.releasePrecision?.takeIf { it.isNotBlank() }
                ?: current?.releasePrecision,
            releaseLabel = source.releaseLabel?.takeIf { it.isNotBlank() } ?: current?.releaseLabel,
            releaseYear = source.releaseYear?.takeIf { it.isNotBlank() } ?: current?.releaseYear,
            upcomingSeason = source.upcomingSeason ?: current?.upcomingSeason,
            newSeason = source.newSeason ?: current?.newSeason,
            newSeasonNumber = source.newSeasonNumber ?: current?.newSeasonNumber,
            newSeasonReleaseDate = source.newSeasonReleaseDate?.takeIf { it.isNotBlank() }
                ?: current?.newSeasonReleaseDate,
            platformId = source.platformId?.takeIf { it.isNotBlank() } ?: current?.platformId,
            theatricalReleaseDate =
                source.theatricalReleaseDate?.takeIf { it.isNotBlank() }
                    ?: current?.theatricalReleaseDate
        )
        return base.copy(behaviorHints = merged)
    }

    private suspend fun resolveMetaLookupId(itemId: String, itemType: String): String {
        val raw = itemId.trim()
        if (!raw.startsWith("tmdb:", ignoreCase = true)) return raw

        val tmdbNumericId = raw
            .substringAfter(':', missingDelimiterValue = "")
            .substringBefore(':')
            .toIntOrNull()
            ?: return raw

        return tmdbService.tmdbToImdb(tmdbNumericId, itemType) ?: raw
    }

    private fun applyMeta(meta: Meta) {
        val seasons = meta.videos
            .mapNotNull { it.season }
            .distinct()
            .sorted()

        val defaultEpisodeSeason = findPreferredDefaultEpisode(meta)?.season
        // Prefer addon-specified default episode season, otherwise first regular season (> 0), fallback to season 0 (specials)
        val selectedSeason = defaultEpisodeSeason
            ?.takeIf { it in seasons }
            ?: seasons.firstOrNull { it > 0 }
            ?: seasons.firstOrNull()
            ?: 1
        val episodesForSeason = getEpisodesForSeason(meta.videos, selectedSeason)

        _uiState.update {
            it.copy(
                isLoading = false,
                meta = meta,
                seasons = seasons,
                selectedSeason = selectedSeason,
                episodesForSeason = episodesForSeason,
                error = null,
                shouldShowCommentsSection = traktCommentsEnabled && supportsComments(meta)
            )
        }
        
        // Resolve the same complete watched-show history used by Home's
        // Next Up/New Season pipeline, then recalculate when it arrives.
        viewModelScope.launch {
            refreshAuthoritativeWatchedEpisodes(meta)
        }

        // Calculate immediately from any progress already available.
        calculateNextToWatch()

        // Start fetching trailer after meta is loaded
        fetchTrailerUrl()

        if (traktCommentsEnabled && supportsComments(meta)) {
            loadComments(meta)
        }
    }

    private suspend fun applyMetaWithEnrichment(meta: Meta, editionSource: Meta? = null) {
        // Preserve the original addon backdrop before TMDB enrichment can overwrite it.
        val metaWithOriginal = meta.copy(originalBackground = meta.originalBackground ?: meta.background)
        android.util.Log.d("BackdropDebug", "name=${meta.name} originalBackground=${metaWithOriginal.originalBackground} background=${meta.background}")
        // Fire all independent async jobs immediately — they run in parallel.
        loadMoreLikeThisAsync(metaWithOriginal)
        val enriched = applyVerifiedEditionPresentation(
            mergeReleaseBehaviorHints(
                base = enrichMeta(metaWithOriginal),
                releaseSource = metaWithOriginal
            ),
            editionSource,
            itemId,
            editionRoute
        )
        android.util.Log.d("BackdropDebug", "after enrichment: background=${enriched.background} detailBackdrop=${enriched.detailBackdrop} originalBackground=${enriched.originalBackground}")
        val artworkUrl = enriched.detailBackdrop
            ?: enriched.originalBackground
            ?: enriched.backdropUrl
            ?: enriched.poster

        if (!artworkUrl.isNullOrBlank()) {
            val resources = context.resources
            val density = resources.displayMetrics.density
            val configuration = resources.configuration
            val widthPx = Math.round(configuration.screenWidthDp * density)
                .coerceAtLeast(1)
            val heightPx = Math.round(configuration.screenHeightDp * density)
                .coerceAtLeast(1)

            coil.Coil.imageLoader(context).enqueue(
                detailsBackdropImageRequest(
                    context, artworkUrl, widthPx, heightPx
                )
            )
        }

        // Resolve MDBList state before Details becomes visible.
        // MDBList-specific layout exists only when the integration is enabled,
        // configured with an API key, and has at least one provider enabled.
        val mdbListSettings = mdbListRepository.settingsFlow().first()
        val mdbListEnabled =
            mdbListSettings.enabled &&
                mdbListSettings.apiKey.isNotBlank() &&
                (
                    mdbListSettings.showTrakt ||
                        mdbListSettings.showImdb ||
                        mdbListSettings.showTmdb ||
                        mdbListSettings.showLetterboxd ||
                        mdbListSettings.showTomatoes ||
                        mdbListSettings.showAudience ||
                        mdbListSettings.showMetacritic
                )

        _uiState.update { state ->
            state.copy(mdbListEnabled = mdbListEnabled)
        }

        applyMeta(enriched)
        // Episode ratings and MDBList are independent — launch both without waiting.
        loadEpisodeRatingsAsync(enriched)
        if (mdbListEnabled) {
            viewModelScope.launch { loadMDBListRatings(enriched) }
        }
    }


    private fun observeTraktCommentsAvailability() {
        viewModelScope.launch {
            traktSettingsDataStore.showMetaComments
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    traktCommentsEnabled = enabled
                    val meta = _uiState.value.meta
                    val shouldShow = enabled && supportsComments(meta)
                    if (!shouldShow) {
                        cancelCommentsRequests()
                        _uiState.update { state ->
                            state.copy(
                                comments = emptyList(),
                                commentsCurrentPage = 0,
                                commentsPageCount = 0,
                                isCommentsLoading = false,
                                isCommentsLoadingMore = false,
                                commentsError = null,
                                shouldShowCommentsSection = false,
                                selectedComment = null
                            )
                        }
                    } else if (meta != null) {
                        if (_uiState.value.shouldShowCommentsSection) return@collectLatest
                        loadComments(meta)
                    }
                }
        }
    }

    private fun loadComments(meta: Meta, forceRefresh: Boolean = false) {
        if (!traktCommentsEnabled || !supportsComments(meta)) {
            cancelCommentsRequests()
            _uiState.update { state ->
                state.copy(
                    comments = emptyList(),
                    commentsCurrentPage = 0,
                    commentsPageCount = 0,
                    isCommentsLoading = false,
                    isCommentsLoadingMore = false,
                    commentsError = null,
                    shouldShowCommentsSection = false,
                    selectedComment = null
                )
            }
            return
        }
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        commentsJob = viewModelScope.launch {
            _uiState.update { state ->
                if (state.meta == null || state.meta.id != meta.id) state
                else state.copy(
                    comments = emptyList(),
                    commentsCurrentPage = 0,
                    commentsPageCount = 0,
                    isCommentsLoading = true,
                    isCommentsLoadingMore = false,
                    commentsError = null,
                    shouldShowCommentsSection = true,
                    selectedComment = if (forceRefresh) null else state.selectedComment
                )
            }
            try {
                val page = traktCommentsService.getCommentsPage(
                    meta = meta,
                    fallbackItemId = itemId,
                    fallbackItemType = itemType,
                    page = 1,
                    forceRefresh = forceRefresh
                )
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) state
                    else state.copy(
                        comments = page.items,
                        commentsCurrentPage = page.currentPage,
                        commentsPageCount = page.pageCount,
                        isCommentsLoading = false,
                        isCommentsLoadingMore = false,
                        commentsError = null,
                        shouldShowCommentsSection = true,
                        selectedComment = state.selectedComment?.let { selected ->
                            page.items.firstOrNull { it.id == selected.id }
                        }
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("MetaDetailsViewModel", "Failed to load Trakt comments for ${meta.id}: ${error.message}")
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) state
                    else state.copy(
                        comments = emptyList(),
                        commentsCurrentPage = 0,
                        commentsPageCount = 0,
                        isCommentsLoading = false,
                        isCommentsLoadingMore = false,
                        commentsError = context.getString(R.string.detail_comments_error),
                        shouldShowCommentsSection = true
                    )
                }
            }
        }
    }

    private fun supportsComments(meta: Meta?): Boolean {
        if (meta == null) return false
        return when (meta.type) {
            ContentType.MOVIE -> true
            ContentType.SERIES, ContentType.TV -> true
            else -> meta.apiType in listOf("movie", "series", "tv", "show")
        }
    }

    private fun loadMoreComments(selectNextAfterLoad: Boolean = false) {
        val state = _uiState.value
        val meta = state.meta ?: return
        if (!traktCommentsEnabled || !supportsComments(meta)) return
        if (state.isCommentsLoading || state.isCommentsLoadingMore || state.commentsCurrentPage == 0) return
        if (state.commentsPageCount > 0 && state.commentsCurrentPage >= state.commentsPageCount) return
        val nextPage = state.commentsCurrentPage + 1
        val currentLastCommentId = state.comments.lastOrNull()?.id
        val selectedCommentId = state.selectedComment?.id
        commentsLoadMoreJob?.cancel()
        commentsLoadMoreJob = viewModelScope.launch {
            _uiState.update { current ->
                if (current.meta?.id != meta.id) current else current.copy(isCommentsLoadingMore = true)
            }
            try {
                val page = traktCommentsService.getCommentsPage(
                    meta = meta,
                    fallbackItemId = itemId,
                    fallbackItemType = itemType,
                    page = nextPage
                )
                _uiState.update { current ->
                    if (current.meta?.id != meta.id) current
                    else {
                        val appended = page.items.filterNot { fetched ->
                            current.comments.any { existing -> existing.id == fetched.id }
                        }
                        val updatedComments = current.comments + appended
                        val shouldAdvance = selectNextAfterLoad &&
                            current.selectedComment?.id == selectedCommentId &&
                            current.selectedComment?.id == currentLastCommentId &&
                            appended.isNotEmpty()
                        current.copy(
                            comments = updatedComments,
                            commentsCurrentPage = maxOf(current.commentsCurrentPage, page.currentPage),
                            commentsPageCount = maxOf(current.commentsPageCount, page.pageCount),
                            isCommentsLoadingMore = false,
                            commentsError = null,
                            selectedComment = if (shouldAdvance) appended.first() else current.selectedComment
                        )
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("MetaDetailsViewModel", "Failed to load more Trakt comments: ${error.message}")
                _uiState.update { current ->
                    if (current.meta?.id != meta.id) current else current.copy(isCommentsLoadingMore = false)
                }
            }
        }
    }

    private fun openCommentOverlay(review: TraktCommentReview) {
        _uiState.update { state -> state.copy(selectedComment = review) }
    }

    private fun advanceCommentOverlay(direction: Int) {
        if (direction == 0) return
        val state = _uiState.value
        val selected = state.selectedComment ?: return
        val selectedIndex = state.comments.indexOfFirst { it.id == selected.id }
        if (selectedIndex < 0) return
        val targetIndex = selectedIndex + direction
        if (targetIndex in state.comments.indices) {
            _uiState.update { current ->
                if (current.selectedComment?.id != selected.id) current
                else current.copy(selectedComment = current.comments.getOrNull(targetIndex) ?: current.selectedComment)
            }
            return
        }
        if (direction > 0) loadMoreComments(selectNextAfterLoad = true)
    }

    private fun dismissCommentOverlay() {
        _uiState.update { state -> state.copy(selectedComment = null) }
    }

    private fun cancelCommentsRequests() {
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
    }

    private fun loadMoreLikeThisAsync(meta: Meta) {
        moreLikeThisJob?.cancel()
        moreLikeThisJob = viewModelScope.launch {
            val settings = tmdbSettingsDataStore.settings.first()
            if (!shouldLoadMoreLikeThis(settings)) {
                _uiState.update { it.copy(moreLikeThis = emptyList()) }
                return@launch
            }

            val tmdbContentType = resolveTmdbContentType(meta)
            val tmdbLookupType = tmdbContentType.toApiString()
            val tmdbId = tmdbService.ensureTmdbId(meta.id, tmdbLookupType)
                ?: tmdbService.ensureTmdbId(itemId, itemType)
            if (tmdbId.isNullOrBlank()) {
                _uiState.update { it.copy(moreLikeThis = emptyList()) }
                return@launch
            }

            val rawRecommendations = runCatching {
                tmdbMetadataService.fetchMoreLikeThis(
                    tmdbId = tmdbId,
                    contentType = tmdbContentType,
                    language = settings.language
                )
            }.getOrElse {
                Log.w(TAG, "Failed to load More like this for ${meta.id}: ${it.message}")
                emptyList()
            }

            val recommendations = if (hideUnreleasedContent) {
                val today = LocalDate.now()
                rawRecommendations.filterNot { it.isUnreleased(today) }
            } else {
                rawRecommendations
            }

            _uiState.update { state ->
                if (state.meta == null || state.meta.id == meta.id) {
                    state.copy(moreLikeThis = recommendations)
                } else {
                    state
                }
            }

            val hydratedRecommendations =
                tmdbMetadataService.hydrateGenuineImdbRatings(recommendations)

            if (hydratedRecommendations != recommendations) {
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id == meta.id) {
                        state.copy(moreLikeThis = hydratedRecommendations)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun shouldLoadMoreLikeThis(settings: TmdbSettings): Boolean {
        return settings.enabled && settings.useMoreLikeThis
    }

    private fun loadCollectionAsync(collectionId: Int, collectionName: String?, settings: TmdbSettings) {
        collectionJob?.cancel()
        collectionJob = viewModelScope.launch {
            if (!settings.enabled || !settings.useCollections) {
                _uiState.update { it.copy(collection = emptyList(), collectionName = null) }
                return@launch
            }

            val items = runCatching {
                tmdbMetadataService.fetchMovieCollection(
                    collectionId = collectionId,
                    language = settings.language
                )
            }.getOrElse {
                Log.w(TAG, "Failed to load collection $collectionId: ${it.message}")
                emptyList()
            }

            val filteredItems = if (hideUnreleasedContent) {
                val today = LocalDate.now()
                items.filterNot { it.isUnreleased(today) }
            } else {
                items
            }

            _uiState.update { state ->
                state.copy(collection = filteredItems, collectionName = collectionName)
            }

            val hydratedItems =
                tmdbMetadataService.hydrateGenuineImdbRatings(filteredItems)

            if (hydratedItems != filteredItems) {
                _uiState.update { state ->
                    state.copy(
                        collection = hydratedItems,
                        collectionName = collectionName
                    )
                }
            }
        }
    }

    private suspend fun loadMDBListRatings(meta: Meta) {
        val ratingsResult = runCatching {
            mdbListRepository.getRatingsForMeta(
                meta = meta,
                fallbackItemId = itemId,
                fallbackItemType = itemType
            )
        }.getOrNull()

        _uiState.update { state ->
            state.copy(
                mdbListRatings = ratingsResult?.ratings,
                showMdbListImdb = ratingsResult?.hasImdbRating == true
            )
        }
    }

    private fun loadEpisodeRatingsAsync(meta: Meta) {
        episodeRatingsJob?.cancel()

        val isSeries = meta.type == ContentType.SERIES || meta.type == ContentType.TV || meta.apiType in listOf("series", "tv")
        if (!isSeries) {
            _uiState.update {
                it.copy(
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = false,
                    episodeRatingsError = null
                )
            }
            return
        }

        episodeRatingsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = true,
                    episodeRatingsError = null
                )
            }

            try {
                val tmdbContentType = resolveTmdbContentType(meta)
                if (tmdbContentType !in listOf(ContentType.SERIES, ContentType.TV)) {
                    _uiState.update {
                        it.copy(
                            episodeImdbRatings = emptyMap(),
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = null
                        )
                    }
                    return@launch
                }

                val tmdbLookupType = tmdbContentType.toApiString()
                val tmdbIdString = tmdbService.ensureTmdbId(meta.id, tmdbLookupType)
                    ?: tmdbService.ensureTmdbId(itemId, itemType)
                val tmdbId = tmdbIdString?.toIntOrNull()
                val imdbId = extractImdbId(meta.id) ?: extractImdbId(itemId)

                if (tmdbId == null && imdbId == null) {
                    _uiState.update { state ->
                        if (state.meta == null || state.meta.id != meta.id) {
                            state
                        } else {
                            state.copy(
                                episodeImdbRatings = emptyMap(),
                                isEpisodeRatingsLoading = false,
                                episodeRatingsError = context.getString(R.string.ratings_unavailable)
                            )
                        }
                    }
                    return@launch
                }

                val ratings = imdbEpisodeRatingsRepository.getEpisodeRatings(
                    imdbId = imdbId,
                    tmdbId = tmdbId
                )

                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            episodeImdbRatings = ratings,
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = null
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load episode ratings for ${meta.id}: ${error.message}")
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            episodeImdbRatings = emptyMap(),
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = context.getString(R.string.ratings_load_error)
                        )
                    }
                }
            }
        }
    }

    private suspend fun enrichMeta(meta: Meta): Meta {
        val settings = tmdbSettingsDataStore.settings.first()
        val settingsFilteredMeta = meta.copy(
            productionCompanies = if (settings.useProductions) {
                meta.productionCompanies
            } else {
                emptyList()
            },
            networks = if (settings.useNetworks) {
                meta.networks
            } else {
                emptyList()
            }
        )
        if (!settings.enabled) return settingsFilteredMeta

        val tmdbContentType = resolveTmdbContentType(settingsFilteredMeta)
        val tmdbLookupType = tmdbContentType.toApiString()
        val tmdbId = tmdbService.ensureTmdbId(meta.id, tmdbLookupType)
            ?: tmdbService.ensureTmdbId(itemId, itemType)
            ?: return meta

        // Store resolved TMDB ID so toLibraryEntryInput() can use it for cross-ID resolution
        _uiState.update { it.copy(resolvedTmdbId = tmdbId.toIntOrNull()) }

        val isSeries = meta.apiType in listOf("series", "tv")
        val needsEpisodes = settings.useEpisodes && isSeries

        // Fetch main enrichment and episode enrichment in parallel.
        val (enrichment, episodeMap) = coroutineScope {
            val main = async(Dispatchers.IO) {
                tmdbMetadataService.fetchEnrichment(
                    tmdbId = tmdbId,
                    contentType = tmdbContentType,
                    language = settings.language,
                    includeTrailers = settings.useTrailers
                )
            }
            val episodes = if (needsEpisodes) {
                async(Dispatchers.IO) {
                    val seasonNumbers = meta.videos.mapNotNull { it.season }.distinct()
                    tmdbMetadataService.fetchEpisodeEnrichment(
                        tmdbId = tmdbId,
                        seasonNumbers = seasonNumbers,
                        language = settings.language
                    )
                }
            } else null
            main.await() to episodes?.await()
        }

        var updated = settingsFilteredMeta

        if (enrichment != null && settings.useArtwork) {
            updated = updated.copy(
                originalBackground = updated.originalBackground ?: updated.background,
                background = enrichment.backdrop ?: updated.background,
                logo = enrichment.logo ?: updated.logo
            )
        }

        // Always apply detailBackdrop when TMDB is enabled, regardless of artwork toggle
        if (enrichment != null) {
            updated = updated.copy(
                detailBackdrop = enrichment.detailBackdrop ?: updated.detailBackdrop
            )
        }

        if (enrichment != null && settings.useBasicInfo) {
            updated = updated.copy(
                name = enrichment.localizedTitle ?: updated.name,
                description = enrichment.description ?: updated.description
            )
            if (enrichment.genres.isNotEmpty()) {
                updated = updated.copy(genres = enrichment.genres)
            }
        }

        if (enrichment != null && settings.useDetails) {
            updated = updated.copy(
                runtime = enrichment.runtimeMinutes?.toString() ?: updated.runtime,
                releaseInfo = enrichment.releaseInfo ?: updated.releaseInfo,
                status = enrichment.status ?: updated.status,
                ageRating = enrichment.ageRating ?: updated.ageRating,
                country = enrichment.countries?.joinToString(", ") ?: updated.country,
                language = enrichment.language ?: updated.language
            )
        }

        if (enrichment != null && settings.useCredits) {
            val peopleCredits = buildList {
                addAll(enrichment.directorMembers)
                addAll(enrichment.writerMembers)
                addAll(enrichment.castMembers)
            }
                .filter { it.name.isNotBlank() }
                .distinctBy { it.tmdbId ?: (it.name.lowercase() + "|" + (it.character ?: "")) }

            if (peopleCredits.isNotEmpty()) {
                updated = updated.copy(
                    castMembers = peopleCredits,
                    cast = enrichment.castMembers.takeIf { it.isNotEmpty() }?.map { it.name } ?: updated.cast
                )
            }
            updated = updated.copy(
                director = if (enrichment.director.isNotEmpty()) enrichment.director else updated.director,
                writer = if (enrichment.writer.isNotEmpty()) enrichment.writer else updated.writer
            )
        }

        if (enrichment != null && settings.useProductions && enrichment.productionCompanies.isNotEmpty()) {
            updated = updated.copy(productionCompanies = enrichment.productionCompanies)
        }

        if (enrichment != null && settings.useNetworks && enrichment.networks.isNotEmpty()) {
            updated = updated.copy(networks = enrichment.networks)
        }

        if (enrichment != null && settings.useTrailers && enrichment.trailers.isNotEmpty()) {
            val mergedTrailers = mergeTrailers(
                existing = updated.trailers,
                incoming = enrichment.trailers
            )
            if (mergedTrailers.isNotEmpty()) {
                updated = updated.copy(
                    trailers = mergedTrailers,
                    trailerYtIds = mergedTrailers.mapNotNull { it.ytId }.distinct()
                )
            }
        }

        if (!episodeMap.isNullOrEmpty()) {
            updated = updated.copy(
                videos = meta.videos.map { video ->
                    val key = if (video.season != null && video.episode != null) video.season to video.episode else null
                    val ep = key?.let { episodeMap[it] }
                    val tmdbAirDate = ep?.airDate
                    val repairStaleUnavailable =
                        video.available == false && tmdbAirDateHasPassed(tmdbAirDate)
                    video.copy(
                        title = ep?.title ?: video.title,
                        overview = ep?.overview ?: video.overview,
                        released = tmdbAirDate ?: video.released,
                        thumbnail = ep?.thumbnail ?: video.thumbnail,
                        runtime = ep?.runtimeMinutes,
                        available = if (repairStaleUnavailable) true else video.available
                    )
                }
            )
        }

        if (enrichment?.collectionId != null) {
            loadCollectionAsync(enrichment.collectionId, enrichment.collectionName, settings)
        }

        return updated
    }

    private fun tmdbAirDateHasPassed(raw: String?): Boolean {
        val airDate = raw?.trim()?.takeIf { it.length == 10 } ?: return false
        return runCatching {
            LocalDate.parse(airDate).isBefore(LocalDate.now())
        }.getOrDefault(false)
    }

    private fun resolveTmdbContentType(meta: Meta): ContentType {
        val fromRoute = parseApiTypeToContentType(itemType)
        if (fromRoute != null) return fromRoute

        val fromMetaApi = parseApiTypeToContentType(meta.apiType)
        if (fromMetaApi != null) return fromMetaApi

        return when (meta.type) {
            ContentType.SERIES, ContentType.TV -> ContentType.SERIES
            ContentType.MOVIE -> ContentType.MOVIE
            else -> ContentType.MOVIE
        }
    }

    private fun parseApiTypeToContentType(apiType: String?): ContentType? {
        val normalized = apiType?.trim()?.lowercase().orEmpty()
        return when (normalized) {
            "movie", "film" -> ContentType.MOVIE
            "series", "tv", "show", "tvshow" -> ContentType.SERIES
            else -> null
        }
    }

    private fun selectSeason(season: Int) {
        val episodes = _uiState.value.meta?.videos?.let { getEpisodesForSeason(it, season) } ?: emptyList()
        _uiState.update {
            it.copy(
                selectedSeason = season,
                episodesForSeason = episodes
            )
        }
    }

    private fun getEpisodesForSeason(videos: List<Video>, season: Int): List<Video> {
        return videos
            .filter { it.season == season }
            .sortedBy { it.episode }
    }

    private fun observeRewatchSessions() {
        viewModelScope.launch {
            rewatchSessionStore.activeProfileSessions.collectLatest { snapshot ->
                rewatchSnapshot = snapshot
                // The replay cursor is a separate DataStore from ordinary
                // watched history. Recompute the hero when it changes.
                calculateNextToWatch()
            }
        }
    }

    private fun calculateNextToWatch() {
        val meta = _uiState.value.meta ?: return
        val progressMap = _uiState.value.episodeProgressMap
        val watchedEpisodes = _uiState.value.watchedEpisodes
        val isSeries = meta.apiType in listOf("series", "tv")
        nextToWatchJob?.cancel()

        nextToWatchJob = viewModelScope.launch {
            if (!isSeries) {
                // For movies, check if there's an in-progress watch
                val progress = watchProgressRepository.getProgress(itemId).first()
                val nextToWatch = if (progress != null && shouldResumeProgress(progress)) {
                    NextToWatch(
                        watchProgress = progress,
                        isResume = true,
                        nextVideoId = meta.id,
                        nextSeason = null,
                        nextEpisode = null,
                        displayText = context.getString(R.string.detail_btn_resume)
                    )
                } else {
                    NextToWatch(
                        watchProgress = null,
                        isResume = false,
                        nextVideoId = meta.id,
                        nextSeason = null,
                        nextEpisode = null,
                        displayText = context.getString(R.string.detail_btn_play)
                    )
                }
                updateNextToWatch(nextToWatch)
                return@launch
            }

            val allEpisodes = meta.videos
                .filter { it.season != null && it.episode != null }
                .filter { it.available != false }
                .sortedWith(compareBy({ it.season }, { it.episode }))

            if (allEpisodes.isEmpty()) {
                updateNextToWatch(
                    NextToWatch(
                        watchProgress = null,
                        isResume = false,
                        nextVideoId = meta.id,
                        nextSeason = null,
                        nextEpisode = null,
                        displayText = context.getString(R.string.detail_btn_play)
                    )
                )
                return@launch
            }

            val nonSpecialEpisodes = allEpisodes.filter { (it.season ?: 0) > 0 }
            val episodePool = if (nonSpecialEpisodes.isNotEmpty()) nonSpecialEpisodes else allEpisodes

            // A verified, profile-scoped replay always owns the Details hero
            // while active. Its episode must also be the playback target.
            // When absent, finished or not in metadata, preserve existing
            // first-watch and Simkl logic unchanged.
            val replayTarget = resolveRewatchDetailsTarget(
                requestedProfileId = profileManager.activeProfileId.value,
                snapshot = rewatchSnapshot,
                contentIds = buildSet {
                    itemId.trim().takeIf { it.isNotBlank() }?.let(::add)
                    meta.id.trim().takeIf { it.isNotBlank() }?.let(::add)
                    meta.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                },
                playableEpisodes = episodePool
            )
            if (replayTarget != null) {
                val season = replayTarget.video.season ?: return@launch
                val episode = replayTarget.video.episode ?: return@launch
                val phase = replayTarget.session.phase
                val label = when (phase) {
                    RewatchPhase.PLAYING ->
                        if (replayTarget.session.positionMs > 0L) {
                            context.getString(R.string.detail_btn_resume_episode,
                                season, episode)
                        } else {
                            context.getString(R.string.detail_btn_play_episode,
                                season, episode)
                        }
                    RewatchPhase.NEXT_UP ->
                        context.getString(R.string.detail_btn_next_episode,
                            season, episode)
                    else -> return@launch
                }
                updateNextToWatch(
                    NextToWatch(
                        watchProgress = null,
                        isResume = phase == RewatchPhase.PLAYING &&
                            replayTarget.session.positionMs > 0L,
                        nextVideoId = replayTarget.video.id,
                        nextSeason = season,
                        nextEpisode = episode,
                        displayText = label
                    )
                )
                return@launch
            }
            val latestSeriesProgress = progressMap.values.maxByOrNull { it.lastWatched }
            val defaultEpisode = findPreferredDefaultEpisode(meta)?.takeIf { preferred ->
                episodePool.any { it.id == preferred.id }
            }

            /*
             * Details historically ignores Home's short-lived Player
             * completion bridge. That makes a completed-series rewatch fall
             * through to "Play S1E1" even while Home correctly shows the
             * immediate successor.
             *
             * Preserve every ordinary Details rule. Only override it for the
             * same narrow rewatch signature used by Home:
             * fresh completed seed + already-watched immediate successor.
             */
            val hasActiveResume =
                progressMap.values.any(::shouldResumeProgress)

            val freshRewatchSuccessor =
                if (!hasActiveResume) {
                    val nextUpSeeds =
                        runCatching {
                            watchProgressRepository
                                .observeNextUpSeeds()
                                .first()
                        }.getOrDefault(emptyList())

                    val siblingMap =
                        runCatching {
                            watchProgressRepository
                                .getShowIdSiblings()
                        }.getOrDefault(emptyMap())

                    val directIds =
                        buildSet {
                            itemId.trim()
                                .takeIf { it.isNotBlank() }
                                ?.let(::add)
                            meta.id.trim()
                                .takeIf { it.isNotBlank() }
                                ?.let(::add)
                            meta.imdbId
                                ?.trim()
                                ?.takeIf { it.isNotBlank() }
                                ?.let(::add)
                        }

                    val lookupIds =
                        buildSet {
                            addAll(directIds)
                            directIds.forEach { id ->
                                siblingMap[id]
                                    .orEmpty()
                                    .asSequence()
                                    .filter { it != "__ambiguous__" }
                                    .forEach(::add)
                            }
                        }

                    resolveFreshRewatchSuccessor(
                        contentIds = lookupIds,
                        episodes = episodePool,
                        watchedEpisodes = watchedEpisodes,
                        fallbackProgressMap = progressMap,
                        nextUpSeeds = nextUpSeeds,
                        nowEpochMs = System.currentTimeMillis()
                    )
                } else {
                    null
                }

            val nextToWatch =
                if (freshRewatchSuccessor != null) {
                    NextToWatch(
                        watchProgress = null,
                        isResume = false,
                        nextVideoId = freshRewatchSuccessor.id,
                        nextSeason = freshRewatchSuccessor.season,
                        nextEpisode = freshRewatchSuccessor.episode,
                        displayText = context.getString(
                            R.string.detail_btn_next_episode,
                            freshRewatchSuccessor.season,
                            freshRewatchSuccessor.episode
                        )
                    )
                } else {
                    buildNextToWatchFromLatestProgress(
                        latestProgress = latestSeriesProgress,
                        episodes = episodePool,
                        fallbackProgressMap = progressMap,
                        watchedEpisodes = watchedEpisodes,
                        metaId = meta.id,
                        defaultEpisode = defaultEpisode
                    )
                }

            updateNextToWatch(nextToWatch)
        }
    }

    private fun buildNextToWatchFromLatestProgress(
        latestProgress: WatchProgress?,
        episodes: List<Video>,
        fallbackProgressMap: Map<Pair<Int, Int>, WatchProgress>,
        watchedEpisodes: Set<Pair<Int, Int>>,
        metaId: String,
        defaultEpisode: Video? = null
    ): NextToWatch {
        if (episodes.isEmpty()) {
            return NextToWatch(
                watchProgress = null,
                isResume = false,
                nextVideoId = metaId,
                nextSeason = null,
                nextEpisode = null,
                displayText = context.getString(R.string.detail_btn_play)
            )
        }

        fun isWatchedEpisode(video: Video): Boolean {
            val season = video.season ?: return false
            val episode = video.episode ?: return false
            return (season to episode) in watchedEpisodes ||
                fallbackProgressMap[season to episode]?.isCompleted() == true
        }

        if (latestProgress?.season != null && latestProgress.episode != null) {
            val season = latestProgress.season
            val episode = latestProgress.episode
            val matchedIndex = episodes.indexOfFirst { it.season == season && it.episode == episode }

            if (shouldResumeProgress(latestProgress)) {
                val matchedEpisode = if (matchedIndex >= 0) episodes[matchedIndex] else null
                return NextToWatch(
                    watchProgress = latestProgress,
                    isResume = true,
                    nextVideoId = matchedEpisode?.id ?: latestProgress.videoId,
                    nextSeason = season,
                    nextEpisode = episode,
                    displayText = context.getString(R.string.detail_btn_resume_episode, season, episode)
                )
            }

            if (latestProgress.isCompleted() && matchedIndex >= 0) {
                // A Trakt show-progress seed can identify an old episode even
                // though the full watched map contains every later completed
                // episode. Skip all episodes already watched.
                val next = episodes
                    .drop(matchedIndex + 1)
                    .firstOrNull { !isWatchedEpisode(it) }

                if (next != null) {
                    return NextToWatch(
                        watchProgress = null,
                        isResume = false,
                        nextVideoId = next.id,
                        nextSeason = next.season,
                        nextEpisode = next.episode,
                        displayText = context.getString(R.string.detail_btn_next_episode, next.season, next.episode)
                    )
                }
            }
        }

        var resumeEpisode: Video? = null
        var resumeProgress: WatchProgress? = null
        var nextUnwatchedEpisode: Video? = null

        for (episode in episodes) {
            val season = episode.season ?: continue
            val ep = episode.episode ?: continue
            val progress = fallbackProgressMap[season to ep]

            if (progress != null && shouldResumeProgress(progress)) {
                resumeEpisode = episode
                resumeProgress = progress
                break
            }

            if (isWatchedEpisode(episode)) {
                continue
            }

            nextUnwatchedEpisode = episode
            break
        }

        return when {
            resumeEpisode != null && resumeProgress != null -> {
                NextToWatch(
                    watchProgress = resumeProgress,
                    isResume = true,
                    nextVideoId = resumeEpisode.id,
                    nextSeason = resumeEpisode.season,
                    nextEpisode = resumeEpisode.episode,
                    displayText = context.getString(R.string.detail_btn_resume_episode, resumeEpisode.season, resumeEpisode.episode)
                )
            }
            nextUnwatchedEpisode != null -> {
                val hasWatchedSomething =
                    fallbackProgressMap.isNotEmpty() || watchedEpisodes.isNotEmpty()
                val preferredEpisode = if (hasWatchedSomething) nextUnwatchedEpisode else (defaultEpisode ?: nextUnwatchedEpisode)
                val s = preferredEpisode.season
                val e = preferredEpisode.episode
                NextToWatch(
                    watchProgress = null,
                    isResume = false,
                    nextVideoId = preferredEpisode.id,
                    nextSeason = s,
                    nextEpisode = e,
                    displayText = if (hasWatchedSomething) {
                        context.getString(R.string.detail_btn_next_episode, s, e)
                    } else {
                        context.getString(R.string.detail_btn_play_episode, s, e)
                    }
                )
            }
            else -> {
                val firstEpisode = episodes.firstOrNull()
                NextToWatch(
                    watchProgress = null,
                    isResume = false,
                    nextVideoId = firstEpisode?.id ?: metaId,
                    nextSeason = firstEpisode?.season,
                    nextEpisode = firstEpisode?.episode,
                    displayText = if (firstEpisode != null) {
                        context.getString(R.string.detail_btn_play_episode, firstEpisode.season, firstEpisode.episode)
                    } else {
                        context.getString(R.string.detail_btn_play)
                    }
                )
            }
        }
    }

    private fun findPreferredDefaultEpisode(meta: Meta): Video? {
        val defaultVideoId = meta.behaviorHints?.defaultVideoId ?: return null
        return meta.videos.firstOrNull { it.id == defaultVideoId && it.available != false }
    }

    private fun shouldResumeProgress(progress: WatchProgress): Boolean {
        if (progress.isCompleted()) return false
        if (progress.progressPercentage >= 0.02f) return true

        val hasStartedPlayback = progress.position > 0L ||
            progress.progressPercent?.let { it > 0f } == true
        return hasStartedPlayback &&
            progress.source != WatchProgress.SOURCE_TRAKT_HISTORY &&
            progress.source != WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS
    }

    private fun Meta.toReleaseReminderRecord(): com.nuvio.tv.data.local.ReleaseReminderRecord {
        val parsedIds = parseContentIds(id)
        val seasonNumber = behaviorHints?.upcomingSeason
        return com.nuvio.tv.data.local.ReleaseReminderRecord(
            itemId = id,
            itemType = apiType,
            title = name,
            year = Regex("(\\d{4})").find(releaseInfo ?: "")
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull(),
            traktId = parsedIds.trakt,
            imdbId = parsedIds.imdb ?: this.imdbId,
            tmdbId = parsedIds.tmdb ?: _uiState.value.resolvedTmdbId,
            poster = poster,
            background = background,
            logo = logo,
            description = description,
            releaseInfo = releaseInfo,
            imdbRating = imdbRating,
            genres = genres,
            addonBaseUrl = preferredAddonBaseUrl,
            releaseDate = behaviorHints?.releaseDate,
            seasonNumber = seasonNumber,
            platformId = behaviorHints?.platformId,
            badge = if ((seasonNumber ?: 0) >= 2) {
                com.nuvio.tv.data.local.ReleaseReminderBadge.NEW_SEASON
            } else {
                com.nuvio.tv.data.local.ReleaseReminderBadge.AVAILABLE_NOW
            }
        )
    }

    /*
     * A Coming Soon title may enter Details with one provider ID
     * and resolve its full metadata through another provider.
     *
     * Reminder lookup already understands those aliases. Cancellation
     * must use the same identity set rather than assuming meta.id is
     * the key that originally created the reminder.
     */
    private fun releaseReminderIdentityKeys(
        meta: Meta
    ): Set<String> =
        buildSet {
            fun addIdentity(
                rawId: String?,
                type: String
            ) {
                rawId
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { id ->
                        releaseReminderKey(
                            id,
                            type
                        )?.let(::add)
                    }
            }

            // Original catalog/navigation identity.
            addIdentity(
                itemId,
                itemType
            )

            // Resolved Details metadata identity.
            addIdentity(
                meta.id,
                meta.apiType
            )

            // Explicit IMDb alias carried by the metadata.
            addIdentity(
                meta.imdbId,
                meta.apiType
            )

            // TMDB ID resolved during Details enrichment.
            _uiState.value.resolvedTmdbId
                ?.let { tmdbId ->
                    addIdentity(
                        "tmdb:$tmdbId",
                        meta.apiType
                    )
                }

            /*
             * Extract every provider identity embedded in either
             * route ID. This also covers composite IDs.
             */
            listOf(
                itemId,
                meta.id
            ).forEach { rawId ->
                val ids =
                    parseContentIds(rawId)

                ids.imdb?.let { id ->
                    addIdentity(
                        id,
                        meta.apiType
                    )
                }

                ids.tmdb?.let { id ->
                    addIdentity(
                        "tmdb:$id",
                        meta.apiType
                    )
                }

                ids.trakt?.let { id ->
                    addIdentity(
                        "trakt:$id",
                        meta.apiType
                    )
                }

            }
        }

    private fun releaseReminderIdentityKeys(
        reminder: ReleaseReminderRecord
    ): Set<String> =
        buildSet {
            add(reminder.key)

            reminder.imdbId?.let { id ->
                releaseReminderKey(
                    id,
                    reminder.itemType
                )?.let(::add)
            }

            reminder.tmdbId?.let { id ->
                releaseReminderKey(
                    "tmdb:$id",
                    reminder.itemType
                )?.let(::add)
            }

            reminder.traktId?.let { id ->
                releaseReminderKey(
                    "trakt:$id",
                    reminder.itemType
                )?.let(::add)
            }

            reminder.simklId?.let { id ->
                releaseReminderKey(
                    "simkl:$id",
                    reminder.itemType
                )?.let(::add)
            }
        }

    private fun toggleReleaseReminder() {
        val meta = _uiState.value.meta ?: return
        if (meta.behaviorHints?.comingSoon != true) return
        val enabled = !_uiState.value.isReleaseReminderSet
        _uiState.update { it.copy(isReleaseReminderSet = enabled) }

        viewModelScope.launch {
            runCatching {
                if (enabled) {
                    releaseReminderDataStore.setReminder(
                        meta.toReleaseReminderRecord(),
                        enabled = true
                    )
                } else {
                    val targetKeys =
                        releaseReminderIdentityKeys(
                            meta
                        )

                    val matchingReminders =
                        releaseReminderDataStore
                            .reminders
                            .first()
                            .filter { reminder ->
                                reminder.status ==
                                    ReleaseReminderStatus.ARMED &&
                                    releaseReminderIdentityKeys(
                                        reminder
                                    ).any(
                                        targetKeys::contains
                                    )
                            }

                    if (matchingReminders.isNotEmpty()) {
                        /*
                         * Remove the actual persisted reminder record(s),
                         * regardless of which provider ID created them.
                         */
                        matchingReminders.forEach { reminder ->
                            releaseReminderDataStore
                                .remove(reminder.key)
                        }
                    } else {
                        /*
                         * Defensive fallback for legacy reminder storage or
                         * an identity we could not enrich.
                         */
                        releaseReminderDataStore.remove(
                            itemId,
                            itemType
                        )

                        if (
                            meta.id != itemId ||
                            !meta.apiType.equals(
                                itemType,
                                ignoreCase = true
                            )
                        ) {
                            releaseReminderDataStore.remove(
                                meta.id,
                                meta.apiType
                            )
                        }
                    }
                }
            }.onSuccess {
                showMessage(
                    context.getString(
                        if (enabled) R.string.detail_reminder_added
                        else R.string.detail_reminder_removed
                    )
                )
            }.onFailure { error ->
                _uiState.update { it.copy(isReleaseReminderSet = !enabled) }
                showMessage(error.message ?: "Failed to update reminder", isError = true)
            }
        }
    }

    private fun toggleLibrary() {
        val meta = _uiState.value.meta ?: return
        viewModelScope.launch {
            val input = meta.toLibraryEntryInput()
            val wasInWatchlist = _uiState.value.isInWatchlist
            runCatching {
                libraryRepository.toggleDefaultWithSignal(input)
                val message = if (wasInWatchlist) {
                    context.getString(R.string.detail_removed_from_library)
                } else {
                    context.getString(R.string.detail_added_to_library)
                }
                showMessage(message)
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: "Failed to update library",
                    isError = true
                )
            }
        }
    }

    private fun openListPicker() {
        if (_uiState.value.librarySourceMode != LibrarySourceMode.TRAKT) return
        val meta = _uiState.value.meta ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(pickerPending = true, pickerError = null) }
            runCatching {
                val snapshot = libraryRepository.getMembershipSnapshot(meta.toLibraryEntryInput())
                _uiState.update {
                    it.copy(
                        showListPicker = true,
                        pickerMembership = snapshot.listMembership,
                        pickerPending = false,
                        pickerError = null
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        pickerError = error.message ?: "Failed to load lists",
                        showListPicker = false
                    )
                }
                showMessage(error.message ?: "Failed to load lists", isError = true)
            }
        }
    }

    private fun togglePickerMembership(listKey: String) {
        val current = _uiState.value.pickerMembership[listKey] == true
        _uiState.update {
            it.copy(
                pickerMembership = it.pickerMembership.toMutableMap().apply {
                    this[listKey] = !current
                },
                pickerError = null
            )
        }
    }

    private fun savePickerMembership() {
        if (_uiState.value.pickerPending) return
        if (_uiState.value.librarySourceMode != LibrarySourceMode.TRAKT) return
        val meta = _uiState.value.meta ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(pickerPending = true, pickerError = null) }
            runCatching {
                libraryRepository.applyMembershipChanges(
                    item = meta.toLibraryEntryInput(),
                    changes = ListMembershipChanges(
                        desiredMembership = _uiState.value.pickerMembership
                    )
                )
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        showListPicker = false,
                        pickerError = null
                    )
                }
                showMessage(context.getString(R.string.detail_lists_updated))
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        pickerError = error.message ?: "Failed to update lists"
                    )
                }
                showMessage(error.message ?: "Failed to update lists", isError = true)
            }
        }
    }

    private fun dismissListPicker() {
        _uiState.update {
            it.copy(
                showListPicker = false,
                pickerPending = false,
                pickerError = null
            )
        }
    }

    private fun toggleMovieWatched() {
        val meta = _uiState.value.meta ?: return
        if (meta.apiType != "movie") return
        if (_uiState.value.isMovieWatchedPending) return

        viewModelScope.launch {
            _uiState.update { it.copy(isMovieWatchedPending = true) }
            runCatching {
                if (_uiState.value.isMovieWatched) {
                    watchProgressRepository.removeFromHistory(itemId, videoId = resolveFallbackVideoId())
                    showMessage(context.getString(R.string.detail_movie_marked_unwatched))
                } else {
                    watchProgressRepository.markAsCompleted(buildCompletedMovieProgress(meta))
                    showMessage(context.getString(R.string.detail_movie_marked_watched))
                    // Rate only through the selected connected Trakt or Simkl account.
                    if (trackingRatingCoordinator.isAvailable()) {
                        _uiState.update { it.copy(showWatchedRatingOverlay = true) }
                    }
                }
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: "Failed to update watched status",
                    isError = true
                )
            }
            _uiState.update { it.copy(isMovieWatchedPending = false) }
        }
    }

    private fun toggleSeriesWatched() {
        val meta = _uiState.value.meta ?: return
        if (_uiState.value.isSeriesWatchedPending) return

        viewModelScope.launch {
            val releasedEpisodes =
                meta.releasedRegularEpisodesForWatchedAction()

            if (releasedEpisodes.isEmpty()) {
                showMessage("No released regular episodes are available")
                return@launch
            }

            val state = _uiState.value
            val currentlyWatched = releasedEpisodes.filter { video ->
                val season = video.season ?: return@filter false
                val episode = video.episode ?: return@filter false
                val key = season to episode
                key in state.watchedEpisodes ||
                    state.episodeProgressMap[key]?.isCompleted() == true
            }
            val allReleasedWatched =
                currentlyWatched.size == releasedEpisodes.size
            val affectedEpisodes =
                if (allReleasedWatched) {
                    releasedEpisodes
                } else {
                    releasedEpisodes.filterNot { it in currentlyWatched }
                }
            val pendingKeys =
                affectedEpisodes.map(::episodePendingKey).toSet()
            val optimisticCoordinates =
                affectedEpisodes.mapNotNull { video ->
                    val season = video.season ?: return@mapNotNull null
                    val episode = video.episode ?: return@mapNotNull null
                    season to episode
                }.toSet()
            val targetWatched = !allReleasedWatched
            val previousOptimisticOverrides =
                optimisticCoordinates.associateWith { coordinate ->
                    optimisticWatchedEpisodeOverrides.value[coordinate]
                }

            /*
             * Match the existing single-episode toggle semantics. The Details
             * screen merges local + authoritative provider history, so a stale
             * provider snapshot can otherwise resurrect episodes immediately
             * after a successful bulk unwatch until the next refresh.
             */
            optimisticWatchedEpisodeOverrides.update { current ->
                current + optimisticCoordinates.associateWith { targetWatched }
            }

            _uiState.update {
                it.copy(
                    isSeriesWatchedPending = true,
                    episodeWatchedPendingKeys =
                        it.episodeWatchedPendingKeys + pendingKeys
                )
            }

            try {
                val progress = affectedEpisodes.map { video ->
                    meta.buildCompletedSeriesEpisodeProgress(
                        parentContentId = itemId,
                        video = video
                    )
                }

                if (allReleasedWatched) {
                    watchProgressRepository.removeFromHistoryBatch(progress)
                    showMessage(
                        context.getString(
                            R.string.detail_marked_episodes_unwatched,
                            progress.size
                        )
                    )
                } else {
                    watchProgressRepository.markAsCompletedBatch(progress)

                    runCatching {
                        watchProgressRepository.removeProgress(
                            itemId,
                            season = null,
                            episode = null
                        )
                    }.onFailure { error ->
                        Log.w(
                            TAG,
                            "Failed to remove stale playback after " +
                                "toggleSeriesWatched: ${error.message}"
                        )
                    }

                    showMessage(
                        context.getString(
                            R.string.detail_marked_episodes_watched,
                            progress.size
                        )
                    )
                }
            } catch (error: Throwable) {
                optimisticWatchedEpisodeOverrides.update { current ->
                    current.toMutableMap().apply {
                        previousOptimisticOverrides.forEach {
                                (coordinate, previousValue) ->
                            if (previousValue == null) {
                                remove(coordinate)
                            } else {
                                this[coordinate] = previousValue
                            }
                        }
                    }
                }
                if (error is CancellationException) throw error
                Log.w(
                    TAG,
                    "Failed to toggle whole-series watched state for " +
                        "$itemId: ${error.message}"
                )
                showMessage(
                    error.message ?: "Failed to update watched episodes",
                    isError = true
                )
            } finally {
                _uiState.update {
                    it.copy(
                        isSeriesWatchedPending = false,
                        episodeWatchedPendingKeys =
                            it.episodeWatchedPendingKeys - pendingKeys
                    )
                }
            }
        }
    }

    private fun toggleEpisodeWatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val season = video.season ?: return
        val episode = video.episode ?: return
        val pendingKey = episodePendingKey(video)
        if (_uiState.value.episodeWatchedPendingKeys.contains(pendingKey)) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKey)
            }

            val coordinates = season to episode
            val isWatched =
                _uiState.value.episodeProgressMap[coordinates]?.isCompleted() == true ||
                    _uiState.value.watchedEpisodes.contains(coordinates)
            val targetWatched = !isWatched

            // Apply after the local/authoritative union so a stale authoritative
            // snapshot cannot resurrect a just-unwatched episode.
            optimisticWatchedEpisodeOverrides.update { current ->
                current + (coordinates to targetWatched)
            }

            runCatching {
                if (isWatched) {
                    watchProgressRepository.removeFromHistory(
                        itemId,
                        videoId = resolveFallbackVideoId(),
                        season = season,
                        episode = episode
                    )
                    showMessage(context.getString(R.string.detail_episode_marked_unwatched))
                } else {
                    watchProgressRepository.markAsCompleted(
                        buildCompletedEpisodeProgress(meta, video)
                    )
                    showMessage(context.getString(R.string.detail_episode_marked_watched))
                }
            }.onFailure { error ->
                optimisticWatchedEpisodeOverrides.update { current ->
                    current - coordinates
                }
                showMessage(
                    message = error.message ?: "Failed to update episode watched status",
                    isError = true
                )
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKey)
            }
        }
    }

    fun isSeasonFullyWatched(season: Int): Boolean {
        val state = _uiState.value
        val meta = state.meta ?: return false
        val episodes = meta.videos.filter { it.season == season && it.episode != null }
        if (episodes.isEmpty()) return false
        return episodes.all { video ->
            val s = video.season ?: return@all false
            val e = video.episode ?: return@all false
            state.episodeProgressMap[s to e]?.isCompleted() == true
                || state.watchedEpisodes.contains(s to e)
        }
    }

    private fun markSeasonWatched(season: Int) {
        val meta = _uiState.value.meta ?: return

        viewModelScope.launch {
            /*
             * Take one state snapshot. Do not let provider emissions that occur
             * while the mutation is running change which episodes belong to
             * this user action.
             */
            val state = _uiState.value

            val episodes =
                meta.videos.filter { video ->
                    video.season == season &&
                        video.episode != null
                }

            val unwatched = episodes.filter { video ->
                val episode =
                    video.episode
                        ?: return@filter false

                val key = season to episode

                state.episodeProgressMap[key]
                    ?.isCompleted() != true &&
                    key !in state.watchedEpisodes
            }

            if (unwatched.isEmpty()) {
                showMessage(
                    context.getString(
                        R.string.detail_all_episodes_watched
                    )
                )
                return@launch
            }

            val pendingKeys =
                unwatched
                    .map(::episodePendingKey)
                    .toSet()

            val coordinates =
                unwatched
                    .mapNotNull { video ->
                        val s =
                            video.season
                                ?: return@mapNotNull null
                        val e =
                            video.episode
                                ?: return@mapNotNull null

                        s to e
                    }
                    .toSet()

            val previousOverrides =
                coordinates.associateWith { coordinate ->
                    optimisticWatchedEpisodeOverrides
                        .value[coordinate]
                }

            /*
             * Flip the entire season visually in one state update. The old
             * implementation waited for every episode write individually,
             * which is why the checkmarks visibly marched across the row.
             */
            optimisticWatchedEpisodeOverrides.update { current ->
                current +
                    coordinates.associateWith { true }
            }

            _uiState.update { current ->
                current.copy(
                    episodeWatchedPendingKeys =
                        current.episodeWatchedPendingKeys +
                            pendingKeys
                )
            }

            /*
             * Once the user confirms this history mutation it must finish even
             * if Details is popped from navigation and viewModelScope is
             * cancelled. The actual remote/local mutation is a single batch.
             */
            withContext(NonCancellable) {
                try {
                    val progress =
                        unwatched.map { video ->
                            meta.buildCompletedSeriesEpisodeProgress(
                                parentContentId = itemId,
                                video = video
                            )
                        }

                    watchProgressRepository
                        .markAsCompletedBatch(progress)

                    /*
                     * Preserve the old season-action cleanup so stale playback
                     * cannot compete with the new watched state in CW/Next Up.
                     */
                    runCatching {
                        watchProgressRepository.removeProgress(
                            itemId,
                            season = null,
                            episode = null
                        )
                    }.onFailure { error ->
                        Log.w(
                            TAG,
                            "Failed to remove stale playback after " +
                                "markSeasonWatched: ${error.message}"
                        )
                    }

                    showMessage(
                        context.getString(
                            R.string.detail_marked_episodes_watched,
                            progress.size
                        )
                    )
                } catch (error: Throwable) {
                    optimisticWatchedEpisodeOverrides.update {
                            current ->
                        current.toMutableMap().apply {
                            previousOverrides.forEach {
                                    (coordinate, oldValue) ->
                                if (oldValue == null) {
                                    remove(coordinate)
                                } else {
                                    this[coordinate] =
                                        oldValue
                                }
                            }
                        }
                    }

                    if (error is CancellationException) {
                        throw error
                    }

                    Log.w(
                        TAG,
                        "Failed to mark season $season watched: " +
                            error.message
                    )

                    showMessage(
                        error.message
                            ?: "Failed to mark season watched",
                        isError = true
                    )
                } finally {
                    _uiState.update { current ->
                        current.copy(
                            episodeWatchedPendingKeys =
                                current.episodeWatchedPendingKeys -
                                    pendingKeys
                        )
                    }
                }
            }
        }
    }

    private fun markSeasonUnwatched(season: Int) {
        val meta = _uiState.value.meta ?: return

        viewModelScope.launch {
            val state = _uiState.value

            val episodes =
                meta.videos.filter { video ->
                    video.season == season &&
                        video.episode != null
                }

            val watched = episodes.filter { video ->
                val episode =
                    video.episode
                        ?: return@filter false

                val key = season to episode

                state.episodeProgressMap[key]
                    ?.isCompleted() == true ||
                    key in state.watchedEpisodes
            }

            if (watched.isEmpty()) {
                showMessage(
                    context.getString(
                        R.string.detail_no_watched_episodes
                    )
                )
                return@launch
            }

            val pendingKeys =
                watched
                    .map(::episodePendingKey)
                    .toSet()

            val coordinates =
                watched
                    .mapNotNull { video ->
                        val s =
                            video.season
                                ?: return@mapNotNull null
                        val e =
                            video.episode
                                ?: return@mapNotNull null

                        s to e
                    }
                    .toSet()

            val previousOverrides =
                coordinates.associateWith { coordinate ->
                    optimisticWatchedEpisodeOverrides
                        .value[coordinate]
                }

            /*
             * Remove every visible watched state together rather than one
             * episode at a time.
             */
            optimisticWatchedEpisodeOverrides.update { current ->
                current +
                    coordinates.associateWith { false }
            }

            _uiState.update { current ->
                current.copy(
                    episodeWatchedPendingKeys =
                        current.episodeWatchedPendingKeys +
                            pendingKeys
                )
            }

            withContext(NonCancellable) {
                try {
                    val progress =
                        watched.map { video ->
                            meta.buildCompletedSeriesEpisodeProgress(
                                parentContentId = itemId,
                                video = video
                            )
                        }

                    watchProgressRepository
                        .removeFromHistoryBatch(progress)

                    showMessage(
                        context.getString(
                            R.string.detail_marked_episodes_unwatched,
                            progress.size
                        )
                    )
                } catch (error: Throwable) {
                    optimisticWatchedEpisodeOverrides.update {
                            current ->
                        current.toMutableMap().apply {
                            previousOverrides.forEach {
                                    (coordinate, oldValue) ->
                                if (oldValue == null) {
                                    remove(coordinate)
                                } else {
                                    this[coordinate] =
                                        oldValue
                                }
                            }
                        }
                    }

                    if (error is CancellationException) {
                        throw error
                    }

                    Log.w(
                        TAG,
                        "Failed to mark season $season unwatched: " +
                            error.message
                    )

                    showMessage(
                        error.message
                            ?: "Failed to mark season unwatched",
                        isError = true
                    )
                } finally {
                    _uiState.update { current ->
                        current.copy(
                            episodeWatchedPendingKeys =
                                current.episodeWatchedPendingKeys -
                                    pendingKeys
                        )
                    }
                }
            }
        }
    }

    private fun markPreviousEpisodesWatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val targetSeason = video.season ?: return
        val targetEpisode = video.episode ?: return

        viewModelScope.launch {
            val previous = meta.videos.filter { v ->
                v.season == targetSeason && v.episode != null && v.episode < targetEpisode
            }
            val unwatched = previous.filter { v ->
                val s = v.season!!
                val e = v.episode!!
                val isWatched = _uiState.value.episodeProgressMap[s to e]?.isCompleted() == true
                    || _uiState.value.watchedEpisodes.contains(s to e)
                !isWatched
            }
            if (unwatched.isEmpty()) {
                showMessage(context.getString(R.string.detail_all_previous_watched))
                return@launch
            }

            val pendingKeys = unwatched.map { episodePendingKey(it) }.toSet()
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKeys)
            }

            var marked = 0
            for (ep in unwatched) {
                val key = episodePendingKey(ep)
                runCatching {
                    watchProgressRepository.markAsCompleted(buildCompletedEpisodeProgress(meta, ep))
                    marked++
                }.onFailure { error ->
                    Log.w(TAG, "Failed to mark S${ep.season}E${ep.episode} as watched: ${error.message}")
                }
                _uiState.update {
                    it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - key)
                }
            }

            showMessage(context.getString(R.string.detail_marked_previous_watched, marked))
        }
    }

    private fun resolveFallbackVideoId(): String? {
        val meta = _uiState.value.meta ?: return null
        return meta.imdbId?.takeIf { it != itemId && it.isNotBlank() }
    }

    private fun buildCompletedMovieProgress(meta: Meta): WatchProgress {
        return WatchProgress(
            contentId = itemId,
            contentType = meta.apiType,
            name = meta.name,
            poster = meta.poster,
            backdrop = meta.backdropUrl,
            logo = meta.logo,
            videoId = meta.id,
            season = null,
            episode = null,
            episodeTitle = null,
            position = 1L,
            duration = 1L,
            lastWatched = System.currentTimeMillis(),
            progressPercent = 100f
        )
    }

    private fun buildCompletedEpisodeProgress(meta: Meta, video: Video): WatchProgress {
        val runtimeMs = video.runtime?.toLong()?.times(60_000L) ?: 1L
        return WatchProgress(
            contentId = itemId,
            contentType = meta.apiType,
            name = meta.name,
            poster = meta.poster,
            backdrop = video.thumbnail ?: meta.backdropUrl,
            logo = meta.logo,
            videoId = video.id,
            season = video.season,
            episode = video.episode,
            episodeTitle = video.title,
            position = runtimeMs,
            duration = runtimeMs,
            lastWatched = System.currentTimeMillis(),
            progressPercent = 100f
        )
    }

    private fun episodePendingKey(video: Video): String {
        return "${video.id}:${video.season ?: -1}:${video.episode ?: -1}"
    }

    private fun showMessage(message: String, isError: Boolean = false) {
        _uiState.update { state ->
            if (state.userMessage == message && state.userMessageIsError == isError) {
                state
            } else {
                state.copy(
                    userMessage = message,
                    userMessageIsError = isError
                )
            }
        }
    }

    private fun clearMessage() {
        _uiState.update { state ->
            if (state.userMessage == null && !state.userMessageIsError) {
                state
            } else {
                state.copy(userMessage = null, userMessageIsError = false)
            }
        }
    }

    private fun extractImdbId(rawId: String?): String? {
        if (rawId.isNullOrBlank()) return null
        val normalized = rawId.trim()
        return if (normalized.startsWith("tt", ignoreCase = true)) {
            normalized.substringBefore(':')
        } else {
            null
        }
    }

    private fun Meta.toLibraryEntryInput(): LibraryEntryInput {
        val year = Regex("(\\d{4})").find(releaseInfo ?: "")
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        val parsedIds = parseContentIds(id)
        return LibraryEntryInput(
            itemId = id,
            itemType = apiType,
            title = name,
            year = year,
            traktId = parsedIds.trakt,
            imdbId = parsedIds.imdb ?: this.imdbId,
            tmdbId = parsedIds.tmdb ?: _uiState.value.resolvedTmdbId,
            poster = poster,
            posterShape = posterShape,
            background = background,
            logo = logo,
            description = description,
            releaseInfo = releaseInfo,
            imdbRating = imdbRating,
            genres = genres,
            addonBaseUrl = preferredAddonBaseUrl
        )
    }

    fun getNextEpisodeInfo(): String? {
        val nextToWatch = _uiState.value.nextToWatch
        return nextToWatch?.displayText
    }

    // --- Trailer ---

    private fun fetchTrailerUrl() {
        val meta = _uiState.value.meta ?: return

        trailerFetchJob?.cancel()
        trailerFetchJob = viewModelScope.launch {
            _uiState.update { state ->
                if (state.isTrailerLoading) state else state.copy(isTrailerLoading = true)
            }

            val year = meta.releaseInfo?.let { info ->
                if (info.isBlank()) null
                else Regex("""\b(19|20)\d{2}\b""").find(info)?.value
            }

            val tmdbId = try {
                tmdbService.ensureTmdbId(meta.id, meta.apiType)
            } catch (_: Exception) {
                null
            }

            val source = trailerService.getTrailerPlaybackSource(
                title = meta.name,
                year = year,
                tmdbId = tmdbId,
                type = meta.apiType,
                network = meta.networks.firstOrNull()?.name
            ) ?: meta.trailerYtIds.firstOrNull()?.let { ytId ->
                trailerService.getTrailerPlaybackSourceFromYouTubeUrl(
                    youtubeUrl = "https://www.youtube.com/watch?v=$ytId",
                    title = meta.name,
                    year = year
                )
            }
            val url = source?.videoUrl
            val audioUrl = source?.audioUrl

            _uiState.update { state ->
                if (state.trailerUrl == url &&
                    state.trailerAudioUrl == audioUrl &&
                    !state.isTrailerLoading
                ) {
                    state
                } else {
                    state.copy(
                        trailerUrl = url,
                        trailerAudioUrl = audioUrl,
                        isTrailerLoading = false
                    )
                }
            }

            if (url != null && isPlayButtonFocused) {
                startIdleTimer()
            }
        }
    }

    private fun startIdleTimer() {
        idleTimerJob?.cancel()

        val state = _uiState.value
        if (state.trailerUrl == null || state.isTrailerPlaying) return
        if (!trailerAutoplayEnabled) return
        if (trailerHasPlayed) return
        if (!isPlayButtonFocused) return

        idleTimerJob = viewModelScope.launch {
            delay(trailerDelayMs)
            setTrailerPlaybackState(
                isPlaying = true,
                showControls = false,
                hideLogo = false
            )
        }
    }

    private fun handlePlayButtonFocused() {
        if (isPlayButtonFocused) return
        isPlayButtonFocused = true
        startIdleTimer()
    }

    private fun handleUserInteraction() {
        val state = _uiState.value
        val shouldStopAutoTrailer = state.isTrailerPlaying && !state.showTrailerControls
        val hasActiveIdleTimer = idleTimerJob?.isActive == true
        if (!isPlayButtonFocused && !hasActiveIdleTimer && !shouldStopAutoTrailer) {
            return
        }

        idleTimerJob?.cancel()
        isPlayButtonFocused = false

        if (shouldStopAutoTrailer) {
            trailerHasPlayed = true
            setTrailerPlaybackState(
                isPlaying = false,
                showControls = false,
                hideLogo = false
            )
        }
    }

    private fun handleTrailerButtonClick() {
        val state = _uiState.value
        if (state.trailerUrl.isNullOrBlank()) return
        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        setTrailerPlaybackState(
            isPlaying = true,
            showControls = true,
            hideLogo = true
        )
    }

    private fun handleTrailerEnded() {
        trailerHasPlayed = true
        isPlayButtonFocused = false
        setTrailerPlaybackState(
            isPlaying = false,
            showControls = false,
            hideLogo = false
        )
    }

    private fun handleSharedTrailerSelected(trailer: MetaTrailer) {
        val ytId = trailer.ytId?.trim().orEmpty()
        if (ytId.isBlank()) {
            _uiState.update { state ->
                state.copy(
                    isSharedTrailerOverlayVisible = true,
                    isSharedTrailerLoading = false,
                    sharedTrailerUrl = null,
                    sharedTrailerAudioUrl = null,
                    sharedTrailerErrorMessage = context.getString(R.string.detail_trailer_error),
                    selectedSharedTrailer = trailer
                )
            }
            return
        }

        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        if (_uiState.value.isTrailerPlaying) {
            setTrailerPlaybackState(
                isPlaying = false,
                showControls = false,
                hideLogo = false
            )
        }

        _uiState.update { state ->
            state.copy(
                isSharedTrailerOverlayVisible = true,
                isSharedTrailerLoading = true,
                sharedTrailerUrl = null,
                sharedTrailerAudioUrl = null,
                sharedTrailerErrorMessage = null,
                selectedSharedTrailer = trailer
            )
        }

        viewModelScope.launch {
            val meta = _uiState.value.meta
            val year = meta?.releaseInfo?.let { info ->
                if (info.isBlank()) null else Regex("""\b(19|20)\d{2}\b""").find(info)?.value
            }
            val source = trailerService.getTrailerPlaybackSourceFromYouTubeUrl(
                youtubeUrl = "https://www.youtube.com/watch?v=$ytId",
                title = meta?.name,
                year = year
            )

            _uiState.update { state ->
                if (state.selectedSharedTrailer?.ytId != trailer.ytId) {
                    state
                } else {
                    state.copy(
                        isSharedTrailerOverlayVisible = true,
                        isSharedTrailerLoading = false,
                        sharedTrailerUrl = source?.videoUrl,
                        sharedTrailerAudioUrl = source?.audioUrl,
                        sharedTrailerErrorMessage = if (source == null) {
                            context.getString(R.string.detail_trailer_error)
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    private fun retrySharedTrailer() {
        _uiState.value.selectedSharedTrailer?.let(::handleSharedTrailerSelected)
    }

    private fun dismissSharedTrailerOverlay() {
        _uiState.update { state ->
            state.copy(
                isSharedTrailerOverlayVisible = false,
                isSharedTrailerLoading = false,
                sharedTrailerUrl = null,
                sharedTrailerAudioUrl = null,
                sharedTrailerErrorMessage = null
            )
        }
    }

    private fun mergeTrailers(existing: List<MetaTrailer>, incoming: List<MetaTrailer>): List<MetaTrailer> {
        if (existing.isEmpty()) return incoming.distinctBy { it.ytId ?: it.name ?: it.type ?: "" }
        if (incoming.isEmpty()) return existing

        val merged = LinkedHashMap<String, MetaTrailer>()

        fun keyOf(trailer: MetaTrailer): String {
            val yt = trailer.ytId?.trim().orEmpty()
            if (yt.isNotBlank()) return "yt:$yt"
            val fallback = listOf(trailer.name, trailer.type, trailer.lang)
                .joinToString("|") { it?.trim()?.lowercase().orEmpty() }
            return "meta:$fallback"
        }

        existing.forEach { trailer -> merged.putIfAbsent(keyOf(trailer), trailer) }
        incoming.forEach { trailer -> merged.putIfAbsent(keyOf(trailer), trailer) }
        return merged.values.toList()
    }

    override fun onCleared() {
        super.onCleared()
        idleTimerJob?.cancel()
        trailerFetchJob?.cancel()
        nextToWatchJob?.cancel()
    }
}

internal fun isUnresolvedTmdbCatalogLookup(
    itemId: String,
    metaLookupId: String
): Boolean {
    val rawId = itemId.trim()
    return rawId.startsWith("tmdb:", ignoreCase = true) &&
        metaLookupId.trim().equals(rawId, ignoreCase = true)
}
