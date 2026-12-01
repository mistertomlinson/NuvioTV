package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.data.local.ReleaseReminderBadge
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import com.nuvio.tv.ui.util.computeAirDateBadgeText
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.formatContinueWatchingProgressLabel
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

enum class NumberStyle { OFF, SOLID, OUTLINE }

internal val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
internal const val MODERN_HERO_TEXT_WIDTH_FRACTION = 0.42f
internal const val MODERN_HERO_MEDIA_WIDTH_FRACTION = 0.72f
private const val STREAMING_ORIGINALS_ADDON_ID = "community.streaming.originals.v6"

/*
 * Single source of truth for the hero backdrop request size.
 *
 * Coil cache keys include the requested size, so a preload that guesses a
 * slightly different size warms an entry the renderer never reads. The
 * ViewModel needs this size before first composition (to warm the hero
 * backdrop and to unblock triggerPlatformPreloadIfReady, which waits on
 * backdropPreloadWidthPx/HeightPx that only Compose used to supply), so the
 * formula lives here and both callers use it rather than duplicating it.
 *
 * Mirrors ModernHomeContent: rowsViewportHeight = maxHeight * fraction,
 * heroBackdropHeight = maxHeight - rowsViewportHeight + rowTitleHeight +
 * rowTitleBottom, coerced at maxHeight.
 */
internal const val MODERN_ROWS_VIEWPORT_FRACTION_LANDSCAPE = 0.49f
internal const val MODERN_ROWS_VIEWPORT_FRACTION_PORTRAIT = 0.52f
internal val MODERN_ROW_TITLE_BOTTOM = 14.dp
internal val MODERN_ROW_TITLE_HEIGHT_FALLBACK = 24.dp

internal fun computeHeroBackdropHeightDp(
    maxHeightDp: androidx.compose.ui.unit.Dp,
    useLandscapePosters: Boolean,
    rowTitleHeightDp: androidx.compose.ui.unit.Dp
): androidx.compose.ui.unit.Dp {
    val fraction = if (useLandscapePosters) {
        MODERN_ROWS_VIEWPORT_FRACTION_LANDSCAPE
    } else {
        MODERN_ROWS_VIEWPORT_FRACTION_PORTRAIT
    }
    val rowsViewportHeight = maxHeightDp * fraction
    val raw = maxHeightDp - rowsViewportHeight + rowTitleHeightDp + MODERN_ROW_TITLE_BOTTOM
    return if (raw > maxHeightDp) maxHeightDp else raw
}
internal const val MODERN_TRAILER_OVERSCAN_ZOOM = 1.35f
internal const val MODERN_HERO_FOCUS_DEBOUNCE_MS = 90L
internal val MODERN_ROW_HEADER_FOCUS_INSET = 40.dp
internal val MODERN_LANDSCAPE_LOGO_GRADIENT = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to Color.Transparent,
        0.58f to Color.Transparent,
        1.0f to Color.Black.copy(alpha = 0.75f)
    )
)

@Immutable
internal data class HeroPreview(
    val title: String,
    val logo: String?,
    val description: String?,
    val contentTypeText: String?,
    val isSeries: Boolean = false,
    val yearText: String?,
    val runtimeText: String? = null,
    val secondaryHighlightText: String? = null,
    val ageRatingText: String? = null,
    val statusText: String? = null,
    val countryText: String? = null,
    val languageText: String? = null,
    val genres: List<String>,
    val poster: String?,
    val backdrop: String?,
    val imageUrl: String?,
    val comingSoonText: String? = null,
    val imdbText: String? = null
)

@Immutable
internal sealed class ModernPayload {
    data class ContinueWatching(val item: ContinueWatchingItem) : ModernPayload()
    data class Catalog(
        val focusKey: String,
        val itemId: String,
        val itemType: String,
        val addonBaseUrl: String,
        val trailerTitle: String,
        val trailerReleaseInfo: String?,
        val trailerApiType: String,
        val detailNavigationId: String = itemId
    ) : ModernPayload()
}

