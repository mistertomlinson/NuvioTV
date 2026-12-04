package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

class XlSceneStateTest {
    private fun selection(key: String, index: Int, xl: Boolean = false, summary: Boolean = true) =
        XlSceneSelection(key, key, index, xl, summary,
            HeroPreview(key, null, key, "Movie", yearText = null, genres = emptyList(), poster = null, backdrop = key, imageUrl = null))
    private fun layout() = mockk<LazyListLayoutInfo> { every { visibleItemsInfo } returns emptyList() }

    @Test fun `rapid ordinary navigation holds the last painted XL exit until the latest resolved hero`() {
        val scene = XlSceneState(selection("XL", 2, true))
        val first = selection("C", 3)
        val painted = first.preview.copy(description = "Enriched visible metadata")
        scene.focus(first, layout())
        val exit = checkNotNull(scene.transition).id
        scene.exitMetadataAlpha = 0.25f
        scene.recordMetadata(XlMetadataSnapshot("C", painted), alpha = 0.25f)
        scene.focus(selection("D", 4), layout())
        scene.focus(selection("E", 5), layout())
        assertEquals("Keep clearance ownership through rapid navigation", exit, scene.transition?.id)
        assertEquals("Further keys cannot restart a running fade", 0.25f, scene.exitMetadataAlpha, 0f)
        assertEquals(XlMetadataSnapshot("C", painted), scene.stationaryMetadata)
        scene.exitMetadataAlpha = 1f
        scene.rowsSettled(exit); scene.complete(exit)
        assertNull(scene.transition)
        assertEquals(XlMetadataSnapshot("C", painted), scene.stationaryMetadata)
        scene.resolveStationaryMetadata(first.preview)
        assertEquals("C", scene.stationaryMetadata?.rowKey)
        scene.resolveStationaryMetadata(scene.selection?.preview)
        assertNull(scene.stationaryMetadata)
    }

    @Test fun `a completed immediate exit does not keep bypassing the ordinary debounce`() {
        val scene = XlSceneState(selection("XL", 2, true))
        val first = selection("C", 3)
        scene.focus(first, layout())
        scene.recordMetadata(XlMetadataSnapshot("C", first.preview))
        scene.complete(checkNotNull(scene.transition).id)
        assertEquals("C", scene.stationaryMetadata?.rowKey)
        scene.focus(selection("D", 4), layout())
        assertNull(scene.transition)
        assertEquals("C", scene.stationaryMetadata?.rowKey)
    }

    @Test fun `returning into XL carries the actually visible held hero`() {
        val xl = selection("XL", 2, true)
        val scene = XlSceneState(xl)
        val first = selection("C", 3)
        scene.focus(first, layout())
        scene.recordMetadata(XlMetadataSnapshot("C", first.preview))
        scene.focus(selection("D", 4), layout())
        scene.focus(xl, layout())
        assertEquals("C", scene.transition?.outgoingMetadata?.rowKey)
        assertNull(scene.stationaryMetadata)
    }

    @Test fun `return restoration chooses the saved XL title before the default first row`() {
        val saved = selection("XL", 1, true)
        fun row(selection: XlSceneSelection) = HeroCarouselRow(selection.rowKey, selection.rowKey,
            selection.rowIndex, listOf(ModernCarouselItem(selection.itemKey, selection.itemKey, null, null,
                selection.preview, ModernPayload.Catalog(selection.itemKey, selection.itemKey, "movie", "", selection.itemKey, null, "movie"))),
            isXl = selection.isXl)
        val rows = listOf(row(selection("A", 0)), row(saved))
        assertEquals(saved, restoredHomeSceneSelection(rows, "XL", 0))
        assertEquals(saved, restoredHomeSceneSelection(rows, "XL", 999))
        assertNull(restoredHomeSceneSelection(rows, "gone", 0))
        assertNull(restoredHomeSceneSelection(emptyList(), "XL", 0))
    }

    @Test fun `boundary preserves the painted ordinary preview rather than substituting an adjacent row`() {
        val ordinary = selection("A", 1)
        val scene = XlSceneState(ordinary)
        val painted = ordinary.preview.copy(description = "Visible enriched metadata")
        scene.recordMetadata(XlMetadataSnapshot("A", painted))
        scene.recordBackdrop(painted)
        scene.focus(selection("XL", 2, true), layout())
        assertEquals(painted, scene.transition?.outgoingMetadata?.preview)
        assertEquals(painted, scene.transition?.outgoingBackdrop)
        val id = checkNotNull(scene.transition).id
        scene.rowsSettled(id); scene.complete(id)
        assertNull(scene.transition)
        assertTrue(scene.selection?.isXl == true)
    }

    @Test fun `ordinary navigation never starts a moving metadata boundary`() {
        val scene = XlSceneState(selection("A", 1))
        scene.focus(selection("B", 2), layout())
        assertNull(scene.transition)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
    }

    @Test fun `scroll displacement continues after the original owner leaves the composed window`() {
        val anchor = XlScrollAnchor(mapOf("A" to 260, "XL" to 510))
        assertEquals(-100f, anchor.displacement(mapOf("A" to 160, "XL" to 410)), 0f)
        assertEquals(-350f, anchor.displacement(mapOf("XL" to 160, "C" to 610)), 0f)
        assertEquals(-450f, anchor.displacement(mapOf("XL" to 60, "C" to 510)), 0f)
        assertEquals(-450f, anchor.displacement(mapOf("XL" to 60, "C" to 510)), 0f)
    }

    @Test fun `layout scroll anchor matches map tracking during row recycling`() {
        val anchor = XlScrollAnchor.fromLayout(positionedLayout("A" to 260, "XL" to 510))
        assertEquals(-100f, anchor.displacementFromLayout(positionedLayout("A" to 160, "XL" to 410)), 0f)
        assertEquals(-350f, anchor.displacementFromLayout(positionedLayout("XL" to 160, "C" to 610)), 0f)
        assertEquals(-450f, anchor.displacementFromLayout(positionedLayout("XL" to 60, "C" to 510)), 0f)
        assertEquals("Repeated draws cannot advance the anchor",
            -450f, anchor.displacementFromLayout(positionedLayout("XL" to 60, "C" to 510)), 0f)
        assertEquals("A frame with no visible rows preserves accumulated distance",
            -450f, anchor.displacementFromLayout(layout()), 0f)
        assertEquals("First row after a fully recycled window establishes a new anchor",
            -450f, anchor.displacementFromLayout(positionedLayout("C" to 480)), 0f)
        assertEquals(-480f, anchor.displacementFromLayout(positionedLayout("C" to 450)), 0f)
    }

    @Test fun `layout anchor includes padding and handles visible row buffer growth`() {
        fun frame(padding: Int, vararg positions: Pair<String, Int>): LazyListLayoutInfo = mockk {
            every { beforeContentPadding } returns padding
            every { visibleItemsInfo } returns positions.mapIndexed { i, (rowKey, y) ->
                mockk<androidx.compose.foundation.lazy.LazyListItemInfo> {
                    every { key } returns rowKey
                    every { index } returns i
                    every { offset } returns y
                }
            }
        }
        val anchor = XlScrollAnchor.fromLayout(frame(20, "A" to 260))
        assertEquals("A padding change is real coordinate movement",
            10f, anchor.displacementFromLayout(frame(50, "A" to 240)), 0f)
        val wide = (0 until 16).map { "row-$it" to (500 + it * 80) }.toTypedArray()
        assertEquals("No shared row means no spurious jump",
            10f, anchor.displacementFromLayout(frame(50, *wide)), 0f)
        val shifted = (0 until 16).map { "row-$it" to (495 + it * 80) }.toTypedArray()
        assertEquals("The expanded buffer follows the first shared key",
            5f, anchor.displacementFromLayout(frame(50, *shifted)), 0f)
    }

    @Test fun `compact exit retains its opened gap until return to that XL has finished`() {
        val xl = selection("XL", 2, true, false)
        val scene = XlSceneState(xl)
        scene.focus(selection("C", 3), layout())
        assertTrue(scene.transition?.compactExit == true)
        assertEquals(true, scene.expandedXlRows["XL"])
        // Recycling the XL item alone is not a completed row landing.
        // The ordinary mask must not appear while the follower still moves.
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        assertEquals(0f, scene.exitMetadataAlpha, 0f)
        assertFalse(checkNotNull(scene.transition).deferOrdinaryReveal)
        val exit = checkNotNull(scene.transition).id
        scene.exitMetadataAlpha = 1f
        scene.rowsSettled(exit); scene.complete(exit)
        assertEquals(true, scene.expandedXlRows["XL"])
        scene.focus(selection("D", 4), layout())
        assertEquals(true, scene.expandedXlRows["XL"])
        scene.focus(xl, layout())
        assertEquals(true, scene.expandedXlRows["XL"])
        val enter = checkNotNull(scene.transition).id
        scene.rowsSettled(enter); scene.complete(enter)
        assertNull(scene.expandedXlRows["XL"])
    }

    @Test fun `an interrupted transition cannot complete a newer one`() {
        val scene = XlSceneState(selection("A", 1))
        scene.focus(selection("XL", 2, true), layout())
        val first = checkNotNull(scene.transition).id
        scene.focus(selection("A", 1), layout())
        val second = checkNotNull(scene.transition).id
        scene.rowsSettled(first); scene.complete(first)
        assertEquals(second, scene.transition?.id)
        assertFalse(checkNotNull(scene.transition).rowsSettled)
        assertEquals(1, scene.metadataEpoch)
    }

    @Test fun `only the committed backdrop frame can release the black handoff`() {
        val state = XlBackdropPresentation(null, false)
        state.token = 7
        state.expectFrame(7, "B")
        state.frameReady(6, "B"); assertFalse(state.ready())
        state.frameReady(7, "A"); assertFalse(state.ready())
        state.frameReady(7, "B"); assertTrue(state.ready())
        state.token = 8
        state.expectFrame(8, "B")
        assertTrue("An unchanged already-rendered bitmap needs no second load callback", state.ready())
    }

    @Test fun `a sharp callback cannot release a blurred frame with the same URL`() {
        val state = XlBackdropPresentation(null, false)
        state.token = 1
        state.expectFrame(1, "same", false)
        state.frameReady(1, "same", false)
        assertTrue(state.ready())
        state.token = 2
        state.expectFrame(2, "same", true)
        assertFalse(state.ready())
        state.frameReady(2, "same", false)
        assertFalse("The old variant must not reveal an unprepared blur", state.ready())
        state.frameReady(2, "same", true)
        assertTrue(state.ready())
        state.token = 3
        state.expectFrame(3, "same", false)
        assertFalse("An XL exit must wait for the sharp variant", state.ready())
    }

    @Test fun `reversing a compact exit cannot invent metadata that was still transparent`() {
        val xl = selection("XL", 2, true, false)
        val normal = selection("C", 3)
        val scene = XlSceneState(xl)
        scene.focus(normal, layout())
        scene.recordMetadata(XlMetadataSnapshot("C", normal.preview), alpha = 0f)
        scene.focus(xl, layout())
        assertNull(scene.transition?.outgoingMetadata)
    }

    @Test fun `a second down keeps the original visible outgoing block until it leaves the screen`() {
        val ordinary = selection("A", 1)
        val scene = XlSceneState(ordinary)
        scene.recordMetadata(XlMetadataSnapshot("A", ordinary.preview))
        scene.focus(selection("XL", 2, true, false), layout())
        scene.recordMetadata(XlMetadataSnapshot("A", ordinary.preview), -40f)
        scene.focus(selection("C", 3), layout())
        assertEquals("A", scene.transition?.outgoingMetadata?.rowKey)
        assertEquals(-40f, checkNotNull(scene.transition).initialMetadataTranslation, 0f)
        assertTrue(checkNotNull(scene.transition).deferOrdinaryReveal)
    }

    @Test fun `reversing back to the visible owner preserves its metadata composition`() {
        val ordinary = selection("A", 1)
        val scene = XlSceneState(ordinary)
        scene.recordMetadata(XlMetadataSnapshot("A", ordinary.preview))
        scene.focus(selection("XL", 2, true), layout())
        scene.focus(ordinary, layout())
        assertEquals(0, scene.metadataEpoch)
        assertTrue(checkNotNull(scene.transition).keepMetadataVisible)
        assertFalse(checkNotNull(scene.transition).deferOrdinaryReveal)
    }
    @Test fun `exiting XL cannot revive its date in the ordinary badge from a frozen hero`() {
        val xl = selection("XL", 1, true).let { it.copy(preview = it.preview.copy(comingSoonText = "NOVEMBER 30")) }
        val normal = selection("C", 2)
        val scene = XlSceneState(xl)
        val backdrop = XlBackdropPresentation(xl.preview, true)
        scene.focus(normal, layout())
        assertNull(ordinaryComingSoonText(scene, backdrop, xl.preview, false))
        val id = checkNotNull(scene.transition).id
        scene.rowsSettled(id)
        assertNull(ordinaryComingSoonText(scene, backdrop, xl.preview, false))
        scene.complete(id)
        assertNull(ordinaryComingSoonText(scene, backdrop, xl.preview, false))
    }

