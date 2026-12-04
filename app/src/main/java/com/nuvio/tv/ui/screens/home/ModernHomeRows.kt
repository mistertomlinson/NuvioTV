@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.local.ReleaseReminderBadge

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.drawText
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.tv.material3.Border
import androidx.tv.material3.Icon
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterStatusIconStyle
import com.nuvio.tv.ui.components.ContinueWatchingCard
import com.nuvio.tv.ui.theme.NuvioGradients
import com.nuvio.tv.ui.theme.NuvioBadgeSemantic
import com.nuvio.tv.ui.theme.nuvioBadgeBrush
import com.nuvio.tv.ui.components.LocalHomePopupGlassEnvironment
import com.nuvio.tv.ui.components.MonochromePosterPlaceholder
import com.nuvio.tv.ui.components.rememberPosterShimmerTranslateState
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.LocalSidebarOpenRequest
import com.nuvio.tv.LocalHomeHeroTrailerPlaying
import com.nuvio.tv.LocalPreserveSidebarTrailerPlayback
import com.nuvio.tv.LocalRootNavigationCollapseExpandedCard
import com.nuvio.tv.LocalRowFocusRestorer
import com.nuvio.tv.LocalSidebarFocusRestoreActive
import com.nuvio.tv.LocalNoBackdropImage
import com.nuvio.tv.ui.theme.NuvioColors
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.ui.components.LocalCardDepthStyle
import com.nuvio.tv.ui.components.nuvioCardDepth

// Single-clock anchored expansion channel: for end-of-row (right-edge
// anchored) expansion the row drives the expanded card's width per animation
// frame; the card consumes it in place of its own width spring so width and
// scroll position land in the same measure pass. Null = card animates itself
// (mid-row expansion, or feature idle).
internal val LocalExpandedCardTrailerPlayer =
    androidx.compose.runtime.staticCompositionLocalOf<(() -> androidx.media3.exoplayer.ExoPlayer)?> { null }

internal val LocalPosterStatusIconStyle =
    androidx.compose.runtime.staticCompositionLocalOf {
        PosterStatusIconStyle.MODERN
    }

@androidx.compose.runtime.Stable
internal class HomePosterStatusRegistry {
    private val watchedStates =
        mutableMapOf<String, androidx.compose.runtime.MutableState<Boolean>>()
    private val reminderStates =
        mutableMapOf<String, androidx.compose.runtime.MutableState<Boolean>>()
    private val watchedExitAnimationGenerations =
        mutableMapOf<String, androidx.compose.runtime.MutableIntState>()
    private val optimisticallyHiddenWatchedKeys = mutableSetOf<String>()
    private var watchedKeys: Set<String> = emptySet()
    private var reminderKeys: Set<String> = emptySet()

    private fun stateFor(
        map: MutableMap<String, androidx.compose.runtime.MutableState<Boolean>>,
        key: String
    ): androidx.compose.runtime.MutableState<Boolean> =
        map.getOrPut(key) { androidx.compose.runtime.mutableStateOf(false) }

    private fun watchedExitGenerationStateFor(
        key: String
    ): androidx.compose.runtime.MutableIntState =
        watchedExitAnimationGenerations.getOrPut(key) {
            androidx.compose.runtime.mutableIntStateOf(0)
        }

    fun syncWatched(
        movieStatus: Map<String, Boolean>,
        seriesStatus: Map<String, Boolean>
    ) {
        val authoritativeNext = buildSet {
            movieStatus.forEach { (key, value) -> if (value) add(key) }
            seriesStatus.forEach { (key, value) -> if (value) add(key) }
        }
        val next = authoritativeNext - optimisticallyHiddenWatchedKeys
        (watchedKeys + next + optimisticallyHiddenWatchedKeys).forEach { key ->
            stateFor(watchedStates, key).value = key in next
        }
        watchedKeys = next

        /*
         * Once the authoritative projection itself says a hidden key is no
         * longer watched, the optimism has served its purpose. Drop the guard
         * so a later real re-watch can publish the badge normally.
         */
        optimisticallyHiddenWatchedKeys.removeAll { key ->
            key !in authoritativeNext
        }
    }

    fun syncReminders(keys: Set<String>) {
        (reminderKeys + keys).forEach { key ->
            stateFor(reminderStates, key).value = key in keys
        }
        reminderKeys = keys
    }

    fun beginWatchedExit(statusKey: String) {
        optimisticallyHiddenWatchedKeys += statusKey
        val generation = watchedExitGenerationStateFor(statusKey)
        generation.intValue = generation.intValue + 1
        stateFor(watchedStates, statusKey).value = false
    }

    fun restoreWatched(statusKey: String) {
        optimisticallyHiddenWatchedKeys -= statusKey
        stateFor(watchedStates, statusKey).value = true
    }

    fun cancelWatchedExit(statusKey: String) {
        optimisticallyHiddenWatchedKeys -= statusKey
    }

    fun watchedExitAnimationGeneration(item: MetaPreview): Int =
        watchedExitGenerationStateFor(
            homeItemStatusKey(item.id, item.apiType)
        ).intValue

    fun isWatched(item: MetaPreview): Boolean =
        stateFor(
            watchedStates,
            homeItemStatusKey(item.id, item.apiType)
        ).value

    fun isReminderSet(item: MetaPreview): Boolean =
        releaseReminderIdentityKeys(item).any { key ->
            stateFor(reminderStates, key).value
        }
}

internal val LocalHomePosterStatusRegistry =
    androidx.compose.runtime.staticCompositionLocalOf {
        HomePosterStatusRegistry()
    }