@Immutable
internal data class FocusedCatalogSelection(
    val focusKey: String,
    val payload: ModernPayload.Catalog
)

@Immutable
internal data class ModernCarouselItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val heroPreview: HeroPreview,
    val payload: ModernPayload,
    val metaPreview: MetaPreview? = null,
    val isNewSeason: Boolean = false,
    val releaseReminderBadge: ReleaseReminderBadge? = null,
    val isReleaseReminderSet: Boolean = false
)

@Immutable
internal data class HeroCarouselRow(
    val key: String,
    val title: String,
    val globalRowIndex: Int,
    val items: List<ModernCarouselItem>,
    val catalogId: String? = null,
    val addonId: String? = null,
    val apiType: String? = null,
    val supportsSkip: Boolean = false,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val numberStyle: NumberStyle = NumberStyle.OFF,
    val enrichmentReady: Boolean = true,
    val isXl: Boolean = false,
    val showXlSummary: Boolean = true,
    val landscapePosters: Boolean = false
)

@Immutable
internal data class CarouselRowLookups(
    val rowIndexByKey: Map<String, Int>,
    val rowByKey: Map<String, HeroCarouselRow>,
    val activeRowKeys: Set<String>,
    val activeItemKeysByRow: Map<String, Set<String>>,
    val orderedItemKeysByRow: Map<String, List<String>>,
    val activeCatalogItemIds: Set<String>
)

internal data class ModernCatalogRowBuildCacheEntry(
    val source: CatalogRow,
    val useLandscapePosters: Boolean,
    val showCatalogTypeSuffix: Boolean,
    val hidePlatformName: Boolean = false,
    val mappedRow: HeroCarouselRow
)

@Stable
internal class PendingRowFocusHolder {
    var key by mutableStateOf<String?>(null)
    var index by mutableStateOf<Int?>(null)
    var suppressBringIntoView by mutableStateOf(false)
    var nonce by mutableIntStateOf(0)

    var savedRestoreNonce by mutableIntStateOf(-1)

    val savedRestorePending: Boolean
        get() = key != null &&
            index != null &&
            savedRestoreNonce == nonce

    val verifiedCatalogRestorePending: Boolean
        get() = savedRestorePending &&
            key != "continue_watching"

    private var confirmedRowKey: String? = null
    private var confirmedItemIndex: Int? = null

    fun clearConfirmedFocus() {
        confirmedRowKey = null
        confirmedItemIndex = null
    }

    fun recordConfirmedFocus(rowKey: String, itemIndex: Int) {
        confirmedRowKey = rowKey
        confirmedItemIndex = itemIndex
    }

    fun matchesConfirmedCatalogRestore(expectedNonce: Int): Boolean =
        verifiedCatalogRestorePending &&
            nonce == expectedNonce &&
            confirmedRowKey == key &&
            confirmedItemIndex == index

    fun finishVerifiedCatalogRestore(expectedNonce: Int): Boolean {
        if (!verifiedCatalogRestorePending ||
            nonce != expectedNonce
        ) return false

        savedRestoreNonce = -1
        key = null
        index = null
        suppressBringIntoView = false
        return true
    }
}

@Stable
internal class ModernHomeUiCaches {
    val focusedItemByRow = mutableMapOf<String, Int>()

    /*
     * Unlike focusedItemByRow, this map is never prefilled with zero.
     * An entry exists only after a real poster has reported focus.
     */
    val lastActuallyFocusedIndexByRow =
        mutableMapOf<String, Int>()

    val userInteractedRows = mutableSetOf<String>()
    val itemFocusRequesters = mutableMapOf<String, MutableMap<String, FocusRequester>>()
    val rowListStates = mutableMapOf<String, LazyListState>()
    val loadMoreRequestedTotals = mutableMapOf<String, Int>()
    val previousRowItemCounts = mutableMapOf<String, Int>()
    val previousFirstItemKeyByRow = mutableMapOf<String, String?>()
    val previousItemKeysByRow = mutableMapOf<String, List<String>>()
    val previousEnrichmentReadyByRow = mutableMapOf<String, Boolean>()

