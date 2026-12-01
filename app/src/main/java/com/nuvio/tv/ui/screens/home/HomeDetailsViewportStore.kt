package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.Dp

class HomeDetailsViewportStore {
    private data class Geometry(
        val signature: List<Any?>,
        val rows: List<List<Any?>>,
        val selection: XlSceneSelection,
        val index: Int,
        val offset: Int,
        val density: Float,
        val screenHeight: Dp,
        val ordinaryTop: Dp,
        val estimatedXlHeight: Dp,
        val fullWidthIcons: Boolean,
        val contentLift: Dp,
        val metadataRestingTop: Dp,
        val metadataHeight: Float,
        val metadataLayoutHeight: Float,
        val referenceTop: Float?,
        val referenceHeader: Int?,
        val headers: Map<String, Float>,
        val heights: Map<String, Dp>,
        val summaries: Map<String, Dp>,
        val trims: Map<String, Dp>,
        val gaps: Map<String, Dp>,
        val heldGaps: Map<String, Dp>,
        val expanded: Map<String, Boolean>,
        val compression: Map<String, Float>,
        val metadata: Map<String, Float>
    )

    private var saved: Geometry? = null

    internal fun clear() {
        saved = null
    }

    private fun rowSignature(rows: List<HeroCarouselRow>) =
        rows.map {
            listOf(
                it.key, it.title, it.isXl, it.showXlSummary,
                it.landscapePosters, it.numberStyle,
                it.enrichmentReady, it.items.isNotEmpty()
            )
        }

    internal fun capture(
        scene: XlSceneState,
        list: LazyListState,
        rows: List<HeroCarouselRow>,
        signature: List<Any?>,
        rowKey: String?,
        itemIndex: Int
    ): Boolean {
        clear()

        val selected = restoredHomeSceneSelection(
            rows, rowKey, itemIndex
        ) ?: return false

        if (scene.selection?.rowKey != selected.rowKey ||
            scene.selection?.itemKey != selected.itemKey ||
            list.isScrollInProgress ||
            scene.verticalMotion != null ||
            scene.transition != null ||
            scene.previewReturn != null ||
            scene.fastReturn != null ||
            scene.navigationPresentationFrozen ||
            scene.ordinaryVerticalHold != null ||
            scene.headroomMoving.values.any { it } ||
            scene.rowHeights[selected.rowKey] == null ||
            scene.headerHeights[selected.rowKey] == null
        ) return false

        if (list.layoutInfo.visibleItemsInfo.none {
            it.key == selected.rowKey
        }) return false

        saved = Geometry(
            signature.toList(),
            rowSignature(rows),
            selected,
            list.firstVisibleItemIndex,
            list.firstVisibleItemScrollOffset,
            scene.density,
            scene.screenHeight,
            scene.ordinaryTop,
            scene.estimatedXlHeight,
            scene.fullWidthIcons,
            scene.xlContentLift,
            scene.metadataRestingTop,
            scene.metadataHeightPx,
            scene.metadataLayoutHeightPx,
            scene.portraitPeekReferenceTopPx,
            scene.portraitPeekReferenceHeaderPx,
            scene.headerHeights.toMap(),
            scene.rowHeights.toMap(),
            scene.summaryRowHeights.toMap(),
            scene.summaryTrailingGapReductions.toMap(),
            scene.headroomValues.toMap(),
            scene.heldHeadroomGoals.toMap(),
            scene.expandedXlRows.toMap(),
            scene.landscapePreXlCompression.toMap(),
            scene.metadataHeights.toMap()
        )

        return true
    }

    internal fun restore(
        scene: XlSceneState,
        rows: List<HeroCarouselRow>,
        signature: List<Any?>,
        focus: HomeScreenFocusState
    ): Boolean {
        val snapshot = saved ?: return false
        clear()

        if (!focus.hasSavedFocus ||
            snapshot.signature != signature ||
            snapshot.rows != rowSignature(rows) ||
            snapshot.selection.rowKey != focus.focusedRowKey ||
            snapshot.selection != scene.selection ||
            snapshot.index != focus.verticalScrollIndex ||
            snapshot.offset != focus.verticalScrollOffset
        ) {
            return false
        }

        scene.density = snapshot.density
        scene.screenHeight = snapshot.screenHeight
        scene.ordinaryTop = snapshot.ordinaryTop
        scene.estimatedXlHeight = snapshot.estimatedXlHeight
        scene.fullWidthIcons = snapshot.fullWidthIcons
        scene.xlContentLift = snapshot.contentLift
        scene.metadataRestingTop = snapshot.metadataRestingTop
        scene.metadataHeightPx = snapshot.metadataHeight
        scene.metadataLayoutHeightPx = snapshot.metadataLayoutHeight
        scene.portraitPeekReferenceTopPx = snapshot.referenceTop
        scene.portraitPeekReferenceHeaderPx = snapshot.referenceHeader

        scene.headerHeights.putAll(snapshot.headers)
        scene.rowHeights.putAll(snapshot.heights)
        scene.summaryRowHeights.putAll(snapshot.summaries)
        scene.summaryTrailingGapReductions.putAll(snapshot.trims)
        scene.headroomValues.putAll(snapshot.gaps)
        scene.heldHeadroomGoals.putAll(snapshot.heldGaps)
        scene.expandedXlRows.clear()
        scene.expandedXlRows.putAll(snapshot.expanded)
        scene.landscapePreXlCompression.clear()
        scene.landscapePreXlCompression.putAll(snapshot.compression)
        scene.metadataHeights.putAll(snapshot.metadata)

        return true
    }
}