private val LocalAnchoredExpandSink =
    androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.State<((Float) -> Unit)?>> {
        androidx.compose.runtime.mutableStateOf(null)
    }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ModernContinueWatchingRowItem(
    payload: ModernPayload.ContinueWatching,
    requester: FocusRequester,
    cardWidth: Dp,
    imageHeight: Dp,
    cardStyle: ContinueWatchingCardStyle,
    cornerRadius: Dp,
    onFocused: () -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onShowOptions: (ContinueWatchingItem) -> Unit,
    onUpPressed: (() -> Unit)? = null
) {
    val isSidebarExpanded = LocalSidebarExpanded.current
    val rowFocusRestorer = LocalRowFocusRestorer.current
    val sidebarFocusRestoreActive =
        LocalSidebarFocusRestoreActive.current

    val retainSidebarFocusOutline =
        (
            isSidebarExpanded ||
                sidebarFocusRestoreActive
        ) &&
            rowFocusRestorer.value !== FocusRequester.Default &&
            rowFocusRestorer.value === requester

    ContinueWatchingCard(
        item = payload.item,
        onClick = { onContinueWatchingClick(payload.item) },
        onLongPress = { onShowOptions(payload.item) },
        cardWidth = cardWidth,
        imageHeight = imageHeight,
        cardStyle = cardStyle,
        cornerRadius = cornerRadius,
        retainFocusOutline = retainSidebarFocusOutline,
        modifier = Modifier
            .focusRequester(requester)
            .onFocusChanged {
                if (it.isFocused) {
                    onFocused()
                }
            }
            .then(if (onUpPressed != null) Modifier.onPreviewKeyEvent { event ->
                if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    event.key == androidx.compose.ui.input.key.Key.DirectionUp) {
                    onUpPressed()
                    true
                } else false
            } else Modifier)
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ModernCatalogRowItem(
    modifier: Modifier = Modifier,
    item: ModernCarouselItem,
    payload: ModernPayload.Catalog,
    requester: FocusRequester,
    useLandscapePosters: Boolean,
    perCatalogLandscape: Boolean,
    heroMetadataLarge: Boolean,
    showLabels: Boolean,
    posterCardCornerRadius: Dp,
    shimmerTranslateState: State<Float>?,
    modernCatalogCardWidth: Dp,
    modernCatalogCardHeight: Dp,
    landscapeTrailerExpandedHeight: Dp,
    focusedPosterBackdropTrailerMuted: Boolean,
    effectiveExpandEnabled: Boolean,
    effectiveAutoplayEnabled: Boolean,
    expandLandscapePostersEnabled: Boolean,
    trailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    expandedCatalogFocusKey: String?,
    expandedTrailerPreviewUrl: String?,
    expandedTrailerPreviewAudioUrl: String?,
    isWatched: Boolean,
    hideNewSeasonBadge: Boolean,
    showHeavyOverlays: Boolean,
    heavyOverlayAlpha: State<Float>,
    cardDepthAlpha: State<Float>,
    onFocused: () -> Unit,
    onItemFocus: (MetaPreview) -> Unit,
    onPreloadAdjacentItem: () -> Unit,
    onCatalogSelectionFocused: (FocusedCatalogSelection) -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    onLongPress: () -> Unit,
    onBackdropInteraction: () -> Unit,
    onExpandedCatalogFocusKeyChange: (String?) -> Unit,
    isNearRowEnd: Boolean = false,
    fixedXlGeometry: Boolean = false,
    brandingItemKey: String = item.key,
    onUpPressed: (() -> Unit)? = null
) {
    val focusKey = payload.focusKey
    val homePopupGlassEnvironment =
        LocalHomePopupGlassEnvironment.current

    var preserveExpandedCardThroughPopupSettle by remember(focusKey) {
        mutableStateOf(false)
    }

    val popupTrailerHandoffActive =
        homePopupGlassEnvironment
            .preserveCatalogTrailerPlayback &&
            (
                homePopupGlassEnvironment.catalogOptionsVisible ||
                    homePopupGlassEnvironment
                        .catalogOptionsFocusRestoreActive
            )

    LaunchedEffect(
        popupTrailerHandoffActive,
        effectiveAutoplayEnabled,
        expandedCatalogFocusKey
    ) {
        if (expandedCatalogFocusKey != focusKey) {
            preserveExpandedCardThroughPopupSettle = false
            return@LaunchedEffect
        }

        if (popupTrailerHandoffActive) {
            preserveExpandedCardThroughPopupSettle = true
            return@LaunchedEffect
        }

        /*
         * Focus can already be back on the poster while the LazyRow is still
         * settling. effectiveAutoplayEnabled is row-gated by !isRowScrolling,
         * so its recovery is the authoritative signal that normal ownership
         * can resume without a collapse/re-expand gap.
         */
        if (effectiveAutoplayEnabled) {
            preserveExpandedCardThroughPopupSettle = false
        }
    }

    val preserveExpandedCardForPopupHandoff =
        trailerPlaybackTarget ==
            FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
            expandedCatalogFocusKey == focusKey &&
            (
                popupTrailerHandoffActive ||
                    preserveExpandedCardThroughPopupSettle
            )

    val suppressExpandedCardForPopup =
        trailerPlaybackTarget ==
            FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
            homePopupGlassEnvironment.catalogOptionsVisible &&
            !homePopupGlassEnvironment
                .preserveCatalogTrailerPlayback

    val upPressedModifier = if (onUpPressed != null) modifier.then(Modifier.onPreviewKeyEvent { event ->
        if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
            event.key == androidx.compose.ui.input.key.Key.DirectionUp) {
            onUpPressed()
            true
        } else false
    }) else modifier
    val suppressCardExpansionForHeroTrailer =
        effectiveAutoplayEnabled &&
            trailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.HERO_MEDIA
    val isSidebarExpanded = LocalSidebarExpanded.current
    val preserveSidebarTrailerPlayback =
        LocalPreserveSidebarTrailerPlayback.current
    val rootNavigationCollapseExpandedCard =
        LocalRootNavigationCollapseExpandedCard.current
    var rootNavigationPosterSettledForCollapse by remember(focusKey) {
        mutableStateOf(false)
    }
    LaunchedEffect(
        rootNavigationCollapseExpandedCard,
        expandedCatalogFocusKey,
        focusKey
    ) {
        if (
            rootNavigationCollapseExpandedCard &&
            expandedCatalogFocusKey == focusKey
        ) {
            rootNavigationPosterSettledForCollapse = false
            /*
             * TrailerPlayer/SurfaceView is removed immediately by the
             * playback gate below. Give Android and Compose three real
             * frames to detach the video surface and commit image content
             * before changing card geometry.
             */
            repeat(3) { withFrameNanos { } }
            rootNavigationPosterSettledForCollapse = true
        } else {
            rootNavigationPosterSettledForCollapse = false
        }
    }
    val rootNavigationCollapseGeometry =
        rootNavigationCollapseExpandedCard &&
            rootNavigationPosterSettledForCollapse &&
            expandedCatalogFocusKey == focusKey
    val sidebarFocusRestoreActive =
        LocalSidebarFocusRestoreActive.current

    /*
     * The Legacy sidebar's exact-focus restoration can briefly leave the
     * originating LazyRow scrolling after the parent focus handoff itself has
     * completed. Right-edge / anchored cards are especially likely to do this
     * because restoring focus can re-seat the row horizontally.
     *
     * Keep the EXISTING sidebar trailer handoff armed until this row's own
     * autoplay gate has recovered. effectiveAutoplayEnabled is false while
     * isRowScrolling, so its return to true is the row-local signal that the
     * restore-induced scroll has actually settled.
     */
    var preserveExpandedCardThroughSidebarSettle by remember(focusKey) {
        mutableStateOf(false)
    }

    LaunchedEffect(
        isSidebarExpanded,
        preserveSidebarTrailerPlayback,
        sidebarFocusRestoreActive,
        effectiveAutoplayEnabled,
        expandedCatalogFocusKey
    ) {
        if (expandedCatalogFocusKey != focusKey) {
            preserveExpandedCardThroughSidebarSettle = false
            return@LaunchedEffect
        }

        /*
         * MainActivity deliberately drops the preservation flag before a
         * root-route snapshot. The drawer is still open at that moment, so
         * clear the card-local settle latch immediately instead of waiting for
         * normal focus restoration. That gives the existing capture delay time
         * to record the collapsed card rather than a paused trailer frame.
         */
        if (
            isSidebarExpanded &&
            !preserveSidebarTrailerPlayback
        ) {
            preserveExpandedCardThroughSidebarSettle = false
            return@LaunchedEffect
        }

        if (
            preserveSidebarTrailerPlayback &&
            (
                isSidebarExpanded ||
                    sidebarFocusRestoreActive
            )
        ) {
            preserveExpandedCardThroughSidebarSettle = true
            return@LaunchedEffect
        }

        /*
         * Do not release while the row's scroll gate is still suppressing
         * autoplay. Once it becomes true again, normal playback owns the card
         * and the temporary sidebar handoff can disappear without a teardown.
         */
        if (
            !isSidebarExpanded &&
            !sidebarFocusRestoreActive &&
            effectiveAutoplayEnabled
        ) {
            preserveExpandedCardThroughSidebarSettle = false
        }
    }

    /*
     * If this exact expanded card was ALREADY playing when the Legacy sidebar
     * opened, preserve its expansion/player ownership through the visible
     * drawer, exact-focus restoration, and any row-local settling that follows.
     */
    val preserveExpandedCardForSidebarHandoff =
        trailerPlaybackTarget ==
            FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
            expandedCatalogFocusKey == focusKey &&
            (
                (
                    preserveSidebarTrailerPlayback &&
                    (
                        isSidebarExpanded ||
                            sidebarFocusRestoreActive
                    )
                ) ||
                    preserveExpandedCardThroughSidebarSettle
            )

    val isBackdropExpanded =
        !rootNavigationCollapseGeometry &&
        (
            effectiveExpandEnabled ||
                preserveExpandedCardForPopupHandoff ||
                preserveExpandedCardForSidebarHandoff
        ) &&
            expandedCatalogFocusKey == focusKey &&
            !suppressCardExpansionForHeroTrailer &&
            !suppressExpandedCardForPopup

    val playTrailerInExpandedCard =
        !rootNavigationCollapseExpandedCard &&
            (
                effectiveAutoplayEnabled ||
                    preserveExpandedCardForPopupHandoff ||
                    preserveExpandedCardForSidebarHandoff
            ) &&
            (!isSidebarExpanded || preserveSidebarTrailerPlayback) &&
            trailerPlaybackTarget ==
                FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
            isBackdropExpanded &&
            !suppressExpandedCardForPopup
    val trailerPreviewUrl = if (playTrailerInExpandedCard) expandedTrailerPreviewUrl else null
    val trailerPreviewAudioUrl = if (playTrailerInExpandedCard) expandedTrailerPreviewAudioUrl else null

    Box(modifier = upPressedModifier) {
    ModernCarouselCard(
        item = item,
        useLandscapePosters = useLandscapePosters,
        perCatalogLandscape = perCatalogLandscape,
        keepLogoDuringTrailer = fixedXlGeometry,
        brandingItemKey = brandingItemKey,
        heroMetadataLarge = heroMetadataLarge,
        showLabels = showLabels,
        cardCornerRadius = posterCardCornerRadius,
        shimmerTranslateState = shimmerTranslateState,
        cardWidth = modernCatalogCardWidth,
        cardHeight = modernCatalogCardHeight,
        expandedCardHeight =
            if (useLandscapePosters) {
                landscapeTrailerExpandedHeight
            } else {
                modernCatalogCardHeight
            },
        focusedPosterBackdropExpandEnabled =
            if (fixedXlGeometry) false else if (useLandscapePosters) {
                expandLandscapePostersEnabled &&
                    effectiveAutoplayEnabled &&
                    trailerPlaybackTarget ==
                        FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD
            } else {
                effectiveExpandEnabled
            },
        isBackdropExpanded = isBackdropExpanded,
        playTrailerInExpandedCard = playTrailerInExpandedCard,
        preserveExpandedCardVisualForSidebarHandoff =
            preserveExpandedCardForSidebarHandoff,
        preserveExpandedCardVisualForPopupHandoff =
            preserveExpandedCardForPopupHandoff,
        trailerPlaybackTarget = trailerPlaybackTarget,
        focusedPosterBackdropTrailerMuted = focusedPosterBackdropTrailerMuted,
        trailerPreviewUrl = trailerPreviewUrl,
        trailerPreviewAudioUrl = trailerPreviewAudioUrl,
        isWatched = isWatched,
        isNewSeason =
            item.isNewSeason &&
                !(
                    hideNewSeasonBadge &&
                        item.metaPreview
                            ?.behaviorHints
                            ?.comingSoon == true
                ),
        releaseReminderBadge = item.releaseReminderBadge,
        showHeavyOverlays = showHeavyOverlays,
        heavyOverlayAlpha = heavyOverlayAlpha,
        cardDepthAlpha = cardDepthAlpha,
        focusRequester = requester,
        onFocused = remember(focusKey, payload, onFocused, onItemFocus, onPreloadAdjacentItem, onCatalogSelectionFocused) {
            {
                onFocused()
                item.metaPreview?.let { onItemFocus(it) }
                onPreloadAdjacentItem()
                onCatalogSelectionFocused(
                    FocusedCatalogSelection(
                        focusKey = focusKey,
                        payload = payload
                    )
                )
            }
        },
        onClick = remember(payload, onNavigateToDetail) {
            {
                onNavigateToDetail(
                    payload.detailNavigationId,
                    payload.itemType,
                    payload.addonBaseUrl
                )
            }
        },
        onLongPress = onLongPress,
        onBackdropInteraction = onBackdropInteraction,
        suppressSelectBackdropTimerReset = suppressCardExpansionForHeroTrailer,
        onTrailerEnded = remember(onExpandedCatalogFocusKeyChange) { { onExpandedCatalogFocusKeyChange(null) } },
        isNearRowEnd = isNearRowEnd,
        onUpPressed = onUpPressed
    )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ModernRowSection(
    row: HeroCarouselRow,
    doubleLeftRowShortcutEnabled: Boolean = false,
    myListSlotGeneration: Int = 0,
    forceContinueWatchingRestoreToStart: Boolean = false,
    continueWatchingRestoreTargetIndex: Int = 0,
    showHeavyOverlays: Boolean = true,
    heavyOverlayAlpha: State<Float>,
    cardDepthAlpha: State<Float>,
    rowTitleBottom: Dp,
    hideNewSeasonBadge: Boolean = false,
    defaultBringIntoViewSpec: BringIntoViewSpec,
    focusStateCatalogRowScrollStates: Map<String, Int>,
    uiCaches: ModernHomeUiCaches,
    pendingRowFocus: PendingRowFocusHolder,
    onPendingRowFocusCleared: () -> Unit,
    onRowItemFocused: (String, Int, Boolean, Boolean) -> Unit,
    useLandscapePosters: Boolean,
    heroMetadataLarge: Boolean,
    perCatalogLandscape: Boolean = false,
    xlPortraitMetadata: Boolean = true,
    showLabels: Boolean,
    posterCardCornerRadius: Dp,
    focusedPosterBackdropTrailerMuted: Boolean,
    effectiveExpandEnabled: Boolean,
    effectiveAutoplayEnabled: Boolean,
    expandLandscapePostersEnabled: Boolean,
    trailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    expandedCatalogFocusKey: String?,
    expandedTrailerPreviewUrl: String?,
    expandedTrailerPreviewAudioUrl: String?,
    modernCatalogCardWidth: Dp,
    modernCatalogCardHeight: Dp,
    landscapeTrailerExpandedHeight: Dp,
    continueWatchingCardWidth: Dp,
    continueWatchingCardHeight: Dp,
    continueWatchingCardStyle: ContinueWatchingCardStyle,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingOptions: (ContinueWatchingItem) -> Unit,
    numberStyle: NumberStyle = NumberStyle.OFF,
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit,
    onItemFocus: (MetaPreview) -> Unit,
    onPreloadAdjacentItem: (MetaPreview) -> Unit,
    onCatalogSelectionFocused: (FocusedCatalogSelection) -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    onLoadMoreCatalog: (String, String, String) -> Unit,
    onBackdropInteraction: () -> Unit,
    onExpandedCatalogFocusKeyChange: (String?) -> Unit,
    useThemeColorForNumbers: Boolean = false,
    isFirstRow: Boolean = false,
    isSecondRow: Boolean = false,
    onRequestCarouselFocus: () -> Unit = {},
    catalogSlideAnimatable: Animatable<Float, AnimationVector1D>? = null,
    xlArtworkPresentation: XlArtworkPresentation? = null,
    onHeaderMeasured: (Float) -> Unit = {},
    onXlRowMeasured: (Dp, Dp) -> Unit = { _, _ -> },
    onOrdinaryRowMeasured: ((Dp) -> Unit)? = null,
    posterFadeViewport: HomePosterFadeViewport? = null,
    xlNavigationFrozen: Boolean = false,
    xlMenuBadgeOwner: () -> Boolean = { false }
) {
    if (row.isXl && row.items.isNotEmpty()) {
        ModernXlRowSection(
            row = row,
            slotGeneration = myListSlotGeneration,
            uiCaches = uiCaches,
            pendingRowFocus = pendingRowFocus,
            savedRowIndices = focusStateCatalogRowScrollStates,
            onPendingRowFocusCleared = onPendingRowFocusCleared,
            onRowItemFocused = onRowItemFocused,
            rowTitleBottom = rowTitleBottom,
            heroMetadataLarge = heroMetadataLarge,
            portraitMetadata = xlPortraitMetadata,
            cornerRadius = posterCardCornerRadius,
            autoplayEnabled = effectiveAutoplayEnabled,
            muted = focusedPosterBackdropTrailerMuted,
            expandedFocusKey = expandedCatalogFocusKey,
            trailerUrl = expandedTrailerPreviewUrl,
            trailerAudioUrl = expandedTrailerPreviewAudioUrl,
            heavyOverlayAlpha = heavyOverlayAlpha,
            cardDepthAlpha = cardDepthAlpha,
            hideNewSeasonBadge = hideNewSeasonBadge,
            onItemFocus = onItemFocus,
            onPreloadAdjacentItem = onPreloadAdjacentItem,
            onCatalogSelectionFocused = onCatalogSelectionFocused,
            onNavigateToDetail = onNavigateToDetail,
            onLoadMoreCatalog = onLoadMoreCatalog,
            onCatalogItemLongPress = onCatalogItemLongPress,
            onBackdropInteraction = onBackdropInteraction,
            onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChange,
            useThemeColorForNumbers = useThemeColorForNumbers,
            doubleLeftRowShortcutEnabled = doubleLeftRowShortcutEnabled,
            artworkPresentation = xlArtworkPresentation,
            navigationFrozen = xlNavigationFrozen,
            menuBadgeOwner = xlMenuBadgeOwner,
            onUpPressed = if (isFirstRow) onRequestCarouselFocus else null,
            onHeaderMeasured = onHeaderMeasured,
            onRowMeasured = onXlRowMeasured
        )
        return
    }
    val focusedItemByRow = uiCaches.focusedItemByRow
    val itemFocusRequesters = uiCaches.itemFocusRequesters
    val sidebarOpenRequest = LocalSidebarOpenRequest.current
    val rowListStates = uiCaches.rowListStates
    val loadMoreRequestedTotals = uiCaches.loadMoreRequestedTotals

    /*
     * Double-Left is intentionally row-local.
     *
     * This keeps ordinary Left navigation, item-0 sidebar handoff and the
     * actual LazyRow geometry in one place instead of teaching the vertical
     * Home boundary how horizontal rows work.
     */
    val doubleLeftScope = rememberCoroutineScope()
    val doubleLeftDensity = LocalDensity.current

    val doubleLeftInProgress =
        remember(row.key) {
            java.util.concurrent.atomic.AtomicBoolean(false)
        }

    val doubleLeftLastReleaseMs =
        remember(row.key) {
            java.util.concurrent.atomic.AtomicLong(0L)
        }

    val doubleLeftLastReleaseStartedAfterFirst =
        remember(row.key) {
            java.util.concurrent.atomic.AtomicBoolean(false)
        }

    val doubleLeftCurrentPressEligible =
        remember(row.key) {
            java.util.concurrent.atomic.AtomicBoolean(false)
        }

    val doubleLeftCurrentPressStartedAfterFirst =
        remember(row.key) {
            java.util.concurrent.atomic.AtomicBoolean(false)
        }

    /*
     * Only the rendered item provider becomes sparse during a long return.
     * row.items itself remains canonical.
     *
     * This is important because:
     * - numbered rows need their ORIGINAL rank
     * - Continue Watching keys include their ORIGINAL slot
     * - My List keys include their ORIGINAL slot
     */
    var doubleLeftCompressedItems by
        remember(row.key) {
            mutableStateOf<List<ModernCarouselItem>?>(null)
        }

    val rowItemsForRendering =
        doubleLeftCompressedItems ?: row.items

    val originalIndexByItemKey =
        remember(row.items) {
            buildMap<String, Int>(row.items.size) {
                row.items.forEachIndexed { index, item ->
                    put(item.key, index)
                }
            }
        }

    /*
     * A focused skeleton must remain the focus owner while its real card is
     * composed. Removing the skeleton first lets Compose choose a card in a
     * different row and scroll the vertical list before restoration can run.
     */
    var focusedSkeletonProxyIndex by remember(
        row.key
    ) {
        mutableStateOf<Int?>(
            null
        )
    }

    /*
     * PATCH_STABLE_ROW_PARENT_FOCUS_RESTORER_V4
     *
     * This stable parent owns row restoration across row-content
     * changes, including skeleton-to-loaded transitions.
     */
    val stableRowRestoreIndex =
        if (row.items.isNotEmpty()) {
            if (
                row.key == "continue_watching" &&
                forceContinueWatchingRestoreToStart
            ) {
                continueWatchingRestoreTargetIndex
                    .coerceIn(
                        0,
                        row.items.lastIndex
                    )
            } else {
                (
                    uiCaches
                        .lastActuallyFocusedIndexByRow[
                            row.key
                        ]
                        ?: focusedItemByRow[
                            row.key
                        ]
                        ?: rowListStates[
                            row.key
                        ]
                            ?.firstVisibleItemIndex
                        ?: focusStateCatalogRowScrollStates[
                            row.key
                        ]
                        ?: 0
                ).coerceIn(
                    0,
                    row.items.lastIndex
                )
            }
        } else {
            null
        }

    val stableRowRestoreRequester =
        stableRowRestoreIndex
            ?.let { index ->
                row.items
                    .getOrNull(index)
                    ?.key
                    ?.let { itemKey ->
                        uiCaches.requesterFor(
                            row.key,
                            itemKey
                        )
                    }
            }

    val measuredRowDensity = LocalDensity.current
    Column(
        modifier = Modifier.focusRestorer {
            stableRowRestoreRequester
                ?: FocusRequester.Default
        }.then(if (onOrdinaryRowMeasured != null) Modifier.onSizeChanged {
            onOrdinaryRowMeasured(with(measuredRowDensity) { it.height.toDp() })
        } else Modifier)
    ) {
        val titleMediumStyle = MaterialTheme.typography.titleMedium
        val rowTitleStyle = remember(titleMediumStyle) {
            titleMediumStyle.copy(fontWeight = FontWeight.SemiBold)
        }
        Text(
            text = row.title,
            style = rowTitleStyle,
            color = NuvioColors.TextPrimary,
            modifier = Modifier
                .onSizeChanged { onHeaderMeasured(it.height.toFloat()) }
                .then(
                    if (isFirstRow && !row.landscapePosters &&
                        row.key != "continue_watching"
                    ) Modifier.heightIn(min = 40.dp)
                    else Modifier
                )
                .padding(
                    start = 52.dp,
                    bottom = rowTitleBottom
                )
        )

        val isCwRow = row.key == "continue_watching"
        val skeletonCardWidth = if (isCwRow) continueWatchingCardWidth else modernCatalogCardWidth
        val skeletonCardHeight = if (isCwRow) continueWatchingCardHeight else modernCatalogCardHeight

        var enrichmentTimeoutReached by rememberSaveable(key = "enrich_timeout_${row.key}") { mutableStateOf(false) }
        LaunchedEffect(row.key, row.items.isNotEmpty()) {
            if (row.items.isNotEmpty() && !row.enrichmentReady && !enrichmentTimeoutReached) {
                /*
                 * The 80% completion threshold is the normal row-release
                 * path. This shorter fallback prevents a few unresolved
                 * titles from holding the row indefinitely.
                 */
                kotlinx.coroutines.delay(4_000L)
                enrichmentTimeoutReached = true
            }
        }
        val showSkeleton = (row.items.isEmpty() && row.isLoading) ||
            (row.items.isNotEmpty() && !row.enrichmentReady && !enrichmentTimeoutReached)

        /*
         * Keep only the focused skeleton proxy alive during the handoff. Its
         * outer layout collapses to zero and becomes invisible, while the real
         * LazyRow is composed at the exact same vertical position underneath.
         */
        val retainSkeletonForHandoff =
            !showSkeleton &&
                focusedSkeletonProxyIndex != null

        if (
            showSkeleton ||
            retainSkeletonForHandoff
        ) {
            val rowShimmerTranslateState =
                rememberPosterShimmerTranslateState()

            ModernSkeletonRow(
                posterFadeViewport = posterFadeViewport,
                rowKey = row.key,
                cardWidth = skeletonCardWidth,
                cardHeight = skeletonCardHeight,
                cornerRadius = posterCardCornerRadius,
                shimmerTranslateState = rowShimmerTranslateState,
                isFirstRow = isFirstRow,
                isContinueWatchingRow = isCwRow,
                uiCaches = uiCaches,
                pendingRowFocus = pendingRowFocus,
                onRowItemFocused = onRowItemFocused,
                retainForHandoff =
                    retainSkeletonForHandoff,
                onFocusProxyChanged = {
                    index,
                    focused ->

                    if (focused) {
                        focusedSkeletonProxyIndex =
                            index
                    } else if (
                        !retainSkeletonForHandoff &&
                        focusedSkeletonProxyIndex ==
                            index
                    ) {
                        focusedSkeletonProxyIndex =
                            null
                    }
                },
                onRequestCarouselFocus =
                    onRequestCarouselFocus
            )

            if (showSkeleton) {
                return
            }
        }

        /*
         * The real row is now in the same composition while the invisible
         * skeleton still owns focus. Request the matching real card only after
         * one measure frame, and suppress automatic horizontal repositioning.
         */
        LaunchedEffect(
            showSkeleton,
            focusedSkeletonProxyIndex,
            row.key,
            row.items.size
        ) {
            if (showSkeleton) {
                return@LaunchedEffect
            }

            val handoffIndex =
                focusedSkeletonProxyIndex
                    ?: return@LaunchedEffect

            withFrameNanos { }

            if (
                showSkeleton ||
                focusedSkeletonProxyIndex !=
                    handoffIndex ||
                row.items.isEmpty()
            ) {
                return@LaunchedEffect
            }

            pendingRowFocus.key =
                row.key
            pendingRowFocus.index =
                handoffIndex.coerceIn(
                    0,
                    row.items.lastIndex
                )
            pendingRowFocus
                .suppressBringIntoView =
                true
            pendingRowFocus.nonce++
        }

        // Loaded rows have no animation clock. Each visible placeholder owns
        // its clock only until the artwork loads (skeleton rows share theirs).

        val retainedRealFocusIndex =
            uiCaches.lastActuallyFocusedIndexByRow[row.key]

        /*
         * A player return can structurally remove the focused CW title while
         * Home is still behind its opaque return curtain. In that case the
         * numeric focus target alone is not enough: an existing LazyListState
         * can still carry the old positive pixel offset and leave item 0
         * partially offscreen.
         *
         * Seed a newly-created state at the exact target with offset 0, and
         * perform the same non-animated snap for an already-existing state.
         * The Home return curtain remains opaque through the following frame,
         * so the user never sees this correction.
         */
        val forcedContinueWatchingViewportIndex =
            if (
                row.key == "continue_watching" &&
                forceContinueWatchingRestoreToStart &&
                row.items.isNotEmpty()
            ) {
                continueWatchingRestoreTargetIndex.coerceIn(
                    0,
                    row.items.lastIndex
                )
            } else {
                null
            }

        val rowListState = rowListStates.getOrPut(row.key) {
            LazyListState(
                firstVisibleItemIndex =
                    forcedContinueWatchingViewportIndex
                        ?: retainedRealFocusIndex
                        ?: focusStateCatalogRowScrollStates[row.key]
                        ?: 0,
                firstVisibleItemScrollOffset =
                    if (
                        forcedContinueWatchingViewportIndex != null ||
                        retainedRealFocusIndex != null
                    ) {
                        0
                    } else {
                        focusStateCatalogRowScrollStates[
                            "${row.key}::offset"
                        ] ?: 0
                    }
            )
        }

        LaunchedEffect(
            forceContinueWatchingRestoreToStart,
            forcedContinueWatchingViewportIndex,
            rowListState
        ) {
            val targetIndex =
                forcedContinueWatchingViewportIndex
                    ?: return@LaunchedEffect

            rowListState.scrollToItem(
                targetIndex,
                0
            )
        }

        // Detect last partially-clipped item (first row only) for edge fade effect

        // Read animatable value in composition — only first row reads it, so only first row recomposes during transition
        // Rows stay at full alpha during the platform transition: the fade is
        // now performed once by the black overlay over the whole composite in
        // ModernHomeContent. Fading rows here too would darken them twice.
        val parentAlpha = 1f
        val prevAlpha = remember { androidx.compose.runtime.mutableFloatStateOf(parentAlpha) }
        val isFadingIn = parentAlpha > prevAlpha.floatValue
        prevAlpha.floatValue = parentAlpha

        val isRowScrolling by remember(rowListState) {
            derivedStateOf { rowListState.isScrollInProgress }
        }

        val currentRowState = rememberUpdatedState(row)
        val loadMoreCatalogId = row.catalogId
        val loadMoreAddonId = row.addonId
        val loadMoreApiType = row.apiType
        val canObserveLoadMore =
            doubleLeftCompressedItems == null &&
            row.hasMore &&
            !loadMoreCatalogId.isNullOrBlank() &&
            !loadMoreAddonId.isNullOrBlank() &&
            !loadMoreApiType.isNullOrBlank()

        LaunchedEffect(row.key) {
            snapshotFlow { Triple(pendingRowFocus.nonce, pendingRowFocus.key, pendingRowFocus.index) }
                .collectLatest { (nonce, pendingKey, pendingIndex) ->
            val liveItems = currentRowState.value.items
            if (pendingKey != row.key) return@collectLatest

            if (pendingRowFocus.verifiedCatalogRestorePending) {
                return@collectLatest
            }

            val targetIndex = (pendingIndex ?: 0)
                .coerceIn(0, (liveItems.size - 1).coerceAtLeast(0))
            val targetItemKey = liveItems.getOrNull(targetIndex)?.key ?: return@collectLatest
            val requester = uiCaches.requesterFor(row.key, targetItemKey)
            var didFocus = false
            var attemptsRemaining = 20

            fun requestStillCurrent(): Boolean =
                pendingRowFocus.nonce == nonce &&
                    pendingRowFocus.key == row.key &&
                    pendingRowFocus.index == pendingIndex

            while (!didFocus && attemptsRemaining-- > 0) {
                if (!requestStillCurrent()) return@collectLatest
                // The row state normally survives navigation to Details.
                // Restore focus in place first so returning does not reposition
                // a row that already displays the correct item.
                didFocus = runCatching {
                    requester.requestFocus()
                }.getOrDefault(false)

                if (!didFocus) {
                    // The target is not composed. Place it at the same
                    // left-aligned position used by normal D-pad navigation,
                    // wait for layout, and retry.
                    runCatching { rowListState.scrollToItem(targetIndex, 0) }
                    withFrameNanos { }
                }
            }
            if (!didFocus) {
                if (!requestStillCurrent()) return@collectLatest

                val fallbackIndex = targetIndex
                    .coerceIn(0, (liveItems.size - 1).coerceAtLeast(0))
                val fallbackItemKey = liveItems.getOrNull(fallbackIndex)?.key
                didFocus = fallbackItemKey != null && runCatching {
                    uiCaches.requesterFor(row.key, fallbackItemKey).requestFocus()
                }.getOrDefault(false)
            }
            if (didFocus) {
                if (
                    pendingRowFocus.suppressBringIntoView &&
                    pendingRowFocus.key == row.key
                ) {
                    withFrameNanos { }
                    withFrameNanos { }
                }
                if (pendingRowFocus.nonce == nonce && pendingRowFocus.key == row.key)
                    onPendingRowFocusCleared()
            }
                }
        }

        if (canObserveLoadMore) {
            LaunchedEffect(
                row.key,
                rowListState,
                canObserveLoadMore
            ) {
                snapshotFlow {
                    val layoutInfo = rowListState.layoutInfo
                    val total = layoutInfo.totalItemsCount
                    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    lastVisible to total
                }
                    .distinctUntilChanged()
                    .collect { (lastVisible, total) ->
                        if (total <= 0) return@collect
                        val rowState = currentRowState.value
                        val isNearEnd = lastVisible >= total - 4
                        if (!isNearEnd) {
                            loadMoreRequestedTotals.remove(rowState.key)
                            return@collect
                        }
                        val lastRequestedTotal = loadMoreRequestedTotals[rowState.key]
                        if (rowState.hasMore &&
                            !rowState.isLoading &&
                            lastRequestedTotal != total
                        ) {
                            loadMoreRequestedTotals[rowState.key] = total
                            onLoadMoreCatalog(
                                loadMoreCatalogId,
                                loadMoreAddonId,
                                loadMoreApiType
                            )
                        }
                    }
            }
        }

        val density = LocalDensity.current
        val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx().toFloat() }
        val rowStartPadding = 52.dp

        // End-of-row scroll travel padding (portrait expand modes only).
        // Landscape posters already handle this correctly — leave them alone.
        //
        // Strategy: pre-grow the end contentPadding as soon as the 2nd-to-last card
        // becomes visible — well before focus reaches the last card. This guarantees
        // the last card always has a full card-width + gap of scroll travel, so it
        // slides at the same speed and duration as every other card rather than
        // snapping across a short remaining distance.
        val canExpand =
            if (useLandscapePosters) {
                expandLandscapePostersEnabled &&
                    effectiveAutoplayEnabled &&
                    trailerPlaybackTarget ==
                        FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD
            } else {
                effectiveExpandEnabled
            }

        /*
         * Portrait cards already sit at their final expanded height and only
         * widen to 16:9. Landscape trailer cards grow vertically as well.
         *
         * The landscape target is exactly the user's portrait-card height,
         * using the same current Poster Settings-derived geometry.
         */
        val expandedCardHeightTarget =
            if (useLandscapePosters) {
                landscapeTrailerExpandedHeight
            } else {
                modernCatalogCardHeight
            }

        val expandedCardWidthTarget =
            expandedCardHeightTarget * (16f / 9f)

        val expansionDelta =
            if (canExpand) {
                (expandedCardWidthTarget - modernCatalogCardWidth)
                    .coerceAtLeast(0.dp)
            } else {
                0.dp
            }

        // When platform parallax is active, the layout is measured wider by
        // catalogSlideDistancePx. Add equivalent dp to end padding so the expanded
        // card doesn't clip against the real screen edge.
        val parallaxExtraPadding = if (catalogSlideAnimatable != null) {
            with(density) { (screenWidthPx * 0.15f).toDp() }
        } else 0.dp
        // Resting end padding matches the non-expand margin: the last card sits
        // near the screen edge like in non-autotrailer mode. Clip avoidance for
        // end-of-row expansion is handled by the leftward overflow scroll below
        // instead of reserved empty track.
        val endPaddingTarget = rowStartPadding + parallaxExtraPadding
        val animatedEndPadding by animateDpAsState(
            targetValue = endPaddingTarget,
            animationSpec = tween(durationMillis = 200),
            label = "rowEndPadding_${row.key}"
        )


        // For numbered rows, increase item spacing to accommodate the large number overlay
        val isNumbered = numberStyle != NumberStyle.OFF
        val numberedRowSpacing = if (isNumbered) {
            if (useLandscapePosters) (modernCatalogCardWidth * 0.30f).coerceAtLeast(12.dp)
            else (modernCatalogCardWidth * 0.64f).coerceAtLeast(12.dp)
        } else 12.dp

        // Pre-measure number widths once at row level for stable sizing across all items
        val numberFontSizeRow = androidx.compose.ui.unit.TextUnit(
            if (useLandscapePosters) modernCatalogCardHeight.value * 0.80f else modernCatalogCardHeight.value * 0.55f,
            androidx.compose.ui.unit.TextUnitType.Sp
        )
        val numberBaseStyleRow = androidx.compose.ui.text.TextStyle(
            fontSize = numberFontSizeRow,
            fontWeight = androidx.compose.ui.text.font.FontWeight.W500,
            color = androidx.compose.ui.graphics.Color(0xFF888888)
        )
        // Ranking widths are used only by numbered rows. Avoid text layout
        // during composition/prefetch of ordinary catalog and Continue Watching rows.
        val rowTextMeasurer = if (isNumbered) {
            androidx.compose.ui.text.rememberTextMeasurer()
        } else {
            null
        }
        val oneDigitWidth = remember(numberBaseStyleRow, rowTextMeasurer) {
            rowTextMeasurer?.measure("1", numberBaseStyleRow)?.size?.width ?: 0
        }
        val doubleDigitWidth = remember(numberBaseStyleRow, rowTextMeasurer) {
            rowTextMeasurer?.measure("88", numberBaseStyleRow)?.size?.width ?: 0
        }
        val tripleDigitWidth = remember(numberBaseStyleRow, rowTextMeasurer) {
            rowTextMeasurer?.measure("888", numberBaseStyleRow)?.size?.width ?: 0
        }

        val numberedRowStartPadding = if (isNumbered) {
            val singleDigitDp = with(density) { oneDigitWidth.toDp() }
            val overlapDp = modernCatalogCardWidth * 0.10f
            rowStartPadding + (singleDigitDp - overlapDp) - 16.dp
        } else rowStartPadding

        val useCenteredScroll = false

        /*
         * The Legacy sidebar restores actual focus directly to the previously
         * focused poster. That focus event must not reposition an already-
         * positioned LazyRow. This is the same policy used by the existing
         * pendingRowFocus suppressBringIntoView handoffs.
         */
        val suppressSidebarRestoreBringIntoView =
            !LocalSidebarExpanded.current &&
                LocalSidebarFocusRestoreActive.current

        val suppressCatalogPopupRestoreBringIntoView =
            LocalHomePopupGlassEnvironment.current
                .catalogOptionsFocusRestoreActive

        val horizontalBringIntoViewSpec = remember(
            density,
            defaultBringIntoViewSpec,
            useCenteredScroll,
            screenWidthPx,
            numberedRowStartPadding,
            suppressSidebarRestoreBringIntoView,
            suppressCatalogPopupRestoreBringIntoView
        ) {
            // Numbered rows include leading space for the overlapping number.
            // Preserve that natural position instead of pulling the poster
            // left to the non-numbered row margin.
            val parentStartOffsetPx =
                with(density) { numberedRowStartPadding.roundToPx() }
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            object : BringIntoViewSpec {
                /*
                 * Match the official beta's horizontal Home motion while
                 * preserving Enhanced's existing alignment and parallax-aware
                 * distance calculations below.
                 */
                override val scrollAnimationSpec: AnimationSpec<Float> =
                    defaultBringIntoViewSpec.scrollAnimationSpec

                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float
                ): Float {
                    if (
                        suppressSidebarRestoreBringIntoView ||
                        suppressCatalogPopupRestoreBringIntoView ||
                        (
                            pendingRowFocus.suppressBringIntoView &&
                            pendingRowFocus.key == row.key
                        )
                    ) {
                        return 0f
                    }

                    // Clamp containerSize to real screen width — parallax layout modifier
                    // widens the measured container, but scroll calculations must use
                    // the actual visible screen width for correct end padding behavior.
                    val effectiveContainerSize = containerSize.coerceAtMost(screenWidthPx)
                    val childSize = abs(size)
                    val targetForLeadingEdge = if (useCenteredScroll) {
                        val centeredTarget = (effectiveContainerSize - childSize) / 2f
                        centeredTarget.coerceAtLeast(parentStartOffsetPx.toFloat())
                    } else {
                        val childSmallerThanParent = childSize <= effectiveContainerSize
                        val initialTarget = parentStartOffsetPx.toFloat()
                        val spaceAvailable = effectiveContainerSize - initialTarget
                        if (childSmallerThanParent && spaceAvailable < childSize) {
                            effectiveContainerSize - childSize
                        } else {
                            initialTarget
                        }
                    }
                    return offset - targetForLeadingEdge
                }
            }
        }

        val anchoredExpandSink = remember { mutableStateOf<((Float) -> Unit)?>(null) }
        // Leftward expansion near the row end (any card size, numbered or
        // plain rows). LazyList item offsets are CONTENT coordinates: origin
        // after the start contentPadding, which is numberedRowStartPadding for
        // this row. Convert to screen via +startPadPx, target the standard
        // margin from the real screen edge, floor at the resting edge so a
        // card resting closer than the margin is never pushed rightward. The
        // per-frame loop follows the width spring by construction and handles
        // late expansion (slow trailer resolution); it lives until the expand
        // key changes (collapse/refocus cancels the LaunchedEffect).
        if (canExpand) {
            androidx.compose.runtime.LaunchedEffect(expandedCatalogFocusKey) {
                val key = expandedCatalogFocusKey ?: return@LaunchedEffect
                val expandedItemIndex = row.items.indexOfFirst {
                    (it.payload as? ModernPayload.Catalog)?.focusKey == key
                }
                if (expandedItemIndex < 0) return@LaunchedEffect

                val expandedItem = row.items[expandedItemIndex]

                /*
                 * Normal catalog rows use item.key as their LazyRow identity,
                 * so preserve the existing key-based lookup unchanged.
                 *
                 * My List intentionally uses generation-scoped slot keys to
                 * protect dynamic add/remove/reorder behavior. Its LazyRow key
                 * therefore differs from expandedItem.key, so use the current
                 * row index only for that row's layout lookup.
                 *
                 * This does NOT change My List's LazyRow keys, item identity,
                 * provider data, focus keys, or Trakt/Simkl synchronization.
                 */
                val info = rowListState.layoutInfo.visibleItemsInfo
                    .firstOrNull { visibleItem ->
                        if (row.key == HomeViewModel.MY_LIST_CATALOG_KEY) {
                            visibleItem.index == expandedItemIndex
                        } else {
                            visibleItem.key == expandedItem.key
                        }
                    }
                    ?: return@LaunchedEffect
                val cardWidthRestPx = with(density) { modernCatalogCardWidth.toPx() }
                val expandedWidthPx = with(density) { expandedCardWidthTarget.toPx() }
                val marginPx = with(density) { rowStartPadding.roundToPx() }.toFloat()
                val startPadPx = with(density) { numberedRowStartPadding.roundToPx() }.toFloat()
                val restingRightEdgeContent = (info.offset + info.size).toFloat()
                val marginTargetContent = screenWidthPx - marginPx - startPadPx
                val expansionDeltaPx = expandedWidthPx - cardWidthRestPx
                // Anchor only when rightward growth would cross the standard
                // margin; mid-row cards keep their existing expansion untouched.
                if (restingRightEdgeContent + expansionDeltaPx <= marginTargetContent) return@LaunchedEffect
                val slotPadPx = (info.size - cardWidthRestPx).toFloat()
                val itemIndex = info.index
                // Publish the pin sink. The card drives its own width animation
                // (it alone knows the exact frame expansion begins) and calls
                // this every frame with its current width; we pin the item start
                // so start + width == the resting right edge. Both the card's
                // width write and this request live in the card's per-frame
                // snapshot, so one measure pass sees them together — anchored
                // from frame zero, no takeover frame.
                anchoredExpandSink.value = { widthPx ->
                    rowListState.requestScrollToItem(
                        itemIndex,
                        Math.round(restingRightEdgeContent - slotPadPx - widthPx)
                    )
                }
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    anchoredExpandSink.value = null
                }
            }
        }

        CompositionLocalProvider(
            LocalBringIntoViewSpec provides horizontalBringIntoViewSpec,
            LocalAnchoredExpandSink provides anchoredExpandSink
        ) {
            LazyRow(
                state = rowListState,
                modifier = Modifier
                    .homePosterFade(posterFadeViewport, row.key)
                    .onPreviewKeyEvent { event ->
                        val native =
                            event.nativeKeyEvent

                        val isLeft =
                            event.key ==
                                androidx.compose.ui.input.key.Key.DirectionLeft

                        val isDpad =
                            event.key ==
                                androidx.compose.ui.input.key.Key.DirectionUp ||
                                event.key ==
                                    androidx.compose.ui.input.key.Key.DirectionDown ||
                                isLeft ||
                                event.key ==
                                    androidx.compose.ui.input.key.Key.DirectionRight

                        /*
                         * While the automated return owns this LazyRow, do not
                         * let another D-pad event start a competing focus or
                         * BringIntoView mutation.
                         */
                        if (
                            doubleLeftInProgress.get() &&
                            isDpad
                        ) {
                            true
                        } else if (
                            isFirstRow &&
                            event.type ==
                                androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                            event.key ==
                                androidx.compose.ui.input.key.Key.DirectionUp
                        ) {
                            /*
                             * Up cannot become the first half of a stale
                             * Double-Left gesture.
                             */
                            doubleLeftLastReleaseMs.set(0L)
                            doubleLeftLastReleaseStartedAfterFirst.set(false)
                            doubleLeftCurrentPressEligible.set(false)
                            doubleLeftCurrentPressStartedAfterFirst.set(false)

                            onRequestCarouselFocus()
                            true
                        } else {
                            /*
                             * Any other D-pad DOWN cancels an armed Left tap.
                             * Left repeats also cancel it: a held key must never
                             * masquerade as a double tap.
                             */
                            if (
                                isDpad &&
                                !isLeft &&
                                event.type ==
                                    androidx.compose.ui.input.key.KeyEventType.KeyDown
                            ) {
                                doubleLeftLastReleaseMs.set(0L)
                                doubleLeftLastReleaseStartedAfterFirst.set(false)
                                doubleLeftCurrentPressEligible.set(false)
                                doubleLeftCurrentPressStartedAfterFirst.set(false)
                            }

                            var consumedByDoubleLeft =
                                false

                            if (
                                doubleLeftRowShortcutEnabled &&
                                isLeft &&
                                event.type ==
                                    androidx.compose.ui.input.key.KeyEventType.KeyDown
                            ) {
                                val focusedIndex =
                                    focusedItemByRow[row.key] ?: 0

                                if (native.repeatCount > 0) {
                                    /*
                                     * Held Left remains ordinary held-Left.
                                     */
                                    doubleLeftLastReleaseMs.set(0L)
                                    doubleLeftLastReleaseStartedAfterFirst.set(false)
                                    doubleLeftCurrentPressEligible.set(false)
                                    doubleLeftCurrentPressStartedAfterFirst.set(false)
                                } else {
                                    val startedAfterFirst =
                                        focusedIndex > 0

                                    val now =
                                        android.os.SystemClock.elapsedRealtime()

                                    val previousRelease =
                                        doubleLeftLastReleaseMs.getAndSet(0L)

                                    val previousStartedAfterFirst =
                                        doubleLeftLastReleaseStartedAfterFirst
                                            .getAndSet(false)

                                    val gapMs =
                                        now - previousRelease

                                    val isDoubleLeft =
                                        previousRelease > 0L &&
                                            previousStartedAfterFirst &&
                                            startedAfterFirst &&
                                            gapMs >= 0L &&
                                            gapMs <=
                                                HOME_DOUBLE_UP_GAP_MS

                                    doubleLeftCurrentPressEligible
                                        .set(!isDoubleLeft)

                                    doubleLeftCurrentPressStartedAfterFirst
                                        .set(startedAfterFirst)

                                    if (
                                        isDoubleLeft &&
                                        row.items.isNotEmpty()
                                    ) {
                                        doubleLeftCurrentPressEligible
                                            .set(false)

                                        doubleLeftCurrentPressStartedAfterFirst
                                            .set(false)

                                        doubleLeftInProgress.set(true)

                                        /*
                                         * Collapse any expanded trailer card
                                         * before measuring horizontal geometry.
                                         */
                                        onExpandedCatalogFocusKeyChange(null)

                                        doubleLeftScope.launch {
                                            var landingWasArmed =
                                                false

                                            try {
                                                rowListState.scroll {
                                                    /*
                                                     * Let expansion collapse and
                                                     * any first-Left settle finish.
                                                     */
                                                    withFrameNanos { }

                                                    val layoutInfo =
                                                        rowListState.layoutInfo

                                                    val visibleItems =
                                                        layoutInfo.visibleItemsInfo

                                                    val fullItemCount =
                                                        row.items.size

                                                    val firstVisibleIndex =
                                                        rowListState
                                                            .firstVisibleItemIndex

                                                    val lastVisibleIndex =
                                                        visibleItems
                                                            .lastOrNull()
                                                            ?.index
                                                            ?: firstVisibleIndex

                                                    val focusedFullIndex =
                                                        (
                                                            focusedItemByRow[
                                                                row.key
                                                            ] ?: firstVisibleIndex
                                                        ).coerceIn(
                                                            0,
                                                            fullItemCount - 1
                                                        )

                                                    /*
                                                     * Calculate the destination
                                                     * runway from the REAL row
                                                     * viewport and REAL measured
                                                     * card size.
                                                     *
                                                     * Ignoring spacing here is
                                                     * deliberately conservative:
                                                     * it keeps MORE starting cards,
                                                     * not fewer. One additional
                                                     * card is then retained beyond
                                                     * the calculated capacity.
                                                     */
                                                    val viewportWidthPx =
                                                        (
                                                            layoutInfo
                                                                .viewportEndOffset -
                                                                layoutInfo
                                                                    .viewportStartOffset
                                                        ).coerceAtLeast(1)

                                                    val minVisibleItemSizePx =
                                                        visibleItems
                                                            .asSequence()
                                                            .map { it.size }
                                                            .filter { it > 0 }
                                                            .minOrNull()

                                                    val measuredCapacity =
                                                        if (
                                                            minVisibleItemSizePx !=
                                                                null
                                                        ) {
                                                            (
                                                                (
                                                                    viewportWidthPx +
                                                                        minVisibleItemSizePx -
                                                                        1
                                                                ) /
                                                                    minVisibleItemSizePx
                                                            ).coerceAtLeast(1)
                                                        } else {
                                                            visibleItems
                                                                .size
                                                                .coerceAtLeast(1)
                                                        }

                                                    val startRunwayCount =
                                                        (
                                                            measuredCapacity + 1
                                                        ).coerceIn(
                                                            1,
                                                            fullItemCount
                                                        )

                                                    val tailStart =
                                                        (
                                                            firstVisibleIndex - 3
                                                        ).coerceAtLeast(
                                                            startRunwayCount
                                                        )

                                                    val tailEnd =
                                                        (
                                                            maxOf(
                                                                lastVisibleIndex,
                                                                focusedFullIndex,
                                                                firstVisibleIndex
                                                            ) + 1
                                                        ).coerceAtMost(
                                                            fullItemCount - 1
                                                        )

                                                    val hasMiddleToCompress =
                                                        tailStart >
                                                            startRunwayCount &&
                                                            firstVisibleIndex >
                                                                startRunwayCount + 4

                                                    if (
                                                        hasMiddleToCompress
                                                    ) {
                                                        doubleLeftCompressedItems =
                                                            buildList {
                                                                addAll(
                                                                    row.items.take(
                                                                        startRunwayCount
                                                                    )
                                                                )

                                                                addAll(
                                                                    row.items.subList(
                                                                        tailStart,
                                                                        tailEnd + 1
                                                                    )
                                                                )
                                                            }

                                                        /*
                                                         * Same two-frame settle
                                                         * strategy as Double-Up.
                                                         */
                                                        withFrameNanos { }
                                                        withFrameNanos { }
                                                    }

                                                    /*
                                                     * Horizontal shortcut speed
                                                     * is based on positions/sec,
                                                     * not a fixed dp/sec.
                                                     *
                                                     * Held horizontal navigation
                                                     * is gated at 80 ms:
                                                     *
                                                     *     1000 / 80 = 12.5
                                                     *     positions/sec maximum.
                                                     *
                                                     * Double-Left now targets a lower
                                                     * traversal rate:
                                                     *
                                                     *     20 positions/sec.
                                                     *
                                                     * Measure ACTUAL adjacent item
                                                     * pitch, not just card width.
                                                     * The offset delta includes the
                                                     * row's real spacing, which is
                                                     * especially important for:
                                                     *
                                                     * - numbered portrait rows
                                                     * - numbered landscape rows
                                                     * - landscape catalogs
                                                     * - Continue Watching
                                                     * - user-selected poster sizes
                                                     *
                                                     * Use the median visible pitch
                                                     * so one unusual/transitioning
                                                     * card cannot dominate speed.
                                                     */
                                                    val measuredPitchesPx =
                                                        visibleItems
                                                            .zipWithNext()
                                                            .map {
                                                                (first, second) ->
                                                                (
                                                                    second.offset -
                                                                        first.offset
                                                                ).toFloat()
                                                            }
                                                            .filter {
                                                                it > 0f
                                                            }
                                                            .sorted()

                                                    val fallbackPitchPx =
                                                        (
                                                            minVisibleItemSizePx
                                                                ?.toFloat()
                                                                ?: with(
                                                                    doubleLeftDensity
                                                                ) {
                                                                    modernCatalogCardWidth
                                                                        .toPx()
                                                                }
                                                        ) +
                                                            with(
                                                                doubleLeftDensity
                                                            ) {
                                                                numberedRowSpacing
                                                                    .toPx()
                                                            }

                                                    val measuredPitchPx =
                                                        if (
                                                            measuredPitchesPx
                                                                .isNotEmpty()
                                                        ) {
                                                            measuredPitchesPx[
                                                                measuredPitchesPx
                                                                    .size / 2
                                                            ]
                                                        } else {
                                                            fallbackPitchPx
                                                        }

                                                    /*
                                                     * Numbered and landscape
                                                     * rows already have the
                                                     * desired perceived speed at
                                                     * 20 positions/sec because
                                                     * their item pitch is much
                                                     * wider.
                                                     *
                                                     * Ordinary portrait catalog
                                                     * rows have a substantially
                                                     * smaller pitch, so the same
                                                     * positions/sec produces a
                                                     * visibly slower physical
                                                     * sweep. Boost only that row
                                                     * geometry to 32 positions/sec.
                                                     *
                                                     * Continue Watching uses the
                                                     * lower rate as well.
                                                     *
                                                     * This value is calculated
                                                     * once before scrolling; no
                                                     * additional per-frame work
                                                     * is introduced.
                                                     */
                                                    val isRegularPortraitCatalogRow =
                                                        !isNumbered &&
                                                            !useLandscapePosters &&
                                                            !perCatalogLandscape &&
                                                            !isCwRow &&
                                                            row.key !=
                                                                HomeViewModel.MY_LIST_CATALOG_KEY

                                                    val targetPositionsPerSecond =
                                                        if (
                                                            isRegularPortraitCatalogRow
                                                        ) {
                                                            32f
                                                        } else {
                                                            20f
                                                        }

                                                    // Numbered rows deliberately use extra spacing for the
                                                    // large number overlay. Do not let that visual spacing
                                                    // inflate Double-Left screen velocity.
                                                    val velocityPitchPx =
                                                        if (isNumbered) {
                                                            val numberedSpacingPx =
                                                                with(doubleLeftDensity) {
                                                                    numberedRowSpacing.toPx()
                                                                }
                                                            val regularSpacingPx =
                                                                with(doubleLeftDensity) {
                                                                    12.dp.toPx()
                                                                }
                                                            (
                                                                measuredPitchPx -
                                                                    numberedSpacingPx +
                                                                    regularSpacingPx
                                                            ).coerceAtLeast(1f)
                                                        } else {
                                                            measuredPitchPx
                                                        }

                                                    val velocityPxPerSecond =
                                                        velocityPitchPx *
                                                            targetPositionsPerSecond

                                                    var previousFrame:
                                                        Long? = null

                                                    /*
                                                     * Same frame-driven scroll model as Double-Up.
                                                     * This is a real LazyRow scroll;
                                                     * it is not an instant teleport.
                                                     */
                                                    while (
                                                        rowListState
                                                            .canScrollBackward
                                                    ) {
                                                        val frame =
                                                            withFrameNanos {
                                                                it
                                                            }

                                                        val previous =
                                                            previousFrame

                                                        val dtSeconds =
                                                            if (
                                                                previous == null
                                                            ) {
                                                                1f / 60f
                                                            } else {
                                                                (
                                                                    (
                                                                        frame -
                                                                            previous
                                                                    ) /
                                                                        1_000_000_000f
                                                                ).coerceIn(
                                                                    0f,
                                                                    0.048f
                                                                )
                                                            }

                                                        previousFrame =
                                                            frame

                                                        val requested =
                                                            -velocityPxPerSecond *
                                                                dtSeconds

                                                        val consumed =
                                                            scrollBy(requested)

                                                        if (
                                                            kotlin.math.abs(
                                                                consumed
                                                            ) < 0.5f &&
                                                            requested != 0f
                                                        ) {
                                                            break
                                                        }
                                                    }
                                                }

                                                /*
                                                 * We are now inside the retained
                                                 * start runway. Restore the full
                                                 * provider before final focus.
                                                 * Restored middle items are to the
                                                 * right and therefore offscreen.
                                                 */
                                                doubleLeftCompressedItems =
                                                    null

                                                withFrameNanos { }

                                                rowListState
                                                    .requestScrollToItem(
                                                        0,
                                                        0
                                                    )

                                                /*
                                                 * Do not let the row focusRestorer
                                                 * prefer the old far-right card.
                                                 */
                                                uiCaches
                                                    .lastActuallyFocusedIndexByRow
                                                    .remove(row.key)

                                                focusedItemByRow[
                                                    row.key
                                                ] = 0

                                                /*
                                                 * Reuse the existing, proven
                                                 * pending-row-focus machinery.
                                                 * It retries until item 0 is
                                                 * composed and focusable.
                                                 */
                                                pendingRowFocus.key =
                                                    row.key

                                                pendingRowFocus.index =
                                                    0

                                                pendingRowFocus
                                                    .suppressBringIntoView =
                                                    true

                                                pendingRowFocus.nonce++

                                                landingWasArmed =
                                                    true

                                                withFrameNanos { }
                                            } finally {
                                                /*
                                                 * Cancellation/failure must never
                                                 * leave a sparse catalog provider.
                                                 */
                                                doubleLeftCompressedItems =
                                                    null

                                                doubleLeftInProgress.set(false)

                                                if (!landingWasArmed) {
                                                    doubleLeftLastReleaseMs
                                                        .set(0L)

                                                    doubleLeftLastReleaseStartedAfterFirst
                                                        .set(false)
                                                }
                                            }
                                        }

                                        consumedByDoubleLeft =
                                            true
                                    }
                                }
                            }

                            /*
                             * ACTION_UP arms the first tap only if its DOWN
                             * began somewhere after item 0.
                             *
                             * The first Left itself was never consumed, so it
                             * remains ordinary one-card navigation.
                             */
                            if (
                                doubleLeftRowShortcutEnabled &&
                                isLeft &&
                                event.type ==
                                    androidx.compose.ui.input.key.KeyEventType.KeyUp
                            ) {
                                val eligible =
                                    doubleLeftCurrentPressEligible
                                        .getAndSet(false)

                                val startedAfterFirst =
                                    doubleLeftCurrentPressStartedAfterFirst
                                        .getAndSet(false)

                                if (
                                    eligible &&
                                    startedAfterFirst
                                ) {
                                    doubleLeftLastReleaseMs.set(
                                        android.os.SystemClock
                                            .elapsedRealtime()
                                    )

                                    doubleLeftLastReleaseStartedAfterFirst
                                        .set(true)
                                } else {
                                    doubleLeftLastReleaseMs.set(0L)

                                    doubleLeftLastReleaseStartedAfterFirst
                                        .set(false)
                                }
                            }

                            if (consumedByDoubleLeft) {
                                true
                            } else if (isLeft) {
                                /*
                                 * Preserve the existing item-0 behavior
                                 * verbatim: a fresh single Left at the first
                                 * item opens the sidebar.
                                 */
                                val focusedIndex =
                                    focusedItemByRow[row.key] ?: 0

                                val isAtStart =
                                    focusedIndex == 0

                                if (
                                    event.type ==
                                        androidx.compose.ui.input.key.KeyEventType.KeyDown
                                ) {
                                    if (
                                        isAtStart &&
                                        native.repeatCount == 0
                                    ) {
                                        sidebarOpenRequest()
                                        true
                                    } else {
                                        false
                                    }
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        }
                    }
                    // Match the official Home gate. At a 50 ms native repeat
                    // cadence, a 100 ms cutoff can alternate 100/150 ms steps.
                    .dpadRepeatThrottle(horizontalGateMs = 80L, verticalGateMs = 100L),
                contentPadding = PaddingValues(start = numberedRowStartPadding, end = animatedEndPadding),
                horizontalArrangement = Arrangement.spacedBy(numberedRowSpacing)
            ) {
                itemsIndexed(
                    items = rowItemsForRendering,
                    key = { renderedIndex, item ->
                        val originalIndex =
                            if (
                                doubleLeftCompressedItems == null
                            ) {
                                renderedIndex
                            } else {
                                originalIndexByItemKey[item.key]
                                    ?: renderedIndex
                            }

                        when {
                            row.key ==
                                HomeViewModel.MY_LIST_CATALOG_KEY -> {
                                "${row.key}::slot::$myListSlotGeneration::$originalIndex"
                            }

                            row.key == "continue_watching" -> {
                                /*
                                 * Preserve title identity only while it remains
                                 * in the same physical slot. A structural CW
                                 * move must recreate the focus node so the row
                                 * focusRestorer cannot resurrect the old slot.
                                 */
                                "${item.key}::slot::$originalIndex"
                            }

                            else -> {
                                item.key
                            }
                        }
                    },
                    contentType = { _, item ->
                        when (item.payload) {
                            is ModernPayload.ContinueWatching -> "modern_cw_card"
                            is ModernPayload.Catalog -> "modern_catalog_card"
                        }
                    }
                ) { renderedIndex, item ->
                    val index =
                        if (
                            doubleLeftCompressedItems == null
                        ) {
                            renderedIndex
                        } else {
                            originalIndexByItemKey[item.key]
                                ?: renderedIndex
                        }

                    val requester =
                        uiCaches.requesterFor(
                            row.key,
                            item.key
                        )
                    val isContinueWatchingRow = row.key == "continue_watching"
                    val onFocused =
                        remember(
                            row.key,
                            index,
                            isContinueWatchingRow
                        ) {
                            {
                                /*
                                 * The real complete card now owns focus. The
                                 * retained skeleton proxy may now leave.
                                 */
                                focusedSkeletonProxyIndex =
                                    null

                                onRowItemFocused(
                                    row.key,
                                    index,
                                    isContinueWatchingRow,
                                    true
                                )
                            }
                        }

                    when (val payload = item.payload) {
                        is ModernPayload.ContinueWatching -> {
                            ModernContinueWatchingRowItem(
                                payload = payload,
                                requester = requester,
                                cardWidth = continueWatchingCardWidth,
                                imageHeight = continueWatchingCardHeight,
                                cardStyle = continueWatchingCardStyle,
                                cornerRadius = posterCardCornerRadius,
                                onFocused = onFocused,
                                onContinueWatchingClick = onContinueWatchingClick,
                                onShowOptions = onContinueWatchingOptions,
                                onUpPressed = if (isFirstRow) onRequestCarouselFocus else null
                            )
                        }

                        is ModernPayload.Catalog -> {
                            val nextCatalogItem = row.items.getOrNull(index + 1)?.metaPreview
                            // The callback stays stable while its backing watched state changes.
                            // Re-evaluate on recomposition instead of caching the old result.
                            val isWatched = false
                            val onLongPress: () -> Unit = remember(item.metaPreview, payload.addonBaseUrl) {
                                {
                                    item.metaPreview?.let { preview ->
                                        onCatalogItemLongPress(preview, payload.addonBaseUrl)
                                    }
                                    Unit
                                }
                            }
                            val cardNumber = index + 1
                            if (numberStyle != NumberStyle.OFF) {
                                val digitPadding = when {
                                    cardNumber >= 100 -> if (useLandscapePosters) modernCatalogCardWidth * 0.40f else modernCatalogCardWidth * 0.81f
                                    cardNumber >= 10 -> if (useLandscapePosters) modernCatalogCardWidth * 0.20f else modernCatalogCardWidth * 0.41f
                                    else -> 0.dp
                                }
                                val preMeasuredWidth = with(androidx.compose.ui.platform.LocalDensity.current) {
                                    when {
                                        cardNumber >= 100 -> tripleDigitWidth.toDp()
                                        cardNumber >= 10 -> doubleDigitWidth.toDp()
                                        else -> oneDigitWidth.toDp()
                                    }
                                }
                                NumberedCatalogCardWrapper(
                                    number = cardNumber,
                                    cardWidth = modernCatalogCardWidth,
                                    cardHeight = modernCatalogCardHeight,
                                    extraStartPadding = digitPadding,
                                    preMeasuredTextWidth = preMeasuredWidth,
                                    numberStyle = numberStyle,
                                    useThemeColorForNumbers = useThemeColorForNumbers,
                                    useLandscapePosters = useLandscapePosters || perCatalogLandscape
                                ) {
                                    ModernCatalogRowItem(
                                        modifier = Modifier,
                                        item = item,
                                        payload = payload,
                                        requester = requester,
                                        useLandscapePosters = useLandscapePosters || perCatalogLandscape,
                                        perCatalogLandscape = perCatalogLandscape,
                                        heroMetadataLarge = heroMetadataLarge,
                                        showLabels = showLabels,
                                        posterCardCornerRadius = posterCardCornerRadius,
                                        shimmerTranslateState = null,
                                        modernCatalogCardWidth = modernCatalogCardWidth,
                                        modernCatalogCardHeight = modernCatalogCardHeight,
                                        landscapeTrailerExpandedHeight = landscapeTrailerExpandedHeight,
                                        focusedPosterBackdropTrailerMuted = focusedPosterBackdropTrailerMuted,
                                        effectiveExpandEnabled = effectiveExpandEnabled && !isRowScrolling,
                                        effectiveAutoplayEnabled = effectiveAutoplayEnabled && !isRowScrolling,
                                        expandLandscapePostersEnabled = expandLandscapePostersEnabled,
                                        trailerPlaybackTarget = trailerPlaybackTarget,
                                        expandedCatalogFocusKey = expandedCatalogFocusKey,
                                        expandedTrailerPreviewUrl = expandedTrailerPreviewUrl,
                                        expandedTrailerPreviewAudioUrl = expandedTrailerPreviewAudioUrl,
                                        isWatched = isWatched,
                                        hideNewSeasonBadge = hideNewSeasonBadge,
                                        showHeavyOverlays = showHeavyOverlays,
                                        heavyOverlayAlpha = heavyOverlayAlpha,
                                        cardDepthAlpha = cardDepthAlpha,
                                        onFocused = onFocused,
                                        onItemFocus = onItemFocus,
                                        onPreloadAdjacentItem = remember(nextCatalogItem) {
                                            { nextCatalogItem?.let(onPreloadAdjacentItem) }
                                        },
                                        onCatalogSelectionFocused = onCatalogSelectionFocused,
                                        onNavigateToDetail = onNavigateToDetail,
                                        onLongPress = onLongPress,
                                        onBackdropInteraction = onBackdropInteraction,
                                        onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChange,
                                        isNearRowEnd = index >= row.items.size - 2,
                                        onUpPressed = if (isFirstRow) onRequestCarouselFocus else null,
                                    )
                                }
                            } else {
                                ModernCatalogRowItem(
                                    modifier = Modifier,
                                    item = item,
                                    payload = payload,
                                    requester = requester,
                                    useLandscapePosters = useLandscapePosters || perCatalogLandscape,
                                    perCatalogLandscape = perCatalogLandscape,
                                    heroMetadataLarge = heroMetadataLarge,
                                    showLabels = showLabels,
                                    posterCardCornerRadius = posterCardCornerRadius,
                                    shimmerTranslateState = null,
                                    modernCatalogCardWidth = modernCatalogCardWidth,
                                    modernCatalogCardHeight = modernCatalogCardHeight,
                                    landscapeTrailerExpandedHeight = landscapeTrailerExpandedHeight,
                                    focusedPosterBackdropTrailerMuted = focusedPosterBackdropTrailerMuted,
                                    effectiveExpandEnabled = effectiveExpandEnabled && !isRowScrolling,
                                    effectiveAutoplayEnabled = effectiveAutoplayEnabled && !isRowScrolling,
                                    expandLandscapePostersEnabled = expandLandscapePostersEnabled,
                                    trailerPlaybackTarget = trailerPlaybackTarget,
                                    expandedCatalogFocusKey = expandedCatalogFocusKey,
                                    expandedTrailerPreviewUrl = expandedTrailerPreviewUrl,
                                    expandedTrailerPreviewAudioUrl = expandedTrailerPreviewAudioUrl,
                                    isWatched = isWatched,
                                    hideNewSeasonBadge = hideNewSeasonBadge,
                                    showHeavyOverlays = showHeavyOverlays,
                                    heavyOverlayAlpha = heavyOverlayAlpha,
                                    cardDepthAlpha = cardDepthAlpha,
                                    onFocused = onFocused,
                                    onItemFocus = onItemFocus,
                                    onPreloadAdjacentItem = remember(nextCatalogItem) {
                                        { nextCatalogItem?.let(onPreloadAdjacentItem) }
                                    },
                                    onCatalogSelectionFocused = onCatalogSelectionFocused,
                                    onNavigateToDetail = onNavigateToDetail,
                                    onLongPress = onLongPress,
                                    onBackdropInteraction = onBackdropInteraction,
                                    onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChange,
                                    isNearRowEnd = index >= row.items.size - 2,
                                    onUpPressed = if (isFirstRow) onRequestCarouselFocus else null,
                                )
                            }
                        }
                    }
                }

            }
        }
    }
}


@androidx.compose.ui.ExperimentalComposeUiApi
@Composable
private fun ModernSkeletonRow(
    rowKey: String,
    cardWidth: Dp,
    cardHeight: Dp,
    cornerRadius: Dp,
    shimmerTranslateState: State<Float>,
    isFirstRow: Boolean,
    isContinueWatchingRow: Boolean,
    uiCaches: ModernHomeUiCaches,
    pendingRowFocus: PendingRowFocusHolder,
    onRowItemFocused: (String, Int, Boolean, Boolean) -> Unit,
    retainForHandoff: Boolean,
    onFocusProxyChanged: (Int, Boolean) -> Unit,
    onRequestCarouselFocus: () -> Unit,
    posterFadeViewport: HomePosterFadeViewport? = null
) {
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx().toFloat() }
    val spacing = 12.dp
    val rowStartPadding = 52.dp
    val cardWidthPx = with(density) { cardWidth.roundToPx() }
    val spacingPx = with(density) { spacing.roundToPx() }
    val rowStartPaddingPx = with(density) { rowStartPadding.roundToPx() }
    val availablePx = (screenWidthPx - rowStartPaddingPx).coerceAtLeast(0f)
    val count = (kotlin.math.ceil(availablePx / (cardWidthPx + spacingPx).toFloat()).toInt() + 1)
        .coerceAtLeast(1)
    val sidebarOpenRequest = LocalSidebarOpenRequest.current

    /*
     * The retained skeleton and the newly composed real LazyRow must not share
     * one LazyListState while they overlap during the atomic focus handoff.
     */
    val rowListState = remember(rowKey) {
        androidx.compose.foundation.lazy.LazyListState(
            firstVisibleItemIndex =
                uiCaches.focusedItemByRow[rowKey]
                    ?: 0
        )
    }

    val skeletonFallbackRequester =
        remember(rowKey) {
            uiCaches.requesterFor(
                rowKey,
                "skeleton_0"
            )
        }

    var focusedSkeletonIndex by remember(rowKey) {
        mutableStateOf<Int?>(null)
    }

    val handoffModifier =
        if (retainForHandoff) {
            Modifier
                .layout {
                    measurable,
                    constraints ->

                    val placeable =
                        measurable.measure(
                            constraints
                        )

                    /*
                     * Report zero height so the complete row occupies the same
                     * slot, but keep the focused proxy placed until the real
                     * card confirms focus.
                     */
                    layout(
                        placeable.width,
                        0
                    ) {
                        placeable.placeRelative(
                            0,
                            0
                        )
                    }
                }
                .graphicsLayer {
                    alpha = 0f
                }
        } else {
            Modifier
        }

    LazyRow(
        state = rowListState,
        modifier = handoffModifier
            .homePosterFade(posterFadeViewport, rowKey)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionUp -> { if (isFirstRow) { onRequestCarouselFocus(); true } else false }
                        Key.DirectionLeft -> {
                            val focused = uiCaches.focusedItemByRow[rowKey] ?: 0
                            if (focused == 0) { sidebarOpenRequest(); true } else false
                        }
                        else -> false
                    }
                } else false
            }
            .dpadRepeatThrottle(horizontalGateMs = 80L, verticalGateMs = 100L)
            .focusRestorer { skeletonFallbackRequester },
        contentPadding = PaddingValues(start = rowStartPadding, end = rowStartPadding),
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        items(count) { index ->
            val requester = uiCaches.requesterFor(rowKey, "skeleton_$index")
            var isFocused by remember { mutableStateOf(false) }

            // A normal D-pad move clears the remembered skeleton focus after one
            // frame. If the skeleton is removed because real items arrived, this
            // effect is disposed before it can clear the index.
            LaunchedEffect(isFocused) {
                if (!isFocused && focusedSkeletonIndex == index) {
                    withFrameNanos { }
                    if (!isFocused && focusedSkeletonIndex == index) {
                        focusedSkeletonIndex = null
                    }
                }
            }

            // The focused skeleton and the real poster use different item keys.
            // Arm the existing row-focus retry loop while disposal still tells us
            // exactly which row and horizontal position owned focus.
            androidx.compose.runtime.DisposableEffect(
                rowKey,
                index,
                retainForHandoff
            ) {
                onDispose {
                    /*
                     * Fallback for unexpected disposal. During the intentional
                     * retained handoff, the parent owns the focus request and
                     * must not be re-armed after the real card succeeds.
                     */
                    if (
                        !retainForHandoff &&
                        focusedSkeletonIndex ==
                            index
                    ) {
                        pendingRowFocus.key =
                            rowKey
                        pendingRowFocus.index =
                            index
                        pendingRowFocus
                            .suppressBringIntoView =
                            true
                        pendingRowFocus.nonce++
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(width = cardWidth, height = cardHeight)
                    .clip(RoundedCornerShape(cornerRadius))
                    .focusRequester(requester)
                    .onFocusChanged { fs ->
                        isFocused =
                            fs.isFocused

                        onFocusProxyChanged(
                            index,
                            fs.isFocused
                        )

                        if (fs.isFocused) {
                            focusedSkeletonIndex =
                                index
                            uiCaches
                                .focusedItemByRow[
                                    rowKey
                                ] =
                                index
                            onRowItemFocused(
                                rowKey,
                                index,
                                isContinueWatchingRow,
                                true
                            )
                        }
                    }
                    .focusable()
                    .border(
                        width = if (isFocused) 2.dp else 0.dp,
                        color = if (isFocused) Color.White.copy(alpha = 0.7f) else Color.Transparent,
                        shape = RoundedCornerShape(cornerRadius)
                    )
            ) {
                MonochromePosterPlaceholder(shimmerTranslateState = shimmerTranslateState)
            }
        }
    }
}