    fun requesterFor(rowKey: String, itemKey: String): FocusRequester {
        val byIndex = itemFocusRequesters.getOrPut(rowKey) { mutableMapOf() }
        return byIndex.getOrPut(itemKey) { FocusRequester() }
    }
}

@Stable
internal class ModernCarouselRowBuildCache {
    var continueWatchingItems: List<ContinueWatchingItem> = emptyList()
    var continueWatchingTitle: String = ""
    var continueWatchingAirsDateTemplate: String = ""
    var continueWatchingUpcomingLabel: String = ""
    var continueWatchingUseLandscapePosters: Boolean = false
    var continueWatchingRow: HeroCarouselRow? = null
    val catalogRows = mutableMapOf<String, ModernCatalogRowBuildCacheEntry>()
    // per-item cache: rowKey -> (itemId -> cached carousel item + source MetaPreview)
    val catalogItemCache = mutableMapOf<String, MutableMap<String, CachedCarouselItem>>()
}

internal data class CachedCarouselItem(
    val source: MetaPreview,
    val useLandscapePosters: Boolean,
    val carouselItem: ModernCarouselItem
)


internal fun stableContinueWatchingOrderKeys(
    items: List<ContinueWatchingItem>
): List<String> =
    items.map { item ->
        when (item) {
            is ContinueWatchingItem.InProgress ->
                "${item.progress.contentType}:${item.progress.contentId}"

            is ContinueWatchingItem.NextUp ->
                "${item.info.contentType}:${item.info.contentId}"
        }
    }