    @Test fun `a following ordinary coming soon badge uses its own date only after landing`() {
        val xl = selection("XL", 1, true).let { it.copy(preview = it.preview.copy(comingSoonText = "NOVEMBER 30")) }
        val next = selection("C", 2).let { it.copy(preview = it.preview.copy(comingSoonText = "DECEMBER 4")) }
        val scene = XlSceneState(xl)
        val backdrop = XlBackdropPresentation(xl.preview, true)
        scene.focus(next, layout())
        assertNull(ordinaryComingSoonText(scene, backdrop, xl.preview, false))
        scene.rowsSettled(checkNotNull(scene.transition).id)
        assertEquals("DECEMBER 4", ordinaryComingSoonText(scene, backdrop, xl.preview, false))
        assertNull(ordinaryComingSoonText(scene, backdrop, xl.preview, true))
    }

    @Test fun `a reversal retains the visible portion of a clipped incoming metadata block`() {
        val xl = selection("XL", 1, true, false)
        val normal = selection("C", 2)
        val scene = XlSceneState(xl)
        scene.focus(normal, layout())
        scene.recordMetadata(XlMetadataSnapshot("C", normal.preview), 130f, 1f, clipTop = 180f)
        scene.focus(xl, layout())
        assertEquals("C", scene.transition?.outgoingMetadata?.rowKey)
        assertEquals(180f, checkNotNull(scene.transition).outgoingMetadataClipTop, 0f)
    }


    private fun positionedLayout(vararg positions: Pair<String, Int>): LazyListLayoutInfo = mockk {
        every { beforeContentPadding } returns 0
        every { visibleItemsInfo } returns positions.mapIndexed { i, (rowKey, top) ->
            mockk<androidx.compose.foundation.lazy.LazyListItemInfo> {
                every { key } returns rowKey
                every { index } returns i
                every { offset } returns top
                every { size } returns 280
            }
        }
    }

    @Test fun `logical destination cannot start the scroll before real focus arrives`() {
        val scene = XlSceneState(selection("XL", 1, true, false))
        val launched = mutableListOf<XlVerticalMotion>()
        scene.verticalLauncher = { launched += it }
        val next = selection("C", 2)
        val layout = positionedLayout("XL" to 54, "C" to 500)
        scene.armBoundaryFocus()
        scene.focus(next, layout, focusConfirmed = false)
        assertTrue(scene.boundaryFocusArmed)
        assertNotNull(scene.verticalMotion)
        assertTrue(launched.isEmpty())
        scene.confirmFocus("another-row")
        assertTrue(launched.isEmpty())
        scene.confirmFocus("C")
        assertFalse(scene.boundaryFocusArmed)
        assertEquals(1, launched.size)
        scene.focus(next, layout, focusConfirmed = false)
        scene.confirmFocus("C")
        assertEquals("Focus callbacks cannot restart the same movement", 1, launched.size)
    }

    @Test fun `CW exit uses its measured short row and returns the XL prefix on the same clock`() {
        val scene = XlSceneState(selection("XL", 1, true))
        scene.rowHeights["continue_watching"] = 180.dp
        scene.headroomValues["XL"] = 45.dp
        scene.metadataLayoutHeightPx = 220f
        scene.metadataHeights["continue_watching"] = 140f
        val layout = positionedLayout("XL" to 20)
        scene.focus(selection("continue_watching", 0), layout, focusConfirmed = false)
        val motion = checkNotNull(scene.verticalMotion)
        assertTrue("Use the offscreen CW row's real height", motion.scrollPx < 0f)
        assertEquals(XlGapMotion("XL", 45.dp, 0.dp), motion.secondaryGap)
        assertEquals(0.dp, motion.toGap)
        assertEquals("Prepare the actual shorter metadata position before moving", 134.dp, scene.metadataRestingTop)
    }