internal fun hideLandscapeBrandingForTrailer(perCatalogLandscape: Boolean, keepLogo: Boolean,
    playing: Boolean, firstFrame: Boolean): Boolean = perCatalogLandscape && !keepLogo && playing && firstFrame

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ModernCarouselCard(
    item: ModernCarouselItem,
    useLandscapePosters: Boolean,
    perCatalogLandscape: Boolean,
    keepLogoDuringTrailer: Boolean = false,
    brandingItemKey: String = item.key,
    heroMetadataLarge: Boolean,
    showLabels: Boolean,
    cardCornerRadius: Dp,
    shimmerTranslateState: State<Float>?,
    cardWidth: Dp,
    cardHeight: Dp,
    expandedCardHeight: Dp,
    focusedPosterBackdropExpandEnabled: Boolean,
    isBackdropExpanded: Boolean,
    playTrailerInExpandedCard: Boolean,
    preserveExpandedCardVisualForSidebarHandoff: Boolean,
    preserveExpandedCardVisualForPopupHandoff: Boolean,
    trailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    focusedPosterBackdropTrailerMuted: Boolean,
    trailerPreviewUrl: String?,
    trailerPreviewAudioUrl: String?,
    isWatched: Boolean,
    isNewSeason: Boolean,
    releaseReminderBadge: ReleaseReminderBadge?,
    showHeavyOverlays: Boolean,
    heavyOverlayAlpha: State<Float>,
    cardDepthAlpha: State<Float>,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onBackdropInteraction: () -> Unit,
    suppressSelectBackdropTimerReset: Boolean = false,
    onTrailerEnded: () -> Unit,
    isNearRowEnd: Boolean = false,
    onUpPressed: (() -> Unit)? = null
) {
    val cardShape = remember(cardCornerRadius) { RoundedCornerShape(cardCornerRadius) }
    val cardDepthStyle = LocalCardDepthStyle.current
    val posterStatusIconStyle = LocalPosterStatusIconStyle.current

    /*
     * Card Depth is deliberately cached and attached only to the
     * complete renderer's dedicated visual layer.
     *
     * It does not participate in focus, expansion, trailer playback,
     * renderer promotion, or lightweight fast-scroll rows.
     */
    val posterDepthModifier = remember(
        cardShape,
        cardDepthStyle
    ) {
        Modifier.nuvioCardDepth(
            shape = cardShape,
            surface = CardDepthSurface.POSTERS,
            style = cardDepthStyle
        )
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val expandedCardWidth =
        remember(expandedCardHeight) {
            expandedCardHeight * (16f / 9f)
        }
    val isSidebarExpanded = LocalSidebarExpanded.current
    val preserveSidebarTrailerPlayback =
        LocalPreserveSidebarTrailerPlayback.current
    val rootNavigationCollapseExpandedCard =
        LocalRootNavigationCollapseExpandedCard.current
    val homeTrailerPlayingState =
        LocalHomeHeroTrailerPlaying.current
    val noBackdropImage = LocalNoBackdropImage.current
    val homePopupGlassEnvironment = LocalHomePopupGlassEnvironment.current
    val rowFocusRestorer = LocalRowFocusRestorer.current
    val sidebarFocusRestoreActive =
        LocalSidebarFocusRestoreActive.current
    var isFocused by remember { mutableStateOf(false) }

    /*
     * Sidebar and Home share one focus window, so actual focus must leave this
     * card. Preserve only its VISUAL focus ring by reusing the exact same
     * CardDefaults border when this card is the authoritative restore target.
     */
    val retainSidebarFocusOutline =
        (
            isSidebarExpanded ||
                sidebarFocusRestoreActive
        ) &&
            rowFocusRestorer.value !== FocusRequester.Default &&
            rowFocusRestorer.value === focusRequester

    val retainPopupFocusOutline =
        (
            homePopupGlassEnvironment.catalogOptionsVisible ||
                homePopupGlassEnvironment.catalogOptionsFocusRestoreActive
        ) &&
            rowFocusRestorer.value !== FocusRequester.Default &&
            rowFocusRestorer.value === focusRequester

    /*
     * Landscape cards enlarge only once the trailer has ACTUALLY produced a
     * frame. Merely reaching the autoplay deadline does not change layout.
     *
     * This intentionally preserves the existing popup/sidebar contract:
     * - overlay opened before playback -> no expansion
     * - overlay opened after playback -> preserve the playing expansion
     */
    val gateExpansionOnTrailerFirstFrame =
        noBackdropImage || useLandscapePosters

    var trailerFirstFrameRendered by remember(
        if (gateExpansionOnTrailerFirstFrame) trailerPreviewUrl else null,
        if (gateExpansionOnTrailerFirstFrame) isBackdropExpanded else null
    ) { mutableStateOf(false) }

    val effectiveIsExpanded =
        if (
            gateExpansionOnTrailerFirstFrame &&
            playTrailerInExpandedCard
        ) {
            isBackdropExpanded &&
                trailerFirstFrameRendered &&
                (!isSidebarExpanded || preserveSidebarTrailerPlayback)
        } else {
            isBackdropExpanded &&
                (!isSidebarExpanded || preserveSidebarTrailerPlayback)
        }

    /*
     * Sidebar focus restoration may temporarily disable the row's normal
     * expansion gate while an already-expanded card is being preserved.
     *
     * Keep only the card's existing visual width alive during that handoff.
     * Do NOT feed this back into focusedPosterBackdropExpandEnabled: that flag
     * also controls the end-of-row anchored-scroll machinery, and re-enabling
     * it during focus restoration can reposition the LazyRow.
     */
    val preserveExpandedWidthForFocusHandoff =
        (
            preserveExpandedCardVisualForSidebarHandoff ||
                preserveExpandedCardVisualForPopupHandoff
        ) &&
            isBackdropExpanded &&
            playTrailerInExpandedCard

    val targetCardWidth = if (
        (
            focusedPosterBackdropExpandEnabled ||
                preserveExpandedWidthForFocusHandoff
        ) &&
        effectiveIsExpanded
    ) {
        expandedCardWidth
    } else {
        cardWidth
    }
    // Normal unfocused cards still snap with zero animation overhead.
    // Root-route navigation is a deliberate visual handoff: keep this one
    // card on the existing width spring long enough to watch it collapse.
    val animatedCardWidthBase by if (
        (
            focusedPosterBackdropExpandEnabled ||
                preserveExpandedWidthForFocusHandoff
        ) &&
        (
            isFocused ||
                isBackdropExpanded ||
                effectiveIsExpanded ||
                rootNavigationCollapseExpandedCard
        )
    ) {
        animateDpAsState(
            targetValue = targetCardWidth,
            label = "modernCardWidth"
        )
    } else {
        rememberUpdatedState(cardWidth)
    }
    // Single-clock anchored expansion, driven from the card: the card knows
    // the exact frame expansion begins (its own effectiveIsExpanded, which in
    // noBackdropImage mode gates on the trailer's first frame), so it owns the
    // width Animatable and pins the row every frame in the same snapshot — the
    // measure pass sees width + item-start together, anchored from frame zero.
    val anchoredSink = LocalAnchoredExpandSink.current.value
    val isAnchored = anchoredSink != null && focusedPosterBackdropExpandEnabled
    val cardWidthPxForAnim = with(density) { cardWidth.toPx() }
    val anchoredWidth = remember { androidx.compose.animation.core.Animatable(cardWidthPxForAnim) }
    val unanchoredWidthTargetPx = with(density) {
        if (
            preserveExpandedWidthForFocusHandoff &&
            effectiveIsExpanded
        ) {
            targetCardWidth.toPx()
        } else {
            cardWidth.toPx()
        }
    }

    // Resting cards already have the correct width.
    // Avoid launching a coroutine merely to snap to
    // the value the Animatable already contains.
    if (
        isAnchored ||
        anchoredWidth.value != unanchoredWidthTargetPx
    ) {
        androidx.compose.runtime.LaunchedEffect(
            isAnchored,
            effectiveIsExpanded,
            cardWidth,
            targetCardWidth,
            preserveExpandedWidthForFocusHandoff
        ) {
            val collapsedPx = with(density) { cardWidth.toPx() }
            val targetPx = with(density) { targetCardWidth.toPx() }
            // Ordinary focus loss still snaps immediately so D-pad navigation
            // never carries width animation work into scrolling. Root-route
            // navigation is the explicit exception: it intentionally lets the
            // same spring collapse remain visible before the frozen-frame handoff.
            if (!isAnchored) {
                anchoredWidth.snapTo(
                    if (
                        preserveExpandedWidthForFocusHandoff &&
                        effectiveIsExpanded
                    ) {
                        targetPx
                    } else {
                        collapsedPx
                    }
                )
                return@LaunchedEffect
            }
            if (!effectiveIsExpanded) {
                if (!isFocused && !rootNavigationCollapseExpandedCard) {
                    anchoredWidth.snapTo(collapsedPx)
                } else {
                    anchoredWidth.animateTo(collapsedPx) {
                        val sink = anchoredSink ?: return@animateTo
                        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                            sink(value)
                        }
                    }
                }
                return@LaunchedEffect
            }
            /*
             * Genuine expansion already begins from collapsed. Popup/sidebar
             * restoration instead resumes the visual width that was preserved
             * during the focus handoff; never rewind that width to collapsed.
             */
            if (
                abs(
                    anchoredWidth.value -
                        targetPx
                ) <= 0.5f
            ) {
                return@LaunchedEffect
            }

            anchoredWidth.animateTo(targetPx) {
                val sink = anchoredSink ?: return@animateTo
                androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                    sink(value)
                }
            }
        }
    }
    val animatedCardWidth =
        if (isAnchored) {
            with(density) { anchoredWidth.value.toDp() }
        } else {
            animatedCardWidthBase
        }

    /*
     * Keep width as the ONLY expansion animation clock.
     *
     * Landscape height is derived from that width progress. There is no
     * second Animatable, no second Choreographer callback and no extra
     * per-frame row search.
     */
    val animatedCardHeight =
        if (
            useLandscapePosters &&
            expandedCardHeight > cardHeight &&
            (isFocused || isBackdropExpanded || effectiveIsExpanded)
        ) {
            val widthRange =
                expandedCardWidth.value - cardWidth.value

            if (widthRange > 0f) {
                val progress =
                    (
                        (animatedCardWidth.value - cardWidth.value) /
                            widthRange
                    ).coerceIn(0f, 1f)

                cardHeight +
                    (expandedCardHeight - cardHeight) * progress
            } else {
                cardHeight
            }
        } else {
            cardHeight
        }

    // In noBackdropImage mode, NEVER switch to the backdrop image.
    // The poster stays as-is; covered by the black overlay then the trailer.
    val imageUrl = remember(
        rootNavigationCollapseExpandedCard,
        noBackdropImage,
        playTrailerInExpandedCard,
        effectiveIsExpanded,
        item.imageUrl,
        item.heroPreview.backdrop,
        item.heroPreview.poster
    ) {
        if (rootNavigationCollapseExpandedCard) {
            /*
             * Root navigation is a poster-first handoff: the video Surface is
             * removed and the card's normal resting image is restored while
             * geometry is still expanded. The caller holds this state for three
             * rendered frames before the width spring starts, guaranteeing that
             * PixelCopy can never capture a portrait card containing a stale
             * trailer Surface frame.
             */
            item.imageUrl ?: item.heroPreview.poster ?: item.heroPreview.backdrop
        } else if (useLandscapePosters) {
            item.imageUrl
        } else if (noBackdropImage && playTrailerInExpandedCard) {
            item.imageUrl ?: item.heroPreview.poster ?: item.heroPreview.backdrop
        } else if (focusedPosterBackdropExpandEnabled && effectiveIsExpanded) {
            item.heroPreview.backdrop ?: item.imageUrl ?: item.heroPreview.poster
        } else {
            item.imageUrl ?: item.heroPreview.poster ?: item.heroPreview.backdrop
        }
    }
    val imageUsesPortraitFallback =
        useLandscapePosters &&
            !imageUrl.isNullOrBlank() &&
            !item.heroPreview.poster.isNullOrBlank() &&
            imageUrl == item.heroPreview.poster

    val maxRequestCardWidth =
        if (
            focusedPosterBackdropExpandEnabled &&
            !useLandscapePosters
        ) {
            maxOf(cardWidth, expandedCardWidth)
        } else {
            cardWidth
        }
    val requestWidthPx = remember(maxRequestCardWidth, density) {
        with(density) { maxRequestCardWidth.roundToPx() }
    }
    val requestHeightPx = remember(cardHeight, density) {
        with(density) { cardHeight.roundToPx() }
    }
    val imageModel = remember(context, imageUrl, requestWidthPx, requestHeightPx) {
        imageUrl?.let {
            homePosterImageRequest(
                context = context,
                imageUrl = it,
                widthPx = requestWidthPx,
                heightPx = requestHeightPx
            )
        }
    }
    val logoHeight = remember(cardHeight) { cardHeight * 0.34f }
    val logoHeightPx = remember(logoHeight, density) {
        with(density) { logoHeight.roundToPx() }
    }
    val maxLogoWidthPx = remember(maxRequestCardWidth, density) {
        with(density) { (maxRequestCardWidth * 0.62f).roundToPx() }
    }
    // Freeze logo URL — enrichment updates must not cause image reload/flash while
    // the URL stays the same. But the enrichment fallback chain (TMDB -> metahub ->
    // meta addon) can settle on a better/different URL after an earlier attempt already
    // populated a worse one (e.g. a transient network hiccup on a fallback tier) — so we
    // accept any new non-blank value that actually differs, not just the very first one.
    val frozenLogoUrl = remember(brandingItemKey) { mutableStateOf(item.heroPreview.logo) }
    if (!item.heroPreview.logo.isNullOrBlank() && item.heroPreview.logo != frozenLogoUrl.value) {
        frozenLogoUrl.value = item.heroPreview.logo
    }
    val effectiveLogoUrl = frozenLogoUrl.value

    val logoModel = remember(
        brandingItemKey,
        effectiveLogoUrl,
        showHeavyOverlays
    ) {
        if (!showHeavyOverlays) {
            null
        } else {
            effectiveLogoUrl?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .crossfade(false)
                    .size(
                        width = maxLogoWidthPx,
                        height = logoHeightPx
                    )
                    .build()
            }
        }
    }
    var landscapeLogoLoadFailed by remember(
        brandingItemKey, effectiveLogoUrl
    ) {
        mutableStateOf(false)
    }
    // shouldPlayTrailerInCard: original = playTrailerInExpandedCard only.
    // playTrailerInExpandedCard already includes !isSidebarExpanded so trailer stops instantly.
    val shouldPlayTrailerInCard =
        playTrailerInExpandedCard &&
            !trailerPreviewUrl.isNullOrBlank()

    /*
     * Catalog Management landscape rows use their poster logo/gradient as
     * resting-card chrome. Once the expanded-card trailer actually paints,
     * remove that chrome so it does not sit over the video.
     *
     * Universal landscape intentionally keeps its existing behavior.
     * ModernHomeContent supplies perCatalogLandscape=false whenever the
     * universal all-rows landscape setting is active, even if this catalog
     * also exists in the per-row landscape set.
     */
    val hideCustomLandscapeChromeForTrailer =
        hideLandscapeBrandingForTrailer(perCatalogLandscape, keepLogoDuringTrailer,
            shouldPlayTrailerInCard, trailerFirstFrameRendered)

    val hasImage = !imageUrl.isNullOrBlank()
    // Freeze hasLandscapeLogo — once logo is available, never hide it to avoid flash
    val hasLandscapeLogoInstant = useLandscapePosters &&
        !effectiveLogoUrl.isNullOrBlank() &&
        !landscapeLogoLoadFailed
    val frozenHasLandscapeLogo = remember(brandingItemKey) { mutableStateOf(hasLandscapeLogoInstant) }
    if (hasLandscapeLogoInstant && !frozenHasLandscapeLogo.value) {
        frozenHasLandscapeLogo.value = true
    }
    val hasLandscapeLogo = useLandscapePosters && frozenHasLandscapeLogo.value && !landscapeLogoLoadFailed
    var longPressTriggered by remember { mutableStateOf(false) }

    /*
     * Long-press preservation is decided by playback state at the ORIGINAL
     * Select-down, not by state observed on later key-repeat events.
     */
    var trailerWasPlayingAtOptionsPressStart by remember(item.key) {
        mutableStateOf(false)
    }

    val backgroundCardColor = NuvioColors.BackgroundCard
    val focusRingColor = NuvioColors.FocusRing
    val titleMedium = MaterialTheme.typography.titleMedium
    val focusedBorder = remember(cardShape, focusRingColor) {
        Border(
            border = BorderStroke(2.dp, focusRingColor),
            shape = cardShape
        )
    }
    val titleStyle = remember(titleMedium) {
        titleMedium.copy(fontWeight = FontWeight.Medium)
    }

    // Collapse overlay — only active when noBackdropImage is on.
    var blackOverlayPhase by remember(trailerPreviewUrl, isBackdropExpanded) { mutableStateOf(0) }
    var collapseOverlayVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun triggerCollapseOverlay(holdMs: Long = 300L) {
        scope.launch {
            collapseOverlayVisible = true
            delay(holdMs)
            collapseOverlayVisible = false
        }
    }

    val needsTrailerBlackOverlay =
        noBackdropImage &&
            playTrailerInExpandedCard &&
            effectiveIsExpanded

    // Do not launch an overlay coroutine for an
    // inactive card whose overlay is already cleared.
    if (needsTrailerBlackOverlay || blackOverlayPhase != 0) {
        LaunchedEffect(effectiveIsExpanded, noBackdropImage, playTrailerInExpandedCard) {
            if (needsTrailerBlackOverlay) {
                blackOverlayPhase = 1
                delay(500)
                blackOverlayPhase = 2
            } else {
                blackOverlayPhase = 0
            }
        }
    }

    LaunchedEffect(isSidebarExpanded, preserveSidebarTrailerPlayback) {
        if (
            noBackdropImage &&
            isSidebarExpanded &&
            !preserveSidebarTrailerPlayback &&
            trailerFirstFrameRendered
        ) {
            triggerCollapseOverlay(300L)
        }
    }

    val blackOverlayAlpha = if (blackOverlayPhase == 1) 1f else 0f

    val topOverlayAlpha = if (noBackdropImage) {
        when {
            isSidebarExpanded &&
                !preserveSidebarTrailerPlayback &&
                trailerFirstFrameRendered -> 1f
            collapseOverlayVisible -> 1f
            else -> 0f
        }
    } else {
        0f
    }

    Column(
        modifier = Modifier.width(animatedCardWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val posterImageLoaded = remember(imageUrl) {
            mutableStateOf(false)
        }
        val posterContainerColor = Color.Transparent

        Card(
            onClick = {
                if (longPressTriggered) {
                    longPressTriggered = false
                } else {
                    onClick()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedCardHeight)
                .then(
                    if (
                        isFocused ||
                            retainSidebarFocusOutline ||
                            retainPopupFocusOutline
                    ) {
                        Modifier.holidaySegmentedFocusBorder(
                            cornerRadius = cardCornerRadius
                        )
                    } else {
                        Modifier
                    }
                )
                .focusRequester(focusRequester)
                .onFocusChanged {
                    isFocused = it.isFocused
                    if (it.isFocused) {
                        /*
                         * A long-press opens the Home options overlay before
                         * this card is guaranteed to receive the originating
                         * Select ACTION_UP. In that case longPressTriggered can
                         * remain armed while focus belongs to the overlay.
                         *
                         * Once this exact poster regains real focus, that old
                         * key sequence is over. Clear only the stale gesture
                         * bookkeeping here so the NEXT fresh Select opens
                         * Details normally.
                         *
                         * Do not clear this when options initially open: the
                         * armed flag is still needed to suppress the original
                         * long-press click/release while focus is handing off.
                         */
                        longPressTriggered = false
                        trailerWasPlayingAtOptionsPressStart = false
                        onFocused()
                    }
                }
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    if (native.action == AndroidKeyEvent.ACTION_DOWN) {
                        val selectKey = isSelectKey(native.keyCode)
                        val optionsKey =
                            selectKey ||
                                native.keyCode == AndroidKeyEvent.KEYCODE_MENU

                        /*
                         * Preservation belongs to the active playback target.
                         *
                         * EXPANDED_CARD must not inherit the shared Hero player
                         * state, otherwise an unrelated Hero trailer can cause
                         * this popup to preserve a card trailer that never
                         * actually started.
                         */
                        val preservePlayingTrailerNow =
                            if (
                                trailerPlaybackTarget ==
                                    FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD
                            ) {
                                shouldPreserveExpandedTrailerForPopup(
                                    playTrailerInExpandedCard =
                                        playTrailerInExpandedCard,
                                    trailerFirstFrameRendered =
                                        trailerFirstFrameRendered
                                )
                            } else {
                                homeTrailerPlayingState.value
                            }

                        /*
                         * Freeze the decision on the ORIGINAL Select-down.
                         *
                         * Key-repeat events arrive while Select is held. A
                         * trailer that starts during that hold must NOT turn a
                         * suppress case into a preserve case.
                         */
                        if (
                            selectKey &&
                            native.repeatCount == 0
                        ) {
                            trailerWasPlayingAtOptionsPressStart =
                                preservePlayingTrailerNow
                        }

                        if (
                            focusedPosterBackdropExpandEnabled &&
                            shouldResetBackdropTimer(event.key) &&
                            !(suppressSelectBackdropTimerReset && selectKey) &&
                            !(preservePlayingTrailerNow && optionsKey)
                        ) {
                            onBackdropInteraction()
                        }

                        if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                            longPressTriggered = true

                            /*
                             * MENU is immediate, so current playback state is
                             * authoritative.
                             */
                            if (
                                trailerPlaybackTarget ==
                                    FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
                                !preservePlayingTrailerNow
                            ) {
                                trailerFirstFrameRendered = false
                                homeTrailerPlayingState.value = false
                                onTrailerEnded()
                            }

                            homePopupGlassEnvironment.onCatalogOptionsOpening(
                                preservePlayingTrailerNow
                            )
                            onLongPress()
                            return@onPreviewKeyEvent true
                        }

                        val isLongPress =
                            native.isLongPress ||
                                native.repeatCount > 0

                        if (isLongPress && selectKey) {
                            val preserveForPopup =
                                trailerWasPlayingAtOptionsPressStart

                            if (
                                focusedPosterBackdropExpandEnabled &&
                                suppressSelectBackdropTimerReset &&
                                !preserveForPopup
                            ) {
                                onBackdropInteraction()
                            }

                            /*
                             * Autoplay may have fired while Select was held.
                             * Because playback was NOT active when the user
                             * began opening options, tear down that late start
                             * before mounting the Dialog.
                             */
                            if (
                                trailerPlaybackTarget ==
                                    FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD &&
                                !preserveForPopup
                            ) {
                                trailerFirstFrameRendered = false
                                homeTrailerPlayingState.value = false
                                onTrailerEnded()
                            }

                            longPressTriggered = true
                            homePopupGlassEnvironment.onCatalogOptionsOpening(
                                preserveForPopup
                            )
                            onLongPress()
                            return@onPreviewKeyEvent true
                        }
                    }
                    if (native.action == AndroidKeyEvent.ACTION_UP &&
                        longPressTriggered &&
                        isSelectKey(native.keyCode)
                    ) {
                        longPressTriggered = false
                        trailerWasPlayingAtOptionsPressStart = false
                        return@onPreviewKeyEvent true
                    }
                    if (native.action == AndroidKeyEvent.ACTION_DOWN &&
                        native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP &&
                        onUpPressed != null
                    ) {
                        onUpPressed()
                        return@onPreviewKeyEvent true
                    }
                    false
                },
            shape = CardDefaults.shape(shape = cardShape),
            colors = CardDefaults.colors(
                containerColor = posterContainerColor,
                focusedContainerColor = posterContainerColor
            ),
            /*
             * The visible focus ring is drawn by the Modifier above from the
             * actual Compose focus callback. Keep TV Material's own interaction-
             * driven border disabled so repeated Dialog window focus cycles
             * cannot leave a second stale outline behind.
             */
            border = CardDefaults.border(
                border = Border.None,
                focusedBorder = Border.None,
                pressedBorder = Border.None
            ),
            scale = CardDefaults.scale(focusedScale = 1f)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val mediaLayerModifier = remember(
                    hasLandscapeLogo,
                    useLandscapePosters,
                    keepLogoDuringTrailer,
                    showHeavyOverlays,
                    hideCustomLandscapeChromeForTrailer
                ) {
                    if (
                        hasLandscapeLogo && !keepLogoDuringTrailer &&
                        showHeavyOverlays &&
                        !hideCustomLandscapeChromeForTrailer
                    ) {
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                onDrawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush =
                                            MODERN_LANDSCAPE_LOGO_GRADIENT,
                                        alpha =
                                            heavyOverlayAlpha.value,
                                        size = size
                                    )
                                }
                            }
                    } else {
                        Modifier.fillMaxSize()
                    }
                }

                // Layer 1 (bottom): Poster image — hidden when collapse overlay is fully opaque
                val posterAlpha = if (noBackdropImage && topOverlayAlpha == 1f) 0f else 1f

                Box(
                    modifier = mediaLayerModifier
                        .graphicsLayer {
                            alpha = posterAlpha
                            XlNavigationTrace.event("IMAGE_LAYER") { "item=${item.key} title=${item.title} loaded=${posterImageLoaded.value} hasImage=$hasImage alpha=$posterAlpha size=$size" }
                        }
                ) {
                    if (!hasImage || !posterImageLoaded.value) {
                        MonochromePosterPlaceholder(
                            shimmerTranslateState = shimmerTranslateState
                        )
                    }

                    if (hasImage) {
                        AsyncImage(
                            model = imageModel,
                            contentDescription = item.title,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alignment =
                                if (imageUsesPortraitFallback) {
                                    Alignment.TopCenter
                                } else {
                                    Alignment.Center
                                },
                            onLoading = {
                                posterImageLoaded.value = false
                                XlNavigationTrace.event("IMAGE_LOADING") { "item=${item.key} title=${item.title}" }
                            },
                            onSuccess = {
                                posterImageLoaded.value = true
                                XlNavigationTrace.event("IMAGE_READY") { "item=${item.key} title=${item.title}" }
                            },
                            onError = {
                                posterImageLoaded.value = false
                                XlNavigationTrace.event("IMAGE_ERROR") { "item=${item.key} title=${item.title}" }
                            }
                        )
                    }
                }

                /*
                 * Keep depth separate from the poster pixels so its slower
                 * landing fade does not dim the image or other overlays.
                 * State is read by graphicsLayer, invalidating only drawing.
                 */
                if (showHeavyOverlays) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = cardDepthAlpha.value
                                compositingStrategy =
                                    androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                            }
                            .then(posterDepthModifier)
                    )
                }

                // Layer 2: Black backdrop behind trailer — only once trailer is painting,
                // so the poster/backdrop stays visible until the trailer is ready.
                if (shouldPlayTrailerInCard && trailerFirstFrameRendered) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    )
                }

                // Layer 3: Trailer video — fill the 16:9 expanded media surface.
                if (shouldPlayTrailerInCard) {
                    // Resolve only when autoplay actually starts; ordinary
                    // scrolling must not initialize another player.
                    val expandedCardPlayer = LocalExpandedCardTrailerPlayer.current?.invoke()
                    TrailerPlayer(
                        trailerUrl = trailerPreviewUrl,
                        trailerAudioUrl = trailerPreviewAudioUrl,
                        isPlaying =
                            !isSidebarExpanded ||
                                preserveSidebarTrailerPlayback,
                        onEnded = {
                            trailerFirstFrameRendered = false
                            homeTrailerPlayingState.value = false
                            blackOverlayPhase = 0
                            onTrailerEnded()
                        },
                        muted = focusedPosterBackdropTrailerMuted,
                        onFirstFrameRendered = {
                            trailerFirstFrameRendered = true
                            homeTrailerPlayingState.value = true
                        },
                        cropToFill = true,
                        externalPlayer = expandedCardPlayer,
                        detachPlayerOnViewRelease = expandedCardPlayer != null,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Layer 3: Black overlay for noBackdropImage expand transition.
                if (noBackdropImage && blackOverlayAlpha > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    )
                }

                // Layer 4: Collapse overlay — covers sidebar-open transition.
                if (noBackdropImage && topOverlayAlpha > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = topOverlayAlpha }
                            .background(Color.Black)
                    )
                }

                // The XL logo remains above its trailer. Place the existing
                // landscape scrim directly beneath both image and fallback
                // logos, above the media, without applying it twice.
                if (useLandscapePosters && keepLogoDuringTrailer &&
                    showHeavyOverlays && !hideCustomLandscapeChromeForTrailer) {
                    Box(Modifier.fillMaxSize().drawWithCache {
                        onDrawBehind {
                            drawRect(MODERN_LANDSCAPE_LOGO_GRADIENT,
                                alpha = heavyOverlayAlpha.value)
                        }
                    })
                }

                if (
                    hasLandscapeLogo &&
                    showHeavyOverlays &&
                    !hideCustomLandscapeChromeForTrailer
                ) {
                    AsyncImage(
                        model = logoModel,
                        contentDescription = item.title,
                        onError = {
                            landscapeLogoLoadFailed = true
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .width(cardWidth * 0.65f)
                            .height(cardHeight * 0.40f)
                            .padding(
                                start = 10.dp,
                                end = 10.dp,
                                bottom = 8.dp
                            )
                            .graphicsLayer {
                                alpha =
                                    heavyOverlayAlpha.value
                            },
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart
                    )
                } else if (
                    useLandscapePosters &&
                    showHeavyOverlays &&
                    !hideCustomLandscapeChromeForTrailer
                ) {
                    com.nuvio.tv.ui.components.FallbackTitleLogo(
                        title = item.title,
                        geometry =
                            if (heroMetadataLarge) {
                                com.nuvio.tv.ui.components.FallbackTitleLogoGeometry.LargeMetadata
                            } else {
                                com.nuvio.tv.ui.components.FallbackTitleLogoGeometry.SmallMetadata
                            },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .width(cardWidth * 0.65f)
                            .height(cardHeight * 0.40f)
                            .padding(
                                start = 10.dp,
                                end = 10.dp,
                                bottom = 8.dp
                            )
                            .graphicsLayer {
                                alpha =
                                    heavyOverlayAlpha.value
                            },
                        horizontalAlignment =
                            com.nuvio.tv.ui.components.FallbackTitleLogoHorizontalAlignment.Start,
                        verticalAlignment =
                            com.nuvio.tv.ui.components.FallbackTitleLogoVerticalAlignment.Center
                    )
                }

                val effectiveReleaseBadge = when {
                    isNewSeason || releaseReminderBadge == ReleaseReminderBadge.NEW_SEASON ->
                        ReleaseReminderBadge.NEW_SEASON
                    else -> releaseReminderBadge
                }

                val showReleaseBadge =
                    effectiveReleaseBadge != null &&
                        !(shouldPlayTrailerInCard && trailerFirstFrameRendered)

                if (
                    showReleaseBadge &&
                    showHeavyOverlays
                ) {
                    val releaseBadgeBrush = nuvioBadgeBrush(
                        semantic = if (
                            effectiveReleaseBadge == ReleaseReminderBadge.NEW_SEASON
                        ) {
                            NuvioBadgeSemantic.NEW_SEASON
                        } else {
                            NuvioBadgeSemantic.AVAILABLE_NOW
                        }
                    )
                    Text(
                        text = stringResource(
                            if (
                                effectiveReleaseBadge ==
                                    ReleaseReminderBadge.NEW_SEASON
                            ) {
                                R.string.cw_new_season
                            } else {
                                R.string.release_available_now
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 8.dp, top = 8.dp)
                            .zIndex(2f)
                            .graphicsLayer {
                                alpha = heavyOverlayAlpha.value
                            }
                            .background(
                                brush = releaseBadgeBrush,
                                shape = RoundedCornerShape(5.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                PosterStatusMarkers(
                    item = item,
                    posterStatusIconStyle = posterStatusIconStyle,
                    showHeavyOverlays = showHeavyOverlays,
                    heavyOverlayAlpha = heavyOverlayAlpha
                )

            }
        }

        if (showLabels && !effectiveIsExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = item.title,
                    style = titleStyle,
                    color = NuvioColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                item.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = NuvioColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private const val POSTER_STATUS_ICON_TRANSITION_MS = 220

/*
 * Modern status icons deliberately animate entirely inside the tiny poster
 * overlay scope.
 *
 * They do NOT publish animation state to Home, rebuild carousel rows, read the
 * reminder coordinator, or participate in TrailerPlayer ownership.
 *
 * Changes made while a popup/rating dialog owns focus are held until the
 * complete popup/focus-restoration handoff has finished. This ensures the
 * animation is actually visible and cannot disturb poster focus restoration.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.AnimatedModernPosterStatusIcon(
    animationKey: String,
    visible: Boolean,
    forcedExitGeneration: Int = 0,
    renderAllowed: Boolean,
    popupTransitionBlocked: Boolean,
    drawableRes: Int,
    contentDescription: String,
    alignment: Alignment,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp
) {
    /*
     * Initial state intentionally matches the already-persisted status.
     *
     * Existing icons therefore appear normally on Home startup/profile load;
     * we do not replay entrance animations merely because a card was composed.
     */
    var renderedVisible by remember(animationKey) {
        mutableStateOf(visible)
    }

    var pendingPopupChange by remember(animationKey) {
        mutableStateOf(false)
    }

    var observedForcedExitGeneration by remember(animationKey) {
        androidx.compose.runtime.mutableIntStateOf(forcedExitGeneration)
    }

    var forceNextExit by remember(animationKey) {
        mutableStateOf(false)
    }

    LaunchedEffect(
        animationKey,
        forcedExitGeneration
    ) {
        if (
            forcedExitGeneration ==
            observedForcedExitGeneration
        ) {
            return@LaunchedEffect
        }

        observedForcedExitGeneration =
            forcedExitGeneration
        forceNextExit = true

        /*
         * If a mutation fails/cancels, never leave a stale intent around that
         * could animate an unrelated synchronization much later.
         */
        delay(5_000L)
        forceNextExit = false
    }

    val iconAlpha = remember(animationKey) {
        Animatable(
            if (visible) 1f else 0f
        )
    }

    val iconScale = remember(animationKey) {
        Animatable(
            if (visible) 1f else 0.78f
        )
    }

    val animationBlocked =
        popupTransitionBlocked ||
            !renderAllowed

    LaunchedEffect(
        animationKey,
        visible,
        animationBlocked,
        forceNextExit
    ) {
        /*
         * Status mutations caused by the options popup must not animate behind
         * that popup. Remember the target and leave the currently-rendered icon
         * untouched until Home has completely restored poster focus.
         */
        if (animationBlocked) {
            if (visible != renderedVisible) {
                pendingPopupChange = true
            }
            return@LaunchedEffect
        }

        val forcedExitPending =
            forceNextExit &&
                !visible &&
                renderedVisible

        if (pendingPopupChange || forcedExitPending) {
            /*
             * The state may have changed twice while blocked. In that case the
             * final state already equals what is rendered, so there is nothing
             * to animate.
             */
            if (visible == renderedVisible) {
                pendingPopupChange = false

                iconAlpha.stop()
                iconScale.stop()

                iconAlpha.snapTo(
                    if (visible) 1f else 0f
                )
                iconScale.snapTo(
                    if (visible) 1f else 0.78f
                )

                return@LaunchedEffect
            }

            if (visible) {
                /*
                 * ENTER
                 *
                 * Same visual treatment as the entrance the user preferred:
                 *  - start at 78%
                 *  - fade over 220 ms
                 *  - grow to 108%
                 *  - lightly spring back to 100%
                 *
                 * The icon is inserted at alpha zero and gets one committed
                 * frame before motion begins, preventing a one-frame flash.
                 */
                iconAlpha.stop()
                iconScale.stop()

                iconAlpha.snapTo(0f)
                iconScale.snapTo(0.78f)

                renderedVisible = true

                androidx.compose.runtime.withFrameNanos { }

                launch {
                    iconAlpha.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis =
                                POSTER_STATUS_ICON_TRANSITION_MS
                        )
                    )
                }

                iconScale.animateTo(
                    targetValue = 1.08f,
                    animationSpec = tween(
                        durationMillis = 190,
                        easing =
                            androidx.compose.animation.core
                                .FastOutSlowInEasing
                    )
                )

                iconScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.58f,
                        stiffness = 520f
                    )
                )

                /*
                 * Resting Modern icons are explicitly full-opacity.
                 * No heavyOverlayAlpha/dimming multiplier is applied.
                 */
                iconAlpha.snapTo(1f)
                iconScale.snapTo(1f)
            } else {
                /*
                 * EXIT
                 *
                 * Keep the old icon composed for the complete 220 ms while it
                 * simultaneously shrinks and fades. Only remove it after both
                 * draw-only animations have finished.
                 */
                iconAlpha.stop()
                iconScale.stop()

                /*
                 * A popup can interrupt an entrance. Since that intermediate
                 * frame was hidden behind the popup, normalize to the proper
                 * fully-visible starting state before the visible exit.
                 */
                iconAlpha.snapTo(1f)
                iconScale.snapTo(1f)

                launch {
                    iconAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis =
                                POSTER_STATUS_ICON_TRANSITION_MS,
                            easing =
                                androidx.compose.animation.core
                                    .FastOutSlowInEasing
                        )
                    )
                }

                iconScale.animateTo(
                    targetValue = 0.78f,
                    animationSpec = tween(
                        durationMillis =
                            POSTER_STATUS_ICON_TRANSITION_MS,
                        easing =
                            androidx.compose.animation.core
                                .FastOutSlowInEasing
                    )
                )

                /*
                 * Do not remove an icon if the durable state reversed again
                 * during the animation.
                 */
                if (!visible) {
                    renderedVisible = false
                    iconAlpha.snapTo(0f)
                    iconScale.snapTo(0.78f)
                }
            }

            pendingPopupChange = false
            if (forcedExitPending) {
                forceNextExit = false
            }
            return@LaunchedEffect
        }

        /*
         * Non-popup changes are background/startup synchronization. Snap them
         * rather than introducing animation clocks while Home is loading.
         *
         * User-triggered watched/reminder mutations occur during the popup
         * session and therefore take the animated path above.
         */
        if (visible != renderedVisible) {
            renderedVisible = visible

            iconAlpha.stop()
            iconScale.stop()

            iconAlpha.snapTo(
                if (visible) 1f else 0f
            )
            iconScale.snapTo(
                if (visible) 1f else 0.78f
            )
        } else {
            /*
             * If a popup interrupted an in-flight entrance, normalize behind
             * the popup before the next visible frame. This also guarantees
             * exactly 1.0 resting opacity.
             */
            iconAlpha.stop()
            iconScale.stop()

            iconAlpha.snapTo(
                if (visible) 1f else 0f
            )
            iconScale.snapTo(
                if (visible) 1f else 0.78f
            )
        }
    }

    if (
        renderedVisible &&
        renderAllowed
    ) {
        Image(
            painter = painterResource(
                drawableRes
            ),
            contentDescription =
                contentDescription,
            contentScale = ContentScale.Fit,
            /*
             * Image itself is not dimmed. Only the transient animation
             * graphicsLayer changes alpha/scale.
             */
            alpha = 1f,
            modifier = Modifier
                .align(alignment)
                .padding(
                    end = 4.dp,
                    top = topPadding,
                    bottom = bottomPadding
                )
                .zIndex(3f)
                .graphicsLayer {
                    alpha =
                        iconAlpha.value
                            .coerceIn(0f, 1f)

                    scaleX =
                        iconScale.value
                    scaleY =
                        iconScale.value

                    compositingStrategy =
                        CompositingStrategy.ModulateAlpha
                }
                .size(29.dp)
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PosterStatusMarkers(
    item: ModernCarouselItem,
    posterStatusIconStyle: PosterStatusIconStyle,
    showHeavyOverlays: Boolean,
    heavyOverlayAlpha: State<Float>
) {
    val preview =
        item.metaPreview
            ?: return

    val registry =
        LocalHomePosterStatusRegistry.current

    val reminderSet =
        registry.isReminderSet(
            preview
        )

    val watched =
        registry.isWatched(
            preview
        )

    val watchedExitAnimationGeneration =
        registry.watchedExitAnimationGeneration(
            preview
        )

    val popupEnvironment =
        LocalHomePopupGlassEnvironment.current

    /*
     * catalogOptionsFocusRestoreActive remains true through the exact poster
     * focus handoff. Waiting for BOTH flags to clear guarantees that the icon
     * transition cannot coincide with or perturb focus restoration.
     */
    val popupTransitionBlocked =
        popupEnvironment.catalogOptionsVisible ||
            popupEnvironment
                .catalogOptionsFocusRestoreActive

    if (
        posterStatusIconStyle ==
        PosterStatusIconStyle.MODERN
    ) {
        AnimatedModernPosterStatusIcon(
            animationKey =
                "${preview.apiType}|${preview.id}|reminder",
            visible =
                reminderSet && !watched,
            renderAllowed =
                showHeavyOverlays,
            popupTransitionBlocked =
                popupTransitionBlocked,
            drawableRes =
                R.drawable.poster_status_reminder,
            contentDescription =
                stringResource(
                    R.string.hero_reminder_set
                ),
            alignment =
                Alignment.TopEnd,
            topPadding =
                4.dp
        )

        AnimatedModernPosterStatusIcon(
            animationKey =
                "${preview.apiType}|${preview.id}|watched",
            visible =
                watched,
            forcedExitGeneration =
                watchedExitAnimationGeneration,
            renderAllowed =
                showHeavyOverlays,
            popupTransitionBlocked =
                popupTransitionBlocked,
            drawableRes =
                R.drawable.poster_status_watched,
            contentDescription =
                stringResource(
                    R.string.episodes_cd_watched
                ),
            alignment =
                Alignment.TopEnd,
            topPadding =
                4.dp
        )

        return
    }

    /*
     * Legacy styling remains unchanged, but status priority and geometry now
     * match Modern: watched wins the single top-right status slot.
     */
    if (
        reminderSet &&
        !watched &&
        showHeavyOverlays
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(
                    end = 8.dp,
                    top = 8.dp
                )
                .zIndex(3f)
                .graphicsLayer {
                    alpha =
                        heavyOverlayAlpha.value *
                            0.80f

                    compositingStrategy =
                        CompositingStrategy.ModulateAlpha
                }
                .size(21.dp)
                .drawBehind {
                    drawCircle(
                        color = Color.Black,
                        radius =
                            size.minDimension /
                                2f +
                                1.5f
                    )

                    drawCircle(
                        color = Color.White,
                        radius =
                            size.minDimension *
                                (10f / 24f)
                    )
                },
            contentAlignment =
                Alignment.Center
        ) {
            Icon(
                imageVector =
                    Icons.Default.Notifications,
                contentDescription =
                    stringResource(
                        R.string.hero_reminder_set
                    ),
                tint =
                    Color.Black,
                modifier =
                    Modifier.size(13.dp)
            )
        }
    }

    if (
        watched &&
        showHeavyOverlays
    ) {
        Icon(
            imageVector =
                Icons.Default.CheckCircle,
            contentDescription =
                stringResource(
                    R.string.episodes_cd_watched
                ),
            tint =
                Color.White,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(
                    end = 8.dp,
                    top = 8.dp
                )
                .zIndex(3f)
                .graphicsLayer {
                    alpha =
                        heavyOverlayAlpha.value *
                            0.80f

                    compositingStrategy =
                        CompositingStrategy.ModulateAlpha
                }
                .size(21.dp)
                .drawBehind {
                    drawCircle(
                        color = Color.Black,
                        radius =
                            size.minDimension /
                                2f +
                                1.5f
                    )
                }
        )
    }
}

/**
 * Rasterize the digit's combined filled silhouette, then cut out the actual
 * fill to leave only its outside boundary. Tracing the font's individual
 * contours with STROKE paints overlap seams inside e.g. 4 and 8.
 *
 * Must be called inside a glyph-sized saveLayer: DST_OUT should subtract the
 * filled glyph, not punch through the underlying poster or backdrop.
 */
internal fun android.graphics.Canvas.drawCatalogNumberSilhouetteOutline(
    text: String,
    x: Float,
    baseline: Float,
    expandedFill: android.graphics.Paint,
    subtractFill: android.graphics.Paint
) {
    drawText(text, x, baseline, expandedFill)
    drawText(text, x, baseline, subtractFill)
}

@Composable
internal fun NumberedCatalogCardWrapper(
    number: Int,
    cardWidth: androidx.compose.ui.unit.Dp,
    cardHeight: androidx.compose.ui.unit.Dp,
    extraStartPadding: androidx.compose.ui.unit.Dp = 0.dp,
    preMeasuredTextWidth: androidx.compose.ui.unit.Dp = 0.dp,
    numberStyle: NumberStyle = NumberStyle.SOLID,
    useThemeColorForNumbers: Boolean = false,
    useLandscapePosters: Boolean = false,
    compactXl: Boolean = false,
    compactXlFontSize: Float? = null,
    numberOpacity: State<Float>? = null,
    numberFadeEdge: State<Float>? = null,
    content: @Composable () -> Unit
) {
    val numberText = number.toString()
    val numberFontSize = androidx.compose.ui.unit.TextUnit(
        if (compactXl) compactXlFontSize ?: xlRankFontSize(cardHeight.value)
        else if (useLandscapePosters) cardHeight.value * 0.80f else cardHeight.value * 0.55f,
        androidx.compose.ui.unit.TextUnitType.Sp
    )
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current

    val leagueSpartanTypeface = remember(context) {
        androidx.core.content.res.ResourcesCompat.getFont(context, com.nuvio.tv.R.font.jost_variable)
            ?: android.graphics.Typeface.DEFAULT_BOLD
    }
    val themeColor = NuvioColors.Secondary
    val numberColor = remember(useThemeColorForNumbers, themeColor) {
        if (useThemeColorForNumbers) {
            android.graphics.Color.argb(
                255,
                (themeColor.red * 255 * 0.40f + 8).toInt(),
                (themeColor.green * 255 * 0.40f + 8).toInt(),
                (themeColor.blue * 255 * 0.40f + 8).toInt()
            )
        } else {
            android.graphics.Color.argb(255, 136, 136, 136)
        }
    }

    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    val baseStyle = remember(numberFontSize) {
        androidx.compose.ui.text.TextStyle(
            fontSize = numberFontSize,
            fontWeight = androidx.compose.ui.text.font.FontWeight.W500,
            color = androidx.compose.ui.graphics.Color(0xFF888888)
        )
    }

    val referenceText = when {
        number >= 100 -> "888"
        number >= 10 -> "88"
        else -> "8"
    }
    val measured = remember(referenceText, numberFontSize, compactXl) {
        if (compactXl) null else textMeasurer.measure(referenceText, baseStyle)
    }
    val textWidthDp = if (preMeasuredTextWidth > 0.dp) preMeasuredTextWidth else with(density) { (measured?.size?.width ?: 0).toDp() }
    val textHeightDp = if (compactXl) {
        remember(leagueSpartanTypeface, numberFontSize, density) {
            val paint = android.graphics.Paint().apply {
                typeface = leagueSpartanTypeface
                textSize = numberFontSize.value * density.density
            }
            with(density) { (paint.fontMetrics.descent - paint.fontMetrics.ascent).toDp() }
        }
    } else with(density) { checkNotNull(measured).size.height.toDp() }

    val overlapDp = if (compactXl) XL_RANK_OVERLAP_DP.dp else if (useLandscapePosters) cardWidth * 0.06f else cardWidth * 0.10f
    val offsetX = -(textWidthDp - overlapDp)

    Box(modifier = androidx.compose.ui.Modifier.padding(start = extraStartPadding)) {
        Box(
            modifier = androidx.compose.ui.Modifier
                .height(textHeightDp)
                .align(androidx.compose.ui.Alignment.BottomStart)
                .offset(x = offsetX, y = if (compactXl) textHeightDp * 0.12f + xlRankBaselineDrop(numberFontSize.value).dp
                    else if (useLandscapePosters) cardHeight * 0.14f else cardHeight * 0.105f)
                .zIndex(-1f)
                .layout { measurable, constraints ->
                    val textWidthPx = with(density) { textWidthDp.roundToPx() }
                    val placeable = measurable.measure(constraints.copy(minWidth = textWidthPx, maxWidth = textWidthPx))
                    layout(0, placeable.height) {
                        placeable.place(0, 0)
                    }
                }
                .drawWithCache {
                    val paint = android.graphics.Paint().apply {
                        isAntiAlias = true
                        textSize = numberFontSize.value * density.density
                        typeface = leagueSpartanTypeface
                        color = numberColor
                        style = android.graphics.Paint.Style.FILL
                    }
                    val edgePaint = if (compactXl && numberFadeEdge != null) android.graphics.Paint().apply {
                        shader = android.graphics.LinearGradient(0f, 0f, 1f, 0f,
                            android.graphics.Color.TRANSPARENT, android.graphics.Color.WHITE, android.graphics.Shader.TileMode.CLAMP)
                        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                    } else null
                    val silhouetteOutline = if (numberStyle == NumberStyle.OUTLINE) android.graphics.Paint(paint).apply {
                        // A 3 dp centered stroke extends 1.5 dp outside the
                        // filled silhouette. Erasing the fill below leaves a
                        // clean 1.5 dp outline, including the counters.
                        style = android.graphics.Paint.Style.FILL_AND_STROKE
                        strokeWidth = 3f * density.density
                        strokeJoin = android.graphics.Paint.Join.ROUND
                        strokeCap = android.graphics.Paint.Cap.ROUND
                    } else null
                    val subtractFill = if (silhouetteOutline != null) android.graphics.Paint(paint).apply {
                        style = android.graphics.Paint.Style.FILL
                        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
                    } else null
                    val textW = paint.measureText(numberText)
                    val oneAdjust = if (numberText == "1" && !compactXl) 5f * density.density else 0f
                    val x = size.width - textW + oneAdjust
                    val baseline = size.height * 0.88f
                    val edgeMatrix = android.graphics.Matrix()
                    onDrawBehind {
                        val opacity = numberOpacity?.value ?: 1f
                        if (opacity <= 0f) return@onDrawBehind
                        // Fade stroke and fill as one glyph without a bounded
                        // graphics layer clipping the rank's lower overhang.
                        val nativeCanvas = drawContext.canvas.nativeCanvas
                        val edge = numberFadeEdge?.value
                        val softenEdge = edgePaint != null && edge != null && edge > -12f
                        val inkPad = (if (compactXl) 3.dp else 2.dp).toPx()
                        // A glyph-sized layer includes its outline and lower
                        // overhang. No full-row layer or hard number clip.
                        val savedAlpha = if (opacity < 1f || softenEdge || silhouetteOutline != null) nativeCanvas.saveLayerAlpha(
                            -inkPad, -inkPad, size.width + inkPad, size.height + inkPad,
                            (opacity.coerceIn(0f, 1f) * 255).toInt()) else null
                        if (silhouetteOutline != null) {
                            nativeCanvas.drawCatalogNumberSilhouetteOutline(
                                numberText, x, baseline, silhouetteOutline, checkNotNull(subtractFill))
                        } else nativeCanvas.drawText(numberText, x, baseline, paint)
                        if (softenEdge) {
                            edgeMatrix.setScale(12.dp.toPx(), 1f)
                            edgeMatrix.postTranslate(checkNotNull(edge).dp.toPx(), 0f)
                            checkNotNull(edgePaint).shader.setLocalMatrix(edgeMatrix)
                            nativeCanvas.drawRect(-inkPad, -inkPad, size.width + inkPad, size.height + inkPad, edgePaint)
                        }
                        if (savedAlpha != null) nativeCanvas.restoreToCount(savedAlpha)
                    }
                }
        ) {}
        Box(modifier = androidx.compose.ui.Modifier.zIndex(1f)) {
            content()
        }
    }
}

private fun shouldResetBackdropTimer(key: Key): Boolean {
    return when (key) {
        Key.DirectionUp,
        Key.DirectionDown,
        Key.DirectionLeft,
        Key.DirectionRight,
        Key.DirectionCenter,
        Key.Enter,
        Key.NumPadEnter -> true
        Key.Back -> false
        else -> false
    }
}

private fun isSelectKey(keyCode: Int): Boolean {
    return keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
}