internal fun buildContinueWatchingItem(
    item: ContinueWatchingItem,
    useLandscapePosters: Boolean,
    airsDateTemplate: String,
    upcomingLabel: String,
    context: android.content.Context
): ModernCarouselItem {
    val secondaryHighlightText = when (item) {
        is ContinueWatchingItem.InProgress -> {
            val progress = item.progress
            formatContinueWatchingProgressLabel(
                progress = progress,
                resumeLabel = context.getString(R.string.cw_resume),
                percentWatchedLabel = context.getString(R.string.cw_percent_watched),
                hoursMinLeftLabel = context.getString(R.string.cw_hours_min_left),
                minLeftLabel = context.getString(R.string.cw_min_left)
            )
        }
        is ContinueWatchingItem.NextUp -> {
            if (item.info.isReleaseAlert) {
                if (item.info.isNewSeasonRelease) {
                    context.getString(R.string.cw_new_season)
                } else {
                    context.getString(R.string.cw_new_episode)
                }
            } else if (!item.info.hasAired) {
                computeAirDateBadgeText(context, item.info.released, item.info.airDateLabel)
                    ?: context.getString(R.string.cw_upcoming)
            } else {
                context.getString(R.string.cw_next_up)
            }
        }
    }.uppercase()

    val heroPreview = when (item) {
        is ContinueWatchingItem.InProgress -> {
            val isSeries = isSeriesType(item.progress.contentType)
            val episodeCode = item.progress.episodeDisplayString
            val episodeTitle = item.progress.episodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(context)
            val episodeLabel = when {
                isSeries && episodeCode != null && episodeTitle != null -> "$episodeCode · $episodeTitle"
                isSeries && episodeCode != null -> episodeCode
                isSeries && episodeTitle != null -> episodeTitle
                else -> item.progress.contentType.replaceFirstChar { ch -> ch.uppercase() }
            }
            HeroPreview(
                title = item.progress.name,
                logo = item.progress.logo,
                description = item.episodeDescription ?: item.progress.episodeTitle?.localizeEpisodeTitle(context),
                contentTypeText = episodeLabel,
                isSeries = isSeries,
                yearText = extractYear(item.releaseInfo),
                secondaryHighlightText = secondaryHighlightText,
                genres = item.genres,
                poster = item.progress.poster,
                backdrop = item.progress.backdrop,
                imageUrl = if (useLandscapePosters) {
                    item.progress.backdrop ?: item.progress.poster
                } else {
                    item.progress.poster ?: item.progress.backdrop
                },
                imdbText = item.episodeImdbRating?.takeIf { it > 0f }?.let { "%.1f".format(it) }
            )
        }
        is ContinueWatchingItem.NextUp -> {
            val episodeCode = "S${item.info.season}E${item.info.episode}"
            val episodeTitle = item.info.episodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(context)
            val episodeLabel = if (episodeTitle != null) "$episodeCode · $episodeTitle" else episodeCode
            HeroPreview(
                title = item.info.name,
                logo = item.info.logo,
                description = item.info.episodeDescription
                    ?: item.info.episodeTitle?.localizeEpisodeTitle(context)
                    ?: item.info.airDateLabel?.let { airsDateTemplate.format(it) },
                contentTypeText = episodeLabel,
                isSeries = true,
                yearText = extractYear(item.info.releaseInfo),
                secondaryHighlightText = secondaryHighlightText,
                genres = item.info.genres,
                poster = item.info.poster,
                backdrop = item.info.backdrop,
                imageUrl = if (useLandscapePosters) {
                    firstNonBlank(item.info.backdrop, item.info.poster, item.info.thumbnail)
                } else {
                    firstNonBlank(item.info.poster, item.info.backdrop, item.info.thumbnail)
                },
                imdbText = item.info.imdbRating?.takeIf { it > 0f }?.let { "%.1f".format(it) }
            )
        }
    }

    val imageUrl = when (item) {
        is ContinueWatchingItem.InProgress -> if (useLandscapePosters) {
            if (isSeriesType(item.progress.contentType)) {
                firstNonBlank(item.episodeThumbnail, item.progress.poster, item.progress.backdrop)
            } else {
                firstNonBlank(item.progress.backdrop, item.progress.poster)
            }
        } else {
            if (isSeriesType(item.progress.contentType)) {
                firstNonBlank(heroPreview.poster, item.progress.poster, item.progress.backdrop)
            } else {
                firstNonBlank(item.progress.poster, item.progress.backdrop)
            }
        }
        is ContinueWatchingItem.NextUp -> if (useLandscapePosters) {
            if (item.info.hasAired) {
                firstNonBlank(item.info.thumbnail, item.info.poster, item.info.backdrop)
            } else {
                firstNonBlank(item.info.backdrop, item.info.poster, item.info.thumbnail)
            }
        } else {
            firstNonBlank(item.info.poster, item.info.backdrop, item.info.thumbnail)
        }
    }

    return ModernCarouselItem(
        key = continueWatchingItemKey(item),
        title = when (item) {
            is ContinueWatchingItem.InProgress -> item.progress.name
            is ContinueWatchingItem.NextUp -> item.info.name
        },
        subtitle = when (item) {
            is ContinueWatchingItem.InProgress -> item.progress.episodeDisplayString ?: item.progress.episodeTitle
            is ContinueWatchingItem.NextUp -> {
                val code = "S${item.info.season}E${item.info.episode}"
                if (item.info.hasAired) {
                    code
                } else {
                    item.info.airDateLabel?.let { "$code • ${airsDateTemplate.format(it)}" } ?: "$code • $upcomingLabel"
                }
            }
        },
        imageUrl = imageUrl,
        heroPreview = heroPreview.copy(imageUrl = imageUrl ?: heroPreview.imageUrl),
        payload = ModernPayload.ContinueWatching(item)
    )
}

