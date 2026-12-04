package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/** Keep all measured rows, even those just outside the viewport. */
internal data class XlCompactHandoffRow(
    val index: Int, val key: String, val rawTop: Int, val paintedTop: Float, val bodyHeight: Int
)

internal fun xlCompactHandoffAnchor(
    measured: List<XlCompactHandoffRow>, gapsPx: List<Int>, viewportHeight: Int, padding: Int
): Triple<Int, Int, Map<String, Float>>? {
    val anchor = measured.filter { it.paintedTop + it.bodyHeight > 0f &&
        it.paintedTop < viewportHeight }.minByOrNull { kotlin.math.abs(it.paintedTop) } ?: return null
    val offsets = measured.associate { row ->
        val removed = if (row.index >= anchor.index)
            (anchor.index until row.index).sumOf { gapsPx[it] }
        else -(row.index until anchor.index).sumOf { gapsPx[it] }
        val compactTop = anchor.paintedTop + row.rawTop - anchor.rawTop - removed
        row.key to (row.paintedTop - compactTop)
    }.filterValues { kotlin.math.abs(it) > 0.5f }
    return Triple(anchor.index, (padding - anchor.paintedTop).roundToInt(), offsets)
}

/**
 * All distances are physical pixels. Structural offsets anticipate the
 * one-time spacer commit. Virtual clearance pushes previously visible rows
 * above the viewport without changing any of the selected row's geometry.
 */
internal data class XlLandingPaintPlan(
    val offsets: Map<String, Float>,
    val virtualClearancePx: Float,
    val keepHeldOrdinaryMask: Boolean = false
)

/**
 * A new ordinary hero cannot acquire its edge mask by covering a visible
 * portrait. The prior row's geometry must clear first. A retained/returning
 * ordinary hero is different: it already owns a travelling or stationary
 * mask and must keep that existing presentation.
 *
 * This policy applies only to the compact rapid landing planner. Direct
 * ordinary-to-ordinary navigation still uses its original fixed hero band.
 */
internal fun xlRapidLandingClearsPredecessor(
    selectedIsXl: Boolean,
    predecessorIsXl: Boolean,
    predecessorIsPortrait: Boolean,
    returningOrdinaryHero: Boolean,
    heldContinueWatchingPredecessor: Boolean = false
): Boolean = !selectedIsXl &&
    (
        predecessorIsXl ||
        heldContinueWatchingPredecessor ||
        (predecessorIsPortrait && !returningOrdinaryHero)
    )

internal fun xlLandingPaintPlan(
    keys: List<String>,
    gapsPx: List<Float>,
    selectedIndex: Int,
    compressedFollowingIndex: Int?,
    ordinaryDestination: Boolean,
    predecessorBottomAtCompactAnchorPx: Float,
    overscanPx: Float
): XlLandingPaintPlan {
    require(keys.size == gapsPx.size && selectedIndex in keys.indices)
    val anchorPrefix = gapsPx.take(selectedIndex + 1).sum()
    var cumulative = 0f
    var compressed = 0f
    val structural = gapsPx.mapIndexed { i, gap ->
        cumulative += gap
        if (i == compressedFollowingIndex) compressed += gap
        cumulative - anchorPrefix - compressed
    }
    val clearance = if (ordinaryDestination && selectedIndex > 0)
        (predecessorBottomAtCompactAnchorPx + structural[selectedIndex - 1] + overscanPx)
            .coerceAtLeast(0f) else 0f
    val offsets = keys.mapIndexedNotNull { i, key ->
        val delta = structural[i] - if (i < selectedIndex) clearance else 0f
        if (delta != 0f) key to delta else null
    }.toMap()
    return XlLandingPaintPlan(offsets, clearance)
}


/** A single immutable painted frame: the ordinary metadata and its mask
 *  always share a displacement, including a direction reversal. */
internal data class XlRetainedPresentation(
    val metadata: XlMetadataSnapshot?,
    val epoch: Int,
    val translation: Float,
    val alpha: Float,
    val clipTop: Float,
    val mask: Pair<Float, Float>,
    val originRowIndex: Int = -1
) {
    // Use the XL's PAINTED bounds, not logical focus or accumulated scroll
    // distance. The same correction moves both metadata and its feather.
    fun outsideXl(xlTop: Float, xlBottom: Float, xlAbove: Boolean,
        viewportPx: Float, featherPx: Float): XlRetainedPresentation? {
        val shift = if (xlAbove) (xlBottom - mask.first).coerceAtLeast(0f)
            else (xlTop - featherPx - mask.second).coerceAtMost(0f)
        return moved(-shift, viewportPx, featherPx)
    }

    fun moved(consumedPx: Float, viewportPx: Float, featherPx: Float): XlRetainedPresentation? {
        val top = mask.first - consumedPx
        val bottom = mask.second - consumedPx
        if (bottom + featherPx <= 0f || top >= viewportPx) return null
        return copy(translation = translation - consumedPx, mask = top to bottom)
    }
}

