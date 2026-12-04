package com.nuvio.tv.ui.screens.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.data.local.SeasonalEffectsDataStore
import com.nuvio.tv.ui.screens.settings.SeasonalEffectsViewModel
import com.nuvio.tv.domain.model.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Actual Home, catalog cards and focus callbacks, rather than substitute row boxes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModernHomeIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var activity: ActivityController<ComponentActivity>
    private val models = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    private val focused = mutableListOf<String>()
    private lateinit var scene: XlSceneState
    private lateinit var list: androidx.compose.foundation.lazy.LazyListState

    @Before fun setup() { compose.runOnUiThread {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val preferences = mockk<SeasonalEffectsDataStore>()
        every { preferences.config } returns MutableStateFlow(SeasonalEffectsConfig(holidayMode = HolidayMode.OFF))
        ViewModelProvider(models, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SeasonalEffectsViewModel(preferences) as T
        })[SeasonalEffectsViewModel::class.java]
    } }
    @After fun cleanup() = compose.runOnUiThread { activity.pause().stop().destroy(); models.viewModelStore.clear() }
    private fun artwork(name: String, color: Int): String {
        val file = java.io.File(org.robolectric.RuntimeEnvironment.getApplication().cacheDir, "home-integration-$name.png")
        Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
            file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            recycle()
        }
        return file.toURI().toString()
    }
    private fun advance(ms: Int) = repeat((ms + 15) / 16) { compose.mainClock.advanceTimeBy(16); compose.waitForIdle() }
    private fun press(code: Int, gapMs: Long = 500, eventTime: Long? = null) {
        compose.runOnUiThread {
            ShadowSystemClock.advanceBy(Duration.ofMillis(gapMs))
            val time = eventTime ?: SystemClock.uptimeMillis()
            activity.get().dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0))
            activity.get().dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0))
        }
        compose.waitForIdle()
    }
    private fun bitmap(): Bitmap {
        lateinit var image: Bitmap
        compose.runOnUiThread {
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
        }
        return image
    }
    private fun verifyExit(numbered: Boolean, fullWidth: Boolean, summary: Boolean = false,
        landscape: Boolean = false, middle: Boolean = false, returnUp: Boolean = false, allRegular: Boolean = false, globalLandscape: Boolean = false) {
        val xlIndex = if (middle) 1 else 0
        val nextIndex = xlIndex + 1
        val black = artwork("black", android.graphics.Color.BLACK)
        val white = artwork("logo", android.graphics.Color.WHITE)
        val rows = (0..3).map { row ->
            CatalogRow("fixture", "Fixture", "https://fixture.invalid", "$row", "Row $row", ContentType.MOVIE,
                items = (0..3).map { item -> MetaPreview("$row-$item", ContentType.MOVIE, name = "Title $row $item",
                    poster = black, posterShape = PosterShape.POSTER, background = black, logo = white,
                    description = "Synopsis for row $row and item $item", releaseInfo = "2026", imdbRating = null,
                    genres = listOf("Drama"), landscapePoster = black) }, hasMore = false)
        }
        val keys = rows.map(::catalogRowKey).toSet()
        val state = HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true, skeletonReady = true,
            layoutPreferencesReady = true, enrichmentReadyRowKeys = keys,
            xlCatalogKeys = if (allRegular) emptySet() else setOf(catalogRowKey(rows[xlIndex])),
            xlNoSummaryCatalogKeys = if (summary || allRegular) emptySet() else setOf(catalogRowKey(rows[xlIndex])),
            landscapeCatalogKeys = if (landscape) setOf(catalogRowKey(rows[nextIndex])) else emptySet(),
            posterLabelsEnabled = false, modernLandscapePostersEnabled = globalLandscape, fullWidthIconRowEnabled = fullWidth,
            aggregateStreamingPlatformsEnabled = fullWidth, showAllCatalogsOnHome = fullWidth)
        compose.runOnUiThread {
            activity.get().setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides models,
                        LocalHomeSceneInspection provides { observed, observedList -> scene = observed; list = observedList }) {
                        Box(Modifier.width(960.dp).height(540.dp).background(Color.Black)) {
                            ModernHomeContent(uiState = state, aggregatePlatformsEnabled = fullWidth, showAllCatalogsOnHome = fullWidth,
                                fullWidthIconRowEnabled = fullWidth, focusState = HomeScreenFocusState(),
                                trailerPreviewUrls = emptyMap(), trailerPreviewAudioUrls = emptyMap(),
                                numberedCatalogKeys = if (numbered) keys else emptySet(),
                                onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                                onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _ -> },
                                onRemoveContinueWatching = { _, _, _, _ -> }, onItemFocus = { focused += it.id },
                                onSaveFocusState = { _, _, _, _, _, _, _ -> })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        advance(800)
        if (middle) { press(KeyEvent.KEYCODE_DPAD_DOWN); advance(800) }
        assertEquals("Both XL modes keep the next ordinary row collapsed until focus", 0,
            scene.gapPx(catalogRowKey(rows[nextIndex])))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        var previousEdge = scene.outgoingXlBottom(list.layoutInfo)
        var slideStarted = false
        repeat(110) { frame ->
            advance(16)
            val bottom = scene.outgoingXlBottom(list.layoutInfo)
            if (bottom != null && previousEdge != null) {
                if (bottom < previousEdge!!) slideStarted = true
                if (slideStarted && bottom > 40f && bottom >= previousEdge!!) {
                    val info = list.layoutInfo
                    fail("Actual Home must not pause its visible XL slide at focus handoff: " +
                        "frame=$frame elapsedMs=${(frame + 1) * 16} previous=$previousEdge bottom=$bottom " +
                        "gate=${scene.deferredDownwardExit} motion=${scene.verticalMotion} " +
                        "translation=${scene.fixedFollowerTranslationPx} scrolling=${list.isScrollInProgress} " +
                        "rows=${info.visibleItemsInfo.map { Triple(it.key, it.offset, it.size) }}")
                }
            }
            previousEdge = bottom
            if (bottom != null && bottom > 0f) assertEquals("Both XL modes wait until all XL pixels clear", 0f, scene.exitMetadataAlpha, 0f)
        }
        assertEquals("$nextIndex-0", focused.lastOrNull())
        val nodes = compose.onAllNodesWithTag("ordinary-metadata-${catalogRowKey(rows[nextIndex])}", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("One ordinary metadata block", 1, nodes.size)
        val bounds = nodes.single().boundsInRoot
        val image = bitmap()
        var bright = 0
        for (y in bounds.top.toInt().coerceAtLeast(0) until bounds.bottom.toInt().coerceAtMost(image.height))
            for (x in bounds.left.toInt().coerceAtLeast(0) until bounds.right.toInt().coerceAtMost(image.width)) {
                val pixel = image.getPixel(x, y)
                if (android.graphics.Color.red(pixel) > 180 && android.graphics.Color.green(pixel) > 180 && android.graphics.Color.blue(pixel) > 180) bright++
            }
        image.recycle()
        assertTrue("Actual metadata must render, numbered=$numbered summary=$summary pixels=$bright", bright > 200)
        if (allRegular) {
            assertEquals("Ordinary rows reserve no added fade padding", 0, list.layoutInfo.beforeContentPadding)
            assertEquals("The viewport has its original screen fraction", if (globalLandscape) 265 else 281, list.layoutInfo.viewportSize.height)
            assertNull("Ordinary row focus cannot start XL scene motion", scene.transition)
            assertTrue("XL-disabled pages mount no XL artwork renderer or its preload jobs", scene.artwork.renderers.isEmpty())
        }
        if (returnUp) {
            press(KeyEvent.KEYCODE_DPAD_UP)
            val positions = mutableListOf<String>()
            val tops = mutableListOf<Float?>()
            repeat(90) { frame ->
                advance(16)
                val info = list.layoutInfo
                val key = catalogRowKey(rows[nextIndex])
                val owner = info.visibleItemsInfo.firstOrNull { it.key == key }
                val gap = scene.headroomValues[key]?.value ?: 0f
                val top = owner?.let { it.offset + info.beforeContentPadding + gap + scene.previewReturnOffsetForIndex(it.index) }
                tops += top
                positions += "${frame * 16}:$top:$gap:${scene.transition?.outgoingMetadataCleared}:${list.isScrollInProgress}"
            }
            println("REAL_HOME returnUp numbered=$numbered positions=${positions.joinToString(",")}")
            assertEquals("$xlIndex-0", focused.last())
            val peak = tops.indices.maxBy { tops[it] ?: 0f }
            val finalTop = checkNotNull(tops.last())
            val firstVisible = (peak until tops.size).first { (tops[it] ?: 1000f) < 540f }
            val rested = (firstVisible until tops.size).first { kotlin.math.abs((tops[it] ?: 1000f) - finalTop) < 1f }
            // Preserve the old visible-travel requirement (two thirds of
            // the dedicated tween), scaled to the intentional faster return.
            val minimumVisibleMs = XL_PREVIEW_RETURN_MS * 2 / 3
            assertTrue("Visible preview travel must not be consumed below the screen: ${(rested - firstVisible) * 16}ms",
                (rested - firstVisible) * 16 >= minimumVisibleMs)
        }
    }
    @Test fun plainCompactExit() = verifyExit(false, false)
    @Test fun numberedCompactExit() = verifyExit(true, false)
    @Test fun plainFullWidthCompactExit() = verifyExit(false, true)
    @Test fun numberedFullWidthCompactExit() = verifyExit(true, true)
    @Test fun plainSummaryFullWidthExit() = verifyExit(false, true, summary = true)
    @Test fun numberedSummaryFullWidthExit() = verifyExit(true, true, summary = true)
    @Test fun plainSummaryLandscapeExit() = verifyExit(false, true, summary = true, landscape = true)
    @Test fun numberedSummaryLandscapeExit() = verifyExit(true, true, summary = true, landscape = true)
    @Test fun plainMiddleSummaryExit() = verifyExit(false, true, summary = true, middle = true)
    @Test fun numberedMiddleSummaryExit() = verifyExit(true, true, summary = true, middle = true)
    @Test fun plainCompactReturnUp() = verifyExit(false, true, returnUp = true)
    @Test fun numberedCompactReturnUp() = verifyExit(true, true, returnUp = true)
    @Test fun plainLandscapeCompactReturnUp() = verifyExit(false, true, returnUp = true, landscape = true)
    @Test fun numberedLandscapeCompactReturnUp() = verifyExit(true, true, returnUp = true, landscape = true)
    @Test fun ordinaryPageWithXlDisabledRetainsItsMetadata() = verifyExit(false, true, allRegular = true)
    @Test fun ordinaryNumberedPageWithXlDisabledRetainsItsMetadata() = verifyExit(true, true, allRegular = true)
    @Test fun ordinaryHalfWidthPageRetainsOriginalGeometry() = verifyExit(false, false, allRegular = true)
    @Test fun numberedHalfWidthPageRetainsOriginalGeometry() = verifyExit(true, false, allRegular = true)
    @Test fun landscapePageRetainsOriginalGeometry() = verifyExit(false, true, allRegular = true, globalLandscape = true)
    @Test fun numberedLandscapePageRetainsOriginalGeometry() = verifyExit(true, true, allRegular = true, globalLandscape = true)

    private fun mountScenario(state: HomeUiState, numbered: Set<String> = emptySet()) {
        compose.runOnUiThread {
            activity.get().setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides models,
                        LocalHomeSceneInspection provides { observed, observedList -> scene = observed; list = observedList }) {
                        Box(Modifier.width(960.dp).height(540.dp).background(Color.Black)) {
                            ModernHomeContent(uiState = state, aggregatePlatformsEnabled = state.aggregateStreamingPlatformsEnabled,
                                showAllCatalogsOnHome = state.showAllCatalogsOnHome, fullWidthIconRowEnabled = state.fullWidthIconRowEnabled,
                                focusState = HomeScreenFocusState(), trailerPreviewUrls = emptyMap(), trailerPreviewAudioUrls = emptyMap(),
                                numberedCatalogKeys = numbered,
                                onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {}, onRequestTrailerPreview = { _, _, _, _ -> },
                                onLoadMoreCatalog = { _, _, _ -> }, onRemoveContinueWatching = { _, _, _, _ -> },
                                onItemFocus = { focused += it.id }, onSaveFocusState = { _, _, _, _, _, _, _ -> })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        advance(960)
    }

    private fun scenarioRows(count: Int, redFirst: Boolean = false): List<CatalogRow> {
        val black = artwork("motion-black", android.graphics.Color.BLACK)
        val red = artwork("motion-red", android.graphics.Color.RED)
        val white = artwork("motion-logo", android.graphics.Color.WHITE)
        return (0 until count).map { index ->
            val image = if (index == 0 && redFirst) red else black
            CatalogRow("motion", "Motion", "https://fixture.invalid", "$index", "Row $index", ContentType.MOVIE,
                items = listOf(MetaPreview("motion-$index", ContentType.MOVIE, name = "Title $index", poster = image,
                    posterShape = PosterShape.POSTER, background = image, logo = white, description = "Synopsis $index",
                    releaseInfo = "2026", imdbRating = null, genres = listOf("Drama"), landscapePoster = image)), hasMore = false)
        }
    }

    private fun verifyContinueWatching(style: ContinueWatchingCardStyle, summary: Boolean, fullWidth: Boolean) {
        val rows = scenarioRows(3)
        val xlKey = catalogRowKey(rows.first())
        val image = artwork("cw-motion-image", android.graphics.Color.BLUE)
        val logo = artwork("cw-motion-logo", android.graphics.Color.WHITE)
        val progress = WatchProgress("cw-motion", "movie", "Continue Watching Fixture", image, image, logo,
            "cw-motion", null, null, null, 20_000, 100_000, 10_000)
        mountScenario(HomeUiState(catalogRows = rows, continueWatchingItems = listOf(ContinueWatchingItem.InProgress(progress)),
            continueWatchingCardStyle = style, continueWatchingEnrichmentReady = true, isLoading = false,
            catalogsReady = true, skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(), xlCatalogKeys = setOf(xlKey),
            xlNoSummaryCatalogKeys = if (summary) emptySet() else setOf(xlKey),
            fullWidthIconRowEnabled = fullWidth, aggregateStreamingPlatformsEnabled = fullWidth,
            showAllCatalogsOnHome = fullWidth, posterLabelsEnabled = false))
        assertEquals("continue_watching", scene.selection?.rowKey)
        assertEquals("CW keeps its ordinary following margin", 0.dp, scene.headroomValues[xlKey])
        val cw = list.layoutInfo.visibleItemsInfo.first { it.key == "continue_watching" }
        val cwHeight = checkNotNull(scene.rowHeights["continue_watching"])
        println("CW_GEOMETRY style=$style summary=$summary height=$cwHeight prefix=${scene.headroomValues[xlKey]} size=${cw.size}")
        assertEquals("Measure the actual CW style, including its footer", cw.size.toFloat(), cwHeight.value, 1f)
        press(KeyEvent.KEYCODE_DPAD_DOWN); advance(960)
        assertEquals(xlKey, scene.selection?.rowKey)
        val previous = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "continue_watching" }
        assertTrue("CW is fully above the screen on XL", previous == null || previous.offset + list.layoutInfo.beforeContentPadding + previous.size <= 0)
        assertTrue("CW metadata is already measured before Up", (scene.metadataHeights["continue_watching"] ?: 0f) > 0f)
        press(KeyEvent.KEYCODE_DPAD_UP)
        val resting = mutableListOf<Float>()
        val samples = mutableListOf<String>()
        repeat(64) { frame ->
            advance(16)
            val meta = compose.onAllNodesWithTag("ordinary-metadata-continue_watching", true).fetchSemanticsNodes().singleOrNull()
            val top = meta?.boundsInRoot?.top
            samples += "${frame * 16}:$top:${list.isScrollInProgress}:${scene.verticalMotion != null}:${scene.headroomValues[xlKey]}"
            if (!list.isScrollInProgress && scene.verticalMotion == null && top != null) resting += top
        }
        println("CW_RETURN style=$style summary=$summary positions=${samples.joinToString(",")}")
        assertEquals("continue_watching", scene.selection?.rowKey)
        assertEquals("No portrait-sized gap returns beneath landscape CW", 0.dp, scene.headroomValues[xlKey])
        assertTrue(resting.size > 10)
        assertEquals("The metadata cannot correct its position after landing", resting.last(), resting.first(), 1f)
    }

    @Test fun firstPortraitAndLaterPortraitExposeLandscapeTitleAtSameHeight() {
        val rows = scenarioRows(5)
        val keys = rows.map(::catalogRowKey)

        mountScenario(HomeUiState(
            catalogRows = rows,
            isLoading = false,
            catalogsReady = true,
            skeletonReady = true,
            layoutPreferencesReady = true,
            enrichmentReadyRowKeys = keys.toSet(),
            landscapeCatalogKeys = setOf(keys[1], keys[3]),
            xlCatalogKeys = setOf(keys[4]),
            modernLandscapePostersEnabled = false,
            fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true,
            posterLabelsEnabled = false
        ))

        fun followingTitleTop(index: Int): Int {
            val info = list.layoutInfo
            val owner = info.visibleItemsInfo.first {
                it.key == keys[index]
            }
            return owner.offset + info.beforeContentPadding +
                owner.size + Math.round(24f * scene.density)
        }

        assertEquals(keys[0], scene.selection?.rowKey)
        assertTrue(
            "First portrait uses the normal 40dp header minimum",
            checkNotNull(scene.headerHeights[keys[0]]) >= 40f * scene.density
        )
        val first = followingTitleTop(0)

        repeat(2) {
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            advance(960)
        }

        assertEquals(keys[2], scene.selection?.rowKey)
        assertEquals(
            "First and subsequent portrait rows expose their next title at the identical pixel",
            first,
            followingTitleTop(2)
        )
    }

    @Test fun landscapeCwAndCompactXlShareAStableGapAndMetadataAnchor() = verifyContinueWatching(ContinueWatchingCardStyle.CARD, false, false)
    @Test fun landscapeCwAndSummaryXlShareAStableGapAndMetadataAnchor() = verifyContinueWatching(ContinueWatchingCardStyle.CARD, true, true)
    @Test fun wideCwAndCompactXlUseTheirMeasuredGeometry() = verifyContinueWatching(ContinueWatchingCardStyle.WIDE, false, true)
    @Test fun portraitCwAndSummaryXlKeepTheirMeasuredGeometry() = verifyContinueWatching(ContinueWatchingCardStyle.POSTER, true, false)

    @Test fun doubleUpToAnXlFirstRowNeverLeavesTheOldMetadataOverItsUpperHalf() {
        val rows = scenarioRows(12, redFirst = true)
        val key = catalogRowKey(rows.first())
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true, skeletonReady = true,
            layoutPreferencesReady = true, enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(),
            xlCatalogKeys = setOf(key), xlNoSummaryCatalogKeys = setOf(key), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = true, posterLabelsEnabled = false))
        repeat(9) { press(KeyEvent.KEYCODE_DPAD_DOWN); advance(800) }
        assertEquals(catalogRowKey(rows[9]), scene.selection?.rowKey)
        press(KeyEvent.KEYCODE_DPAD_UP, 25)
        press(KeyEvent.KEYCODE_DPAD_UP, 25)
        var sawBulk = false
        var checkedUpperCard = false
        repeat(160) { frame ->
            advance(16)
            if (scene.fastReturn != null) sawBulk = true
            val node = compose.onAllNodesWithTag("xl-artwork-$key-0", true).fetchSemanticsNodes().singleOrNull()
            val bounds = node?.boundsInRoot
            if (bounds != null && bounds.top >= 0 && bounds.top < 240 && bounds.width > 100 && bounds.height > 80) {
                val image = bitmap()
                val x = (bounds.left + bounds.width / 2).toInt().coerceIn(0, image.width - 1)
                val y = (bounds.top + 20).toInt().coerceIn(0, image.height - 1)
                val pixel = image.getPixel(x, y)
                val red = android.graphics.Color.red(pixel)
                val green = android.graphics.Color.green(pixel)
                if (red <= 150 || green >= 70) {
                    val file = java.io.File("/workspace/scratch/51fe5365d02b/xl-double-up-failure.png")
                    file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    println("DOUBLE_UP_FRAME frame=$frame bounds=$bounds pixel=$red,$green fast=${scene.fastReturn} selection=${scene.selection} transition=${scene.transition} rows=${list.layoutInfo.visibleItemsInfo.map { it.key to it.offset }} mask=${xlSceneMetadataMask(scene, list.layoutInfo, true, scene.ordinaryTop.value, 1f, 540f)}")
                }
                assertTrue("The upper XL artwork must not be clipped by a stale metadata band: red=$red green=$green frame=$frame", red > 150 && green < 70)
                image.recycle(); checkedUpperCard = true
            }
        }
        assertTrue("Exercise the actual Double-Up shortcut", sawBulk)
        assertTrue("Inspect the top half as XL arrives", checkedUpperCard)
        assertEquals(key, scene.selection?.rowKey)
        assertNull(scene.fastReturn)
        assertNull(scene.transition)
        assertFalse("Double-Up cannot retain the expanded gap from the previous XL exit", scene.expandedXlRows[key] == true)
        val following = list.layoutInfo.visibleItemsInfo.first { it.key == catalogRowKey(rows[1]) }
        val followingTitleTop = following.offset + list.layoutInfo.beforeContentPadding + (scene.headroomValues[following.key]?.value ?: 0f)
        assertTrue("The compact row below must already be visible at landing", followingTitleTop < 540f)
        assertTrue(compose.onAllNodes(hasTestTag("ordinary-metadata-$key"), true).fetchSemanticsNodes().isEmpty())
    }
    private fun verifyCompactLandingAtFractionalDensity(numbered: Boolean) {
        val rows = scenarioRows(3)
        val xlKey = catalogRowKey(rows[0])
        val incomingKey = catalogRowKey(rows[1])
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(), xlCatalogKeys = setOf(xlKey),
            xlNoSummaryCatalogKeys = setOf(xlKey),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, posterLabelsEnabled = false),
            numbered = if (numbered) rows.map(::catalogRowKey).toSet() else emptySet())
        assertEquals(1.5f, scene.density, 0f)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val restingTops = mutableListOf<Float>()
        repeat(100) {
            advance(16)
            val node = compose.onAllNodesWithTag("xl-headroom-$incomingKey", true).fetchSemanticsNodes().singleOrNull()
            if (node != null && scene.selection?.rowKey == incomingKey && !scene.deferredDownwardExit && scene.verticalMotion == null && !list.isScrollInProgress) {
                val top = node.layoutInfo.coordinates.positionInRoot().y + node.layoutInfo.height + scene.headerPx(incomingKey)
                restingTops += top
                assertEquals("The first resting frame already matches the final poster anchor",
                    scene.posterAnchorPx(checkNotNull(scene.selection)).toFloat(), top, 0f)
            }
        }
        assertEquals(incomingKey, scene.selection?.rowKey)
        assertTrue("Follow the real cards through metadata reveal and focus relocation", restingTops.size > 20)
        assertEquals("The incoming row cannot correct by a pixel after landing", restingTops.first(), restingTops.last(), 0f)
        assertEquals(1f, scene.exitMetadataAlpha, 0f)
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-hdpi")
    fun plainCompactLandingHasNoPhysicalPixelCorrection() = verifyCompactLandingAtFractionalDensity(false)

    @Test @Config(qualifiers = "w960dp-h540dp-land-hdpi")
    fun numberedCompactLandingHasNoPhysicalPixelCorrection() = verifyCompactLandingAtFractionalDensity(true)

    private fun verifyRapidVerticalBurst(summary: Boolean) {
        val rows = scenarioRows(5)
        val xlKey = catalogRowKey(rows.first())
        val follower = catalogRowKey(rows[1])
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(),
            xlCatalogKeys = setOf(xlKey),
            xlNoSummaryCatalogKeys = if (summary) emptySet() else setOf(xlKey),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, posterLabelsEnabled = false))
        val firstEventTime = SystemClock.uptimeMillis()
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = firstEventTime)
        advance(48)
        assertTrue("First XL exit must await separation intent, not movement", scene.deferredDownwardExit)
        assertTrue(checkNotNull(scene.verticalMotion).coupledExit)
        assertEquals(0f, scene.gapPx(follower) + scene.fixedFollowerTranslationPx, 1f)
        advance(112)
        assertTrue("Shared motion continues during the gate", scene.deferredDownwardExit)
        assertEquals(0f, scene.gapPx(follower) + scene.fixedFollowerTranslationPx, 1f)
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = firstEventTime + 225)
        println("RAPID_BURST summary=$summary interval=225 active=${scene.continuousVerticalNavigation} inputEpoch=${scene.continuousInputEpoch} selected=${scene.selection?.rowKey}")
        assertTrue("A rapid second Down enters the compact burst", scene.continuousVerticalNavigation)
        assertTrue(scene.continuousGapsCollapsed)
        assertEquals(0, scene.gapPx(follower))
        assertNull(xlSceneMetadataMask(scene, list.layoutInfo, true, scene.ordinaryTop.value, scene.density))
        advance(48)
        if (scene.continuousGapsCollapsed) {
            assertEquals(0, scene.gapPx(follower))
            assertNull(scene.verticalMotion)
        }
        var observedClearance = false
        var observedReveal = false
        val ordinaryTop = scene.ordinaryTop.value * scene.density
        assertTrue("Only an interrupted hidden exit arms portrait slide-away", scene.interruptedHiddenXlExit)
        repeat(144) {
            advance(16)
            val mask = xlSceneMetadataMask(scene, list.layoutInfo, true, ordinaryTop, scene.density)
            if (scene.continuousVerticalNavigation) {
                assertNull("Never sweep an edge mask across the exiting portrait", mask)
                if (scene.continuousLandingOffsetPx(follower) < -1f) observedClearance = true
            }
            if (scene.rapidLandingMetadata) {
                observedReveal = true
                assertTrue("The portrait clears the metadata region before reveal",
                    scene.continuousLandingOffsetPx(follower) < -1f)
                assertEquals("The focused row must not be translated by metadata clearance",
                    0f, scene.continuousLandingOffsetPx(catalogRowKey(rows[2])), 0.01f)
            }
        }
        assertTrue("Actual Home must animate the departing portrait", observedClearance)
        assertTrue("Actual Home must reveal only the final metadata after the portrait clears", observedReveal)
        assertFalse(scene.interruptedHiddenXlExit)
        assertEquals(0f to ordinaryTop, xlSceneMetadataMask(scene, list.layoutInfo, true, ordinaryTop, scene.density))
        assertFalse("The burst must release its metadata suppression after landing", scene.continuousVerticalNavigation)
        val selected = checkNotNull(scene.selection)
        assertEquals("Two Down presses must land two rows lower", catalogRowKey(rows[2]), selected.rowKey)
        assertFalse(selected.isXl)
        assertTrue("The final focused row owns the metadata",
            compose.onAllNodesWithTag("ordinary-metadata-${selected.rowKey}", true).fetchSemanticsNodes().size == 1)
    }

    @Test fun compactRapidVerticalBurstHidesIntermediateMetadata() = verifyRapidVerticalBurst(false)
    @Test fun summaryRapidVerticalBurstHidesIntermediateMetadata() = verifyRapidVerticalBurst(true)

    @Test fun heldDownFromXlKeepsGapsCollapsedUntilFinalBoundaryLanding() {
        val rows = scenarioRows(5)
        val xlKey = catalogRowKey(rows.first())
        val follower = catalogRowKey(rows[1])
        val last = catalogRowKey(rows.last())
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(), xlCatalogKeys = setOf(xlKey, last),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, posterLabelsEnabled = false))
        val downTime = SystemClock.uptimeMillis()
        fun heldEvent(action: Int, repeat: Int, elapsed: Long) {
            compose.runOnUiThread {
                activity.get().dispatchKeyEvent(KeyEvent(downTime, downTime + elapsed, action,
                    KeyEvent.KEYCODE_DPAD_DOWN, repeat))
            }
            compose.waitForIdle()
        }
        heldEvent(KeyEvent.ACTION_DOWN, 0, 0)
        advance(48)
        assertTrue(scene.deferredDownwardExit)
        assertEquals(0f, scene.gapPx(follower) + scene.fixedFollowerTranslationPx, 1f)
        assertTrue(checkNotNull(scene.verticalMotion).coupledExit)
        // At 256ms the new 300ms separation gate must still hold the
        // shared leg. Allow its frame-dispatched timer to resolve before
        // asserting the held session, without sending the first repeat.
        advance(208)
        assertTrue("The held key remains coupled before the 300ms gate", scene.deferredDownwardExit)
        assertEquals(0f, scene.gapPx(follower) + scene.fixedFollowerTranslationPx, 1f)
        advance(112)
        assertTrue("A held key enters continuous navigation after the gate, before any repeat",
            scene.continuousVerticalNavigation)
        assertTrue(scene.continuousGapsCollapsed)
        assertEquals(0, scene.gapPx(follower))
        var landedWhileHeld = false
        var repeatIndex = 0

        // Continue sending physical Down repeats until the measured
        // final destination has completed its landing.
        for (i in 0 until 80) {
            repeatIndex = i + 1
            heldEvent(
                KeyEvent.ACTION_DOWN,
                repeatIndex,
                400L + 64L * i
            )
            advance(64)

            if (!scene.continuousVerticalNavigation) {
                assertEquals(
                    "Held navigation may finish only at the final row",
                    last,
                    scene.selection?.rowKey
                )
                assertFalse(list.isScrollInProgress)
                landedWhileHeld = true
                break
            }

            // Intermediate rows must never reopen their hero gaps.
            // The final destination may restore its gaps as it settles.
            if (scene.selection?.rowKey != last) {
                assertTrue(scene.continuousGapsCollapsed)
                assertEquals(0, scene.gapPx(follower))
            }
        }

        assertTrue(
            "The final row must settle before physical Down release",
            landedWhileHeld
        )

        val offset = list.layoutInfo.visibleItemsInfo
            .first { it.key == last }.offset

        // Additional held repeats must not restart continuous travel,
        // collapse gaps again, or move the already settled last row.
        repeat(8) {
            repeatIndex++
            heldEvent(
                KeyEvent.ACTION_DOWN,
                repeatIndex,
                400L + 64L * (repeatIndex - 1)
            )
            advance(64)

            assertEquals(last, scene.selection?.rowKey)
            assertFalse(scene.continuousVerticalNavigation)
            assertFalse(scene.continuousGapsCollapsed)
            assertFalse(list.isScrollInProgress)
            assertEquals(
                offset,
                list.layoutInfo.visibleItemsInfo
                    .first { it.key == last }.offset
            )
        }

        heldEvent(
            KeyEvent.ACTION_UP,
            0,
            400L + 64L * repeatIndex
        )
        advance(2200)

        assertEquals(last, scene.selection?.rowKey)
        assertFalse(scene.continuousVerticalNavigation)
        assertFalse(list.isScrollInProgress)

        assertEquals(
            "Physical release must not trigger a second landing",
            offset,
            list.layoutInfo.visibleItemsInfo
                .first { it.key == last }.offset
        )

        advance(320)

        assertEquals(
            "The final row cannot bounce after metadata returns",
            offset,
            list.layoutInfo.visibleItemsInfo
                .first { it.key == last }.offset
        )
    }

    @Test fun rapidReversalRetargetsTheSameLogicalRows() {
        val rows = scenarioRows(6)
        val first = catalogRowKey(rows.first())
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(), xlCatalogKeys = setOf(first),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        val start = SystemClock.uptimeMillis()
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start)
        advance(280)
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start + 320)
        assertTrue("320ms is rapid navigation, not a new independent XL transition", scene.continuousVerticalNavigation)
        assertEquals(catalogRowKey(rows[2]), scene.selection?.rowKey)
        advance(96)
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 480)
        assertEquals(catalogRowKey(rows[1]), scene.selection?.rowKey)
        advance(96)
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start + 640)
        assertEquals(catalogRowKey(rows[2]), scene.selection?.rowKey)
        advance(2400)
        assertEquals(catalogRowKey(rows[2]), scene.selection?.rowKey)
        assertFalse(scene.continuousVerticalNavigation)
        assertFalse(list.isScrollInProgress)
    }

    @Test fun redundantRapidUpAtTheFirstXlRowCannotFinishBeforePhysicalAlignment() {
        val rows = scenarioRows(6)
        val first = catalogRowKey(rows.first())
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true,
            enrichmentReadyRowKeys = rows.map(::catalogRowKey).toSet(), xlCatalogKeys = setOf(first),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        advance(800)
        fun firstAnchorDistance(): Float? {
            val selected = scene.selection?.takeIf { it.rowKey == first } ?: return null
            val info = list.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.key == first } ?: return null
            return (item.offset + info.beforeContentPadding + scene.gapPx(first) +
                scene.headerPx(first) - scene.posterAnchorPx(selected)).toFloat()
        }
        assertTrue("Initial XL anchor must be measured", xlLandingAligned(firstAnchorDistance()))
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN); advance(1000) }
        assertEquals(catalogRowKey(rows[2]), scene.selection?.rowKey)
        val start = SystemClock.uptimeMillis()
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start)
        advance(96)
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 120)
        assertEquals(first, scene.selection?.rowKey)
        advance(32)
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 200)
        assertTrue("An extra Up at the logical boundary must not finish travel",
            scene.continuousVerticalNavigation)
        assertEquals(first, scene.selection?.rowKey)
        var completed = false
        repeat(160) {
            advance(16)
            if (!scene.continuousVerticalNavigation) {
                completed = true
                assertTrue("LAND_FINISH cannot precede physical alignment; remaining=${firstAnchorDistance()}",
                    xlLandingAligned(firstAnchorDistance()))
            }
        }
        assertTrue("The first row eventually settles", completed)
        assertFalse(list.isScrollInProgress)
        assertEquals(first, scene.selection?.rowKey)
    }

    @Test fun ordinaryRowsKeepTheStationaryHeroAndMaskUntilSettledInBothDirections() {
        val rows = scenarioRows(6)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys.last()), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(1600)
        assertEquals(keys[1], scene.selection?.rowKey)
        for ((direction, destination) in listOf(KeyEvent.KEYCODE_DPAD_DOWN to keys[2],
            KeyEvent.KEYCODE_DPAD_UP to keys[1])) {
            val oldPreview = checkNotNull(scene.selection).preview
            press(direction)
            assertFalse("Ordinary movement must not start compact XL navigation", scene.continuousVerticalNavigation)
            assertEquals(oldPreview.title, scene.ordinaryVerticalHold?.title)
            var sawMotion = false
            repeat(20) {
                advance(16)
                if (list.isScrollInProgress) sawMotion = true
                assertFalse(scene.continuousVerticalNavigation)
                assertTrue("The stationary mask must stay in place",
                    xlSceneMetadataMask(scene, list.layoutInfo, true, scene.ordinaryTop.value * scene.density,
                        scene.density) != null)
                assertEquals("Old hero stays visible throughout travel", oldPreview.title, scene.ordinaryVerticalHold?.title)
                assertEquals(0f, scene.continuousLandingOffsetPx(keys[1]), 0f)
                assertEquals(0f, scene.continuousLandingOffsetPx(keys[2]), 0f)
            }
            assertTrue("Exercise actual list motion", sawMotion)
            advance(1200)
            assertEquals(destination, scene.selection?.rowKey)
            assertNull(scene.ordinaryVerticalHold)
            assertFalse(list.isScrollInProgress)
        }
    }

    @Test fun interruptedUpFromXlKeepsOrdinaryMetadataThenClearsItOnTheNextXl() {
        val rows = scenarioRows(5)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys[0], keys[3]), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN); advance(1800) }
        assertEquals(keys[3], scene.selection?.rowKey)
        val start = SystemClock.uptimeMillis()
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start)
        advance(160)
        assertEquals(keys[2], scene.selection?.rowKey)
        assertTrue("Exercise the unfinished upward exit", scene.transition?.upwardExit == true)
        val first = checkNotNull(scene.selection).preview
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 180)
        advance(64)
        assertEquals(keys[1], scene.selection?.rowKey)
        assertFalse("Ordinary continuation cannot suppress the hero as an XL burst", scene.continuousVerticalNavigation)
        assertEquals(first.title, scene.ordinaryVerticalHold?.title)
        assertEquals(1f, scene.verticalMetadataAlpha, 0f)
        assertNotNull(xlSceneMetadataMask(scene, list.layoutInfo, true,
            scene.ordinaryTop.value * scene.density, scene.density))
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 280)
        assertEquals(keys[0], scene.selection?.rowKey)
        advance(2200)
        assertFalse(scene.continuousVerticalNavigation)
        assertFalse(list.isScrollInProgress)
        assertNull(scene.ordinaryVerticalHold)
        assertNull(scene.retainedBurstPresentation)
        assertNull("XL must not retain an ordinary poster clip", xlSceneMetadataMask(scene,
            list.layoutInfo, true, scene.ordinaryTop.value * scene.density, scene.density))
        assertTrue("No ordinary metadata node may survive the final XL landing",
            compose.onAllNodes(hasTestTag("ordinary-metadata-${keys[1]}") or
                hasTestTag("ordinary-metadata-${keys[2]}"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun interruptedDownwardMetadataFadeContinuesAcrossOrdinaryRows() {
        val rows = scenarioRows(5)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys[0]), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        var partial = 0f
        for (frame in 0 until 120) {
            advance(16)
            val alpha = scene.exitMetadataAlpha * scene.verticalMetadataGateFor(keys[1])
            if (scene.transition?.downwardExit == true && alpha > 0.05f && alpha < 0.95f) {
                partial = alpha
                break
            }
        }
        assertTrue("Exercise an actual partial downward metadata reveal", partial > 0f)
        assertEquals(keys[1], scene.selection?.rowKey)
        val first = checkNotNull(scene.selection).preview
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0)
        assertEquals(keys[2], scene.selection?.rowKey)
        assertFalse("Visible ordinary metadata must not enter the burst suppression path",
            scene.continuousVerticalNavigation)
        assertEquals(first.title, scene.ordinaryVerticalHold?.title)
        var previousAlpha = scene.ordinaryVerticalHoldAlpha
        assertTrue("The retained block begins with nonzero opacity", previousAlpha > 0f)
        repeat(20) {
            advance(16)
            assertEquals(first.title, scene.ordinaryVerticalHold?.title)
            assertTrue("The interrupted reveal must never fade backwards",
                scene.ordinaryVerticalHoldAlpha >= previousAlpha)
            previousAlpha = scene.ordinaryVerticalHoldAlpha
            assertNotNull(xlSceneMetadataMask(scene, list.layoutInfo, true,
                scene.ordinaryTop.value * scene.density, scene.density))
        }
        advance(1800)
        assertEquals(keys[2], scene.selection?.rowKey)
        assertNull(scene.ordinaryVerticalHold)
        assertFalse(list.isScrollInProgress)
    }

    @Test fun mediumSpeedHiddenExitThenReversalDoesNotExposeAnOrdinaryMaskOverXl() {
        val rows = scenarioRows(5)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys[0]), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        val start = SystemClock.uptimeMillis()
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start)
        advance(320)
        assertEquals(keys[1], scene.selection?.rowKey)
        assertTrue("Interrupt the exit before ordinary metadata appears", scene.hasUnrevealedDownwardExit())
        // The key interval exceeds the nominal burst threshold while the
        // frame clock still owns the first XL exit.
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start + 450)
        assertEquals(keys[2], scene.selection?.rowKey)
        assertTrue(scene.continuousVerticalNavigation)
        val top = scene.ordinaryTop.value * scene.density
        repeat(5) {
            advance(16)
            assertNull("No tentative edge fade over the first ordinary row",
                xlSceneMetadataMask(scene, list.layoutInfo, true, top, scene.density))
        }
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 550)
        advance(80)
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 650)
        assertEquals(keys[0], scene.selection?.rowKey)
        repeat(130) {
            advance(16)
            assertNull("No ordinary mask may survive this XL reversal",
                xlSceneMetadataMask(scene, list.layoutInfo, true, top, scene.density))
            assertFalse(scene.rapidLandingMetadata)
        }
        assertFalse(scene.continuousVerticalNavigation)
        assertFalse(list.isScrollInProgress)
        assertNull(scene.retainedBurstPresentation)
        val owner = list.layoutInfo.visibleItemsInfo.first { it.key == keys[0] }
        val selected = checkNotNull(scene.selection)
        val distance = (owner.offset + list.layoutInfo.beforeContentPadding + scene.gapPx(selected.rowKey) +
            scene.headerPx(selected.rowKey) - scene.posterAnchorPx(selected)).toFloat()
        assertTrue("Returning XL must land at its physical anchor", xlLandingAligned(distance))
    }

    @Test fun repeatedDownAtSettledBottomXlDoesNotRestartOrMoveThePrecedingRow() {
        val rows = scenarioRows(4)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys.last()), fullWidthIconRowEnabled = true,
            aggregateStreamingPlatformsEnabled = true, showAllCatalogsOnHome = true,
            doubleUpPlatformShortcutEnabled = false, posterLabelsEnabled = false))
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN); advance(1800) }
        assertEquals(keys.last(), scene.selection?.rowKey)
        val before = list.layoutInfo.visibleItemsInfo.associate { it.key to (it.offset to it.size) }
        val gaps = scene.headroomValues.toMap()
        val prefix = scene.landscapePreXlCompression.toMap()
        val epoch = scene.continuousInputEpoch
        val start = SystemClock.uptimeMillis()
        repeat(5) { tap ->
            press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start + tap * 110L)
            repeat(6) {
                advance(16)
                assertFalse("Redundant Down cannot start a burst", scene.continuousVerticalNavigation)
                assertFalse(list.isScrollInProgress)
                assertNull(scene.verticalMotion)
                assertEquals(epoch, scene.continuousInputEpoch)
                assertEquals(gaps, scene.headroomValues.toMap())
                assertEquals(prefix, scene.landscapePreXlCompression.toMap())
                assertEquals(before, list.layoutInfo.visibleItemsInfo.associate { it.key to (it.offset to it.size) })
            }
        }
    }

    @Test fun portraitLandscapeXlInterruptedDownUpRetracesTheOrdinaryHero() {
        val rows = scenarioRows(5)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys[2]), landscapeCatalogKeys = setOf(keys[1]),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, doubleUpPlatformShortcutEnabled = false,
            posterLabelsEnabled = false))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(1800)
        assertEquals(keys[1], scene.selection?.rowKey)
        val start = SystemClock.uptimeMillis()
        val epoch = scene.continuousInputEpoch
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start)
        advance(112)
        assertEquals(keys[2], scene.selection?.rowKey)
        assertTrue("Exercise the unfinished XL entry", scene.isInterruptedXlEntryReturn(keys[1]))
        val measuredGap = scene.gapPx(keys[2])
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + 140)
        assertEquals(keys[1], scene.selection?.rowKey)
        assertFalse(scene.continuousVerticalNavigation)
        assertEquals(epoch, scene.continuousInputEpoch)
        val returning = checkNotNull(scene.transition)
        assertTrue(returning.upwardExit)
        assertTrue("The original ordinary hero must be reused", returning.keepMetadataVisible)
        assertEquals(keys[1], returning.returningMetadata?.rowKey)
        val top = scene.ordinaryTop.value * scene.density
        var observedMovingMask = false
        repeat(100) {
            advance(16)
            assertFalse(scene.continuousVerticalNavigation)
            if (scene.transition?.id == returning.id) {
                assertEquals("No ordinary mask sweep or delayed alpha gate",
                    1f, scene.verticalMetadataAlpha, 0f)
                assertEquals("Landscape prefix stays measured during reversal",
                    measuredGap, scene.gapPx(keys[2]))
                val offset = scene.incomingTranslation(list.layoutInfo, top, scene.density)
                if (offset != null && offset < -1f && offset + top > 0f) {
                    observedMovingMask = true
                    assertEquals(offset to (offset + top), xlSceneMetadataMask(scene,
                        list.layoutInfo, true, top, scene.density))
                }
            }
        }
        assertTrue("Exercise the travelling ordinary mask, not a newly growing stationary mask",
            observedMovingMask)
        assertEquals(keys[1], scene.selection?.rowKey)
        assertFalse(list.isScrollInProgress)
        assertEquals(0f to top, xlSceneMetadataMask(scene, list.layoutInfo, true, top, scene.density))
    }

    private fun verifyDirectDownUpBoundaryReturn(interruptMs: Int) {
        val rows = scenarioRows(4)
        val keys = rows.map(::catalogRowKey)
        mountScenario(HomeUiState(catalogRows = rows, isLoading = false, catalogsReady = true,
            skeletonReady = true, layoutPreferencesReady = true, enrichmentReadyRowKeys = keys.toSet(),
            xlCatalogKeys = setOf(keys[0]), landscapeCatalogKeys = setOf(keys[2]),
            fullWidthIconRowEnabled = true, aggregateStreamingPlatformsEnabled = true,
            showAllCatalogsOnHome = true, doubleUpPlatformShortcutEnabled = false,
            posterLabelsEnabled = false))
        val start = SystemClock.uptimeMillis()
        val initialEpoch = scene.continuousInputEpoch
        press(KeyEvent.KEYCODE_DPAD_DOWN, gapMs = 0, eventTime = start)
        advance(interruptMs)
        assertEquals(keys[1], scene.selection?.rowKey)
        assertTrue("Exercise the still-active direct exit", scene.isDirectDownwardExitReturn(keys[0]))
        press(KeyEvent.KEYCODE_DPAD_UP, gapMs = 0, eventTime = start + interruptMs)
        var checkedPair = false
        repeat(110) {
            advance(16)
            assertFalse("A single Down-Up is not a multi-row burst", scene.continuousVerticalNavigation)
            assertEquals(initialEpoch, scene.continuousInputEpoch)
            val info = list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.key == keys[1] }
            val second = info.visibleItemsInfo.firstOrNull { it.key == keys[2] }
            if (first != null && second != null) {
                fun paintTop(item: androidx.compose.foundation.lazy.LazyListItemInfo): Float =
                    item.offset + info.beforeContentPadding + scene.gapPx(item.key.toString()) +
                        scene.fixedFollowerOffsetForIndex(item.index) + scene.previewReturnOffsetForIndex(item.index) +
                        scene.continuousLandingOffsetPx(item.key.toString())
                val bottom = paintTop(first) + first.size - scene.gapPx(keys[1])
                val nextTop = paintTop(second)
                assertTrue("Follower rows cannot overlap on reversal: bottom=$bottom next=$nextTop",
                    nextTop >= bottom - 2f)
                checkedPair = true
            }
        }
        assertEquals(keys[0], scene.selection?.rowKey)
        assertFalse(list.isScrollInProgress)
        assertNull(scene.retainedBurstIdentity)
        assertEquals(0, scene.gapPx(keys[1]))
        assertNull(xlSceneMetadataMask(scene, list.layoutInfo, true,
            scene.ordinaryTop.value * scene.density, scene.density))
    }

    @Test fun directDownUpDuringSeparationDoesNotCollapseOrOverlapFollowers() =
        verifyDirectDownUpBoundaryReturn(528)

    @Test fun directDownUpBeforeMetadataFadeDoesNotCreateCompactMask() =
        verifyDirectDownUpBoundaryReturn(672)

    @Test fun directDownUpEarlySharedMotionRetracesWithoutOverlap() =
        verifyDirectDownUpBoundaryReturn(80)

    @Test fun directDownUpMidSharedMotionRetracesWithoutOverlap() =
        verifyDirectDownUpBoundaryReturn(160)

    @Test fun directDownUpAroundSeparationGateRetracesWithoutOverlap() =
        verifyDirectDownUpBoundaryReturn(320)

    @Test fun directDownUpDuringSharedAndSplitOverlapRetracesWithoutOverlap() =
        verifyDirectDownUpBoundaryReturn(400)

    @Test fun directDownUpLateSplitRetracesWithoutOverlap() =
        verifyDirectDownUpBoundaryReturn(600)

}