private fun formatComingSoonHeroText(item: MetaPreview): String? {
    val hints = item.behaviorHints ?: return null
    if (hints.comingSoon != true) return null

    val upcomingSeason = hints.upcomingSeason?.takeIf { it >= 2 }

    val exactDateText = hints.releaseDate
        ?.trim()
        ?.takeIf { raw ->
            raw.length == 10 &&
                raw[4] == '-' &&
                raw[7] == '-'
        }
        ?.let { raw ->
            runCatching {
                val monthNumber = raw.substring(5, 7).toInt()
                val day = raw.substring(8, 10).toInt()

                val month = listOf(
                    "January", "February", "March", "April",
                    "May", "June", "July", "August",
                    "September", "October", "November", "December"
                )[monthNumber - 1]

                val suffix = when {
                    day % 100 in 11..13 -> "th"
                    day % 10 == 1 -> "st"
                    day % 10 == 2 -> "nd"
                    day % 10 == 3 -> "rd"
                    else -> "th"
                }

                "$month $day$suffix"
            }.getOrNull()
        }

    val releaseYear = hints.releaseYear
        ?.trim()
        ?.takeIf { value ->
            value.length == 4 && value.all(Char::isDigit)
        }
        ?: hints.releaseDate
            ?.take(4)
            ?.takeIf { value ->
                value.length == 4 && value.all(Char::isDigit)
            }

    val comingWhen = exactDateText ?: releaseYear ?: return null

    return if (upcomingSeason != null) {
        "Season $upcomingSeason Coming $comingWhen"
    } else {
        "Coming $comingWhen"
    }
}

private fun isReturningSeasonCatalogItem(item: MetaPreview): Boolean {
    if (!isSeriesType(item.apiType)) return false
    val hints = item.behaviorHints ?: return false
    if (hints.comingSoon != true && hints.newSeason != true) return false

    // A season number is mandatory. This deliberately refuses a bare
    // newSeason=true signal so a first-season premiere can never be mislabeled.
    val seasonNumber = if (hints.comingSoon == true) {
        hints.upcomingSeason ?: hints.newSeasonNumber
    } else {
        hints.newSeasonNumber ?: hints.upcomingSeason
    }
    return seasonNumber != null && seasonNumber >= 2
}

private fun streamingOriginalsAllowsNewSeasonBadge(
    row: CatalogRow,
    item: MetaPreview
): Boolean {
    if (row.addonId != STREAMING_ORIGINALS_ADDON_ID) return true
    if (!isSeriesType(item.apiType)) return false

    val catalogId = row.catalogId.trim().lowercase()
    return (
        isSeriesType(row.apiType) &&
            catalogId.startsWith("latest_series_")
        ) ||
        catalogId.startsWith("coming_soon_") ||
        catalogId == "coming_soon_series"
}

private fun globalComingSoonMovieStatus(
    item: MetaPreview
): String? {
    val hints = item.behaviorHints ?: return null

    val isGlobalComingSoonMovie =
        item.apiType.equals("movie", ignoreCase = true) &&
            hints.comingSoon == true &&
            hints.platformId.equals(
                "global",
                ignoreCase = true
            )

    if (!isGlobalComingSoonMovie) {
        return null
    }

    val theatricalDate =
        hints.theatricalReleaseDate
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { raw ->
                runCatching {
                    java.time.LocalDate.parse(raw)
                }.getOrNull()
            }

    /*
     * "IN THEATERS" means the title has reached its known US
     * theatrical/limited release date while its home release is
     * still upcoming.
     *
     * Unknown or future theatrical date => UPCOMING.
     */
    return if (
        theatricalDate != null &&
        !theatricalDate.isAfter(
            java.time.LocalDate.now()
        )
    ) {
        "In Theaters"
    } else {
        "Upcoming"
    }
}