/**
 * The rapid navigation presentation has exactly one outgoing owner.
 * Capture once on takeover; every subsequent delta translates the same
 * painted frame. An intermediate destination cannot replace that frame.
 */
internal class XlNavigationPresentation {
    var identity by androidx.compose.runtime.mutableStateOf<XlRetainedPresentation?>(null)
        private set
    private var travel by androidx.compose.runtime.mutableFloatStateOf(0f)
    val outgoing: XlRetainedPresentation?
        get() = identity?.let { frame ->
            frame.copy(translation = frame.translation - travel,
                mask = (frame.mask.first - travel) to (frame.mask.second - travel))
        }

    fun capture(frame: XlRetainedPresentation?) {
        if (identity == null && frame != null) {
            travel = 0f
            identity = frame
        }
    }

    fun advance(consumedPx: Float, viewportPx: Float, featherPx: Float) {
        val frame = identity ?: return
        if (consumedPx == 0f) return
        val next = travel + consumedPx
        if (frame.mask.second - next + featherPx <= 0f || frame.mask.first - next >= viewportPx)
            clear()
        else travel = next
    }

    fun clear() {
        identity = null
        travel = 0f
    }
}


/** A heading can paint inside the viewport while its lazy item's raw
 *  geometry is still below it. The fallback owns only that title strip. */
internal fun xlMissingTitlePeekTop(rawTop: Float, translation: Float, viewport: Float): Float? {
    if (!rawTop.isFinite() || !translation.isFinite() || viewport <= 0f) return null
    val top = rawTop + translation
    return top.takeIf { rawTop >= viewport && it < viewport && it >= viewport * 0.75f }
}


/**
 * Resolve a held-scroll landing using the same physical poster
 * alignment distances as the continuous scroll driver.
 *
 * When the current focus is still measurable, do not select
 * a row behind it in the direction of the held input.
 */
internal fun xlHeldLandingIndex(
    candidates: List<Pair<Int, Float>>,
    focusedIndex: Int,
    direction: Int
): Int? {
    val measured = candidates.filter {
        it.second.isFinite()
    }

    if (measured.isEmpty()) return null

    val focusMeasured = measured.any {
        it.first == focusedIndex
    }

    val directional = if (focusMeasured) {
        measured.filter {
            when {
                direction < 0 -> it.first <= focusedIndex
                direction > 0 -> it.first >= focusedIndex
                else -> true
            }
        }
    } else measured

    return directional.minWithOrNull(
        compareBy<Pair<Int, Float>> {
            kotlin.math.abs(it.second)
        }.thenBy {
            if (it.first == focusedIndex) 0 else 1
        }
    )?.first
}


/**
 * Restrict a travelling ordinary hero mask to its own side
 * of an intersecting XL row. Do not translate the mask:
 * doing so would uncover unrelated posters elsewhere.
 */
internal fun xlHeldMaskOutsideRow(
    mask: Pair<Float, Float>,
    rowTop: Float,
    rowBottom: Float,
    xlAboveOwner: Boolean
): Pair<Float, Float>? {
    if (mask.first >= mask.second) return null
    if (rowTop >= rowBottom ||
        rowBottom <= mask.first ||
        rowTop >= mask.second
    ) return mask

    val top = if (xlAboveOwner)
        maxOf(mask.first, rowBottom) else mask.first

    val bottom = if (xlAboveOwner)
        mask.second else minOf(mask.second, rowTop)

    return if (top < bottom) top to bottom else null
}

/**
 * Only preserve an existing stationary band when it already
 * covers substantially the same region. A new destination
 * cannot instantly acquire a full-height opaque mask.
 */
internal fun xlCanRetainHeldStationaryMask(
    sameOwner: Boolean,
    mask: Pair<Float, Float>?,
    ordinaryTopPx: Float
): Boolean {
    if (!sameOwner || mask == null || ordinaryTopPx <= 0f)
        return false

    val covered = (
        minOf(mask.second, ordinaryTopPx) -
            maxOf(mask.first, 0f)
        ).coerceAtLeast(0f)

    return covered >= ordinaryTopPx * 0.8f
}
