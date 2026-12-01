package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.rewatch.RewatchEpisode
import com.nuvio.tv.domain.rewatch.RewatchDetailsPlaybackOrigin
import com.nuvio.tv.domain.rewatch.RewatchManualDetailsSelection

import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.clip
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryListTab
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaCastMember
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.MetaTrailer
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.TraktCommentReview
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.MetaDetailsSkeleton
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.WatchedRatingOverlay
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.ui.util.isCaughtUpForWatchedAction
import com.nuvio.tv.ui.theme.NuvioColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.rememberCoroutineScope

private enum class RestoreTarget {
    HERO,
    EPISODE,
    CAST_MEMBER,
    MORE_LIKE_THIS,
    TRAILER,
    COLLECTION
}

private enum class PeopleSectionTab {
    CAST,
    RATINGS,
    MORE_LIKE_THIS,
    TRAILER,
    COLLECTION
}

private data class PeopleTabItem(
    val tab: PeopleSectionTab,
    val label: String,
    val focusRequester: FocusRequester
)

private data class DetailReturnEpisodeFocusRequest(
    val season: Int?,
    val episode: Int?
)

private fun resolveDetailReturnEpisodeFocusTarget(
    meta: Meta,
    request: DetailReturnEpisodeFocusRequest?,
    episodeProgressMap: Map<Pair<Int, Int>, WatchProgress>,
    watchedEpisodes: Set<Pair<Int, Int>>
): Video? {
    val requestedSeason = request?.season ?: return null
    val requestedEpisode = request.episode ?: return null

    val orderedEpisodes = meta.videos
        .filter { it.season != null && it.episode != null }
        .sortedWith(compareBy({ it.season }, { it.episode }))
    if (orderedEpisodes.isEmpty()) return null

    val matchedIndex = orderedEpisodes.indexOfFirst {
        it.season == requestedSeason && it.episode == requestedEpisode
    }
    if (matchedIndex < 0) return null

    return orderedEpisodes[matchedIndex]
}

internal fun detailsBackdropImageRequest(
    context: android.content.Context,
    url: String?,
    widthPx: Int,
    heightPx: Int
): ImageRequest = ImageRequest.Builder(context)
    .data(url)
    .size(widthPx, heightPx)
    .scale(coil.size.Scale.FILL)
    .crossfade(false)
    .build()

private const val USER_INTERACTION_DISPATCH_DEBOUNCE_MS = 120L