    @Test fun `double Up carries old metadata off screen and does not mask the first XL card`() {
        val old = selection("D", 6)
        val first = selection("XL", 0, true)
        val scene = XlSceneState(old)
        scene.recordMetadata(XlMetadataSnapshot("D", old.preview))
        scene.beginFastReturn(first, positionedLayout("D" to 260))
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, positionedLayout("D" to 260), true, 260f, 1f, 540f))
        assertNull("The old metadata band has slid below the viewport",
            xlSceneMetadataMask(scene, positionedLayout("D" to 860), true, 260f, 1f, 540f))
        scene.finishFastReturn(first)
        assertEquals(first, scene.selection)
        assertNull(scene.transition)
        assertNull(scene.fastReturn)
        assertNull(xlSceneMetadataMask(scene, positionedLayout("XL" to 54), true, 260f, 1f, 540f))
    }

    @Test fun `a first ordinary row uses its reachable natural header instead of an impossible extra six pixels`() {
        val scene = XlSceneState(selection("continue_watching", 0))
        scene.headerHeights["continue_watching"] = 34f
        val layout = positionedLayout("continue_watching" to 0)
        every { layout.beforeContentPadding } returns 260
        assertEquals(34f, scene.ordinaryPosterInset("continue_watching", 0), 0f)
        assertEquals(0f, checkNotNull(scene.incomingTranslation(layout, 260f, 1f)), 0f)
        assertEquals("Other ordinary rows keep their existing anchor", 40f, scene.ordinaryPosterInset("C", 2), 0f)
    }

    @Test fun `prepared metadata reserves the same gap before and after XL exit focus`() {
        val scene = XlSceneState(selection("XL", 1, true))
        scene.metadataRestingTop = 54.dp
        scene.metadataLayoutHeightPx = 220f
        scene.metadataHeights["C"] = 140f
        val before = scene.followingHeadroom("XL", "C", 1f, true)
        scene.focus(selection("C", 2), layout())
        assertEquals(before, scene.followingHeadroom("XL", "C", 1f, true))
    }
    @Test fun `actual focus rebuilds motion when logical selection preceded row measurement`() {
        val scene = XlSceneState(selection("A", 1))
        val xl = selection("XL", 2, true, false)
        val launched = mutableListOf<XlVerticalMotion>()
        scene.verticalLauncher = { launched += it }
        scene.rowHeights["A"] = 240.dp
        scene.focus(xl, layout(), focusConfirmed = false)
        assertNotNull(scene.transition)
        assertNull("The recycled row is not measured yet", scene.verticalMotion)
        scene.focus(xl, positionedLayout("A" to 0, "XL" to 500), focusConfirmed = true)
        assertNotNull("Actual focus must retry with the newly measured destination", scene.verticalMotion)
        assertEquals(1, launched.size)
        scene.confirmFocus("XL", positionedLayout("A" to 0, "XL" to 500))
        assertEquals("The late-measurement retry cannot start another owner", 1, launched.size)
    }

    @Test fun `compact landing uses one physical pixel anchor at fractional densities`() {
        for (scale in listOf(1.25f, 1.5f, 2.625f, 3f)) {
            val scene = XlSceneState(selection("XL", 1, true, false)).apply {
                density = scale
                ordinaryTop = 259.2f.dp
                headerHeights["C"] = (39.7f * scale).toInt().toFloat()
                headroomValues["C"] = 7.3f.dp
            }
            val next = selection("C", 2)
            val startTop = (500 * scale).toInt()
            scene.focus(next, positionedLayout("XL" to 40, "C" to startTop), focusConfirmed = false)
            val motion = checkNotNull(scene.verticalMotion)
            assertEquals("The list receives a whole physical-pixel distance", motion.scrollPx.toInt().toFloat(), motion.scrollPx, 0f)
            scene.headroomValues["C"] = motion.toGap
            val landed = positionedLayout("C" to startTop - motion.scrollPx.toInt())
            assertEquals("No residual relocation after releasing the owned spring at density $scale", 0f,
                checkNotNull(scene.incomingTranslation(landed, scene.ordinaryTop.value * scale, scale)), 0f)
        }
    }

    @Test fun `stale focus draws cannot release a newer motion and cancellation releases its waiter`() {
        val scene = XlSceneState(selection("XL", 1, true, false))
        scene.focus(selection("C", 2), positionedLayout("XL" to 40, "C" to 500), focusConfirmed = false)
        val motion = checkNotNull(scene.verticalMotion)
        val signal = scene.requestFocusPaint(motion.id)
        scene.recordFocusPaint(motion.id - 1, motion.id)
        assertFalse(signal.isCompleted)
        scene.recordFocusPaint(motion.id, motion.id)
        assertTrue(signal.isCompleted)
        val waiting = scene.requestFocusPaint(motion.id)
        scene.cancelVerticalMotion()
        assertTrue("An interrupted or detached scene cannot leave a suspended scroll owner", waiting.isCancelled)
        assertNull(scene.verticalMotion)
    }

    @Test fun `canceling focus preparation releases ownership before resuming its waiter`() = kotlinx.coroutines.runBlocking {
        val scene = XlSceneState(selection("XL", 1, true, false))
        scene.focus(selection("C", 2), positionedLayout("XL" to 40, "C" to 500), focusConfirmed = false)
        val motion = checkNotNull(scene.verticalMotion)
        val signal = scene.requestFocusPaint(motion.id)
        var ownerWhenReleased: XlVerticalMotion? = motion
        val waiter = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            try { signal.await() } finally { ownerWhenReleased = scene.verticalMotion }
        }
        scene.cancelVerticalMotion()
        waiter.join()
        assertNull("A canceled waiter cannot clear a still-published old owner", ownerWhenReleased)
        assertEquals("Preserve the gap before cancellation resumes work", motion.fromGap, scene.heldHeadroomGoals["C"])
    }

    @Test fun `compact entry and exit require their own committed focus composition`() {
        for (entering in listOf(false, true)) {
            val xl = selection("XL", 1, true, false)
            val ordinary = selection("C", 2)
            val scene = XlSceneState(if (entering) ordinary else xl)
            val oldComposition = scene.compactFocusCompositionEpoch
            scene.focus(if (entering) xl else ordinary, positionedLayout("XL" to 54, "C" to 500), focusConfirmed = false)
            val motion = checkNotNull(scene.verticalMotion)
            val signal = scene.requestFocusPaint(motion.id)
            assertEquals(motion.id, scene.compactFocusCompositionEpoch)
            scene.recordFocusPaint(motion.id, oldComposition)
            assertFalse("An old cached composition cannot acknowledge new focus", signal.isCompleted)
            scene.recordFocusPaint(motion.id, scene.compactFocusCompositionEpoch)
            assertTrue(signal.isCompleted)
        }
    }

    @Test fun `summary entry and exit require the newly committed focus composition`() {
        for (entering in listOf(false, true)) {
            val xl = selection("XL", 1, true, true)
            val ordinary = selection("C", 2)
            val scene = XlSceneState(if (entering) ordinary else xl)
            val oldComposition = scene.compactFocusCompositionEpoch
            scene.focus(if (entering) xl else ordinary, positionedLayout("XL" to 54, "C" to 500), focusConfirmed = false)
            val motion = checkNotNull(scene.verticalMotion)
            val signal = scene.requestFocusPaint(motion.id)
            assertEquals(motion.id, scene.compactFocusCompositionEpoch)
            scene.recordFocusPaint(motion.id, oldComposition)
            assertFalse("An old summary preview draw cannot acknowledge new focus", signal.isCompleted)
            scene.recordFocusPaint(motion.id, scene.compactFocusCompositionEpoch)
            assertTrue(signal.isCompleted)
        }
    }

    @Test fun `compact frame anchor uses actual lazy index and excludes content padding`() {
        val scene = XlSceneState(selection("XL", 1, true, false))
        val layout = positionedLayout("XL" to 54, "C" to 500)
        every { layout.beforeContentPadding } returns 37
        scene.focus(selection("C", 2), layout, focusConfirmed = false)
        val anchor = checkNotNull(scene.verticalMotion?.itemAnchor)
        assertEquals("Use the actual item index, not a stale logical row index", 1, anchor.index)
        assertEquals("Offsets are relative to the content-padding origin", -500, anchor.scrollOffset)
    }

    @Test fun `rapid same direction taps suppress geometry and metadata until the final landing`() {
        for (summary in listOf(false, true)) {
            val xl = selection("XL", 0, true, summary)
            val c = selection("C", 1)
            val d = selection("D", 2)
            fun row(item: XlSceneSelection) = HeroCarouselRow(item.rowKey, item.rowKey,
                item.rowIndex, listOf(ModernCarouselItem(item.itemKey, item.itemKey, null, null,
                    item.preview, ModernPayload.Catalog(item.itemKey, item.itemKey, "movie", "", item.itemKey, null, "movie"))),
                isXl = item.isXl, showXlSummary = item.summary)
            val rows = listOf(row(xl), row(c), row(d))
            val scene = XlSceneState(xl, rows)
            scene.noteVerticalPress(1, 1000L, false)
            assertFalse(scene.continuousVerticalNavigation)
            scene.focus(c, positionedLayout("XL" to 54, "C" to 500), rows = rows, focusConfirmed = false)
            assertNotNull(scene.verticalMotion)
            scene.noteVerticalPress(1, 1100L, false)
            assertTrue(scene.continuousVerticalNavigation)
            assertTrue(scene.continuousGapsCollapsed)
            assertNull(scene.verticalMotion)
            assertNull(scene.transition)
            assertEquals(0, scene.gapPx("C"))
            assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
            scene.focus(d, layout(), rows = rows)
            scene.confirmFocus("D", layout(), rows)
            scene.recordMetadata(XlMetadataSnapshot("C", c.preview))
            assertNull(scene.stationaryMetadata)
            assertNull(scene.verticalMotion)
            scene.prepareContinuousLanding(rows)
            assertTrue(scene.continuousVerticalNavigation)
            assertFalse(scene.continuousGapsCollapsed)
            assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
            scene.finishContinuousNavigation()
            assertFalse(scene.continuousVerticalNavigation)
            assertEquals(XlMetadataSnapshot("D", d.preview), scene.stationaryMetadata)
            assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        }
    }

    @Test fun `a held key collapses gaps and a new press cancels pending restoration`() {
        val scene = XlSceneState(selection("XL", 0, true))
        scene.headroomValues["C"] = 140.dp
        scene.noteVerticalPress(1, 1000L, true)
        assertTrue(scene.continuousGapsCollapsed)
        assertEquals(0, scene.gapPx("C"))
        scene.prepareContinuousLanding(emptyList())
        assertFalse(scene.continuousGapsCollapsed)
        scene.headroomValues["C"] = 140.dp
        scene.noteVerticalPress(-1, 1050L, false)
        assertTrue(scene.continuousGapsCollapsed)
        assertEquals(0, scene.gapPx("C"))
        assertNull(scene.transition)
    }

    @Test fun `rapid alternating directions share the compact navigation owner`() {
        val scene = XlSceneState(selection("XL", 0, true))
        scene.noteVerticalPress(1, 1000L, false)
        scene.noteVerticalRelease()
        scene.noteVerticalPress(-1, 1375L, false)
        assertTrue(scene.continuousVerticalNavigation)
        assertTrue(scene.continuousGapsCollapsed)
        scene.finishContinuousNavigation()
        scene.noteVerticalPress(-1, 1850L, false)
        assertFalse(scene.continuousVerticalNavigation)
    }

    @Test fun `single XL tap defers the opening until intent is resolved`() {
        for (summary in listOf(false, true)) {
            val xl = selection("XL", 0, true, summary)
            val normal = selection("C", 1)
            val scene = XlSceneState(xl)
            val positions = positionedLayout("XL" to 54, "C" to 500)
            scene.noteVerticalPress(1, 1000L, false)
            scene.armDeferredDownwardExit("XL")
            scene.focus(normal, positions, focusConfirmed = true)
            assertTrue(scene.deferredDownwardExit)
            assertEquals(normal, scene.selection)
            val motion = checkNotNull(scene.verticalMotion)
            assertTrue(motion.coupledExit)
            assertEquals(0f, scene.gapPx("C") + scene.fixedFollowerTranslationPx, 0.01f)
            assertTrue(checkNotNull(scene.transition).downwardExit)
            assertNull(xlSceneMetadataMask(scene, positions, true, 260f, 1f))
            scene.noteVerticalRelease()
            scene.resolveDeferredDownwardExit(positions, emptyList())
            assertFalse(scene.deferredDownwardExit)
            assertFalse(scene.continuousVerticalNavigation)
            assertEquals(normal, scene.selection)
            assertTrue(checkNotNull(scene.transition).downwardExit)
            assertNotNull(scene.verticalMotion)
        }
    }

    @Test fun `held XL exit never expands the first follower gap`() {
        val xl = selection("XL", 0, true)
        val normal = selection("C", 1)
        val scene = XlSceneState(xl)
        val positions = positionedLayout("XL" to 54, "C" to 500)
        scene.recordBackdrop(xl.preview)
        scene.noteVerticalPress(1, 1000L, false)
        scene.armDeferredDownwardExit("XL")
        scene.focus(normal, positions)
        scene.resolveDeferredDownwardExit(positions, emptyList())
        assertTrue(scene.continuousVerticalNavigation)
        assertTrue(scene.continuousGapsCollapsed)
        assertEquals(normal, scene.selection)
        assertEquals(xl.preview, scene.navigationFrozenBackdrop)
        assertNull(scene.transition)
        assertEquals(0, scene.gapPx("C"))
        assertTrue(scene.verticalKeyHeld)
    }

    @Test fun `rapid taps promote deferred XL exit before gap expansion`() {
        val xl = selection("XL", 0, true)
        val normal = selection("C", 1)
        val scene = XlSceneState(xl)
        val positions = positionedLayout("XL" to 54, "C" to 500)
        scene.noteVerticalPress(1, 1000L, false)
        scene.armDeferredDownwardExit("XL")
        scene.focus(normal, positions)
        scene.noteVerticalRelease()
        scene.noteVerticalPress(1, 1225L, false)
        assertFalse(scene.deferredDownwardExit)
        assertTrue(scene.continuousGapsCollapsed)
        assertNull(scene.verticalMotion)
        assertEquals(0, scene.gapPx("C"))
        scene.focus(xl, positions)
        scene.prepareContinuousLanding(emptyList())
        scene.finishContinuousNavigation()
        assertTrue(scene.consumeContinuousBackdropReveal(xl))
        assertFalse(scene.consumeContinuousBackdropReveal(xl))
        assertNull(scene.stationaryMetadata)
    }

    @Test fun `obsolete backdrop ready callback cannot overwrite matching final token`() {
        val state = XlBackdropPresentation(null, false)
        state.token = 2
        state.expectFrame(2, "final", true)
        state.frameReady(2, "final", true)
        state.frameReady(1, "obsolete", false)
        assertTrue(state.ready())
    }

    @Test fun `consecutive XL rows use a reversible measured title peek`() {
        for (summary in listOf(true, false)) {
            val upper = selection("UpperXL", 0, true, summary)
            val lower = selection("LowerXL", 1, true, summary)
            fun row(item: XlSceneSelection) = HeroCarouselRow(
                item.rowKey, item.rowKey, item.rowIndex,
                listOf(ModernCarouselItem(
                    item.itemKey, item.itemKey, null, null, item.preview,
                    ModernPayload.Catalog(
                        item.itemKey, item.itemKey, "movie", "",
                        item.itemKey, null, "movie"
                    )
                )),
                isXl = true, showXlSummary = summary
            )
            val rows = listOf(row(upper), row(lower))
            val scene = XlSceneState(lower, rows)
            scene.xlContentLift = 8.dp
            scene.rowHeights[upper.rowKey] =
                if (summary) 430.dp else 335.dp
            scene.headerHeights[lower.rowKey] = 40f
            scene.summaryTrailingGapReductions[upper.rowKey] =
                if (summary) 12.dp else 0.dp
            scene.headroomValues[lower.rowKey] =
                scene.xlPrefixClearance(lower.rowKey, upper.rowKey)

            val resting = scene.xlFollowingXlPeekGap(upper.rowKey, lower.rowKey, summary)
            val posterTop = scene.xlTop(upper.rowKey).value +
                scene.rowHeights.getValue(upper.rowKey).value +
                24f + resting.value + 40f - 8f
            if (summary) {
                assertTrue(posterTop >= scene.screenHeight.value)
            } else {
                assertEquals(0.dp, resting)
            }
            assertEquals(
                resting,
                scene.continuousLandingGaps(rows, upper)[lower.rowKey]
            )

            scene.focus(
                upper,
                positionedLayout("UpperXL" to -350, "LowerXL" to 54),
                rows = rows, focusConfirmed = false
            )
            val prefix = checkNotNull(
                scene.verticalMotion?.landscapePrefix
            )
            assertEquals(lower.rowKey, prefix.xlKey)
            assertEquals(resting, prefix.restingGap)
            assertEquals(0f, prefix.from, 0.001f)
            assertEquals(1f, prefix.to, 0.001f)
        }
    }

    @Test fun `consecutive XL preview matches the measured portrait title bottom`() {
        for (summary in listOf(true)) {
            val upper = selection("Upper", 0, true, summary)
            val scene = XlSceneState(upper)
            scene.xlContentLift = 8.dp
            scene.portraitPeekReferenceTopPx = 512f
            scene.portraitPeekReferenceHeaderPx = 40
            scene.headerHeights["Lower"] = 44f
            scene.rowHeights["Upper"] =
                if (summary) 430.dp else 335.dp

            val gap = scene.xlFollowingXlPeekGap("Upper", "Lower", summary)
            val actualTop = scene.xlTop("Upper").value +
                scene.rowHeights.getValue("Upper").value +
                24f - 8f + gap.value

            assertEquals(
                "Match the actual reference title bottom",
                552f, actualTop + 44f, 0f
            )
        }
    }

    @Test fun `rapid XL landing includes its following XL peek spacing`() {
        val plan = xlLandingPaintPlan(
            listOf("A", "B", "UpperXL", "LowerXL"),
            listOf(0f, 0f, 31f, 18f),
            2, null, false, 0f, 0f
        )
        assertEquals(0f, plan.offsets["UpperXL"] ?: 0f, 0f)
        assertEquals(18f, plan.offsets["LowerXL"] ?: 0f, 0f)
    }

    @Test fun `double up collapses only offscreen XL metadata gaps and restores them on cancellation`() {
        val selections = listOf(
            selection("A", 0),
            selection("XL1", 1, true),
            selection("B", 2),
            selection("XL2", 3, true),
            selection("C", 4)
        )
        val rows = selections.map { item ->
            HeroCarouselRow(
                item.rowKey, item.rowKey, item.rowIndex,
                listOf(ModernCarouselItem(
                    item.itemKey, item.itemKey, null, null,
                    item.preview, ModernPayload.Catalog(
                        item.itemKey, item.itemKey, "movie", "",
                        item.itemKey, null, "movie"
                    )
                )),
                isXl = item.isXl,
                showXlSummary = item.summary
            )
        }

        val scene = XlSceneState(selections.last(), rows)
        scene.headroomValues["B"] = 220.dp
        scene.headroomValues["C"] = 180.dp

        val visible = mockk<LazyListLayoutInfo> {
            every { beforeContentPadding } returns 0
            every { visibleItemsInfo } returns listOf(
                mockk<androidx.compose.foundation.lazy.LazyListItemInfo> {
                    every { key } returns "XL2"
                    every { index } returns 3
                    every { offset } returns -100
                    every { size } returns 300
                },
                mockk<androidx.compose.foundation.lazy.LazyListItemInfo> {
                    every { key } returns "C"
                    every { index } returns 4
                    every { offset } returns 224
                    every { size } returns 400
                }
            )
        }

        scene.beginFastReturn(selections.first(), visible, rows)
        assertEquals(0.dp, scene.headroomValues["B"])
        assertEquals(180.dp, scene.headroomValues["C"])

        scene.cancelFastReturn()
        assertEquals(220.dp, scene.headroomValues["B"])
        assertEquals(180.dp, scene.headroomValues["C"])

        scene.beginFastReturn(selections.first(), visible, rows)
        scene.finishFastReturn(selections.first(), rows)
        scene.cancelFastReturn()
        assertEquals(0.dp, scene.headroomValues["B"])
        assertEquals(180.dp, scene.headroomValues["C"])
    }

    @Test fun `XL and ordinary followers use the same physical title reference`() {
        val scene = XlSceneState(selection("Upper", 0, true))
        scene.density = 2f
        scene.fullWidthIcons = true
        scene.xlContentLift = 8.dp
        scene.portraitPeekReferenceTopPx = 1027f
        scene.portraitPeekReferenceHeaderPx = 67
        scene.headerHeights["Lower"] = 67f
        scene.summaryRowHeights["Upper"] = 419.5.dp
        scene.rowHeights["Upper"] = 408.dp

        assertEquals(0.dp, scene.xlFollowingPeekGap("Upper", "Lower", false))
        assertEquals(8.dp, scene.xlFollowingPeekGap("Upper", "Lower", true))

        scene.rowHeights["Upper"] = 335.dp
        assertEquals(73.dp, scene.xlFollowingPeekGap("Upper", "Lower", false))
        assertEquals(81.dp, scene.xlFollowingPeekGap("Upper", "Lower", true))
    }

    @Test fun `portrait XL preview cancels lift using existing spring fraction`() {
        val rows = listOf(
            HeroCarouselRow("Portrait", "Portrait", 0, emptyList()),
            HeroCarouselRow("XL", "XL", 1, emptyList(), isXl = true)
        )

        val scene = XlSceneState(selection("Portrait", 0), rows)
        scene.density = 2f
        scene.xlContentLift = 8.dp

        assertEquals(0f, scene.xlContentLiftForRowPx(1, rows), 0f)

        scene.landscapePreXlCompression["XL"] = 0.5f
        assertEquals(8f, scene.xlContentLiftForRowPx(1, rows), 0f)

        scene.landscapePreXlCompression["XL"] = 0f
        assertEquals(16f, scene.xlContentLiftForRowPx(1, rows), 0f)

        val landscape = listOf(
            rows[0].copy(landscapePosters = true),
            rows[1]
        )
        scene.landscapePreXlCompression["XL"] = 1f
        assertEquals(16f, scene.xlContentLiftForRowPx(1, landscape), 0f)

        val xlPredecessor = listOf(
            rows[0].copy(isXl = true),
            rows[1]
        )
        assertEquals(16f, scene.xlContentLiftForRowPx(1, xlPredecessor), 0f)
    }

    @Test fun `details return restores the measured viewport geometry`() {
        val selected = selection("XL", 1, true)

        val rows = listOf(
            HeroCarouselRow("A", "A", 0, emptyList()),
            HeroCarouselRow(
                "XL", "XL", 1,
                listOf(ModernCarouselItem(
                    selected.itemKey, selected.itemKey,
                    null, null, selected.preview,
                    ModernPayload.Catalog(
                        selected.itemKey, selected.itemKey,
                        "movie", "", selected.itemKey,
                        null, "movie"
                    )
                )),
                isXl = true
            ),
            HeroCarouselRow("B", "B", 2, emptyList())
        )

        val exactSelection = checkNotNull(
            restoredHomeSceneSelection(rows, "XL", 0)
        )
        val original = XlSceneState(exactSelection, rows)

        original.density = 2f
        original.xlContentLift = 8.dp
        original.headerHeights["XL"] = 67f
        original.rowHeights["XL"] = 408.dp
        original.summaryRowHeights["XL"] = 419.5.dp
        original.summaryTrailingGapReductions["XL"] = 11.5.dp
        original.headroomValues["XL"] = 31.5.dp
        original.landscapePreXlCompression["XL"] = 0f
        original.portraitPeekReferenceTopPx = 1027f
        original.portraitPeekReferenceHeaderPx = 67

        val owner =
            mockk<androidx.compose.foundation.lazy.LazyListItemInfo> {
                every { key } returns "XL"
                every { offset } returns 60
            }

        val info = mockk<LazyListLayoutInfo> {
            every { beforeContentPadding } returns 0
            every { visibleItemsInfo } returns listOf(owner)
        }

        val list =
            mockk<androidx.compose.foundation.lazy.LazyListState> {
                every { isScrollInProgress } returns false
                every { firstVisibleItemIndex } returns 0
                every { firstVisibleItemScrollOffset } returns 472
                every { layoutInfo } returns info
            }

        val store = HomeDetailsViewportStore()
        val signature = listOf("disney", 2f)

        assertTrue(store.capture(
            original, list, rows, signature, "XL", 0
        ))

        // Ensure the snapshot is independent of the disposed scene.
        original.rowHeights.clear()
        original.headroomValues.clear()

        val restored = XlSceneState(exactSelection, rows)
        val focus = HomeScreenFocusState(
            verticalScrollIndex = 0,
            verticalScrollOffset = 472,
            focusedRowKey = "XL",
            focusedItemIndex = 0,
            hasSavedFocus = true
        )

        assertTrue(store.restore(restored, rows, signature, focus))
        assertEquals(408.dp, restored.rowHeights["XL"])
        assertEquals(419.5.dp, restored.summaryRowHeights["XL"])
        assertEquals(31.5.dp, restored.headroomValues["XL"])
        assertEquals(11.5.dp, restored.summaryTrailingGapReductions["XL"])
        assertEquals(67f, restored.headerHeights["XL"] ?: 0f, 0f)
        assertEquals(1027f, restored.portraitPeekReferenceTopPx ?: 0f, 0f)

        // One navigation snapshot must not leak into later pages.
        assertFalse(store.restore(restored, rows, signature, focus))
    }

    @Test fun `summary gap trim leaves the anchor and portrait clearance unchanged`() {
        val height = 426f
        val anchor = xlBalancedTop(540f, height, true)
        val trim = xlSummaryTrailingGapReduction(540f, anchor, height, 24f, 8f)
        assertTrue(trim > 0f)
        assertTrue(trim <= 20f)
        assertEquals(anchor, xlBalancedTop(540f, height, true), 0f)
        assertEquals(8f, 540f - (anchor + height + 24f - trim + 24f), 0.01f)
    }

    @Test fun `ordinary landing clears a visible preceding row even when no structural spacer changes`() {
        val plan = xlLandingPaintPlan(listOf("XL", "A", "B", "C"),
            listOf(0f, 116f, 0f, 0f), 2, null, true, 490f, 48f)
        assertEquals(538f, plan.virtualClearancePx, 0.01f)
        assertEquals(-538f, plan.offsets["A"] ?: 0f, 0.01f)
        assertEquals(0f, plan.offsets["B"] ?: 0f, 0.01f)
        assertEquals(0f, plan.offsets["C"] ?: 0f, 0.01f)
        assertTrue(490f + plan.offsets.getValue("A") < 0f)
    }

    @Test fun `XL landing keeps only the actual structural spacing correction`() {
        val plan = xlLandingPaintPlan(listOf("A", "XL", "B", "C"),
            listOf(0f, 116f, 0f, 0f), 1, null, false, 490f, 48f)
        assertEquals(0f, plan.virtualClearancePx, 0f)
        assertEquals(-116f, plan.offsets.getValue("A"), 0f)
        assertFalse(plan.offsets.containsKey("XL"))
        assertFalse(plan.offsets.containsKey("B"))
    }

    @Test fun `rapid separation begins during travel and metadata waits for clearance and alignment`() {
        val target = selection("B", 2)
        val scene = XlSceneState(target)
        val plan = XlLandingPaintPlan(mapOf("A" to -538f), 538f)
        scene.beginContinuousNavigation()
        repeat(12) { scene.advanceRapidLanding(target, 80f, 0.016f) { plan } }
        assertTrue("The preceding row moves before the selected row reaches its anchor",
            scene.continuousLandingOffsetPx("A") < -1f)
        assertEquals(0f, scene.continuousLandingOffsetPx("B"), 0f)
        assertFalse(scene.rapidLandingMetadata)
        repeat(24) { scene.advanceRapidLanding(target, 16f, 0.016f) { plan } }
        assertEquals(-538f, scene.continuousLandingOffsetPx("A"), 0.01f)
        assertFalse("Metadata cannot appear while the selected row is still traveling", scene.rapidLandingMetadata)
        repeat(12) { scene.advanceRapidLanding(target, 0f, 0.016f) { plan } }
        assertTrue(scene.rapidLandingReady)
        assertTrue(scene.rapidLandingMetadata)
        assertEquals(1f, scene.rapidLandingMetadataAlpha, 0f)
        assertTrue(scene.continuousGapsCollapsed)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        val rows = listOf(selection("XL", 0, true), selection("A", 1), target).map { item ->
            HeroCarouselRow(item.rowKey, item.rowKey, item.rowIndex,
                listOf(ModernCarouselItem(item.itemKey, item.itemKey, null, null, item.preview,
                    ModernPayload.Catalog(item.itemKey, item.itemKey, "movie", "", item.itemKey, null, "movie"))),
                isXl = item.isXl)
        }
        scene.prepareContinuousLanding(rows)
        assertFalse(scene.continuousGapsCollapsed)
        assertEquals("No frame may expose the preceding row before the final mask commits",
            -538f, scene.continuousLandingOffsetPx("A"), 0.01f)
        assertTrue(scene.rapidLandingMetadata)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        scene.finishContinuousNavigation()
        assertEquals(0f, scene.continuousLandingOffsetPx("A"), 0f)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
    }

    @Test fun `another press retargets partial clearance without resetting the painted row`() {
        val first = selection("B", 2)
        val next = selection("C", 3)
        val scene = XlSceneState(first)
        scene.beginContinuousNavigation()
        repeat(12) {
            scene.advanceRapidLanding(first, 50f, 0.016f) {
                XlLandingPaintPlan(mapOf("A" to -538f), 538f)
            }
        }
        val before = scene.continuousLandingOffsetPx("A")
        assertTrue(before < -1f && before > -538f)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(next, layout(), focusConfirmed = true)
        assertEquals("Input must retain the current painted position", before, scene.continuousLandingOffsetPx("A"), 0f)
        scene.advanceRapidLanding(next, 300f, 0.016f) { error("Distant target must not open a gap") }
        val after = scene.continuousLandingOffsetPx("A")
        assertTrue("The old gap reverses gradually", after > before && after < 0f)
        assertFalse(scene.rapidLandingMetadata)
        assertFalse(scene.rapidLandingReady)
    }

    @Test fun `rapid downward travel retains and moves the outgoing metadata mask`() {
        val scene = XlSceneState(selection("B", 1))
        scene.captureBurstOutgoingMask(0f to 260f)
        scene.beginContinuousNavigation()
        scene.focus(selection("XL", 2, true), layout())
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        scene.advanceBurstOutgoingMask(72f)
        assertEquals(-72f to 188f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        scene.advanceBurstOutgoingMask(188f)
        assertEquals(-260f to 0f, scene.retainedBurstOutgoingMask())
        scene.advanceBurstOutgoingMask(32f)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        scene.advanceBurstOutgoingMask(-20f)
        assertNull("A retired mask must not reappear on reversal", scene.retainedBurstOutgoingMask())
    }

    @Test fun `held scroll and reversal preserve the same painted metadata and mask until offscreen`() {
        val first = selection("A", 1)
        val scene = XlSceneState(first).apply { screenHeight = 540.dp; density = 1f }
        val painted = XlMetadataSnapshot(first.rowKey, first.preview)
        scene.recordMetadata(painted, translation = 12f, alpha = 0.65f)
        scene.captureBurstOutgoingMask(12f to 272f)
        scene.beginContinuousNavigation()
        scene.advanceBurstOutgoingMask(72f)
        assertEquals(-60f to 200f, scene.retainedBurstOutgoingMask())
        assertEquals(-60f, scene.retainedBurstPresentation!!.translation, 0f)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(selection("XL", 0, true), layout())
        scene.startHeldVerticalScroll()
        assertEquals(painted, scene.retainedBurstPresentation!!.metadata)
        assertEquals(0.65f, scene.retainedBurstPresentation!!.alpha, 0f)
        scene.advanceBurstOutgoingMask(-40f)
        assertEquals(-20f to 240f, scene.retainedBurstOutgoingMask())
        assertEquals(-20f, scene.retainedBurstPresentation!!.translation, 0f)
        scene.advanceBurstOutgoingMask(-560f)
        assertNull(scene.retainedBurstPresentation)
        scene.advanceBurstOutgoingMask(20f)
        assertNull("An offscreen retired block cannot resurrect", scene.retainedBurstPresentation)
    }

    @Test fun `ordinary rapid landing grows its mask before metadata and keeps row geometry`() {
        val target = selection("B", 2)
        val scene = XlSceneState(target)
        scene.beginContinuousNavigation()
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(10) { scene.advanceRapidLanding(target, 80f, 0.016f) { plan } }
        assertNull("Tentative geometry cannot reveal a mask", scene.continuousPresentationMask(260f))
        repeat(18) { scene.advanceRapidLanding(target, 80f, 0.016f) { plan } }
        assertNull("A released but moving row cannot reveal a mask", scene.continuousPresentationMask(260f))
        repeat(4) { scene.advanceRapidLanding(target, 0f, 0.016f) { plan } }
        val partial = checkNotNull(scene.continuousPresentationMask(260f))
        assertTrue(partial.second in 0.01f..259.99f)
        assertFalse(scene.rapidLandingMetadata)
        assertEquals(0f, scene.continuousLandingOffsetPx("A"), 0f)
        repeat(20) { scene.advanceRapidLanding(target, 0f, 0.016f) { plan } }
        assertEquals(0f to 260f, scene.continuousPresentationMask(260f))
        assertTrue(scene.rapidLandingReady)
        assertEquals(1f, scene.rapidLandingMetadataAlpha, 0f)
    }

    @Test fun `compact takeover starts at the previous painted row offset`() {
        val target = selection("B", 2)
        val scene = XlSceneState(target)
        scene.beginContinuousNavigation()
        scene.seedCompactHandoff(mapOf("A" to -82f, "C" to 120f))
        assertEquals(-82f, scene.continuousLandingOffsetPx("A"), 0f)
        assertEquals(120f, scene.continuousLandingOffsetPx("C"), 0f)
        scene.advanceRapidLanding(target, 300f, 0.016f) { error("No distant landing") }
        assertTrue(scene.continuousLandingOffsetPx("A") > -82f)
        assertTrue(scene.continuousLandingOffsetPx("C") < 120f)
        assertFalse(scene.rapidLandingMetadata)
    }

    @Test fun `a logical boundary and an unmeasured target cannot count as a completed landing`() {
        assertFalse(xlLandingAligned(null))
        assertFalse(xlLandingAligned(Float.NEGATIVE_INFINITY))
        assertFalse(xlLandingAligned(Float.POSITIVE_INFINITY))
        assertFalse(xlLandingAligned(Float.NaN))
        assertFalse(xlLandingAligned(-213f))
        assertFalse(xlLandingAligned(213f))
        assertFalse(xlLandingAligned(1.01f))
        assertTrue(xlLandingAligned(-1f))
        assertTrue(xlLandingAligned(0f))
        assertTrue(xlLandingAligned(1f))
    }

    @Test fun `an obsolete first Up timeout cannot release a newer backdrop hold`() {
        val original = selection("XL", 3, true)
        val scene = XlSceneState(original)
        scene.recordBackdrop(original.preview)
        val first = scene.armDoubleUpBackdrop()
        assertTrue(scene.backdropPresentationFrozen)
        scene.focus(selection("C", 2), layout())
        scene.recordBackdrop(scene.selection?.preview)
        assertEquals(original.preview, scene.navigationFrozenBackdrop)
        val second = scene.armDoubleUpBackdrop()
        scene.releaseDoubleUpBackdrop(first)
        assertTrue(scene.backdropPresentationFrozen)
        scene.releaseDoubleUpBackdrop(second)
        assertFalse(scene.backdropPresentationFrozen)
        assertNull(scene.navigationFrozenBackdrop)
    }

    @Test fun `new vertical press invalidates an earlier metadata reveal`() {
        val scene = XlSceneState(selection("A", 1))
        scene.noteVerticalPress(1, 1000L, false)
        val obsolete = scene.verticalMetadataEpoch
        assertEquals(0f, scene.verticalMetadataAlpha, 0f)
        scene.advanceVerticalMetadataAlpha(obsolete, 1f)
        assertEquals("Held key cannot reveal incoming metadata", 0f, scene.verticalMetadataAlpha, 0f)
        scene.noteVerticalRelease()
        scene.advanceVerticalMetadataAlpha(obsolete, 0.4f)
        assertEquals(0.4f, scene.verticalMetadataAlpha, 0f)
        scene.noteVerticalPress(-1, 1200L, false)
        scene.noteVerticalRelease()
        scene.advanceVerticalMetadataAlpha(obsolete, 1f)
        assertEquals("Obsolete reveal cannot set the new epoch's opacity", 0f, scene.verticalMetadataAlpha, 0f)
        scene.advanceVerticalMetadataAlpha(scene.verticalMetadataEpoch, 1f)
        assertEquals(1f, scene.verticalMetadataAlpha, 0f)
    }

    @Test fun `first Up retains the visible outgoing ordinary block until the XL focus commits`() {
        val ordinary = selection("A", 2)
        val scene = XlSceneState(ordinary)
        scene.recordMetadata(XlMetadataSnapshot(ordinary.rowKey, ordinary.preview))
        scene.noteVerticalPress(-1, 1000L, false)
        assertEquals("The destination gate is closed", 0f, scene.verticalMetadataAlpha, 0f)
        assertEquals("Do not erase the old block before the focus handoff",
            1f, scene.verticalMetadataGateFor(ordinary.rowKey), 0f)
        scene.recordMetadata(XlMetadataSnapshot(ordinary.rowKey, ordinary.preview),
            alpha = scene.verticalMetadataGateFor(ordinary.rowKey))
        scene.focus(selection("XL", 1, true), layout())
        assertEquals(ordinary.rowKey, scene.transition?.outgoingMetadata?.rowKey)
        assertEquals(0f, scene.verticalMetadataGateFor("XL"), 0f)
    }

    @Test fun `aligned upward XL exit becomes ordinary stationary metadata even before the backdrop finishes`() {
        val scene = XlSceneState(selection("XL", 2, true))
        val ordinary = selection("A", 1)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(ordinary, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(checkNotNull(scene.transition).upwardExit)
        assertEquals("Prepared upward metadata is not faded in", 1f, scene.verticalMetadataAlpha, 0f)
        val anchor = scene.posterAnchorPx(ordinary) - scene.headerPx(ordinary.rowKey) - scene.gapPx(ordinary.rowKey)
        val landed = positionedLayout(ordinary.rowKey to anchor)
        assertFalse(scene.promoteAlignedUpwardExit(landed, scrolling = true))
        assertTrue(scene.promoteAlignedUpwardExit(landed, scrolling = false))
        assertNull(scene.transition)
        scene.noteVerticalPress(-1, 1320L, false, ordinaryOnly = true)
        scene.focus(selection("Earlier", 0), landed)
        assertFalse(scene.continuousVerticalNavigation)
        assertEquals(ordinary.preview, scene.ordinaryVerticalHold)
        assertEquals(1f, scene.verticalMetadataAlpha, 0f)
        assertNotNull(xlSceneMetadataMask(scene, landed, true, scene.ordinaryTop.value, 1f))
    }

    @Test fun `interrupted upward exit preserves the first ordinary block until the latest resolved destination`() {
        val scene = XlSceneState(selection("XL", 3, true))
        val first = selection("A", 2)
        val second = selection("B", 1)
        val last = selection("C", 0)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(first, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(checkNotNull(scene.transition).upwardExit)
        scene.recordMetadata(XlMetadataSnapshot(first.rowKey, first.preview), translation = -84f)
        assertTrue(scene.retainXlExitForOrdinaryNavigation(layout()))
        scene.noteVerticalPress(-1, 1180L, false, ordinaryOnly = true)
        scene.focus(second, layout())
        scene.noteVerticalRelease()
        assertFalse(scene.continuousVerticalNavigation)
        assertNull(scene.transition)
        assertEquals(first.preview, scene.ordinaryVerticalHold)
        assertEquals(-84f, scene.ordinaryVerticalHoldOffset, 0f)
        assertEquals(-84f to 176f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        val earlierEpoch = scene.verticalMetadataEpoch
        scene.advanceOrdinaryHoldOffset(earlierEpoch, -24f)
        scene.noteVerticalPress(-1, 1320L, false, ordinaryOnly = true)
        scene.focus(last, layout())
        scene.noteVerticalRelease()
        assertEquals(-24f, scene.ordinaryVerticalHoldOffset, 0f)
        scene.markOrdinaryHoldSettled(earlierEpoch)
        scene.commitOrdinaryHoldIfResolved(last.preview)
        assertEquals("Obsolete settlement cannot release the retained block", first.preview, scene.ordinaryVerticalHold)
        val epoch = scene.verticalMetadataEpoch
        scene.advanceOrdinaryHoldOffset(epoch, 0f)
        scene.markOrdinaryHoldSettled(epoch)
        scene.commitOrdinaryHoldIfResolved(second.preview)
        assertEquals("An intermediate resolved hero cannot replace the retained block", first.preview, scene.ordinaryVerticalHold)
        scene.commitOrdinaryHoldIfResolved(last.preview)
        assertNull(scene.ordinaryVerticalHold)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
    }

    @Test fun `rapid continuation into XL retires the ordinary mask and metadata before settling`() {
        val scene = XlSceneState(selection("BottomXL", 3, true)).apply {
            screenHeight = 540.dp
            density = 1f
        }
        val first = selection("A", 2)
        val second = selection("B", 1)
        val xl = selection("TopXL", 0, true)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(first, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        scene.recordMetadata(XlMetadataSnapshot(first.rowKey, first.preview), translation = -48f)
        assertTrue(scene.retainXlExitForOrdinaryNavigation(layout()))
        scene.noteVerticalPress(-1, 1180L, false, ordinaryOnly = true)
        scene.focus(second, layout())
        scene.noteVerticalRelease()
        scene.captureBurstOutgoingMask(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        scene.noteVerticalPress(-1, 1320L, false)
        scene.focus(xl, layout())
        scene.noteVerticalRelease()
        assertNull(scene.ordinaryVerticalHold)
        assertEquals(first.preview, scene.retainedBurstPresentation?.metadata?.preview)
        assertEquals(-48f, scene.retainedBurstPresentation!!.translation, 0f)
        scene.advanceBurstOutgoingMask(-320f)
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(10) { scene.advanceRapidLanding(xl, -80f, 0.016f) { plan } }
        assertNull("Retire the block during XL approach, without waiting for metadata debounce",
            scene.retainedBurstPresentation)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        repeat(40) { scene.advanceRapidLanding(xl, 0f, 0.016f) { plan } }
        assertTrue(scene.rapidLandingReady)
        assertFalse(scene.rapidLandingMetadata)
        scene.prepareContinuousLanding(emptyList())
        scene.finishContinuousNavigation()
        assertNull(scene.retainedBurstPresentation)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
    }

    @Test fun `partly faded downward exit remains visible through later ordinary presses`() {
        val scene = XlSceneState(selection("XL", 0, true))
        val first = selection("A", 1)
        val second = selection("B", 2)
        val last = selection("C", 3)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(first, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(checkNotNull(scene.transition).downwardExit)
        assertFalse("An invisible intermediate downward destination may be skipped",
            scene.retainXlExitForOrdinaryNavigation(layout()))
        scene.exitMetadataAlpha = 0.5f
        scene.advanceVerticalMetadataAlpha(scene.verticalMetadataEpoch, 0.6f)
        scene.recordMetadata(XlMetadataSnapshot(first.rowKey, first.preview), alpha = 0.3f)
        assertTrue(scene.retainXlExitForOrdinaryNavigation(layout()))
        assertEquals(0.3f, scene.ordinaryVerticalHoldAlpha, 0f)
        scene.noteVerticalPress(1, 1180L, false, ordinaryOnly = true)
        scene.focus(second, layout())
        scene.noteVerticalRelease()
        assertFalse(scene.continuousVerticalNavigation)
        assertNull(scene.transition)
        assertEquals(first.preview, scene.ordinaryVerticalHold)
        assertEquals(0.3f, scene.ordinaryVerticalHoldAlpha, 0f)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        val previousEpoch = scene.verticalMetadataEpoch
        scene.advanceOrdinaryHoldAlpha(previousEpoch, 0.55f)
        scene.noteVerticalPress(1, 1320L, false, ordinaryOnly = true)
        scene.focus(last, layout())
        scene.noteVerticalRelease()
        assertEquals(0.55f, scene.ordinaryVerticalHoldAlpha, 0f)
        scene.advanceOrdinaryHoldAlpha(previousEpoch, 1f)
        assertEquals("A canceled reveal cannot overwrite the current frame", 0.55f, scene.ordinaryVerticalHoldAlpha, 0f)
        val epoch = scene.verticalMetadataEpoch
        scene.advanceOrdinaryHoldAlpha(epoch, 0f)
        assertEquals("An existing visible block never fades back to zero", 0.55f, scene.ordinaryVerticalHoldAlpha, 0f)
        scene.advanceOrdinaryHoldAlpha(epoch, 1f)
        scene.markOrdinaryHoldSettled(epoch)
        scene.commitOrdinaryHoldIfResolved(second.preview)
        assertEquals(first.preview, scene.ordinaryVerticalHold)
        scene.commitOrdinaryHoldIfResolved(last.preview)
        assertNull(scene.ordinaryVerticalHold)
    }

    @Test fun `medium speed second down keeps an unfinished hidden XL exit compact`() {
        val scene = XlSceneState(selection("XL", 0, true))
        val first = selection("A", 1)
        val next = selection("B", 2)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(first, positionedLayout("XL" to 54, "A" to 500), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(scene.hasUnrevealedDownwardExit())
        val force = scene.hasUnrevealedDownwardExit()
        assertTrue(scene.willCollapseOnVerticalPress(1450L, false, forceCompact = force))
        scene.noteVerticalPress(1, 1450L, false, forceCompact = force)
        scene.focus(next, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.continuousVerticalNavigation)
        assertNull(scene.retainedBurstPresentation)
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(18) {
            scene.advanceRapidLanding(next, 100f, 0.016f) { plan }
            assertNull("No edge fade over the departing regular row",
                xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        }
        assertFalse(scene.rapidLandingMetadata)
    }

    @Test fun `retained ordinary hero and feather move outside the painted XL on either approach`() {
        val ordinary = selection("A", 2)
        val frame = XlRetainedPresentation(XlMetadataSnapshot("A", ordinary.preview),
            1, 0f, 0.6f, 0f, 0f to 260f, originRowIndex = 2)
        val below = checkNotNull(frame.outsideXl(80f, 410f, true, 540f, 32f))
        assertEquals(410f to 670f, below.mask)
        assertEquals(410f, below.translation, 0f)
        assertEquals(frame.alpha, below.alpha, 0f)
        assertNull(frame.outsideXl(120f, 540f, true, 540f, 32f))
        val above = checkNotNull(frame.outsideXl(210f, 490f, false, 540f, 32f))
        assertEquals(-82f to 178f, above.mask)
        assertEquals(-82f, above.translation, 0f)
        assertTrue(above.mask.second + 32f <= 210f)
    }

    @Test fun `reversing a tentative ordinary landing into XL cannot leave its edge mask behind`() {
        val first = selection("A", 1)
        val second = selection("B", 2)
        val xl = selection("XL", 0, true)
        val scene = XlSceneState(second)
        scene.beginContinuousNavigation()
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(18) { scene.advanceRapidLanding(second, 50f, 0.016f) { plan } }
        assertNull(scene.continuousPresentationMask(260f))
        scene.noteVerticalPress(-1, 1450L, false)
        scene.focus(first, layout())
        scene.noteVerticalRelease()
        repeat(4) { scene.advanceRapidLanding(first, -100f, 0.016f) { plan } }
        scene.noteVerticalPress(-1, 1560L, false)
        scene.focus(xl, layout())
        scene.noteVerticalRelease()
        repeat(45) {
            scene.advanceRapidLanding(xl, 0f, 0.016f) { plan }
            assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
            assertFalse(scene.rapidLandingMetadata)
        }
        assertTrue(scene.rapidLandingReady)
        scene.prepareContinuousLanding(emptyList())
        scene.finishContinuousNavigation()
        assertNull(scene.retainedBurstPresentation)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
    }

    @Test fun `missing title peek follows its painted coordinate before lazy item placement`() {
        val viewport = 540f
        // A title travels up with the paint-translated row while its raw
        // measured start is below the viewport. No heading is invented
        // before it physically enters, or after the real item takes over.
        assertNull(xlMissingTitlePeekTop(620f, -60f, viewport))
        assertEquals(536f, xlMissingTitlePeekTop(596f, -60f, viewport)!!, 0f)
        assertEquals(520f, xlMissingTitlePeekTop(580f, -60f, viewport)!!, 0f)
        assertEquals(504f, xlMissingTitlePeekTop(564f, -60f, viewport)!!, 0f)
        assertEquals(480f, xlMissingTitlePeekTop(540f, -60f, viewport)!!, 0f)
        assertNull(xlMissingTitlePeekTop(539f, -60f, viewport))
        assertNull(xlMissingTitlePeekTop(560f, -240f, viewport))
    }

    @Test fun `only hidden downward XL interruptions retain portrait slide-away intent`() {
        val xl = selection("XL", 0, true)
        val first = selection("A", 1)
        val second = selection("B", 2)
        val scene = XlSceneState(xl)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(first, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertFalse(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(1, 1450L, false, forceCompact = true)
        scene.focus(second, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(-1, 1550L, false)
        scene.focus(first, layout())
        assertFalse("Reversal must not inherit the old downward clearance plan",
            scene.interruptedHiddenXlExit)
        val ordinary = XlSceneState(first)
        ordinary.noteVerticalPress(1, 1000L, false, ordinaryOnly = true)
        ordinary.focus(second, layout())
        assertFalse(ordinary.interruptedHiddenXlExit)
        assertFalse(ordinary.continuousVerticalNavigation)
    }

    @Test fun `interrupted Down into XL returns the original ordinary hero even after it left the screen`() {
        val ordinary = selection("Landscape", 1)
        val xl = selection("XL", 2, true)
        val scene = XlSceneState(ordinary)
        val enriched = ordinary.preview.copy(description = "Already painted ordinary hero")
        scene.recordMetadata(XlMetadataSnapshot(ordinary.rowKey, enriched))
        val originalEpoch = scene.metadataEpoch
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(xl, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(scene.isInterruptedXlEntryReturn(ordinary.rowKey))
        assertFalse(scene.isInterruptedXlEntryReturn("Earlier"))
        scene.hideMetadata()
        scene.noteVerticalPress(-1, 1160L, false, retraceEntry = true)
        scene.focus(ordinary, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertFalse("A direct return must not collapse the original boundary", scene.continuousVerticalNavigation)
        val move = checkNotNull(scene.transition)
        assertTrue(move.upwardExit)
        assertTrue(move.keepMetadataVisible)
        assertEquals(enriched, move.returningMetadata?.preview)
        assertEquals(originalEpoch, scene.metadataEpoch)
        assertEquals(1f, scene.verticalMetadataAlpha, 0f)
        val anchor = scene.posterAnchorPx(ordinary) - scene.headerPx(ordinary.rowKey) -
            scene.gapPx(ordinary.rowKey)
        for (offset in listOf(-180, -100, -40, 0)) {
            val info = positionedLayout(ordinary.rowKey to (anchor + offset))
            assertEquals(offset.toFloat() to (260f + offset),
                xlSceneMetadataMask(scene, info, true, 260f, 1f))
        }
        scene.rowsSettled(move.id)
        scene.complete(move.id)
        assertFalse(scene.isInterruptedXlEntryReturn(ordinary.rowKey))
    }

    @Test fun `direct compact return to ordinary origin restores its travelling hero without growing a new mask`() {
        val ordinary = selection("Landscape", 1)
        val xl = selection("XL", 2, true)
        val scene = XlSceneState(ordinary)
        val painted = XlMetadataSnapshot(ordinary.rowKey, ordinary.preview.copy(description = "Original painted hero"))
        scene.recordMetadata(painted)
        scene.captureBurstOutgoingMask(0f to 260f)
        scene.beginContinuousNavigation()
        scene.focus(xl, layout())
        scene.advanceBurstOutgoingMask(600f)
        assertNull(scene.retainedBurstPresentation)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(ordinary, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.returningBurstToOrigin)
        assertEquals(painted, scene.retainedBurstIdentity?.metadata)
        val anchor = scene.posterAnchorPx(ordinary) - scene.headerPx(ordinary.rowKey)
        val info = positionedLayout(ordinary.rowKey to (anchor - 100))
        val frame = checkNotNull(scene.retainedPresentationForLayout(info))
        assertEquals(-100f, frame.translation, 0f)
        assertEquals(1f, frame.alpha, 0f)
        assertEquals(-100f to 160f, xlSceneMetadataMask(scene, info, true, 260f, 1f))
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(50) { scene.advanceRapidLanding(ordinary, 0f, 0.016f) { plan } }
        assertTrue(scene.rapidLandingReady)
        scene.prepareContinuousLanding(emptyList())
        scene.finishContinuousNavigation()
        assertFalse(scene.returningBurstToOrigin)
        assertEquals(painted, scene.stationaryMetadata)
    }

    @Test fun `third Up preserves held hero and existing measured gap instead of collapsing XL clearance`() {
        val bottom = selection("BottomXL", 3, true)
        val landscape = selection("Landscape", 2)
        val portrait = selection("Portrait", 1)
        val upper = selection("UpperXL", 0, true)
        val scene = XlSceneState(bottom)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(landscape, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        scene.recordMetadata(XlMetadataSnapshot(landscape.rowKey, landscape.preview), translation = -70f)
        assertTrue(scene.retainXlExitForOrdinaryNavigation(layout()))
        val entranceOwner = scene.ordinaryHoldAnimationEpoch
        scene.noteVerticalPress(-1, 1350L, false, ordinaryOnly = true)
        scene.focus(portrait, layout())
        assertEquals(entranceOwner, scene.ordinaryHoldAnimationEpoch)
        scene.advanceOrdinaryHoldOffset(scene.verticalMetadataEpoch, -40f)
        scene.noteVerticalRelease()
        scene.headroomValues[portrait.rowKey] = 250.dp
        scene.noteVerticalPress(-1, 1700L, false, preserveHeldBoundary = true)
        scene.focus(upper, layout(), focusConfirmed = false)
        assertFalse(scene.continuousVerticalNavigation)
        assertEquals(250, scene.gapPx(portrait.rowKey))
        val move = checkNotNull(scene.transition)
        assertEquals(landscape.preview, move.outgoingMetadata?.preview)
        assertEquals(portrait.rowKey, move.outgoingMetadata?.rowKey)
        assertEquals(-40f, move.initialMetadataTranslation, 0f)
        assertEquals(1f, move.initialMetadataAlpha, 0f)
    }

    @Test fun `ordinary continuation of a compact reversal cannot drag an empty landscape mask over portrait posters`() {
        val upper = selection("UpperXL", 0, true)
        val portrait = selection("Portrait", 1)
        val landscape = selection("Landscape", 2)
        val lower = selection("LowerXL", 3, true)
        val scene = XlSceneState(landscape)
        val painted = XlMetadataSnapshot(landscape.rowKey, landscape.preview)
        scene.recordMetadata(painted)
        scene.captureBurstOutgoingMask(0f to 260f)
        scene.beginContinuousNavigation()
        scene.focus(lower, layout())
        scene.advanceBurstOutgoingMask(600f)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.returningBurstToOrigin)
        // Exactly the trace's third Up: the returning hero is still above
        // the screen, but its reserved band has just begun entering.
        val landscapeAnchor = scene.posterAnchorPx(landscape) - scene.headerPx(landscape.rowKey)
        val before = positionedLayout(landscape.rowKey to (landscapeAnchor - 250))
        val mask = checkNotNull(xlSceneMetadataMask(scene, before, true, 260f, 1f))
        scene.captureBurstOutgoingMask(mask, before)
        assertEquals("Capture the real returning snapshot, not a mask-only frame",
            painted, scene.retainedBurstPresentation?.metadata)
        scene.noteVerticalPress(-1, 1300L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.continuingReturnedHero)
        assertNull("No abandoned landscape mask may travel independently", scene.retainedBurstPresentation)
        assertEquals(painted, scene.retainedBurstIdentity?.metadata)
        val portraitAnchor = scene.posterAnchorPx(portrait) - scene.headerPx(portrait.rowKey)
        val approach = positionedLayout(portrait.rowKey to (portraitAnchor - 500))
        assertEquals(-500f to -240f, xlSceneMetadataMask(scene, approach, true, 260f, 1f))
        val plan = XlLandingPaintPlan(mapOf(upper.rowKey to -580f), 72f)
        repeat(10) { scene.advanceRapidLanding(portrait, -500f, 0.016f) { plan } }
        assertTrue("The preceding XL must clear during travel, not after portrait alignment",
            scene.continuousLandingOffsetPx(upper.rowKey) < -1f)
        assertEquals(0f, scene.continuousLandingOffsetPx(portrait.rowKey), 0f)
        val finalLayout = positionedLayout(portrait.rowKey to portraitAnchor)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, finalLayout, true, 260f, 1f))
        repeat(40) { scene.advanceRapidLanding(portrait, 0f, 0.016f) { plan } }
        assertTrue(scene.rapidLandingReady)
        scene.prepareContinuousLanding(emptyList())
        scene.finishContinuousNavigation()
        assertFalse(scene.continuingReturnedHero)
        assertFalse(scene.returningBurstToOrigin)
        assertEquals(portrait.preview, scene.stationaryMetadata?.preview)
    }

    @Test fun `partly revealed clearance-only landscape cancels without masking the portrait on two Up presses`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val landscape = selection("Landscape", 2)
        val scene = XlSceneState(xl)
        scene.beginContinuousNavigation()
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        val plan = XlLandingPaintPlan(mapOf(portrait.rowKey to -579f), 579f)
        repeat(60) {
            if (scene.rapidLandingMetadataAlpha < 0.6f)
                scene.advanceRapidLanding(landscape, 0f, 0.016f) { plan }
        }
        val alpha = scene.rapidLandingMetadataAlpha
        assertTrue("Exercise a partly faded clearance-only reveal", alpha > 0f && alpha < 1f)
        assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        assertTrue(scene.cancelPartialClearanceRevealOnUp())
        assertEquals(alpha, scene.retainedPresentationForLayout(null)!!.alpha, 0f)
        assertEquals(landscape.preview, scene.retainedBurstIdentity?.metadata?.preview)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        val returningPlan = XlLandingPaintPlan(emptyMap(), 0f)
        var previousAlpha = alpha
        repeat(3) {
            scene.advanceRapidLanding(portrait, -500f, 0.016f) { returningPlan }
            val frame = checkNotNull(scene.retainedPresentationForLayout(null))
            assertTrue(frame.alpha < previousAlpha)
            assertEquals(0f, frame.translation, 0f)
            previousAlpha = frame.alpha
            assertNull("No synthetic edge mask over portrait posters",
                xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        }
        // A second Up during cancellation must not restart the fade or
        // revive the partial landscape frame as an outgoing mask.
        scene.captureBurstOutgoingMask(0f to 260f)
        scene.noteVerticalPress(-1, 1060L, false)
        scene.focus(xl, layout())
        scene.noteVerticalRelease()
        repeat(10) {
            scene.advanceRapidLanding(xl, -200f, 0.016f) { returningPlan }
            assertNull(xlSceneMetadataMask(scene, layout(), true, 260f, 1f))
        }
        assertNull(scene.retainedBurstIdentity)
        assertNull(scene.retainedBurstPresentation)
    }

    @Test fun `late Up during direct downward exit fade retains measured clearance and outgoing hero`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val scene = XlSceneState(xl)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(portrait, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        val exit = checkNotNull(scene.transition)
        scene.rowsSettled(exit.id)
        scene.headroomValues[portrait.rowKey] = 253.dp
        scene.exitMetadataAlpha = 0.88f
        scene.recordMetadata(XlMetadataSnapshot(portrait.rowKey, portrait.preview), alpha = 0.88f)
        assertTrue(scene.isDirectDownwardExitReturn(xl.rowKey))
        assertFalse(scene.isDirectDownwardExitReturn("OtherXL"))
        scene.noteVerticalPress(-1, 1862L, false, forceCompact = true,
            retraceEntry = scene.isDirectDownwardExitReturn(xl.rowKey))
        scene.focus(xl, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertFalse("A visible direct return must not collapse the hero gap", scene.continuousVerticalNavigation)
        assertEquals(253, scene.gapPx(portrait.rowKey))
        val returning = checkNotNull(scene.transition)
        assertEquals(portrait.rowKey, returning.outgoingMetadata?.rowKey)
        assertEquals(0.88f, returning.initialMetadataAlpha, 0f)
        assertEquals(0f, returning.initialMetadataTranslation, 0f)
        assertEquals(253f, returning.outgoingHeadroomPx, 0f)
    }

    @Test fun `physically rested downward exit reverses before debounced settlement and metadata paint`() {
        for (alpha in listOf(0f, 0.186f)) {
            val xl = selection("XL", 0, true)
            val portrait = selection("Portrait", 1)
            val scene = XlSceneState(xl)
            scene.noteVerticalPress(1, 1000L, false)
            scene.focus(portrait, layout(), focusConfirmed = false)
            scene.noteVerticalRelease()
            scene.headroomValues[portrait.rowKey] = 253.dp
            scene.recordMetadata(XlMetadataSnapshot(portrait.rowKey, portrait.preview), alpha = alpha)
            assertFalse(checkNotNull(scene.transition).rowsSettled)
            assertTrue("Direct reversal cannot depend on delayed physical settlement",
                scene.isDirectDownwardExitReturn(xl.rowKey))
            scene.compactRowRested = true
            assertTrue(scene.isDirectDownwardExitReturn(xl.rowKey))
            scene.noteVerticalPress(-1, 1732L, false, forceCompact = true,
                retraceEntry = scene.isDirectDownwardExitReturn(xl.rowKey))
            scene.focus(xl, layout(), focusConfirmed = false)
            scene.noteVerticalRelease()
            assertFalse(scene.continuousVerticalNavigation)
            assertEquals(253, scene.gapPx(portrait.rowKey))
            val returning = checkNotNull(scene.transition)
            assertEquals(alpha, returning.initialMetadataAlpha, 0f)
            if (alpha == 0f) assertNull(returning.outgoingMetadata)
            else assertEquals(portrait.rowKey, returning.outgoingMetadata?.rowKey)
        }
    }

    @Test fun `direct reversal during deferred Down cancels its pending separation without collapsing`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val scene = XlSceneState(xl)
        scene.noteVerticalPress(1, 1000L, false)
        scene.armDeferredDownwardExit(xl.rowKey)
        scene.focus(portrait, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        assertTrue(scene.deferredDownwardExit)
        assertTrue(scene.isDirectDownwardExitReturn(xl.rowKey))
        assertFalse(scene.isDirectDownwardExitReturn("OtherXL"))
        val epoch = scene.continuousInputEpoch
        scene.noteVerticalPress(-1, 1180L, false, forceCompact = true,
            retraceEntry = scene.isDirectDownwardExitReturn(xl.rowKey))
        assertFalse(scene.deferredDownwardExit)
        assertFalse(scene.continuousVerticalNavigation)
        assertEquals(epoch, scene.continuousInputEpoch)
        scene.focus(xl, layout(), focusConfirmed = false)
        scene.resolveDeferredDownwardExit(layout(), emptyList())
        assertEquals(xl.rowKey, scene.selection?.rowKey)
        scene.noteVerticalRelease()
    }

    @Test fun `opposite input retraces the exact preceding clearance frames on a shared clock`() {
        val ordinary = selection("B", 2)
        val xl = selection("XL", 1, true)
        val scene = XlSceneState(ordinary)
        scene.noteVerticalPress(1, 1000L, false)
        scene.beginContinuousNavigation()
        scene.noteVerticalRelease()
        val plan = XlLandingPaintPlan(mapOf("A" to -538f, "XL" to -250f), 538f)
        val positions = mutableListOf<Pair<Float, Float>>()
        repeat(12) {
            scene.advanceRapidLanding(ordinary, 50f, 0.016f) { plan }
            positions.add(scene.continuousLandingOffsetPx("A") to scene.continuousLandingOffsetPx("XL"))
        }
        assertTrue(positions.last().first < -1f)
        assertTrue(positions.last().first > -538f)
        scene.noteVerticalPress(-1, 1280L, false)
        scene.focus(xl, layout())
        scene.noteVerticalRelease()
        assertEquals(positions.last().first, scene.continuousLandingOffsetPx("A"), 0f)
        assertEquals(positions.last().second, scene.continuousLandingOffsetPx("XL"), 0f)
        for (index in positions.lastIndex - 1 downTo 0) {
            scene.advanceRapidLanding(xl, -500f, 0.016f) { error("Distant XL must not open another gap") }
            assertEquals(positions[index].first, scene.continuousLandingOffsetPx("A"), 0.05f)
            assertEquals(positions[index].second, scene.continuousLandingOffsetPx("XL"), 0.05f)
        }
        assertEquals(0f, scene.continuousLandingOffsetPx("A"), 0.05f)
        assertEquals(0f, scene.continuousLandingOffsetPx("XL"), 0.05f)
        assertFalse(scene.rapidLandingMetadata)
    }

    @Test fun `direct reverse of an active metadata fade starts at the painted alpha only`() {
        for (alpha in listOf(0f, 0.1f, 0.4f, 0.9f, 1f)) {
            val xl = selection("XL", 0, true)
            val portrait = selection("Portrait", 1)
            val scene = XlSceneState(xl)
            scene.focus(portrait, layout())
            scene.recordMetadata(XlMetadataSnapshot(portrait.rowKey, portrait.preview), alpha = alpha)
            scene.focus(xl, layout())
            val move = checkNotNull(scene.transition)
            assertEquals(alpha > 0f && alpha < 1f, move.reversePartialReveal)
            assertEquals(alpha, scene.outgoingReversalAlpha, 0f)
        }
    }

    @Test fun `clearance only hero interrupted into XL never acquires a mask in either direction`() {
        for (direction in listOf(-1, 1)) {
            val ordinary = selection("Ordinary", 2)
            val xl = selection("XL", 2 + direction, true)
            val scene = XlSceneState(ordinary)
            scene.beginContinuousNavigation()
            val plan = XlLandingPaintPlan(mapOf("Before" to -72f), 72f)
            repeat(60) {
                if (scene.rapidLandingMetadataAlpha < 0.5f)
                    scene.advanceRapidLanding(ordinary, 0f, 0.016f) { plan }
            }
            val alpha = scene.rapidLandingMetadataAlpha
            assertTrue(alpha > 0f && alpha < 1f)
            assertNull(scene.continuousPresentationMask(260f))
            assertTrue(scene.interruptTentativeLandingPresentation())
            scene.noteVerticalPress(direction, 1000L, false)
            scene.focus(xl, layout())
            scene.noteVerticalRelease()
            assertEquals(alpha, scene.retainedPresentationForLayout(null)!!.alpha, 0f)
            repeat(12) {
                scene.advanceRapidLanding(xl, direction * 500f, 0.016f) { error("Distant XL") }
                assertNull(scene.continuousPresentationMask(260f, layout()))
            }
            assertNull(scene.retainedBurstIdentity)
        }
    }

    @Test fun `interrupted mask entrance retracts in screen space before any hero was visible`() {
        val landscape = selection("Landscape", 2)
        val portrait = selection("Portrait", 1)
        val scene = XlSceneState(landscape)
        scene.beginContinuousNavigation()
        val plan = XlLandingPaintPlan(emptyMap(), 0f)
        repeat(28) { scene.advanceRapidLanding(landscape, 80f, 0.016f) { plan } }
        repeat(3) { scene.advanceRapidLanding(landscape, 0f, 0.016f) { plan } }
        val initial = checkNotNull(scene.continuousPresentationMask(260f))
        assertTrue(initial.second > 0f && initial.second < 260f)
        assertFalse(scene.rapidLandingMetadata)
        assertTrue(scene.interruptTentativeLandingPresentation())
        scene.noteVerticalPress(-1, 1000L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        assertEquals(initial, scene.continuousPresentationMask(260f))
        var last = initial.second
        repeat(10) {
            scene.advanceBurstOutgoingMask(-35f)
            scene.advanceRapidLanding(portrait, -500f, 0.016f) { error("Distant portrait") }
            val mask = scene.continuousPresentationMask(260f)
            if (mask != null) {
                assertEquals(0f, mask.first, 0f)
                assertTrue(mask.second < last)
            }
            last = mask?.second ?: 0f
            assertNull(scene.retainedBurstPresentation)
        }
        assertNull(scene.continuousPresentationMask(260f))
        assertFalse(scene.rapidLandingMetadata)
    }

    @Test fun `compact takeover preserves the offscreen XL that was pushed above the viewport`() {
        // Physical-pixel geometry from the 16.631s trace frame.
        // The ordinary row is the visible anchor, but the preceding XL
        // is still measured and must retain its full -579px correction.
        val result = checkNotNull(xlCompactHandoffAnchor(
            listOf(
                XlCompactHandoffRow(0, "XL", -1004, -913f, 817),
                XlCompactHandoffRow(1, "Portrait", -139, 531f, 448),
                XlCompactHandoffRow(2, "Landscape", 864, 1027f, 330)
            ), listOf(0, 507, 0), viewportHeight = 1080, padding = 163))
        assertEquals(1, result.first)
        assertEquals(-368, result.second)
        assertEquals(-579f, result.third.getValue("XL"), 0f)
        assertFalse(result.third.containsKey("Portrait"))
        assertFalse(result.third.containsKey("Landscape"))
    }

    @Test fun `compact Down return from an interrupted Up into XL retains the outgoing ordinary hero`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val scene = XlSceneState(portrait)
        val hero = XlMetadataSnapshot(portrait.rowKey, portrait.preview)
        scene.recordMetadata(hero)
        scene.focus(xl, layout())
        assertEquals(hero, scene.transition?.outgoingMetadata)
        scene.recordMetadata(hero, translation = 180f)
        scene.captureBurstOutgoingMask(180f to 440f)
        assertEquals(1, scene.retainedBurstIdentity?.originRowIndex)
        scene.beginContinuousNavigation()
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.returningBurstToOrigin)
        assertEquals(hero, scene.retainedBurstIdentity?.metadata)
        assertNull("The returning owner is not an abandoned travelling mask",
            scene.retainedBurstPresentation)
        val anchor = scene.posterAnchorPx(portrait) - scene.headerPx(portrait.rowKey)
        val crossing = positionedLayout("XL" to 50, "Portrait" to anchor + 120)
        assertEquals(330f to 380f, scene.continuousPresentationMask(260f, crossing))
        val landed = positionedLayout("XL" to -400, "Portrait" to anchor)
        assertEquals(0f to 260f, scene.continuousPresentationMask(260f, landed))
        repeat(45) {
            scene.advanceRapidLanding(portrait, 0f, 0.016f) { XlLandingPaintPlan(emptyMap(), 0f) }
            assertEquals(0f to 260f, scene.continuousPresentationMask(260f, landed))
            assertEquals(hero, scene.retainedBurstIdentity?.metadata)
        }
        assertTrue(scene.rapidLandingReady)
    }

    @Test fun `four Down taps through XL preserve hidden exit clearance for final ordinary landing`() {
        val first = selection("MovieLatest", 1)
        val landscape = selection("MoviePopular", 2)
        val xl = selection("SeriesXL", 3, true)
        val portrait = selection("SeriesLatest", 4)
        val final = selection("SeriesPopular", 5)
        val scene = XlSceneState(first)
        scene.noteVerticalPress(1, 1000L, false, ordinaryOnly = true)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        scene.noteVerticalPress(1, 1247L, false)
        scene.focus(xl, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.continuousVerticalNavigation)
        assertFalse(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(1, 1510L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        assertTrue("Exiting an XL within a burst must register the skipped hero entrance",
            scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(1, 1801L, false)
        scene.focus(final, layout())
        scene.noteVerticalRelease()
        assertTrue("The next Down must preserve the hidden exit clearance intent",
            scene.interruptedHiddenXlExit)
        val plan = XlLandingPaintPlan(mapOf(portrait.rowKey to -579f), 579f)
        repeat(60) {
            scene.advanceRapidLanding(final, 0f, 0.016f) { plan }
            assertNull("Slide-away landing cannot grow an edge mask over the portrait",
                scene.continuousPresentationMask(260f))
        }
        assertTrue(scene.rapidLandingReady)
        assertEquals(-579f, scene.continuousLandingOffsetPx(portrait.rowKey), 0.01f)
    }

    @Test fun `ordinary velocity handoff preserves measured travel and rejects stale samples`() {
        val tracker = XlOrdinaryScrollVelocity()
        tracker.sample(1, 400, 1000L)
        tracker.sample(1, 424, 1016L)
        assertEquals(1500f, tracker.current(1020L), 0.01f)
        // An index rollover is not a large reversal in physical travel.
        tracker.sample(2, 4, 1032L)
        assertEquals(1500f, tracker.current(1032L), 0.01f)
        tracker.sample(2, 28, 1048L)
        assertEquals(1500f, tracker.current(1048L), 0.01f)
        assertEquals(0f, tracker.current(1150L), 0f)
        tracker.reset()
        tracker.sample(2, 100, 1200L)
        assertEquals(0f, tracker.current(1200L), 0f)
        tracker.sample(2, 84, 1216L)
        assertEquals(-1000f, tracker.current(1216L), 0.01f)
        assertEquals(0f, xlRetargetVelocity(tracker.current(1216L), 1), 0f)
    }

    @Test fun `three Down then Up through two XL rows restores the skipped portrait clearance`() {
        val upper = selection("UpperXL", 0, true)
        val portrait = selection("Portrait", 1)
        val landscape = selection("Landscape", 2)
        val lower = selection("LowerXL", 3, true)
        val scene = XlSceneState(upper)
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(portrait, layout(), focusConfirmed = false)
        scene.noteVerticalRelease()
        scene.noteVerticalPress(1, 1350L, false, forceCompact = true)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(1, 1700L, false)
        scene.focus(lower, layout())
        scene.noteVerticalRelease()
        assertFalse(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(-1, 1800L, false)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertTrue("Returning from the second XL restores the skipped entrance",
            scene.interruptedHiddenXlExit)
        val clearance = if (scene.interruptedHiddenXlExit) 579f else 0f
        val plan = XlLandingPaintPlan(mapOf(portrait.rowKey to -clearance), clearance)
        repeat(60) {
            scene.advanceRapidLanding(landscape, 0f, 0.016f) { plan }
            assertNull("Never sweep the edge mask across the portrait",
                scene.continuousPresentationMask(260f))
        }
        assertTrue(scene.rapidLandingReady)
        assertEquals(-579f, scene.continuousLandingOffsetPx(portrait.rowKey), 0.01f)
    }

    @Test fun `released direct downward exit keeps backdrop frozen until geometry is restored`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val scene = XlSceneState(xl)
        scene.noteVerticalPress(1, 1000L, false)
        scene.armDeferredDownwardExit(xl.rowKey)
        scene.focus(portrait, layout(), focusConfirmed = false)
        assertTrue(scene.backdropPresentationFrozen)
        scene.noteVerticalRelease()
        assertTrue(scene.deferredDownwardExit)
        assertTrue(scene.navigationPresentationFrozen)
        assertTrue("Backdrop must remain frozen through delayed row separation",
            scene.backdropPresentationFrozen)
        scene.noteVerticalPress(1, 1200L, false, forceCompact = true)
        assertTrue(scene.continuousVerticalNavigation)
        assertTrue(scene.backdropPresentationFrozen)
    }

    @Test fun `release date badge survives menu focus loss only on the selected XL row`() {
        assertTrue(xlReleaseBadgeVisible(true, false, true))
        assertTrue(xlReleaseBadgeVisible(false, true, true))
        assertTrue(xlReleaseBadgeVisible(true, true, true))
        assertFalse(xlReleaseBadgeVisible(false, true, false))
        assertFalse(xlReleaseBadgeVisible(false, false, true))
        assertFalse(xlReleaseBadgeVisible(false, false, false))
    }

    @Test fun `unrevealed portrait clearance survives ordinary Up Down reversal`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val landscape = selection("Landscape", 2)
        val scene = XlSceneState(xl)
        scene.beginContinuousNavigation()
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        scene.noteVerticalPress(1, 1350L, false)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertTrue(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(-1, 1700L, false)
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        assertFalse(scene.interruptedHiddenXlExit)
        scene.noteVerticalPress(1, 2000L, false)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertTrue("Resume the skipped portrait clearance on the return landing", scene.interruptedHiddenXlExit)
        val plan = XlLandingPaintPlan(mapOf(portrait.rowKey to -579f), 579f)
        repeat(60) {
            scene.advanceRapidLanding(landscape, 0f, 0.016f) { plan }
            assertNull(scene.continuousPresentationMask(260f))
        }
        assertTrue(scene.rapidLandingReady)
    }

    @Test fun `new compact hero clears portrait even when no hidden exit flag survives`() {
        val xl = selection("XL", 0, true)
        val portrait = selection("Portrait", 1)
        val landscape = selection("Landscape", 2)
        val scene = XlSceneState(xl)
        scene.beginContinuousNavigation()
        scene.focus(portrait, layout())
        scene.noteVerticalRelease()
        val portraitPlan = XlLandingPaintPlan(mapOf(xl.rowKey to -72f), 72f)
        repeat(60) {
            if (scene.rapidLandingMetadataAlpha <= 0f)
                scene.advanceRapidLanding(portrait, 0f, 0.016f) { portraitPlan }
        }
        assertTrue(scene.rapidLandingMetadataAlpha in 0.01f..0.99f)
        assertTrue(scene.interruptTentativeLandingPresentation())
        scene.noteVerticalPress(1, 1000L, false)
        scene.focus(landscape, layout())
        scene.noteVerticalRelease()
        assertFalse("The previous partial hero clears the historical flag", scene.interruptedHiddenXlExit)
        assertFalse(scene.returningBurstToOrigin)
        val plan = xlLandingPaintPlan(listOf(xl.rowKey, portrait.rowKey, landscape.rowKey),
            listOf(0f, 507f, 0f), 2, null,
            xlRapidLandingClearsPredecessor(false, false, true, scene.returningBurstToOrigin),
            483f, 96f)
        assertEquals(579f, plan.virtualClearancePx, 0.01f)
        repeat(90) {
            scene.advanceRapidLanding(landscape, 0f, 0.016f) { plan }
            assertNull("A new hero cannot sweep a mask over the departing portrait",
                scene.continuousPresentationMask(518.4f))
        }
        assertTrue(scene.rapidLandingReady)
        assertEquals(-579f, scene.continuousLandingOffsetPx(portrait.rowKey), 0.01f)
        assertEquals(0f, scene.continuousLandingOffsetPx(landscape.rowKey), 0.01f)
    }

    @Test fun `rapid clearance policy preserves retained ordinary hero and other row types`() {
        assertTrue(xlRapidLandingClearsPredecessor(false, false, true, false))
        assertFalse(xlRapidLandingClearsPredecessor(false, false, true, true))
        assertFalse(xlRapidLandingClearsPredecessor(false, false, false, false))
        assertFalse(xlRapidLandingClearsPredecessor(true, false, true, false))
        assertTrue(xlRapidLandingClearsPredecessor(false, true, false, true))
    }



    @Test fun `held ordinary landing retains stationary mask in both directions`() {
        for (direction in listOf(-1, 1)) {
            val target = selection("B", 2)
            val scene = XlSceneState(target).apply {
                screenHeight = 540.dp
                density = 1f
            }

            scene.recordMetadata(
                XlMetadataSnapshot(target.rowKey, target.preview)
            )
            scene.captureBurstOutgoingMask(0f to 260f)
            scene.noteVerticalPress(direction, 1000L, false)
            scene.startHeldVerticalScroll()
            scene.noteVerticalRelease()

            val plan = XlLandingPaintPlan(
                mapOf("A" to -300f),
                300f,
                keepHeldOrdinaryMask = true
            )

            repeat(24) {
                scene.advanceRapidLanding(target, 0f, 0.016f) { plan }
            }

            assertEquals(
                0f to 260f,
                scene.retainedBurstOutgoingMask()
            )

            repeat(30) {
                scene.advanceRapidLanding(target, 0f, 0.016f) { plan }

                assertEquals(
                    "Settled rows must not be exposed by a travelling mask",
                    0f to 260f,
                    scene.continuousPresentationMask(260f)
                )
            }

            assertNull(scene.retainedBurstPresentation)
            assertTrue(scene.rapidLandingReady)

            scene.noteVerticalPress(direction, 2000L, false)

            assertNull(
                "A new input must invalidate the stationary landing mask",
                scene.continuousPresentationMask(260f)
            )
        }
    }

    @Test fun `held landing without ordinary mask eligibility retains existing travel`() {
        val target = selection("B", 2)
        val scene = XlSceneState(target).apply {
            screenHeight = 540.dp
            density = 1f
        }

        scene.captureBurstOutgoingMask(0f to 260f)
        scene.noteVerticalPress(-1, 1000L, false)
        scene.startHeldVerticalScroll()
        scene.noteVerticalRelease()

        val plan = XlLandingPaintPlan(
            emptyMap(),
            0f,
            keepHeldOrdinaryMask = false
        )

        repeat(26) {
            scene.advanceRapidLanding(target, 0f, 0.016f) { plan }
        }

        assertNotNull(scene.retainedBurstPresentation)
        assertTrue(
            checkNotNull(scene.retainedBurstOutgoingMask()).first > 0f
        )
    }



    @Test fun `short held landing below XL preserves its own mask`() {
        for (direction in listOf(-1, 1)) {
            val target = selection("BelowXL", 3)

            val scene = XlSceneState(target).apply {
                screenHeight = 540.dp
                density = 1f
            }

            scene.recordMetadata(
                XlMetadataSnapshot(
                    target.rowKey,
                    target.preview
                )
            )

            scene.captureBurstOutgoingMask(0f to 260f)
            scene.noteVerticalPress(direction, 1000L, false)
            scene.startHeldVerticalScroll()

            // The actual list moves a small distance before
            // settling on the same ordinary destination.
            scene.advanceBurstOutgoingMask(direction * 16f)
            scene.noteVerticalRelease()

            val plan = XlLandingPaintPlan(
                mapOf("XL" to -36f),
                36f,
                keepHeldOrdinaryMask = false
            )

            repeat(24) {
                scene.advanceRapidLanding(
                    target, 0f, 0.016f
                ) { plan }
            }

            assertNotNull(scene.retainedBurstPresentation)

            repeat(30) {
                scene.advanceRapidLanding(
                    target, 0f, 0.016f
                ) { plan }

                assertEquals(
                    "A same-owner held landing must not sweep the mask",
                    0f to 260f,
                    scene.continuousPresentationMask(260f)
                )
            }

            assertNull(scene.retainedBurstPresentation)
            assertTrue(scene.rapidLandingReady)
        }
    }

}