internal fun buildCatalogItem(
    item: MetaPreview,
    row: CatalogRow,
    useLandscapePosters: Boolean,
    occurrence: Int,
    strTypeMovie: String = "",
    strTypeSeries: String = "",
    armedReleaseReminderKeys: Set<String> = emptySet(),
    releaseReminderBadge: ReleaseReminderBadge? = null
): ModernCarouselItem {
    val primaryReminderKey =
        com.nuvio.tv.data.local.releaseReminderKey(
            item.id,
            item.apiType
        )

    val imdbReminderKey =
        item.imdbId?.let { imdbId ->
            com.nuvio.tv.data.local.releaseReminderKey(
                imdbId,
                item.apiType
            )
        }

    val isReleaseReminderSet =
        item.behaviorHints?.comingSoon == true &&
            (
                primaryReminderKey?.let(
                    armedReleaseReminderKeys::contains
                ) == true ||
                    imdbReminderKey?.let(
                        armedReleaseReminderKeys::contains
                    ) == true
            )

    val heroPreview = HeroPreview(
        title = item.name,
        logo = item.logo,
        description = item.description,
        contentTypeText = when (item.apiType.lowercase()) {
            "movie" -> strTypeMovie.ifBlank { item.apiType.replaceFirstChar { ch -> ch.uppercase() } }
            "series" -> strTypeSeries.ifBlank { item.apiType.replaceFirstChar { ch -> ch.uppercase() } }
            else -> item.apiType.replaceFirstChar { ch -> ch.uppercase() }
        },
        isSeries = isSeriesType(item.apiType),
        yearText =
            extractYear(item.releaseInfo)
                ?: item.behaviorHints
                    ?.takeIf { it.comingSoon == true }
                    ?.let { hints ->
                        hints.releaseYear
                            ?.trim()
                            ?.takeIf { value ->
                                value.length == 4 &&
                                    value.all(Char::isDigit)
                            }
                            ?: hints.releaseDate
                                ?.trim()
                                ?.take(4)
                                ?.takeIf { value ->
                                    value.length == 4 &&
                                        value.all(Char::isDigit)
                                }
                    },
        runtimeText = if (item.behaviorHints?.comingSoon == true) {
            null
        } else {
            formatHeroRuntime(item.runtime)
        },
        ageRatingText = item.ageRating,
        statusText =
            globalComingSoonMovieStatus(item) ?: item.status,
        countryText = item.country,
        languageText = item.language?.uppercase(),
        genres = item.genres.take(3),
        poster = item.poster,
        backdrop = item.backdropUrl,
        imageUrl = if (useLandscapePosters) {
            item.landscapePoster ?: item.backdropUrl ?: item.poster
        } else {
            item.poster ?: item.backdropUrl
        },
        comingSoonText = formatComingSoonHeroText(item),
        imdbText = item.imdbRating?.takeIf { it > 0f }?.let { "%.1f".format(it) }
    )

    val allowsNewSeasonBadge =
        streamingOriginalsAllowsNewSeasonBadge(
            row = row,
            item = item
        )

    val scopedReleaseReminderBadge =
        if (
            !allowsNewSeasonBadge &&
            releaseReminderBadge == ReleaseReminderBadge.NEW_SEASON
        ) {
            null
        } else {
            releaseReminderBadge
        }

    return ModernCarouselItem(
        key = "catalog_${row.key()}_${item.detailNavigationId}_${occurrence}",
        title = item.name,
        subtitle = item.releaseInfo,
        imageUrl = if (useLandscapePosters) {
            item.landscapePoster ?: item.backdropUrl ?: item.poster
        } else {
            item.poster ?: item.backdropUrl
        },
        heroPreview = heroPreview,
        payload = ModernPayload.Catalog(
            focusKey = "${row.key()}::${item.detailNavigationId}",
            itemId = item.id,
            detailNavigationId = item.detailNavigationId,
            itemType = item.apiType,
            addonBaseUrl = row.addonBaseUrl,
            trailerTitle = item.name,
            trailerReleaseInfo = item.releaseInfo,
            trailerApiType = item.apiType
        ),
        metaPreview = item,
        isNewSeason =
            allowsNewSeasonBadge &&
                isReturningSeasonCatalogItem(item),
        releaseReminderBadge = scopedReleaseReminderBadge,
        isReleaseReminderSet = isReleaseReminderSet
    )
}

internal fun continueWatchingItemKey(item: ContinueWatchingItem): String {
    return when (item) {
        is ContinueWatchingItem.InProgress ->
            "cw_${item.progress.contentType}_${item.progress.contentId}"
        is ContinueWatchingItem.NextUp ->
            "cw_${item.info.contentType}_${item.info.contentId}"
    }
}