private fun applyDither(bmp: android.graphics.Bitmap) {
    val pixels = IntArray(bmp.width * bmp.height)
    bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    val rng = java.util.Random(0)
    for (i in pixels.indices) {
        val p = pixels[i]
        val a = (p ushr 24) and 0xFF
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        val noise = rng.nextInt(3) - 1
        pixels[i] = ((a shl 24) or
            ((r + noise).coerceIn(0, 255) shl 16) or
            ((g + noise).coerceIn(0, 255) shl 8) or
            (b + noise).coerceIn(0, 255))
    }
    bmp.setPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MetaDetailsScreen(
    viewModel: MetaDetailsViewModel = hiltViewModel(),
    modifier: Modifier = Modifier,
    returnFocusSeason: Int? = null,
    returnFocusEpisode: Int? = null,
    onBackPress: () -> Unit,
    onReturnFocusRestored: () -> Unit = {},
    onRetryComments: () -> Unit = {},
    onLoadMoreComments: () -> Unit = {},
    onCommentClick: (TraktCommentReview) -> Unit = {},
    onShowPreviousComment: () -> Unit = {},
    onShowNextComment: () -> Unit = {},
    onDismissCommentOverlay: () -> Unit = {},
    commentOverlayDirection: Int = 0,
    onNavigateToCastDetail: (personId: Int, personName: String, preferCrew: Boolean) -> Unit = { _, _, _ -> },
    onNavigateToDetail: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit = { _, _, _ -> },
    onPlayClick: (
        videoId: String,
        contentType: String,
        contentId: String,
        title: String,
        poster: String?,
        backdrop: String?,
        logo: String?,
        season: Int?,
        episode: Int?,
        episodeName: String?,
        genres: String?,
        year: String?,
        runtime: Int?
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onPlayManuallyClick: (
        videoId: String,
        contentType: String,
        contentId: String,
        title: String,
        poster: String?,
        backdrop: String?,
        logo: String?,
        season: Int?,
        episode: Int?,
        episodeName: String?,
        genres: String?,
        year: String?,
        runtime: Int?
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val effectiveAutoplayEnabled by viewModel.effectiveAutoplayEnabled.collectAsStateWithLifecycle(
        initialValue = false
    )

    val fallbackTitleLogoLarge by
        viewModel.fallbackTitleLogoLarge.collectAsStateWithLifecycle(
            initialValue = true
        )
    var restorePlayFocusAfterTrailerBackToken by rememberSaveable { mutableIntStateOf(0) }
    var restoreSharedTrailerFocusToken by rememberSaveable { mutableIntStateOf(0) }

    BackHandler {
        if (uiState.isSharedTrailerOverlayVisible) {
            restoreSharedTrailerFocusToken += 1
            viewModel.onEvent(MetaDetailsEvent.OnDismissSharedTrailer)
        } else if (uiState.isTrailerPlaying) {
            restorePlayFocusAfterTrailerBackToken += 1
            viewModel.onEvent(MetaDetailsEvent.OnTrailerEnded)
        } else {
            onBackPress()
        }
    }

    val currentIsTrailerPlaying by rememberUpdatedState(uiState.isTrailerPlaying)
    val currentShowTrailerControls by rememberUpdatedState(uiState.showTrailerControls)
    var trailerSeekOverlayVisible by remember { mutableStateOf(false) }
    val trailerSeekOverlayState = remember { TrailerSeekOverlayState() }
    var trailerSeekToken by remember { mutableIntStateOf(0) }
    var trailerSeekDeltaMs by remember { mutableLongStateOf(0L) }
    var lastUserInteractionDispatchMs by remember { mutableLongStateOf(0L) }
    val onTrailerProgressChanged = remember(trailerSeekOverlayState) {
        { position: Long, duration: Long ->
            trailerSeekOverlayState.positionMs = position
            trailerSeekOverlayState.durationMs = duration
        }
    }

    val watchedRatingHazeState =
        remember { HazeState() }

    val watchedRatingBlurEnabled =
        Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.S

    LaunchedEffect(uiState.userMessage) {
        if (uiState.userMessage != null) {
            delay(2500)
            viewModel.onEvent(MetaDetailsEvent.OnClearMessage)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(NuvioColors.Background)
            .then(
                if (
                    watchedRatingBlurEnabled &&
                    uiState.showWatchedRatingOverlay
                ) {
                    Modifier.haze(
                        watchedRatingHazeState
                    )
                } else {
                    Modifier
                }
            )
            .onPreviewKeyEvent { keyEvent ->
                if (currentIsTrailerPlaying) {
                    if (currentShowTrailerControls) {
                        if (keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                            return@onPreviewKeyEvent false
                        }
                        when (keyEvent.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                trailerSeekOverlayVisible = true
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                trailerSeekOverlayVisible = true
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                trailerSeekOverlayVisible = false
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                val repeatCount = keyEvent.nativeKeyEvent.repeatCount
                                val delta = when {
                                    repeatCount >= 12 -> -12_000L
                                    repeatCount >= 6 -> -8_000L
                                    repeatCount >= 2 -> -5_000L
                                    else -> -3_000L
                                }
                                trailerSeekDeltaMs = delta
                                trailerSeekToken += 1
                                trailerSeekOverlayVisible = true
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                val repeatCount = keyEvent.nativeKeyEvent.repeatCount
                                val delta = when {
                                    repeatCount >= 12 -> 12_000L
                                    repeatCount >= 6 -> 8_000L
                                    repeatCount >= 2 -> 5_000L
                                    else -> 3_000L
                                }
                                trailerSeekDeltaMs = delta
                                trailerSeekToken += 1
                                trailerSeekOverlayVisible = true
                                true
                            }
                            else -> false
                        }
                    }
                    // During auto trailer preview, consume all keys except back/ESC so content doesn't scroll.
                    val keyCode = keyEvent.nativeKeyEvent.keyCode
                    return@onPreviewKeyEvent keyCode != KeyEvent.KEYCODE_BACK &&
                            keyCode != KeyEvent.KEYCODE_ESCAPE
                }
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    val nativeEvent = keyEvent.nativeKeyEvent
                    val shouldDispatch =
                        nativeEvent.repeatCount == 0 &&
                            (nativeEvent.eventTime - lastUserInteractionDispatchMs) >=
                            USER_INTERACTION_DISPATCH_DEBOUNCE_MS
                    if (shouldDispatch) {
                        lastUserInteractionDispatchMs = nativeEvent.eventTime
                        viewModel.onEvent(MetaDetailsEvent.OnUserInteraction)
                    }
                }
                false
            }
    ) {
        when {
            uiState.isLoading -> {
                MetaDetailsSkeleton()
            }
            uiState.error != null -> {
                ErrorState(
                    message = uiState.error ?: stringResource(R.string.error_generic),
                    onRetry = { viewModel.onEvent(MetaDetailsEvent.OnRetry) }
                )
            }
            uiState.meta != null -> {
                val meta = uiState.meta!!
                val genresString = remember(meta.genres) {
                    meta.genres.takeIf { it.isNotEmpty() }?.joinToString(" • ")
                }
                val yearString = remember(meta.releaseInfo) {
                    meta.releaseInfo?.split("-")?.firstOrNull() ?: meta.releaseInfo
                }

                MetaDetailsContent(
                    meta = meta,
                    fallbackTitleLogoLarge = fallbackTitleLogoLarge,
                    detailReturnEpisodeFocusRequest = DetailReturnEpisodeFocusRequest(
                        season = returnFocusSeason,
                        episode = returnFocusEpisode
                    ),
                    seasons = uiState.seasons,
                    selectedSeason = uiState.selectedSeason,
                    episodesForSeason = uiState.episodesForSeason,
                    isInLibrary = uiState.isInLibrary,
                    librarySourceMode = uiState.librarySourceMode,
                    nextToWatch = uiState.nextToWatch,
                    episodeProgressMap = uiState.episodeProgressMap,
                    watchedEpisodes = uiState.watchedEpisodes,
                    episodeWatchedPendingKeys = uiState.episodeWatchedPendingKeys,
                    blurUnwatchedEpisodes = uiState.blurUnwatchedEpisodes,
                    isMovieWatched = uiState.isMovieWatched,
                    isMovieWatchedPending = uiState.isMovieWatchedPending,
                    isSeriesWatchedPending = uiState.isSeriesWatchedPending,
                    isReleaseReminderSet = uiState.isReleaseReminderSet,
                    moreLikeThis = uiState.moreLikeThis,
                    collection = uiState.collection,
                    collectionName = uiState.collectionName,
                    episodeImdbRatings = uiState.episodeImdbRatings,
                    isEpisodeRatingsLoading = uiState.isEpisodeRatingsLoading,
                    episodeRatingsError = uiState.episodeRatingsError,
                    mdbListEnabled = uiState.mdbListEnabled,
                    mdbListRatings = uiState.mdbListRatings,
                    showMdbListImdb = uiState.showMdbListImdb,
                    comments = uiState.comments,
                    commentsCurrentPage = uiState.commentsCurrentPage,
                    commentsPageCount = uiState.commentsPageCount,
                    isCommentsLoading = uiState.isCommentsLoading,
                    isCommentsLoadingMore = uiState.isCommentsLoadingMore,
                    commentsError = uiState.commentsError,
                    shouldShowCommentsSection = uiState.shouldShowCommentsSection,
                    selectedComment = uiState.selectedComment,
                    onSeasonSelected = { viewModel.onEvent(MetaDetailsEvent.OnSeasonSelected(it)) },
                    onEpisodeClick = { video, origin ->
                        val season = video.season
                        val episode = video.episode
                        val selected = if (season != null && season > 0 &&
                            episode != null && episode > 0) {
                            RewatchEpisode(season, episode)
                        } else null
                        RewatchManualDetailsSelection.onPlaybackRequested(
                            viewModel.activeRewatchProfileId, meta.id, selected,
                            origin, System.currentTimeMillis()
                        )
                        onPlayClick(
                            video.id,
                            meta.apiType,
                            meta.id,
                            meta.name,
                            video.thumbnail ?: meta.poster,
                            meta.backdropUrl,
                            meta.logo,
                            video.season,
                            video.episode,
                            video.title,
                            null,
                            null,
                            video.runtime
                        )
                    },
                    onEpisodeManualPlayClick = { video, origin ->
                        val season = video.season
                        val episode = video.episode
                        val selected = if (season != null && season > 0 &&
                            episode != null && episode > 0) {
                            RewatchEpisode(season, episode)
                        } else null
                        RewatchManualDetailsSelection.onPlaybackRequested(
                            viewModel.activeRewatchProfileId, meta.id, selected,
                            origin, System.currentTimeMillis()
                        )
                        onPlayManuallyClick(
                            video.id,
                            meta.apiType,
                            meta.id,
                            meta.name,
                            video.thumbnail ?: meta.poster,
                            meta.backdropUrl,
                            meta.logo,
                            video.season,
                            video.episode,
                            video.title,
                            null,
                            null,
                            video.runtime
                        )
                    },
                    onPlayClick = { videoId ->
                        RewatchManualDetailsSelection.onPlaybackRequested(
                            viewModel.activeRewatchProfileId, meta.id, null,
                            RewatchDetailsPlaybackOrigin.HERO_BUTTON, System.currentTimeMillis()
                        )
                        onPlayClick(
                            videoId,
                            meta.apiType,
                            meta.id,
                            meta.name,
                            meta.poster,
                            meta.backdropUrl,
                            meta.logo,
                            null,
                            null,
                            null,
                            genresString,
                            yearString,
                            null
                        )
                    },
                    onPlayManuallyClick = { videoId ->
                        RewatchManualDetailsSelection.onPlaybackRequested(
                            viewModel.activeRewatchProfileId, meta.id, null,
                            RewatchDetailsPlaybackOrigin.HERO_BUTTON, System.currentTimeMillis()
                        )
                        onPlayManuallyClick(
                            videoId,
                            meta.apiType,
                            meta.id,
                            meta.name,
                            meta.poster,
                            meta.backdropUrl,
                            meta.logo,
                            null,
                            null,
                            null,
                            genresString,
                            yearString,
                            null
                        )
                    },
                    showManualPlayOption = effectiveAutoplayEnabled,
                    onPlayButtonFocused = { viewModel.onEvent(MetaDetailsEvent.OnPlayButtonFocused) },
                    onToggleLibrary = { viewModel.onEvent(MetaDetailsEvent.OnToggleLibrary) },
                    onToggleReleaseReminder = { viewModel.onEvent(MetaDetailsEvent.OnToggleReleaseReminder) },
                    onLibraryLongPress = { viewModel.onEvent(MetaDetailsEvent.OnLibraryLongPress) },
                    onToggleMovieWatched = { viewModel.onEvent(MetaDetailsEvent.OnToggleMovieWatched) },
                    onToggleSeriesWatched = { viewModel.onEvent(MetaDetailsEvent.OnToggleSeriesWatched) },
                    onToggleEpisodeWatched = { video ->
                        viewModel.onEvent(MetaDetailsEvent.OnToggleEpisodeWatched(video))
                    },
                    onMarkSeasonWatched = { season ->
                        viewModel.onEvent(MetaDetailsEvent.OnMarkSeasonWatched(season))
                    },
                    onMarkSeasonUnwatched = { season ->
                        viewModel.onEvent(MetaDetailsEvent.OnMarkSeasonUnwatched(season))
                    },
                    onMarkPreviousEpisodesWatched = { video ->
                        viewModel.onEvent(MetaDetailsEvent.OnMarkPreviousEpisodesWatched(video))
                    },
                    isSeasonFullyWatched = { season ->
                        viewModel.isSeasonFullyWatched(season)
                    },
                    trailerUrl = uiState.trailerUrl,
                    trailerAudioUrl = uiState.trailerAudioUrl,
                    isTrailerPlaying = uiState.isTrailerPlaying,
                    showTrailerControls = uiState.showTrailerControls,
                    hideLogoDuringTrailer = uiState.hideLogoDuringTrailer,
                    trailerButtonEnabled = uiState.trailerButtonEnabled,
                    isSharedTrailerOverlayVisible = uiState.isSharedTrailerOverlayVisible,
                    isSharedTrailerLoading = uiState.isSharedTrailerLoading,
                    sharedTrailerUrl = uiState.sharedTrailerUrl,
                    sharedTrailerAudioUrl = uiState.sharedTrailerAudioUrl,
                    sharedTrailerErrorMessage = uiState.sharedTrailerErrorMessage,
                    selectedSharedTrailer = uiState.selectedSharedTrailer,
                    trailerSeekToken = trailerSeekToken,
                    trailerSeekDeltaMs = trailerSeekDeltaMs,
                    onTrailerControlKey = { keyCode, action, repeatCount ->
                        if (!uiState.showTrailerControls || !uiState.isTrailerPlaying) {
                            false
                        } else if (action != KeyEvent.ACTION_DOWN) {
                            false
                        } else {
                            val seekStepMs = when {
                                repeatCount >= 12 -> 12_000L
                                repeatCount >= 6 -> 8_000L
                                repeatCount >= 2 -> 5_000L
                                else -> 3_000L
                            }
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_CENTER,
                                KeyEvent.KEYCODE_ENTER,
                                KeyEvent.KEYCODE_NUMPAD_ENTER,
                                KeyEvent.KEYCODE_DPAD_UP -> {
                                    trailerSeekOverlayVisible = true
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_DOWN -> {
                                    trailerSeekOverlayVisible = false
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    trailerSeekDeltaMs = -seekStepMs
                                    trailerSeekToken += 1
                                    trailerSeekOverlayVisible = true
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    trailerSeekDeltaMs = seekStepMs
                                    trailerSeekToken += 1
                                    trailerSeekOverlayVisible = true
                                    true
                                }
                                else -> false
                            }
                        }
                    },
                    onTrailerProgressChanged = onTrailerProgressChanged,
                    onTrailerEnded = { viewModel.onEvent(MetaDetailsEvent.OnTrailerEnded) },
                    onTrailerButtonClick = { viewModel.onEvent(MetaDetailsEvent.OnTrailerButtonClick) },
                    onSharedTrailerSelected = { viewModel.onEvent(MetaDetailsEvent.OnSharedTrailerSelected(it)) },
                    onDismissSharedTrailer = { viewModel.onEvent(MetaDetailsEvent.OnDismissSharedTrailer) },
                    onRetrySharedTrailer = { viewModel.onEvent(MetaDetailsEvent.OnRetrySharedTrailer) },
                    restorePlayFocusAfterTrailerBackToken = restorePlayFocusAfterTrailerBackToken,
                    restoreSharedTrailerFocusToken = restoreSharedTrailerFocusToken,
                    onSharedTrailerFocusRestored = { restoreSharedTrailerFocusToken = 0 },
                    onRetryComments = { viewModel.onEvent(MetaDetailsEvent.OnRetryComments) },
                    onLoadMoreComments = { viewModel.onEvent(MetaDetailsEvent.OnLoadMoreComments) },
                    onCommentClick = { viewModel.onEvent(MetaDetailsEvent.OnCommentSelected(it)) },
                    onShowPreviousComment = { viewModel.onEvent(MetaDetailsEvent.OnAdvanceCommentOverlay(direction = -1)) },
                    onShowNextComment = { viewModel.onEvent(MetaDetailsEvent.OnAdvanceCommentOverlay(direction = 1)) },
                    onDismissCommentOverlay = { viewModel.onEvent(MetaDetailsEvent.OnDismissCommentOverlay) },
                    commentOverlayDirection = uiState.comments.indexOfFirst { it.id == uiState.selectedComment?.id },
                    onNavigateToCastDetail = onNavigateToCastDetail,
                    onNavigateToDetail = onNavigateToDetail,
                    onReturnFocusRestored = onReturnFocusRestored
                )
            }
        }

        if (uiState.showListPicker) {
            LibraryListPickerDialog(
                title = uiState.meta?.name ?: stringResource(R.string.detail_lists_fallback),
                tabs = uiState.libraryListTabs,
                membership = uiState.pickerMembership,
                isPending = uiState.pickerPending,
                error = uiState.pickerError,
                onToggle = { key ->
                    viewModel.onEvent(MetaDetailsEvent.OnPickerMembershipToggled(key))
                },
                onSave = { viewModel.onEvent(MetaDetailsEvent.OnPickerSave) },
                onDismiss = { viewModel.onEvent(MetaDetailsEvent.OnPickerDismiss) }
            )
        }

        val message = uiState.userMessage
        if (!message.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
                    .background(
                        color = if (uiState.userMessageIsError) {
                            Color(0xFF5A1C1C)
                        } else {
                            NuvioColors.BackgroundElevated
                        },
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioColors.TextPrimary
                )
            }
        }

        TrailerSeekOverlayHost(
            visible = uiState.isTrailerPlaying && uiState.showTrailerControls && trailerSeekOverlayVisible,
            overlayState = trailerSeekOverlayState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    WatchedRatingOverlay(
        visible = uiState.showWatchedRatingOverlay,
        hazeState = watchedRatingHazeState,
        blurEnabled = watchedRatingBlurEnabled,
        onRate = {
            rating ->
            viewModel.submitWatchedRating(
                rating
            )
        },
        onDismiss = {
            viewModel.dismissWatchedRating()
        }
    )

    LaunchedEffect(trailerSeekOverlayVisible, uiState.isTrailerPlaying, uiState.showTrailerControls, trailerSeekToken) {
        if (trailerSeekOverlayVisible && uiState.isTrailerPlaying && uiState.showTrailerControls) {
            delay(3000)
            trailerSeekOverlayVisible = false
        }
    }

    LaunchedEffect(uiState.isTrailerPlaying, uiState.showTrailerControls) {
        if (!uiState.isTrailerPlaying || !uiState.showTrailerControls) {
            trailerSeekOverlayVisible = false
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MetaDetailsContent(
    meta: Meta,
    fallbackTitleLogoLarge: Boolean,
    detailReturnEpisodeFocusRequest: DetailReturnEpisodeFocusRequest? = null,
    seasons: List<Int>,
    selectedSeason: Int,
    episodesForSeason: List<Video>,
    isInLibrary: Boolean,
    librarySourceMode: LibrarySourceMode,
    nextToWatch: NextToWatch?,
    episodeProgressMap: Map<Pair<Int, Int>, WatchProgress>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    episodeWatchedPendingKeys: Set<String>,
    blurUnwatchedEpisodes: Boolean,
    isMovieWatched: Boolean,
    isMovieWatchedPending: Boolean,
    isSeriesWatchedPending: Boolean,
    isReleaseReminderSet: Boolean,
    moreLikeThis: List<MetaPreview>,
    collection: List<MetaPreview>,
    collectionName: String?,
    episodeImdbRatings: Map<Pair<Int, Int>, Double>,
    isEpisodeRatingsLoading: Boolean,
    episodeRatingsError: String?,
    mdbListEnabled: Boolean,
    mdbListRatings: MDBListRatings?,
    showMdbListImdb: Boolean,
    comments: List<TraktCommentReview> = emptyList(),
    commentsCurrentPage: Int = 0,
    commentsPageCount: Int = 0,
    isCommentsLoading: Boolean = false,
    isCommentsLoadingMore: Boolean = false,
    commentsError: String? = null,
    shouldShowCommentsSection: Boolean = false,
    selectedComment: TraktCommentReview? = null,
    onSeasonSelected: (Int) -> Unit,
    onEpisodeClick: (Video, RewatchDetailsPlaybackOrigin) -> Unit,
    onEpisodeManualPlayClick: (Video, RewatchDetailsPlaybackOrigin) -> Unit,
    onPlayClick: (String) -> Unit,
    onPlayManuallyClick: (String) -> Unit,
    showManualPlayOption: Boolean,
    onPlayButtonFocused: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleReleaseReminder: () -> Unit,
    onLibraryLongPress: () -> Unit,
    onToggleMovieWatched: () -> Unit,
    onToggleSeriesWatched: () -> Unit,
    onToggleEpisodeWatched: (Video) -> Unit,
    onMarkSeasonWatched: (Int) -> Unit,
    onMarkSeasonUnwatched: (Int) -> Unit,
    onMarkPreviousEpisodesWatched: (Video) -> Unit,
    isSeasonFullyWatched: (Int) -> Boolean,
    trailerUrl: String?,
    trailerAudioUrl: String?,
    isTrailerPlaying: Boolean,
    showTrailerControls: Boolean,
    hideLogoDuringTrailer: Boolean,
    trailerButtonEnabled: Boolean,
    isSharedTrailerOverlayVisible: Boolean,
    isSharedTrailerLoading: Boolean,
    sharedTrailerUrl: String?,
    sharedTrailerAudioUrl: String?,
    sharedTrailerErrorMessage: String?,
    selectedSharedTrailer: MetaTrailer?,
    trailerSeekToken: Int,
    trailerSeekDeltaMs: Long,
    onTrailerControlKey: (keyCode: Int, action: Int, repeatCount: Int) -> Boolean,
    onTrailerProgressChanged: (Long, Long) -> Unit,
    onTrailerEnded: () -> Unit,
    onTrailerButtonClick: () -> Unit,
    onSharedTrailerSelected: (MetaTrailer) -> Unit,
    onDismissSharedTrailer: () -> Unit,
    onRetrySharedTrailer: () -> Unit,
    restorePlayFocusAfterTrailerBackToken: Int,
    restoreSharedTrailerFocusToken: Int,
    onSharedTrailerFocusRestored: () -> Unit,
    onRetryComments: () -> Unit = {},
    onLoadMoreComments: () -> Unit = {},
    onCommentClick: (TraktCommentReview) -> Unit = {},
    onShowPreviousComment: () -> Unit = {},
    onShowNextComment: () -> Unit = {},
    onDismissCommentOverlay: () -> Unit = {},
    commentOverlayDirection: Int = 0,
    onNavigateToCastDetail: (personId: Int, personName: String, preferCrew: Boolean) -> Unit = { _, _, _ -> },
    onNavigateToDetail: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit = { _, _, _ -> },
    onReturnFocusRestored: () -> Unit = {}
) {
    val canLoadMoreComments = commentsCurrentPage in 1 until commentsPageCount
    val selectedCommentIndex = remember(comments, selectedComment?.id) {
        selectedComment?.let { review -> comments.indexOfFirst { it.id == review.id } } ?: -1
    }
    val isSeries = remember(meta.type, meta.videos) {
        meta.type == ContentType.SERIES || meta.videos.isNotEmpty()
    }
    val isSeriesWatched = remember(
        meta.videos,
        watchedEpisodes,
        episodeProgressMap
    ) {
        isSeries &&
            meta.isCaughtUpForWatchedAction(
                watchedEpisodes = watchedEpisodes,
                episodeProgressMap = episodeProgressMap
            )
    }
    val isComingSoon = meta.behaviorHints?.comingSoon == true
    val defaultSeriesVideo = remember(meta.behaviorHints?.defaultVideoId, meta.videos) {
        val defaultVideoId = meta.behaviorHints?.defaultVideoId
        meta.videos.firstOrNull { it.id == defaultVideoId && it.available != false }
    }
    val nextEpisode = remember(episodesForSeason) { episodesForSeason.firstOrNull() }
    val heroVideo = remember(meta.videos, nextToWatch, nextEpisode, defaultSeriesVideo, isSeries) {
        if (!isSeries) return@remember null
        val byId = nextToWatch?.nextVideoId?.let { id ->
            meta.videos.firstOrNull { it.id == id }
        }
        val bySeasonEpisode = if (byId == null && nextToWatch?.nextSeason != null && nextToWatch.nextEpisode != null) {
            meta.videos.firstOrNull { it.season == nextToWatch.nextSeason && it.episode == nextToWatch.nextEpisode }
        } else {
            null
        }
        byId ?: bySeasonEpisode ?: defaultSeriesVideo ?: nextEpisode
    }
    val nestedPrefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 2) }

    // A newly-created Detail destination reached from Player has no saved
    // vertical viewport. Start it where normal episode focus would place it,
    // instead of first rendering at 0/0 and correcting visibly afterward.
    //
    // This is fully runtime/device dependent. It uses the current viewport,
    // density/font scale, responsive episode-card metrics, and the same 42%
    // focus pivot used by NuvioScrollDefaults.smoothScrollSpec.
    val initialEpisodeReturnConfiguration = LocalConfiguration.current
    val initialEpisodeReturnDensity = LocalDensity.current
    val initialEpisodeReturnCardMetrics = rememberEpisodeCardMetrics()
    val initialEpisodeReturnSeasonTextStyle =
        MaterialTheme.typography.titleMedium
    val initialEpisodeReturnSeasonText =
        if (selectedSeason == 0) {
            stringResource(R.string.episodes_specials)
        } else {
            stringResource(R.string.episodes_season, selectedSeason)
        }
    val initialEpisodeReturnTextMeasurer = rememberTextMeasurer()
    val initialEpisodeReturnSeasonTextHeightPx = remember(
        initialEpisodeReturnSeasonText,
        initialEpisodeReturnSeasonTextStyle,
        initialEpisodeReturnTextMeasurer
    ) {
        initialEpisodeReturnTextMeasurer.measure(
            text = initialEpisodeReturnSeasonText,
            style = initialEpisodeReturnSeasonTextStyle,
            maxLines = 1
        ).size.height
    }

    val hasFreshNavigationEpisodeReturn =
        isSeries &&
            seasons.isNotEmpty() &&
            detailReturnEpisodeFocusRequest?.season != null &&
            detailReturnEpisodeFocusRequest.episode != null

    val initialFreshReturnEpisodeId = remember(
        hasFreshNavigationEpisodeReturn,
        detailReturnEpisodeFocusRequest,
        episodesForSeason
    ) {
        if (!hasFreshNavigationEpisodeReturn) {
            null
        } else {
            val requestedSeason = detailReturnEpisodeFocusRequest?.season
            val requestedEpisode = detailReturnEpisodeFocusRequest?.episode
            episodesForSeason.firstOrNull { video ->
                video.season == requestedSeason &&
                    video.episode == requestedEpisode
            }?.id
        }
    }

    val initialEpisodeReturnScrollOffsetPx = remember(
        hasFreshNavigationEpisodeReturn,
        initialEpisodeReturnConfiguration.screenHeightDp,
        initialEpisodeReturnDensity,
        initialEpisodeReturnCardMetrics,
        initialEpisodeReturnSeasonTextHeightPx
    ) {
        if (!hasFreshNavigationEpisodeReturn) {
            0
        } else {
            with(initialEpisodeReturnDensity) {
                val heroHeightPx = 540.dp.toPx()

                // SeasonTabs:
                // 24dp row top + 24dp row bottom +
                // 10dp card top + 10dp card bottom +
                // runtime titleMedium line height.
                val seasonTabsHeightPx =
                    68.dp.toPx() + initialEpisodeReturnSeasonTextHeightPx

                // Center of the episode card in the unscrolled Detail column.
                val episodeCenterPx =
                    heroHeightPx +
                        seasonTabsHeightPx +
                        initialEpisodeReturnCardMetrics.rowVerticalPadding.toPx() +
                        initialEpisodeReturnCardMetrics.cardHeight.toPx() / 2f

                val viewportHeightPx =
                    initialEpisodeReturnConfiguration.screenHeightDp.dp.toPx()

                kotlin.math.round(
                    episodeCenterPx - viewportHeightPx * 0.42f
                ).toInt().coerceAtLeast(0)
            }
        }
    }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = 0,
        initialFirstVisibleItemScrollOffset = initialEpisodeReturnScrollOffsetPx,
        prefetchStrategy = nestedPrefetchStrategy
    )
    // Suppress auto-scroll when hero buttons get focus
    val heroNoScrollResponder = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect = Rect.Zero
            override suspend fun bringChildIntoView(localRect: () -> Rect?) { }
        }
    }
    // Suppress vertical scroll from LazyColumn when focus moves horizontally inside nested LazyRows,
    // but still pass the rect upward so focus traversal works correctly.
    val noVerticalScrollResponder = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect = localRect
            override suspend fun bringChildIntoView(localRect: () -> Rect?) { }
        }
    }
    val selectedSeasonFocusRequester = remember { FocusRequester() }
    val heroPlayFocusRequester = remember { FocusRequester() }
    val castTabFocusRequester = remember { FocusRequester() }
    val moreLikeTabFocusRequester = remember { FocusRequester() }
    val trailerTabFocusRequester = remember { FocusRequester() }
    val trailerSectionFocusRequester = remember { FocusRequester() }
    val collectionTabFocusRequester = remember { FocusRequester() }
    val ratingsTabFocusRequester = remember { FocusRequester() }
    val ratingsContentFocusRequester = remember { FocusRequester() }
    var pendingRestoreType by rememberSaveable { mutableStateOf<RestoreTarget?>(null) }
    var pendingRestoreEpisodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRestoreCastFocusKey by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var pendingRestoreMoreLikeItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreFocusToken by rememberSaveable { mutableIntStateOf(0) }
    var initialHeroFocusRequested by rememberSaveable(meta.id) { mutableStateOf(false) }
    var showHeroPlayOptionsDialog by rememberSaveable(meta.id) { mutableStateOf(false) }
    var initialDetailReturnFocusHandled by remember(
        meta.id,
        detailReturnEpisodeFocusRequest?.season,
        detailReturnEpisodeFocusRequest?.episode
    ) {
        mutableStateOf(false)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    fun clearPendingRestore() {
        val completedReturnRestore =
            pendingRestoreType != null

        pendingRestoreType = null
        pendingRestoreEpisodeId = null
        pendingRestoreCastFocusKey = null
        pendingRestoreMoreLikeItemId = null

        if (completedReturnRestore) {
            onReturnFocusRestored()
        }
    }

    fun markHeroRestore() {
        pendingRestoreType = RestoreTarget.HERO
        pendingRestoreEpisodeId = null
        pendingRestoreCastFocusKey = null
        pendingRestoreMoreLikeItemId = null
    }

    fun markEpisodeRestore(episodeId: String) {
        pendingRestoreType = RestoreTarget.EPISODE
        pendingRestoreEpisodeId = episodeId
        pendingRestoreCastFocusKey = null
        pendingRestoreMoreLikeItemId = null
    }

    fun markEpisodePlaybackRestore(episodeId: String) {
        // A completed restore leaves a non-zero token behind. Re-arm it so
        // selecting another episode cannot restore focus before playback returns.
        restoreFocusToken = 0
        markEpisodeRestore(episodeId)
    }

    fun markCastMemberRestore(focusKey: String) {
        /*
         * CAST_RETURN_REARM
         *
         * A completed restore leaves a non-zero token behind. Re-arm it
         * before navigation so the current screen cannot consume/clear the
         * next restore before the actor destination has even opened.
         */
        restoreFocusToken = 0
        pendingRestoreType = RestoreTarget.CAST_MEMBER
        pendingRestoreEpisodeId = null
        pendingRestoreCastFocusKey = focusKey
        pendingRestoreMoreLikeItemId = null
    }

    fun markMoreLikeThisRestore(itemId: String) {
        /*
         * MORE_LIKE_THIS_RETURN_REARM
         *
         * A completed restore leaves a non-zero token behind. Re-arm it
         * before navigation so the current Detail screen cannot consume the
         * next restore before the child Detail destination has opened.
         */
        restoreFocusToken = 0
        pendingRestoreType = RestoreTarget.MORE_LIKE_THIS
        pendingRestoreEpisodeId = null
        pendingRestoreCastFocusKey = null
        pendingRestoreMoreLikeItemId = itemId
    }

    var pendingRestoreCollectionItemId by rememberSaveable { mutableStateOf<String?>(null) }
    fun markCollectionRestore(itemId: String) {
        pendingRestoreType = RestoreTarget.COLLECTION
        pendingRestoreEpisodeId = null
        pendingRestoreCastFocusKey = null
        pendingRestoreMoreLikeItemId = null
        pendingRestoreCollectionItemId = itemId
    }

    androidx.compose.runtime.DisposableEffect(
        lifecycleOwner,
        pendingRestoreType,
        pendingRestoreEpisodeId,
        pendingRestoreCastFocusKey,
        pendingRestoreMoreLikeItemId,
        pendingRestoreCollectionItemId
    ) {
        val observer = LifecycleEventObserver { _, event ->
            if (
                event == Lifecycle.Event.ON_START &&
                (
                    pendingRestoreType == RestoreTarget.EPISODE ||
                        pendingRestoreType == RestoreTarget.CAST_MEMBER ||
                        pendingRestoreType == RestoreTarget.MORE_LIKE_THIS
                )
            ) {
                restoreFocusToken += 1
            }

            if (
                event == Lifecycle.Event.ON_RESUME &&
                pendingRestoreType != null &&
                pendingRestoreType != RestoreTarget.EPISODE &&
                pendingRestoreType != RestoreTarget.CAST_MEMBER &&
                pendingRestoreType != RestoreTarget.MORE_LIKE_THIS
            ) {
                restoreFocusToken += 1
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(
        meta.id,
        detailReturnEpisodeFocusRequest?.season,
        detailReturnEpisodeFocusRequest?.episode,
        nextToWatch,
        episodeProgressMap,
        watchedEpisodes
    ) {
        if (initialDetailReturnFocusHandled) return@LaunchedEffect
        if (!isSeries) {
            initialDetailReturnFocusHandled = true
            return@LaunchedEffect
        }
        val request = detailReturnEpisodeFocusRequest
        if (request?.season == null || request.episode == null) {
            initialDetailReturnFocusHandled = true
            return@LaunchedEffect
        }
        // Preserve the focus target recorded by the existing Detail screen.
        // Navigation-provided episode focus is only a fallback when no playback
        // launch origin survived on this Detail destination.
        if (
            pendingRestoreType == RestoreTarget.HERO ||
            pendingRestoreType == RestoreTarget.EPISODE
        ) {
            initialDetailReturnFocusHandled = true
            return@LaunchedEffect
        }

        if (nextToWatch == null) return@LaunchedEffect

        val targetEpisode = resolveDetailReturnEpisodeFocusTarget(
            meta = meta,
            request = request,
            episodeProgressMap = episodeProgressMap,
            watchedEpisodes = watchedEpisodes
        )
        initialDetailReturnFocusHandled = true
        targetEpisode ?: return@LaunchedEffect

        val targetSeason = targetEpisode.season
        if (targetSeason != null && selectedSeason != targetSeason) {
            onSeasonSelected(targetSeason)
        }
        // Prevent the default hero autofocus from stealing focus after the episode restore completes.
        initialHeroFocusRequested = true
        markEpisodeRestore(targetEpisode.id)
        // Fresh Player -> Detail returns are already pre-positioned by the
        // initial LazyListState. Existing Detail destinations retain their
        // previously saved viewport.
        restoreFocusToken += 1
    }

    // Track if scrolled past hero (first item)
    val isScrolledPastHero by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
            (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 200)
        }
    }

    // Pre-compute cast members to avoid recomputation in lazy scope
    val castMembersToShow = remember(meta.castMembers, meta.cast) {
        if (meta.castMembers.isNotEmpty()) {
            meta.castMembers
        } else {
            meta.cast.map { name -> MetaCastMember(name = name) }
        }
    }

    fun isLeadCreditRole(role: String?): Boolean {
        val r = role?.trim().orEmpty()
        return r.equals("Creator", ignoreCase = true) ||
            r.equals("Director", ignoreCase = true) ||
            r.equals("Writer", ignoreCase = true)
    }

    val directorWriterMembers = remember(castMembersToShow) {
        val creators = castMembersToShow.filter { it.character.equals("Creator", ignoreCase = true) }
        val directors = castMembersToShow.filter { it.character.equals("Director", ignoreCase = true) }
        val writers = castMembersToShow.filter { it.character.equals("Writer", ignoreCase = true) }
        when {
            creators.isNotEmpty() -> creators
            directors.isNotEmpty() -> directors
            else -> writers
        }
    }

    val normalCastMembers = remember(castMembersToShow, directorWriterMembers) {
        val leadingKeys = directorWriterMembers.map {
            listOf(
                it.tmdbId?.toString().orEmpty(),
                it.name.trim().lowercase(),
                it.character.orEmpty().trim().lowercase()
            ).joinToString("|")
        }.toSet()
        castMembersToShow.filterNot {
            isLeadCreditRole(it.character) && listOf(
                it.tmdbId?.toString().orEmpty(),
                it.name.trim().lowercase(),
                it.character.orEmpty().trim().lowercase()
            ).joinToString("|") in leadingKeys
        }
    }
    val isTvShow = remember(meta.type, meta.apiType) {
        meta.type == ContentType.SERIES ||
            meta.type == ContentType.TV ||
            meta.apiType in listOf("series", "tv")
    }
    val hasCastSection = directorWriterMembers.isNotEmpty() || normalCastMembers.isNotEmpty()
    val hasMoreLikeThisSection = moreLikeThis.isNotEmpty()
    val hasTrailerSection = remember(meta.trailers) { meta.trailers.any { !it.ytId.isNullOrBlank() } }
    val hasRatingsSection = isTvShow
    val strTabCast = stringResource(R.string.detail_tab_cast)
    val strTabRatings = stringResource(R.string.detail_tab_ratings)
    val strTabMoreLikeThis = stringResource(R.string.detail_tab_more_like_this)
    val strTabTrailer = stringResource(R.string.detail_tab_trailer)
    val strTabCollection = stringResource(R.string.tmdb_collections_title)
    val peopleTabItems = remember(
        hasCastSection,
        hasMoreLikeThisSection,
        hasTrailerSection,
        hasRatingsSection,
        collection,
        castTabFocusRequester,
        ratingsTabFocusRequester,
        moreLikeTabFocusRequester,
        trailerTabFocusRequester,
        collectionTabFocusRequester,
        collectionName
    ) {
        buildList {
            if (hasCastSection) {
                add(
                    PeopleTabItem(
                        tab = PeopleSectionTab.CAST,
                        label = strTabCast,
                        focusRequester = castTabFocusRequester
                    )
                )
            }
            if (hasRatingsSection) {
                add(
                    PeopleTabItem(
                        tab = PeopleSectionTab.RATINGS,
                        label = strTabRatings,
                        focusRequester = ratingsTabFocusRequester
                    )
                )
            }
            if (hasMoreLikeThisSection) {
                add(
                    PeopleTabItem(
                        tab = PeopleSectionTab.MORE_LIKE_THIS,
                        label = strTabMoreLikeThis,
                        focusRequester = moreLikeTabFocusRequester
                    )
                )
            }
            if (hasTrailerSection) {
                add(
                    PeopleTabItem(
                        tab = PeopleSectionTab.TRAILER,
                        label = strTabTrailer,
                        focusRequester = trailerTabFocusRequester
                    )
                )
            }
            if (collection.isNotEmpty()) {
                add(
                    PeopleTabItem(
                        tab = PeopleSectionTab.COLLECTION,
                        label = collectionName ?: strTabCollection,
                        focusRequester = collectionTabFocusRequester
                    )
                )
            }
        }
    }
    val availablePeopleTabs = remember(peopleTabItems) { peopleTabItems.map { it.tab } }
    val shouldSplitCollection =
        peopleTabItems.size > 3 &&
            peopleTabItems.any { it.tab == PeopleSectionTab.COLLECTION }
    val visiblePeopleTabItems =
        if (shouldSplitCollection) {
            peopleTabItems.filterNot { it.tab == PeopleSectionTab.COLLECTION }
        } else {
            peopleTabItems
        }
    val visiblePeopleTabs = remember(visiblePeopleTabItems) { visiblePeopleTabItems.map { it.tab } }
    val hasVisiblePeopleSection = visiblePeopleTabs.isNotEmpty()
    val hasVisiblePeopleTabs = visiblePeopleTabs.size > 1
    val initialPeopleTab = when {
        availablePeopleTabs.contains(PeopleSectionTab.CAST) -> PeopleSectionTab.CAST
        availablePeopleTabs.isNotEmpty() -> availablePeopleTabs.first()
        else -> PeopleSectionTab.RATINGS
    }
    var activePeopleTab by rememberSaveable(meta.id) { mutableStateOf(initialPeopleTab) }
    var seasonOptionsDialogSeason by remember { mutableStateOf<Int?>(null) }
    val lastFocusedEpisodeIdBySeason = remember(meta.id) { mutableStateMapOf<Int, String>() }
    val episodeFocusRequestersBySeason = remember(meta.id) { mutableMapOf<Int, MutableMap<String, FocusRequester>>() }
    val seasonEpisodeFocusRequesters = remember(selectedSeason, episodesForSeason) {
        val byEpisodeId = episodeFocusRequestersBySeason.getOrPut(selectedSeason) { mutableMapOf() }
        episodesForSeason.forEach { episode ->
            if (!byEpisodeId.containsKey(episode.id)) {
                byEpisodeId[episode.id] = FocusRequester()
            }
        }
        byEpisodeId.keys.retainAll(episodesForSeason.map { it.id }.toSet())
        byEpisodeId
    }
    val seasonDownFocusRequester = remember(selectedSeason, episodesForSeason, seasonEpisodeFocusRequesters, lastFocusedEpisodeIdBySeason[selectedSeason], nextToWatch, defaultSeriesVideo, pendingRestoreType, pendingRestoreEpisodeId) {
        val nextEpisodeId = if (pendingRestoreType == RestoreTarget.EPISODE) {
            null
        } else {
            nextToWatch?.nextVideoId
                ?: nextToWatch?.let { ntw -> episodesForSeason.firstOrNull { it.season == ntw.nextSeason && it.episode == ntw.nextEpisode }?.id }
                ?: defaultSeriesVideo?.id?.takeIf { defaultId -> episodesForSeason.any { it.id == defaultId } }
        }
        val preferredEpisodeId = lastFocusedEpisodeIdBySeason[selectedSeason]
            ?: nextEpisodeId?.takeIf { episodesForSeason.any { ep -> ep.id == it } }
        (preferredEpisodeId?.let { seasonEpisodeFocusRequesters[it] })
            ?: episodesForSeason.firstOrNull()?.id?.let { seasonEpisodeFocusRequesters[it] }
    }

    val activePeopleTabFocusRequester = visiblePeopleTabItems
        .firstOrNull { it.tab == activePeopleTab }
        ?.focusRequester
        ?: if (activePeopleTab == PeopleSectionTab.RATINGS && !hasVisiblePeopleTabs) {
            ratingsContentFocusRequester
        } else {
            castTabFocusRequester
        }
    val episodesDownFocusRequester = when {
        hasVisiblePeopleTabs -> activePeopleTabFocusRequester
        activePeopleTab == PeopleSectionTab.RATINGS -> ratingsContentFocusRequester
        else -> null
    }

    LaunchedEffect(visiblePeopleTabs) {
        if (visiblePeopleTabs.isNotEmpty() && activePeopleTab !in visiblePeopleTabs) {
            activePeopleTab = visiblePeopleTabs.first()
        }
    }

    // Backdrop alpha for crossfade
    val backgroundColor = NuvioColors.Background

    // Pre-compute gradient brushes once

    // Stable hero play callback
    val heroPlayClick = remember(
        heroVideo,
        meta.id,
        isComingSoon,
        onEpisodeClick,
        onPlayClick,
        onToggleReleaseReminder
    ) {
        {
            if (isComingSoon) {
                onToggleReleaseReminder()
            } else {
                markHeroRestore()
                if (heroVideo != null) {
                    onEpisodeClick(heroVideo, RewatchDetailsPlaybackOrigin.HERO_BUTTON)
                } else {
                    onPlayClick(meta.id)
                }
            }
        }
    }
    val heroPlayManualClick = remember(heroVideo, meta.id, onEpisodeManualPlayClick, onPlayManuallyClick) {
        {
            markHeroRestore()
            if (heroVideo != null) {
                onEpisodeManualPlayClick(heroVideo, RewatchDetailsPlaybackOrigin.HERO_BUTTON)
            } else {
                onPlayManuallyClick(meta.id)
            }
        }
    }

    val episodeClick = remember(onEpisodeClick) {
        { video: Video ->
            markEpisodePlaybackRestore(video.id)
            onEpisodeClick(video, RewatchDetailsPlaybackOrigin.EPISODE_LIST)
        }
    }
    val episodeManualClick = remember(onEpisodeManualPlayClick) {
        { video: Video ->
            markEpisodePlaybackRestore(video.id)
            onEpisodeManualPlayClick(video, RewatchDetailsPlaybackOrigin.EPISODE_LIST)
        }
    }

    LaunchedEffect(
        pendingRestoreType,
        pendingRestoreEpisodeId,
        initialHeroFocusRequested,
        isTrailerPlaying
    ) {
        if (
            !initialHeroFocusRequested &&
            pendingRestoreType == null &&
            pendingRestoreEpisodeId == null &&
            !isTrailerPlaying
        ) {
            repeat(3) {
                if (initialHeroFocusRequested) return@repeat
                heroPlayFocusRequester.requestFocusAfterFrames()
                delay(80)
            }
        }
    }

    // Pre-compute screen dimensions to avoid BoxWithConstraints subcomposition overhead
    val configuration = LocalConfiguration.current
    val localContext = LocalContext.current
    val localDensity = LocalDensity.current
    val screenWidthDp = remember(configuration) { configuration.screenWidthDp.dp }
    val screenHeightDp = remember(configuration) { configuration.screenHeightDp.dp }
    val backdropWidthPx = remember(screenWidthDp, localDensity) {
        with(localDensity) { screenWidthDp.roundToPx() }
    }
    val backdropHeightPx = remember(screenHeightDp, localDensity) {
        with(localDensity) { screenHeightDp.roundToPx() }
    }
    val resolvedBackdropUrl =
        meta.detailBackdrop ?: meta.originalBackground ?: meta.backdropUrl ?: meta.poster
    val backdropUsesPosterFallback =
        !resolvedBackdropUrl.isNullOrBlank() &&
            !meta.poster.isNullOrBlank() &&
            resolvedBackdropUrl == meta.poster

    val backdropRequest = remember(
        localContext,
        resolvedBackdropUrl,
        backdropWidthPx,
        backdropHeightPx
    ) {
        detailsBackdropImageRequest(
            localContext,
            resolvedBackdropUrl,
            backdropWidthPx,
            backdropHeightPx
        )
    }

    val leftGradientBitmap = remember(backgroundColor, backdropWidthPx, backdropHeightPx) {
        val w = backdropWidthPx.coerceAtLeast(1)
        val h = backdropHeightPx.coerceAtLeast(1)
        val transparent = backgroundColor.copy(alpha = 0f).toArgb()
        val bmp = android.graphics.Bitmap.createBitmap(w, 2, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val shader = android.graphics.LinearGradient(
            0f, 0f, w * 0.78f, 0f,
            intArrayOf(
                backgroundColor.copy(alpha = 1f).toArgb(),
                backgroundColor.copy(alpha = 0.95f).toArgb(),
                backgroundColor.copy(alpha = 0.84f).toArgb(),
                backgroundColor.copy(alpha = 0.70f).toArgb(),
                backgroundColor.copy(alpha = 0.52f).toArgb(),
                backgroundColor.copy(alpha = 0.34f).toArgb(),
                backgroundColor.copy(alpha = 0.18f).toArgb(),
                backgroundColor.copy(alpha = 0.07f).toArgb(),
                transparent
            ),
            floatArrayOf(0f, 0.10f, 0.22f, 0.36f, 0.52f, 0.66f, 0.78f, 0.90f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), 2f, android.graphics.Paint().apply {
            this.shader = shader
        })
        bmp.asImageBitmap()
    }
    val bottomGradientBitmap = remember(backgroundColor, backdropWidthPx, backdropHeightPx) {
        val w = backdropWidthPx.coerceAtLeast(1)
        val h = backdropHeightPx.coerceAtLeast(1)
        val transparent = backgroundColor.copy(alpha = 0f).toArgb()
        val bmp = android.graphics.Bitmap.createBitmap(2, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val startY = h * 0.38f
        val shader = android.graphics.LinearGradient(
            0f, startY, 0f, h.toFloat(),
            intArrayOf(
                transparent,
                backgroundColor.copy(alpha = 0.05f).toArgb(),
                backgroundColor.copy(alpha = 0.18f).toArgb(),
                backgroundColor.copy(alpha = 0.38f).toArgb(),
                backgroundColor.copy(alpha = 0.60f).toArgb(),
                backgroundColor.copy(alpha = 0.78f).toArgb(),
                backgroundColor.copy(alpha = 0.91f).toArgb(),
                backgroundColor.copy(alpha = 0.97f).toArgb(),
                backgroundColor.copy(alpha = 1f).toArgb()
            ),
            floatArrayOf(0f, 0.10f, 0.22f, 0.36f, 0.52f, 0.66f, 0.78f, 0.90f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 2f, h.toFloat(), android.graphics.Paint().apply {
            this.shader = shader
        })
        bmp.asImageBitmap()
    }

    // Animated gradient alpha (moved outside subcomposition scope)

    // Always-composed bottom gradient alpha (avoids add/remove during scroll)

    Box(modifier = Modifier.fillMaxSize()) {
        // Sticky background — backdrop or trailer
        BackdropLayer(
            backdropRequest = backdropRequest,
            backdropUsesPosterFallback = backdropUsesPosterFallback,
            trailerUrl = trailerUrl,
            trailerAudioUrl = trailerAudioUrl,
            isTrailerPlaying = isTrailerPlaying,
            showTrailerControls = showTrailerControls,
            trailerSeekToken = trailerSeekToken,
            trailerSeekDeltaMs = trailerSeekDeltaMs,
            onTrailerControlKey = onTrailerControlKey,
            onTrailerProgressChanged = onTrailerProgressChanged,
            onTrailerEnded = onTrailerEnded,
            isScrolledPastHero = isScrolledPastHero,
            leftGradient = leftGradientBitmap,
            bottomGradient = bottomGradientBitmap,
        )

        // Single scrollable column with hero + content
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState
        ) {
            // Hero as first item in the lazy column
            item(key = "hero", contentType = "hero") {
                Box(modifier = Modifier.bringIntoViewResponder(heroNoScrollResponder)) {
                    HeroContentSection(
                        meta = meta,
                        fallbackTitleLogoLarge = fallbackTitleLogoLarge,
                        nextEpisode = nextEpisode,
                        nextToWatch = nextToWatch,
                        onPlayClick = heroPlayClick,
                        onPlayLongPress = if (!isComingSoon && showManualPlayOption) {
                            { showHeroPlayOptionsDialog = true }
                        } else {
                            null
                        },
                        isInLibrary = isInLibrary,
                        onToggleLibrary = onToggleLibrary,
                        isComingSoon = isComingSoon,
                        isReleaseReminderSet = isReleaseReminderSet,
                        onLibraryLongPress = {
                            if (librarySourceMode == LibrarySourceMode.TRAKT) {
                                onLibraryLongPress()
                            }
                        },
                        isMovieWatched = isMovieWatched,
                        isMovieWatchedPending = isMovieWatchedPending,
                        onToggleMovieWatched = onToggleMovieWatched,
                        isSeriesWatched = isSeriesWatched,
                        isSeriesWatchedPending = isSeriesWatchedPending,
                        onToggleSeriesWatched = onToggleSeriesWatched,
                        mdbListEnabled = mdbListEnabled,
                        mdbListRatings = mdbListRatings,
                        hideMetaInfoImdb = true,
                        trailerAvailable = trailerButtonEnabled && !trailerUrl.isNullOrBlank(),
                        onTrailerClick = onTrailerButtonClick,
                        hideLogoDuringTrailer = hideLogoDuringTrailer,
                        isTrailerPlaying = isTrailerPlaying,
                        playButtonFocusRequester = heroPlayFocusRequester,
                        onHeroActionFocused = {
                            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                coroutineScope.launch {
                                    listState.animateScrollToItem(0)
                                }
                            }
                            initialHeroFocusRequested = true
                            clearPendingRestore()
                        },
                        restorePlayFocusToken = (if (pendingRestoreType == RestoreTarget.HERO) restoreFocusToken else 0) +
                                restorePlayFocusAfterTrailerBackToken,
                        onPlayFocusRestored = {
                            onPlayButtonFocused()
                            initialHeroFocusRequested = true
                            clearPendingRestore()
                        }
                    )
                }
            }

            // Season tabs and episodes for series
            if (isSeries && seasons.isNotEmpty()) {
                item(key = "season_tabs", contentType = "season_tabs") {
                    Box(modifier = Modifier.bringIntoViewResponder(noVerticalScrollResponder)) {
                        SeasonTabs(
                            seasons = seasons,
                            selectedSeason = selectedSeason,
                            onSeasonSelected = onSeasonSelected,
                            onSeasonLongPress = { seasonOptionsDialogSeason = it },
                            selectedTabFocusRequester = selectedSeasonFocusRequester,
                            downFocusRequester = seasonDownFocusRequester,
                            suppressFocusRestore = pendingRestoreType == RestoreTarget.EPISODE
                        )
                    }
                }
                item(key = "episodes_$selectedSeason", contentType = "episodes") {
                    val episodeReturnFocusRestoreActive =
                        pendingRestoreType == RestoreTarget.EPISODE &&
                            restoreFocusToken > 0

                    Box(
                        modifier = Modifier.bringIntoViewResponder(
                            if (episodeReturnFocusRestoreActive) {
                                // The episode is already visible when returning
                                // from playback. Restoring its focus must not
                                // reposition the parent Detail LazyColumn.
                                heroNoScrollResponder
                            } else {
                                noVerticalScrollResponder
                            }
                        )
                    ) {
                        EpisodesRow(
                            episodes = episodesForSeason,
                            episodeProgressMap = episodeProgressMap,
                            episodeRatings = episodeImdbRatings,
                            watchedEpisodes = watchedEpisodes,
                            episodeWatchedPendingKeys = episodeWatchedPendingKeys,
                            blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                            onEpisodeClick = episodeClick,
                            onEpisodeManualPlayClick = episodeManualClick,
                            showManualPlayOption = showManualPlayOption,
                            onToggleEpisodeWatched = onToggleEpisodeWatched,
                            onMarkSeasonWatched = onMarkSeasonWatched,
                            onMarkSeasonUnwatched = onMarkSeasonUnwatched,
                            isSeasonFullyWatched = isSeasonFullyWatched(selectedSeason),
                            selectedSeason = selectedSeason,
                            onMarkPreviousEpisodesWatched = onMarkPreviousEpisodesWatched,
                            upFocusRequester = selectedSeasonFocusRequester,
                            downFocusRequester = episodesDownFocusRequester,
                            episodeFocusRequesters = seasonEpisodeFocusRequesters,
                            initialEpisodeId = initialFreshReturnEpisodeId,
                            restoreEpisodeId = if (pendingRestoreType == RestoreTarget.EPISODE) pendingRestoreEpisodeId else null,
                            restoreFocusToken = if (pendingRestoreType == RestoreTarget.EPISODE) restoreFocusToken else 0,
                            onRestoreFocusHandled = {
                                clearPendingRestore()
                            },
                            onEpisodeFocused = { episodeId ->
                                lastFocusedEpisodeIdBySeason[selectedSeason] = episodeId
                            },
                            scrollToEpisodeId = if (
                                !hasFreshNavigationEpisodeReturn &&
                                lastFocusedEpisodeIdBySeason[selectedSeason] == null &&
                                pendingRestoreType != RestoreTarget.EPISODE
                            ) {
                                nextToWatch?.nextVideoId
                                    ?: nextToWatch?.let { ntw -> episodesForSeason.firstOrNull { it.season == ntw.nextSeason && it.episode == ntw.nextEpisode }?.id }
                                    ?: defaultSeriesVideo?.id?.takeIf { defaultId -> episodesForSeason.any { it.id == defaultId } }
                            } else null
                        )
                    }
            }
        }

        // Cast / More like this section
        if (hasVisiblePeopleSection) {
                if (hasVisiblePeopleTabs) {
                    item(key = "cast_more_like_tabs", contentType = "horizontal_row") {
                        PeopleSectionTabs(
                            activeTab = activePeopleTab,
                            tabs = visiblePeopleTabItems,
                            upFocusRequester = seasonDownFocusRequester,
                            ratingsDownFocusRequester = ratingsContentFocusRequester,
                            onTabFocused = { tab ->
                                activePeopleTab = tab
                            }
                        )
                    }
                }

                item(key = "cast_or_more_like", contentType = "horizontal_row") {
                    val visiblePeopleSection = if (hasVisiblePeopleTabs) {
                        activePeopleTab
                    } else {
                        visiblePeopleTabs.first()
                    }
                    val hasItemsBelow = meta.networks.isNotEmpty() || meta.productionCompanies.isNotEmpty()
                    var castSectionHeightPx by remember { mutableIntStateOf(0) }
                    val castSectionHeight = with(LocalDensity.current) { castSectionHeightPx.toDp() }

                    Crossfade(
                        targetState = visiblePeopleSection,
                        animationSpec = tween(durationMillis = 160),
                        label = "peopleSectionSwitch"
                    ) { section ->
                        when (section) {
                            PeopleSectionTab.CAST -> {
                                val castReturnFocusRestoreActive =
                                    pendingRestoreType ==
                                        RestoreTarget.CAST_MEMBER &&
                                        restoreFocusToken > 0

                                CastSection(
                                    cast = normalCastMembers,
                                    title = if (hasVisiblePeopleTabs) "" else strTabCast,
                                    leadingCast = directorWriterMembers,
                                    upFocusRequester = if (hasVisiblePeopleTabs) castTabFocusRequester else seasonDownFocusRequester,
                                    restoreFocusKey =
                                        if (
                                            pendingRestoreType ==
                                                RestoreTarget.CAST_MEMBER
                                        ) {
                                            pendingRestoreCastFocusKey
                                        } else {
                                            null
                                        },
                                    restoreFocusToken =
                                        if (
                                            pendingRestoreType ==
                                                RestoreTarget.CAST_MEMBER
                                        ) {
                                            restoreFocusToken
                                        } else {
                                            0
                                        },
                                    onRestoreFocusHandled = {
                                        clearPendingRestore()
                                    },
                                    onCastMemberClick = {
                                            member,
                                            focusKey ->
                                        member.tmdbId?.let { id ->
                                            markCastMemberRestore(focusKey)

                                            val preferCrew =
                                                member.character.equals(
                                                    "Creator",
                                                    ignoreCase = true
                                                ) ||
                                                    member.character.equals(
                                                        "Director",
                                                        ignoreCase = true
                                                    ) ||
                                                    member.character.equals(
                                                        "Writer",
                                                        ignoreCase = true
                                                    )

                                            onNavigateToCastDetail(
                                                id,
                                                member.name,
                                                preferCrew
                                            )
                                        }
                                    },
                                    modifier =
                                        (
                                            if (
                                                castReturnFocusRestoreActive
                                            ) {
                                                /*
                                                 * CAST_RETURN_NO_VERTICAL_BOUNCE
                                                 *
                                                 * The selected cast card is
                                                 * already visible at the saved
                                                 * Detail viewport. Focus restore
                                                 * must not reposition the parent
                                                 * LazyColumn.
                                                 */
                                                Modifier
                                                    .bringIntoViewResponder(
                                                        heroNoScrollResponder
                                                    )
                                            } else {
                                                Modifier
                                            }
                                        ).onSizeChanged {
                                            castSectionHeightPx = it.height
                                        }
                                )
                            }

                            PeopleSectionTab.MORE_LIKE_THIS -> {
                                val moreLikeThisReturnFocusRestoreActive =
                                    pendingRestoreType == RestoreTarget.MORE_LIKE_THIS &&
                                        restoreFocusToken > 0

                                MoreLikeThisSection(
                                    items = moreLikeThis,
                                    modifier =
                                        if (moreLikeThisReturnFocusRestoreActive) {
                                            /*
                                             * MORE_LIKE_THIS_RETURN_NO_VERTICAL_BOUNCE
                                             *
                                             * The selected recommendation is already visible
                                             * at the saved Detail viewport. Restoring focus
                                             * must not reposition the parent LazyColumn.
                                             */
                                            Modifier.bringIntoViewResponder(
                                                heroNoScrollResponder
                                            )
                                        } else {
                                            Modifier
                                        },
                                    upFocusRequester = if (hasVisiblePeopleTabs) moreLikeTabFocusRequester else seasonDownFocusRequester,
                                    restoreItemId = if (pendingRestoreType == RestoreTarget.MORE_LIKE_THIS) pendingRestoreMoreLikeItemId else null,
                                    restoreFocusToken = if (pendingRestoreType == RestoreTarget.MORE_LIKE_THIS) restoreFocusToken else 0,
                                    onRestoreFocusHandled = {
                                        clearPendingRestore()
                                    },
                                    onItemClick = { item ->
                                        markMoreLikeThisRestore(item.id)
                                        onNavigateToDetail(item.id, item.apiType, null)
                                    }
                                )
                            }

                            PeopleSectionTab.TRAILER -> {
                                TrailerSection(
                                    trailers = meta.trailers,
                                    upFocusRequester = if (hasVisiblePeopleTabs) trailerTabFocusRequester else seasonDownFocusRequester ?: heroPlayFocusRequester,
                                    sectionFocusRequester = trailerSectionFocusRequester,
                                    restoreTrailerId = if (restoreSharedTrailerFocusToken > 0) selectedSharedTrailer?.ytId else null,
                                    restoreFocusToken = restoreSharedTrailerFocusToken,
                                    onRestoreFocusHandled = onSharedTrailerFocusRestored,
                                    onTrailerClick = { trailer ->
                                        onSharedTrailerSelected(trailer)
                                    }
                                )
                            }
                            
                            PeopleSectionTab.COLLECTION -> {
                                CollectionSection(
                                    items = collection,
                                    upFocusRequester = if (hasVisiblePeopleTabs) collectionTabFocusRequester else seasonDownFocusRequester,
                                    restoreItemId = if (pendingRestoreType == RestoreTarget.COLLECTION) pendingRestoreCollectionItemId else null,
                                    restoreFocusToken = if (pendingRestoreType == RestoreTarget.COLLECTION) restoreFocusToken else 0,
                                    onRestoreFocusHandled = {
                                        clearPendingRestore()
                                    },
                                    onItemClick = { item ->
                                        markCollectionRestore(item.id)
                                        onNavigateToDetail(item.id, item.apiType, null)
                                    }
                                )
                            }

                            PeopleSectionTab.RATINGS -> {
                                EpisodeRatingsSection(
                                    episodes = meta.videos,
                                    ratings = episodeImdbRatings,
                                    isLoading = isEpisodeRatingsLoading,
                                    error = episodeRatingsError,
                                    title = if (hasVisiblePeopleTabs) "" else strTabRatings,
                                    upFocusRequester = if (hasVisiblePeopleTabs) {
                                        ratingsTabFocusRequester
                                    } else {
                                        seasonDownFocusRequester ?: selectedSeasonFocusRequester
                                    },
                                    firstItemFocusRequester = ratingsContentFocusRequester,
                                    modifier = Modifier.heightIn(min = if (!hasItemsBelow) castSectionHeight else 0.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Official 1.0.0 behavior: when Collection would become the fourth
            // detail tab, remove it from the tab strip and render it as its own
            // titled section below the active Cast/More Like This/Trailer content.
            if (shouldSplitCollection && collection.isNotEmpty()) {
                item(key = "collection_section", contentType = "horizontal_row") {
                    CollectionSection(
                        items = collection,
                        title = collectionName ?: strTabCollection,
                        upFocusRequester =
                            if (activePeopleTab == PeopleSectionTab.TRAILER) {
                                trailerSectionFocusRequester
                            } else {
                                null
                            },
                        restoreItemId =
                            if (pendingRestoreType == RestoreTarget.COLLECTION) {
                                pendingRestoreCollectionItemId
                            } else {
                                null
                            },
                        restoreFocusToken =
                            if (pendingRestoreType == RestoreTarget.COLLECTION) {
                                restoreFocusToken
                            } else {
                                0
                            },
                        onRestoreFocusHandled = {
                            clearPendingRestore()
                        },
                        onItemClick = { item ->
                            markCollectionRestore(item.id)
                            onNavigateToDetail(item.id, item.apiType, null)
                        }
                    )
                }
            }

            if (shouldShowCommentsSection) {
                item(key = "trakt_comments", contentType = "horizontal_row") {
                    CommentsSection(
                        comments = comments,
                        isLoading = isCommentsLoading,
                        isLoadingMore = isCommentsLoadingMore,
                        canLoadMore = canLoadMoreComments,
                        error = commentsError,
                        onRetry = onRetryComments,
                        onLoadMore = onLoadMoreComments,
                        onCommentClick = onCommentClick
                    )
                }
            }

            if (isTvShow) {
                if (meta.networks.isNotEmpty()) {
                    item(key = "networks", contentType = "horizontal_row") {
                        CompanyLogosSection(
                            title = stringResource(R.string.detail_section_network),
                            companies = meta.networks
                        )
                    }
                }

                if (meta.productionCompanies.isNotEmpty()) {
                    item(key = "production", contentType = "horizontal_row") {
                        CompanyLogosSection(
                            title = stringResource(R.string.detail_section_production),
                            companies = meta.productionCompanies
                        )
                    }
                }
            } else {
                if (meta.productionCompanies.isNotEmpty()) {
                    item(key = "production", contentType = "horizontal_row") {
                        CompanyLogosSection(
                            title = stringResource(R.string.detail_section_production),
                            companies = meta.productionCompanies
                        )
                    }
                }

                if (meta.networks.isNotEmpty()) {
                    item(key = "networks", contentType = "horizontal_row") {
                        CompanyLogosSection(
                            title = stringResource(R.string.detail_section_network),
                            companies = meta.networks
                        )
                    }
                }
            }
        }

        seasonOptionsDialogSeason?.let { season ->
            SeasonOptionsDialog(
                season = season,
                isFullyWatched = isSeasonFullyWatched(season),
                onDismiss = { seasonOptionsDialogSeason = null },
                onMarkSeasonWatched = {
                    onMarkSeasonWatched(season)
                    seasonOptionsDialogSeason = null
                },
                onMarkSeasonUnwatched = {
                    onMarkSeasonUnwatched(season)
                    seasonOptionsDialogSeason = null
                }
            )
        }

        if (showHeroPlayOptionsDialog) {
            PlayManualOverrideDialog(
                title = meta.name,
                subtitle = nextToWatch?.displayText ?: stringResource(R.string.hero_play),
                onDismiss = { showHeroPlayOptionsDialog = false },
                onPlayManually = {
                    showHeroPlayOptionsDialog = false
                    heroPlayManualClick()
                }
            )
        }
    }

    selectedComment?.let { review ->
        CommentOverlay(
            review = review,
            canNavigatePrevious = selectedCommentIndex > 0,
            canNavigateNext = selectedCommentIndex >= 0 && (
                selectedCommentIndex < comments.lastIndex || canLoadMoreComments || isCommentsLoadingMore
            ),
            isLoadingNext = isCommentsLoadingMore,
            transitionDirection = commentOverlayDirection,
            onPrevious = onShowPreviousComment,
            onNext = onShowNextComment,
            onDismiss = onDismissCommentOverlay
        )
    }

    if (isSharedTrailerOverlayVisible) {
        SharedTrailerOverlay(
            title = selectedSharedTrailer?.name?.takeIf { it.isNotBlank() }
                ?: selectedSharedTrailer?.type?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.detail_tab_trailer),
            trailerUrl = sharedTrailerUrl,
            trailerAudioUrl = sharedTrailerAudioUrl,
            isLoading = isSharedTrailerLoading,
            errorMessage = sharedTrailerErrorMessage,
            onDismiss = onDismissSharedTrailer,
            onRetry = onRetrySharedTrailer
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlayManualOverrideDialog(
    title: String,
    subtitle: String?,
    onDismiss: () -> Unit,
    onPlayManually: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = subtitle
    ) {
        Button(
            onClick = onPlayManually,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(primaryFocusRequester),
            colors = ButtonDefaults.colors(
                containerColor = NuvioColors.BackgroundCard,
                contentColor = NuvioColors.TextPrimary
            )
        ) {
            Text(stringResource(R.string.play_manually))
        }
    }
}

@Composable
private fun BackdropLayer(
    backdropRequest: ImageRequest,
    backdropUsesPosterFallback: Boolean,
    trailerUrl: String?,
    trailerAudioUrl: String?,
    isTrailerPlaying: Boolean,
    showTrailerControls: Boolean,
    trailerSeekToken: Int,
    trailerSeekDeltaMs: Long,
    onTrailerControlKey: (keyCode: Int, action: Int, repeatCount: Int) -> Boolean,
    onTrailerProgressChanged: (Long, Long) -> Unit,
    onTrailerEnded: () -> Unit,
    isScrolledPastHero: Boolean,
    leftGradient: ImageBitmap,
    bottomGradient: ImageBitmap,
) {
    val backdropAlphaState = animateFloatAsState(
        targetValue = if (isTrailerPlaying) 0f else 1f,
        animationSpec = tween(durationMillis = 800),
        label = "backdropFade"
    )
    val gradientAlphaState = animateFloatAsState(
        targetValue = if (isTrailerPlaying) 0f else 1f,
        animationSpec = tween(durationMillis = 800),
        label = "gradientFade"
    )
    val bottomGradientAlphaState = animateFloatAsState(
        targetValue = if (isScrolledPastHero) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "bottomGradientFade"
    )
    var imageReady by remember(backdropRequest) {
        mutableStateOf(false)
    }
    val imageReveal = remember(backdropRequest) {
        androidx.compose.animation.core.Animatable(0f)
    }
    LaunchedEffect(imageReveal, imageReady) {
        if (imageReady) {
            imageReveal.animateTo(
                1f,
                animationSpec = tween(durationMillis = 200)
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AsyncImage(
            model = backdropRequest,
            contentDescription = null,
            onSuccess = {
                imageReady = true
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = backdropAlphaState.value * imageReveal.value
            },
            contentScale = ContentScale.Crop,
            alignment =
                if (backdropUsesPosterFallback) {
                    Alignment.TopCenter
                } else {
                    Alignment.Center
                }
        )
        TrailerPlayer(
            trailerUrl = trailerUrl,
            trailerAudioUrl = trailerAudioUrl,
            isPlaying = isTrailerPlaying,
            seekRequestToken = if (showTrailerControls) trailerSeekToken else 0,
            seekDeltaMs = if (showTrailerControls) trailerSeekDeltaMs else 0L,
            onRemoteKey = onTrailerControlKey,
            onProgressChanged = onTrailerProgressChanged,
            onEnded = onTrailerEnded,
            cropToFill = true,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    onDrawBehind {
                        drawImage(
                            leftGradient,
                            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                            alpha = gradientAlphaState.value,
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low
                        )
                        drawImage(
                            bottomGradient,
                            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                            alpha = bottomGradientAlphaState.value,
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low
                        )
                    }
                }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun PeopleSectionTabs(
    activeTab: PeopleSectionTab,
    tabs: List<PeopleTabItem>,
    upFocusRequester: FocusRequester? = null,
    ratingsDownFocusRequester: FocusRequester? = null,
    onTabFocused: (PeopleSectionTab) -> Unit
) {
    if (tabs.isEmpty()) return

    val defaultRequester = tabs.first().focusRequester
    val restorerRequester = tabs.firstOrNull { it.tab == activeTab }?.focusRequester ?: defaultRequester

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, start = 48.dp, end = 48.dp)
            .focusRestorer(restorerRequester),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEachIndexed { index, item ->
            if (index > 0) {
                Text(
                    text = "|",
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioColors.TextPrimary.copy(alpha = 0.45f),
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }

            PeopleSectionTabButton(
                label = item.label,
                selected = activeTab == item.tab,
                focusRequester = item.focusRequester,
                upFocusRequester = upFocusRequester,
                downFocusRequester = if (item.tab == PeopleSectionTab.RATINGS) ratingsDownFocusRequester else null,
                onFocused = { onTabFocused(item.tab) }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PeopleSectionTabButton(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onFocused: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }

    Card(
        onClick = onFocused,
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusProperties {
                if (upFocusRequester != null) {
                    up = upFocusRequester
                }
                if (downFocusRequester != null) {
                    down = downFocusRequester
                }
            }
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                isFocused = focusedNow
                if (focusedNow) onFocused()
            },
        colors = CardDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(0.dp, Color.Transparent),
                shape = RoundedCornerShape(16.dp)
            )
        ),
        scale = CardDefaults.scale(focusedScale = 1.03f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleLarge,
            color = when {
                isFocused -> NuvioColors.TextPrimary
                selected -> NuvioColors.TextPrimary.copy(alpha = 0.92f)
                else -> NuvioColors.TextPrimary.copy(alpha = 0.55f)
            },
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LibraryListPickerDialog(
    title: String,
    tabs: List<LibraryListTab>,
    membership: Map<String, Boolean>,
    isPending: Boolean,
    error: String?,
    onToggle: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.detail_lists_subtitle),
        width = 500.dp
    ) {
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFFB6B6)
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(tabs, key = { it.key }) { tab ->
                val selected = membership[tab.key] == true
                val titleText = if (selected) "\u2713 ${tab.title}" else tab.title
                Button(
                    onClick = { onToggle(tab.key) },
                    enabled = !isPending,
                    modifier = if (tab.key == tabs.firstOrNull()?.key) {
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(primaryFocusRequester)
                    } else {
                        Modifier.fillMaxWidth()
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = if (selected) NuvioColors.FocusBackground else NuvioColors.BackgroundCard,
                        contentColor = NuvioColors.TextPrimary
                    )
                ) {
                    Text(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        HorizontalDivider(color = NuvioColors.Border, thickness = 1.dp)

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Button(
                onClick = onSave,
                enabled = !isPending,
                colors = ButtonDefaults.colors(
                    containerColor = NuvioColors.BackgroundCard,
                    contentColor = NuvioColors.TextPrimary
                )
            ) {
                Text(if (isPending) stringResource(R.string.action_saving) else stringResource(R.string.action_save))
            }
        }
    }
}