internal fun catalogRowKey(row: CatalogRow): String {
    return "${row.addonId}_${row.apiType}_${row.catalogId}"
}

internal fun catalogRowTitle(
    row: CatalogRow,
    showCatalogTypeSuffix: Boolean,
    hidePlatformName: Boolean = false,
    strTypeMovie: String = "",
    strTypeSeries: String = ""
): String {
    val baseCatalogName = row.catalogName.replaceFirstChar { it.uppercase() }
    val catalogName = if (hidePlatformName) stripPlatformNameFromTitle(baseCatalogName) else baseCatalogName
    if (!showCatalogTypeSuffix) return catalogName
    val typeLabel = when (row.apiType.lowercase()) {
        "movie" -> strTypeMovie.ifBlank { row.apiType.replaceFirstChar { it.uppercase() } }
        "series" -> strTypeSeries.ifBlank { row.apiType.replaceFirstChar { it.uppercase() } }
        else -> row.apiType.replaceFirstChar { it.uppercase() }
    }
    return "$catalogName - $typeLabel"
}

internal fun CatalogRow.key(): String {
    return "${addonId}_${apiType}_${catalogId}"
}

internal fun isSeriesType(type: String?): Boolean {
    return type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
}

internal fun firstNonBlank(vararg candidates: String?): String? {
    return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
}

internal fun extractYear(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return YEAR_REGEX.find(releaseInfo)?.value
}

private fun formatHeroRuntime(runtime: String?): String? {
    val normalized = runtime?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val hours = "(\\d+)\\s*h".toRegex().find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val minutes = "(\\d+)\\s*m(?:in)?".toRegex().find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val totalMinutes = when {
        hours != null || minutes != null -> (hours ?: 0) * 60 + (minutes ?: 0)
        else -> normalized.filter(Char::isDigit).toIntOrNull()
    } ?: return runtime

    val wholeHours = totalMinutes / 60
    val remainingMinutes = totalMinutes % 60
    return when {
        wholeHours > 0 && remainingMinutes > 0 -> "${wholeHours}h ${remainingMinutes}m"
        wholeHours > 0 -> "${wholeHours}h"
        else -> "${remainingMinutes}m"
    }
}

internal fun ContinueWatchingItem.contentId(): String {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.contentId
        is ContinueWatchingItem.NextUp -> info.contentId
    }
}

internal fun ContinueWatchingItem.contentType(): String {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.contentType
        is ContinueWatchingItem.NextUp -> info.contentType
    }
}

internal fun ContinueWatchingItem.season(): Int? {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.season
        is ContinueWatchingItem.NextUp -> info.seedSeason ?: info.season
    }
}

internal fun ContinueWatchingItem.episode(): Int? {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.episode
        is ContinueWatchingItem.NextUp -> info.seedEpisode ?: info.episode
    }
}

private val PLATFORM_KEYWORDS = listOf(
    "netflix"   to "netflix",
    "disney"    to "disney",
    "hbo"       to "hbo",
    "max"       to "hbo",
    "hulu"      to "hulu",
    "amazon"    to "amazon",
    "prime"     to "amazon",
    "apple"     to "apple",
    "paramount" to "paramount",
    "peacock"   to "peacock",
    "criterion" to "criterion"
)

internal fun inferPlatformId(title: String): String? {
    val lower = title.lowercase()
    return PLATFORM_KEYWORDS.firstOrNull { (keyword, _) -> keyword in lower }?.second
}

internal fun stripPlatformNameFromTitle(title: String): String {
    var result = title
    for ((keyword, _) in PLATFORM_KEYWORDS) {
        // Also consume a trailing "+" right after the keyword (e.g. "Disney+", "Apple TV+")
        // so the standalone symbol doesn't get left behind once the name is stripped.
        result = Regex("(?i)\\b" + Regex.escape(keyword) + "\\b\\s*\\+?").replace(result, "")
    }
    return result.replace(Regex("\\s{2,}"), " ").trim()
}