package com.nuvio.tv.ui.screens.home

import androidx.compose.animation.core.VectorConverter
import android.app.Application
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.abs

/** Real LazyColumn/focus motion, production metadata ownership, gap and backdrop clocks. */
@OptIn(ExperimentalFoundationApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModernXlSceneTransitionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var activity: ActivityController<ComponentActivity>
    private lateinit var scene: XlSceneState
    private lateinit var list: LazyListState
    private lateinit var backdrop: XlBackdropPresentation
    private lateinit var ordinaryAnimation: androidx.compose.animation.core.AnimationSpec<Float>
    private val frameReady = mutableStateOf(true)
    private val carouselFocused = mutableStateOf(false)
    private val startsWithXl = mutableStateOf(false)
    private val resolved = mutableStateOf<HeroPreview?>(null)
    private val requesters = List(5) { FocusRequester() }
    private lateinit var rows: List<HeroCarouselRow>

    @After fun cleanup() {
        if (::activity.isInitialized) compose.runOnUiThread { activity.pause().stop().destroy() }
    }

    private fun content(start: Int = 1, summary: Boolean = true, header: Int = 40, fullWidth: Boolean = false, freezeHero: Boolean = false, metadataTop: Int = 24, shortMetadata: Boolean = false, paintFocusedState: Boolean = false, landscapeFollower: Boolean = false, ordinaryPosterHeight: androidx.compose.ui.unit.Dp = 200.dp, landscapeAboveXl: Boolean = false, backdropIdle: (() -> Boolean)? = null,
        changingLandscapeHeight: State<androidx.compose.ui.unit.Dp>? = null) {
        rows = listOf(row("Earlier", 0), row("A", 1, description = if (shortMetadata) "" else "Synopsis A").copy(landscapePosters = landscapeAboveXl), row("XL", 2, true, summary), row("C", 3).copy(landscapePosters = landscapeFollower), row("D", 4))
        scene = XlSceneState(rows[start].sceneSelection(0, start), rows).apply {
            fullWidthIcons = fullWidth
            metadataRestingTop = metadataTop.dp
        }
        list = LazyListState(start)
        resolved.value = scene.selection?.preview
        lateinit var seek: () -> Unit
        compose.runOnUiThread {
            activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                MaterialTheme {
                    backdrop = rememberXlBackdropPresentation(scene, true, resolved.value, carouselFocused.value, startsWithXl.value, verticalScrollIdle = backdropIdle)
                    val visibleBackdrop = if (backdrop.owned) backdrop.preview else scene.transition?.outgoingBackdrop ?: resolved.value
                    val token = backdrop.token
                    SideEffect {
                        scene.recordBackdrop(visibleBackdrop)
                        backdrop.expectFrame(token, visibleBackdrop?.backdrop)
                        if (frameReady.value) backdrop.frameReady(token, visibleBackdrop?.backdrop)
                    }
                    LaunchedEffect(token, backdrop.directExit, backdrop.directEntry, backdrop.continuousReveal, frameReady.value) {
                        if ((backdrop.directExit || backdrop.directEntry || backdrop.continuousReveal) && frameReady.value) {
                            kotlinx.coroutines.delay(backdrop.imageFadeMillis.toLong())
                            backdrop.transitionFinished(token, visibleBackdrop?.backdrop, backdrop.blurred)
                        }
                    }
                    ObserveXlSceneMotion(scene, list)
                    val scope = rememberCoroutineScope()
                    seek = { scope.launch { list.scrollToItem(start, if (rows[start].isXl) 206 else 0) }; Unit }
                    val default = LocalBringIntoViewSpec.current
                    ordinaryAnimation = default.scrollAnimationSpec
                    val spec = rememberHomeVerticalScrollSpec(scene, true, 260.dp,
                        androidx.compose.ui.platform.LocalDensity.current, default) { false }
                    Box(Modifier.width(960.dp).height(540.dp).background(Color.Black).testTag("scene")) {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
                            LazyColumn(
                                state = list,
                                modifier = Modifier.fillMaxSize().xlSceneRowsViewport(scene, list, true, 260.dp),
                                contentPadding = PaddingValues(top = 260.dp, bottom = 540.dp),
                                verticalArrangement = Arrangement.spacedBy(24.dp)
                            ) {
                                itemsIndexed(rows, key = { _, it -> it.key }) { index, row ->
                                    val hasCompressiblePrefixBeforeXl = (1..index).any { candidate ->
                                        rows[candidate].isXl &&
                                            rows[candidate - 1].key != "continue_watching"
                                    }
                                    val hasEarlierXl = (0 until index).any { rows[it].isXl }
                                    Column(Modifier.testTag("row-${row.key}").then(
                                        if (hasCompressiblePrefixBeforeXl || hasEarlierXl) Modifier.graphicsLayer {
                                            translationY = scene.landscapePreXlDrawOffsetPx(index, rows) +
                                                scene.previewReturnOffsetForIndex(index)
                                        } else Modifier
                                    )) {
                                        XlSceneRowHeadroom(scene, row.key, rows.getOrNull(index - 1), row.isXl)
                                        val precedingXlIndex = (index - 1 downTo 0).firstOrNull {
                                            rows[it].isXl
                                        } ?: -1
                                        val fixedOrdinarySuffix = !row.isXl && precedingXlIndex >= 0
                                        Column((if (fixedOrdinarySuffix) Modifier.graphicsLayer {
                                            translationY = xlFixedOrdinarySuffixTranslationPx(
                                                scene.verticalMotion, index, precedingXlIndex,
                                                scene.fixedFollowerTranslationPx
                                            )
                                        } else Modifier).onSizeChanged {
                                            scene.rowHeights[row.key] = it.height.dp
                                            if (row.isXl) {
                                                // The compact mode uses the same visual anchor as summary mode.
                                                scene.summaryRowHeights[row.key] = it.height.dp + if (summary) 0.dp else 80.dp
                                            }
                                        }) {
                                        Text(row.title, Modifier.onSizeChanged { scene.headerHeights[row.key] = it.height.toFloat() }.height(header.dp).padding(start = 52.dp).testTag("heading-${row.key}"))
                                        val paintedFocus = if (paintFocusedState) remember { mutableStateOf(false) } else null
                                        Box(Modifier.padding(start = 52.dp).width(700.dp)
                                            .height(if (row.isXl) 244.dp
                                                else if (row.key == "A" && changingLandscapeHeight != null)
                                                    changingLandscapeHeight.value
                                                else ordinaryPosterHeight)
                                            .background(if (paintedFocus?.value == true) Color.Cyan else if (row.isXl) Color.Magenta else Color.Blue)
                                            .focusRequester(requesters[index])
                                            .onFocusChanged {
                                                paintedFocus?.value = it.isFocused
                                                if (it.isFocused) {
                                                    val selected = checkNotNull(row.sceneSelection(0, index))
                                                    scene.focus(selected, list.layoutInfo, rows = rows)
                                                    if (!freezeHero) resolved.value = selected.preview
                                                }
                                            }.focusable().testTag("poster-${row.key}"))
                                        if (row.isXl) Box(Modifier.padding(start = 52.dp, top = 12.dp).width(430.dp)) {
                                            HeroTitleContent(row.items.first().heroPreview, true,
                                                showTitleLogo = false, showDescription = row.showXlSummary,
                                                useFullSizeDescription = true, descriptionLineLimit = XL_SUMMARY_MAX_LINES)
                                        }
                                        }
                                    }
                                }
                            }
                        }
                        ModernXlAwareHeroTitleBlock(
                            scene, backdrop, true, resolved.value, list, 260f, 1f,
                            true, "home", 0, false, fullWidth, !fullWidth,
                            Modifier.padding(start = 52.dp, top = metadataTop.dp).width(430.dp),
                            adjacentMetadata = if (scene.selection?.isXl == true) listOf(rows[1], rows[3]).map {
                                XlMetadataSnapshot(it.key, it.items.first().heroPreview)
                            } else emptyList()
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { seek() }
        compose.waitForIdle()
        compose.runOnIdle { requesters[start].requestFocus() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun press(code: Int) {
        compose.runOnUiThread {
            ShadowSystemClock.advanceBy(Duration.ofMillis(120))
            val time = SystemClock.uptimeMillis()
            activity.get().dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0))
            activity.get().dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0))
        }
        compose.waitForIdle()
    }
    private fun advance(ms: Int) {
        repeat((ms + 15) / 16) { compose.mainClock.advanceTimeBy(16); compose.waitForIdle() }
    }
    private fun settle() {
        var stableFrames = 0
        repeat(240) {
            advance(16)
            if (scene.transition == null && !list.isScrollInProgress && scene.headroomMoving.values.none { it }) stableFrames++
            else stableFrames = 0
            if (stableFrames >= 4) return
        }
        fail("Scene did not settle: ${scene.transition}, dim=${backdrop.dim.value}, gap=${scene.headroomValues}")
    }
    private fun awaitRows() {
        repeat(240) {
            advance(16)
            if (scene.transition?.rowsSettled == true || scene.transition == null && !list.isScrollInProgress &&
                scene.headroomMoving.values.none { it }) return
        }
        fail("Rows did not settle: ${scene.transition}, gap=${scene.headroomValues}")
    }
    private fun y(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode().layoutInfo.coordinates.positionInRoot().y
    private fun pixel(x: Int, y: Int): Int {
        var result = 0
        compose.runOnUiThread {
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            result = bitmap.getPixel(x, y)
            bitmap.recycle()
        }
        return result
    }
    private fun metadataCount() = compose.onAllNodes(hasTestTag("ordinary-metadata-A") or
        hasTestTag("ordinary-metadata-C") or hasTestTag("ordinary-metadata-XL"), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun measureVerticalMotion(start: Int, key: Int, name: String, summary: Boolean = true,
        landscapeFollower: Boolean = false) {
        content(start = start, summary = summary, landscapeFollower = landscapeFollower)
        press(key)
        val target = checkNotNull(scene.selection).rowKey
        val motion = scene.verticalMotion
        val trackedKey = if (landscapeFollower || !rows[start].isXl) target else rows[start].key
        fun trackedTop(): Float? = list.layoutInfo.let { info ->
            info.visibleItemsInfo.firstOrNull { it.key == trackedKey }?.let {
                val drawTranslation = scene.fixedFollowerOffsetForIndex(it.index) +
                    scene.landscapePreXlDrawOffsetPx(it.index, rows) + scene.previewReturnOffsetForIndex(it.index)
                it.offset + info.beforeContentPadding + (scene.headroomValues[trackedKey]?.value ?: 0f) +
                    (scene.headerHeights[trackedKey] ?: 40f) + drawTranslation
            }
        }
        var tracked = trackedTop()
        var peakStep = 0f
        var peakAt = -1
        val samples = mutableListOf<String>()
        var firstRest = -1
        var firstSpringRest = -1
        var lastY = Float.NaN
        var reversed = 0
        var direction = 0
        repeat(90) { frame ->
            val position = y("poster-$target")
            val current = trackedTop()
            if (current != null && tracked != null) {
                val step = abs(current - tracked!!)
                if (step > peakStep) { peakStep = step; peakAt = frame * 16 }
            }
            tracked = current
            if (!lastY.isNaN() && abs(position - lastY) > 0.5f) {
                val nextDirection = if (position > lastY) 1 else -1
                if (direction != 0 && direction != nextDirection) reversed++
                direction = nextDirection
            }
            lastY = position
            val moving = list.isScrollInProgress || scene.headroomMoving.values.any { it }
            if (!moving && firstRest < 0) firstRest = frame * 16
            if (!list.isScrollInProgress && scene.verticalMotion == null && firstSpringRest < 0) firstSpringRest = frame * 16
            samples += "${frame * 16}:${position.toInt()}:${scene.headroomValues[target]?.value?.toInt() ?: 0}:$moving"
            advance(16)
        }
        println("VERTICAL_MOTION name=$name firstRestMs=$firstRest reversals=$reversed samples=${samples.joinToString(",")}")
        if (motion == null) assertTrue("Ordinary timing stays unchanged", firstRest in 0..336)
        else {
            val reference = abs(motion.scrollPx)
            val template = androidx.compose.animation.core.TargetBasedAnimation(ordinaryAnimation,
                Float.VectorConverter, 0f, reference)
            val referenceSteps = (0..120).map { template.getValueFromNanos(it * 16_000_000L) }
            val peakReference = referenceSteps.zipWithNext().maxOf { (a, b) -> abs(b - a) }
            val referenceSettle = referenceSteps.indexOfFirst { abs(reference - it) < 0.5f } * 16
            val expectedSettle = referenceSettle * XL_SPRING_TIME_SCALE
            println("XL_SPRING name=$name distance=$reference scale=$XL_SPRING_TIME_SCALE peak=$peakStep referencePeak=$peakReference settled=$firstRest springSettled=$firstSpringRest regularSpringStop=$referenceSettle peakAt=$peakAt")
            assertTrue("Only a modest stretch of the ordinary spring", firstSpringRest in (expectedSettle - 16).toInt()..(expectedSettle + 64).toInt())
            assertTrue("XL must not gain a long poster-size timing multiplier", firstSpringRest <= referenceSettle + 80)
            if (start == 3 && key == KeyEvent.KEYCODE_DPAD_UP) {
                // The independent, mask-gated preview must not extend the list spring.
                assertTrue("Title-peek return must settle within its separate 360ms clock", firstRest in firstSpringRest..(firstSpringRest + 408))
            } else {
                assertTrue("No independent geometry tail on this boundary", firstRest <= firstSpringRest + 32)
            }
            assertTrue("The same spring keeps its familiar early movement", peakStep <= peakReference * 1.1f + 2f)
            if (start == 2) assertTrue("Regular spring acceleration must peak early, then decelerate", peakAt in 1 until (firstRest * 0.3f).toInt())
        }
        assertEquals("The incoming row must never reverse direction", 0, reversed)
    }

    @Test fun measureOrdinaryDownMotion() = measureVerticalMotion(0, KeyEvent.KEYCODE_DPAD_DOWN, "ordinaryDown")
    @Test fun measureOrdinaryUpMotion() = measureVerticalMotion(1, KeyEvent.KEYCODE_DPAD_UP, "ordinaryUp")
    @Test fun measureXlDownEntryMotion() = measureVerticalMotion(1, KeyEvent.KEYCODE_DPAD_DOWN, "xlDownEntry")
    @Test fun measureXlUpEntryMotion() = measureVerticalMotion(3, KeyEvent.KEYCODE_DPAD_UP, "xlUpEntry")
    @Test fun measureXlUpExitMotion() = measureVerticalMotion(2, KeyEvent.KEYCODE_DPAD_UP, "xlUpExit")
    @Test fun measureXlDownExitMotion() = measureVerticalMotion(2, KeyEvent.KEYCODE_DPAD_DOWN, "xlDownExit")
    @Test fun measureCompactXlDownExitMotion() = measureVerticalMotion(2, KeyEvent.KEYCODE_DPAD_DOWN, "compactXlDownExit", false)
    @Test fun measureCompactLandscapeDownExitMotion() = measureVerticalMotion(
        2, KeyEvent.KEYCODE_DPAD_DOWN, "compactLandscapeDownExit", false, landscapeFollower = true)

    @Test fun compactIncomingRowDeceleratesOnTheSameSpringWithoutAHardStop() {
        content(start = 2, summary = false)
        val startNext = y("heading-C")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        // Preparing a fixed measured spacer must preserve the row's painted
        // position BEFORE the spring begins. A regression here cannot be
        // dismissed as a difference in the test's coordinate system.
        assertEquals("The focus handoff must not move the incoming row",
            startNext, y("heading-C"), 1.1f)
        // Take the anchor after the one-time spacer measurement. Its later
        // movement is actual list scroll; the fixed gap plus compensating
        // graphics translation must not be counted as extra scroll.
        val ownerAtSpringStart = list.layoutInfo.let { info ->
            info.visibleItemsInfo.first { it.key == "C" }.offset + info.beforeContentPadding
        }
        val steps = mutableListOf<Float>()
        var previous = startNext
        var springFrames = 0
        repeat(30) {
            advance(16)
            val next = y("heading-C")
            val info = list.layoutInfo
            val owner = info.visibleItemsInfo.first { it.key == "C" }.offset + info.beforeContentPadding
            val actualScrollPx = ownerAtSpringStart - owner
            val fraction = (actualScrollPx / motion.scrollPx).coerceIn(0f, 1f)
            val expected = startNext + (260f - startNext) * fraction
            assertEquals("The short incoming leg shares the XL spring progression; " +
                "scroll=$actualScrollPx fraction=$fraction offset=${scene.fixedFollowerTranslationPx}",
                expected, next, 1.1f)
            assertTrue("The incoming row never overshoots its anchor", next >= 260f)
            if (fraction in 0.05f..0.99f) springFrames++
            if (!scene.compactRowRested) assertEquals("Prepared metadata waits for the spring landing", 0f, scene.exitMetadataAlpha, 0f)
            if (previous > next) steps += previous - next
            previous = next
        }
        assertTrue("Observe a gradual short-range spring rather than an early clamp", springFrames >= 8)
        assertTrue("The short row decelerates over multiple visible steps", steps.size >= 8 && steps.last() < steps.max() / 4f)
        assertEquals(260f, y("heading-C"), 0f)
        settle()
        assertEquals("No correction after the spring releases ownership", 260f, y("heading-C"), 0f)
        assertTrue("Metadata fades in after landing", scene.exitMetadataAlpha > 0.99f)
    }

    private fun assertDownwardExitUsesStableMeasurements(summary: Boolean, landscape: Boolean) {
        content(start = 2, summary = summary, landscapeFollower = landscape)
        val before = y("heading-C")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        assertTrue("The outgoing XL should select the fixed-measurement path",
            motion.fixedFollowerMeasurement)
        val finalGap = (motion.toGap.value * scene.density).toInt()
        val measuredSize = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "C" }?.size
        assertEquals("Fix the measured gap before the first moving frame", finalGap, scene.gapPx("C"))
        var movingFrames = 0
        var prior = before
        repeat(30) {
            advance(16)
            if (scene.verticalMotion === motion) {
                assertEquals("Headroom cannot resize during the spring", finalGap, scene.gapPx("C"))
                list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "C" }?.let { owner ->
                    assertEquals("The incoming item must keep its measured height",
                        measuredSize, owner.size)
                }
                movingFrames++
            }
            val yNow = y("heading-C")
            assertTrue("The incoming row cannot jump backwards: $prior -> $yNow", yNow <= prior + 2f)
            prior = yNow
        }
        assertTrue("Exercise multiple moving frames", movingFrames >= 4)
        settle()
        assertEquals(260f, y("heading-C"), 2f)
        assertEquals(0f, scene.fixedFollowerTranslationPx, 0.01f)
    }

    @Test fun compactPortraitExitAvoidsPerFrameSpacerMeasurement() =
        assertDownwardExitUsesStableMeasurements(summary = false, landscape = false)
    @Test fun compactLandscapeExitAvoidsPerFrameSpacerMeasurement() =
        assertDownwardExitUsesStableMeasurements(summary = false, landscape = true)
    @Test fun summaryExitAvoidsPerFrameSpacerMeasurement() =
        assertDownwardExitUsesStableMeasurements(summary = true, landscape = false)
    @Test fun summaryLandscapeExitAvoidsPerFrameSpacerMeasurement() =
        assertDownwardExitUsesStableMeasurements(summary = true, landscape = true)

    private fun verifyFocusPaintPrecedesMotion(start: Int, key: Int) {
        content(start = start, summary = false)
        val firstIndex = list.firstVisibleItemIndex
        val firstOffset = list.firstVisibleItemScrollOffset
        press(key)
        val motion = checkNotNull(scene.verticalMotion)
        assertEquals("Acquiring focus cannot move the rows before their focus frame", firstIndex, list.firstVisibleItemIndex)
        assertEquals(firstOffset, list.firstVisibleItemScrollOffset)
        pixel(700, 400) // A cached viewport draw can precede focus composition.
        advance(16) // Commit the focused composition before accepting its draw.
        assertEquals("The rows remain stationary through focus composition", firstIndex, list.firstVisibleItemIndex)
        assertEquals(firstOffset, list.firstVisibleItemScrollOffset)
        pixel(700, 400)
        assertEquals("The rows acknowledge the committed focused frame", motion.id, scene.lastFocusPaintedId)
        var moved = false
        repeat(8) {
            advance(16)
            if (firstIndex != list.firstVisibleItemIndex || firstOffset != list.firstVisibleItemScrollOffset) moved = true
        }
        assertTrue("The focus draw releases the spring", moved)
        settle()
    }

    @Test fun compactCachedPreviewCannotReleaseMotionBeforeItsFocusCompositionCommits() {
        content(start = 2, summary = false, paintFocusedState = true)
        val sampleY = (y("poster-C") + 4f).toInt()
        assertTrue("The incoming ordinary preview is already on screen", sampleY in 0..539)
        var cachedPixel = 0
        lateinit var signal: kotlinx.coroutines.CompletableDeferred<Unit>
        val launcher = scene.verticalLauncher
        compose.runOnUiThread {
            // Hold the spring while reproducing a cached preview draw in the
            // same input event, before the recomposer commits focused styling.
            scene.verticalLauncher = { active -> signal = scene.requestFocusPaint(active.id) }
            requesters[3].requestFocus()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            val image = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(image))
            cachedPixel = image.getPixel(700, sampleY)
            image.recycle()
        }
        assertEquals("This is still the cached unfocused preview", android.graphics.Color.BLUE, cachedPixel)
        assertFalse("A cached compact preview cannot acknowledge the new focused frame", signal.isCompleted)
        advance(16)
        assertEquals("The new focus style has now composed and drawn", android.graphics.Color.CYAN, pixel(700, sampleY))
        assertTrue("Only the committed focus draw releases the spring", signal.isCompleted)
        compose.runOnUiThread { scene.cancelVerticalMotion(); scene.verticalLauncher = launcher }
    }

    @Test fun xlExitDrawsTheNewFocusBeforeStartingItsSpring() = verifyFocusPaintPrecedesMotion(2, KeyEvent.KEYCODE_DPAD_DOWN)
    @Test fun xlEntryDrawsTheNewFocusBeforeStartingItsSpring() = verifyFocusPaintPrecedesMotion(3, KeyEvent.KEYCODE_DPAD_UP)

    @Test fun upwardCompactPreviewKeepsItsTravelUntilTheMetadataMaskClears() {
        content(start = 3, summary = false)
        frameReady.value = false
        val originalGap = checkNotNull(scene.headroomValues["C"])
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(64)
        assertEquals("Do not consume the preview return behind its outgoing metadata mask", originalGap, scene.headroomValues["C"])
        assertFalse(checkNotNull(scene.transition).outgoingMetadataCleared)
        var began = false
        repeat(60) {
            advance(16)
            if (scene.previewReturn != null) assertEquals("Preview return must keep measured headroom fixed", originalGap, scene.headroomValues["C"])
            if (!began && scene.previewReturnPaintOffsetPx < -0.5f) {
                began = true
                assertTrue(checkNotNull(scene.transition).outgoingMetadataCleared)
                assertTrue("The return starts before XL finishes its slide", list.isScrollInProgress)
            }
        }
        assertTrue("Exercise a visible return after the travelling mask clears", began)
        frameReady.value = true
        settle()
        assertEquals(0.dp, scene.headroomValues["C"])
        assertEquals(0f, scene.previewReturnPaintOffsetPx, 0f)
        assertEquals(0, metadataCount())
    }

    private fun verifyDownwardMetadataWaitsForXlClearance(summary: Boolean) {
        content(start = 2, summary = summary)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        var sawXl = false
        var sawFade = false
        repeat(40) {
            advance(16)
            val bottom = scene.outgoingXlBottom(list.layoutInfo) ?: 0f
            if (bottom > 0f) {
                sawXl = true
                assertEquals("Metadata must stay invisible while any XL row remains: bottom=$bottom", 0f, scene.exitMetadataAlpha, 0f)
            } else if (scene.exitMetadataAlpha > 0f && scene.exitMetadataAlpha < 1f) sawFade = true
        }
        assertTrue(sawXl)
        assertTrue("Metadata fades after XL has cleared", sawFade)
        settle()
        assertEquals(1f, scene.exitMetadataAlpha, 0f)
    }

    @Test fun compactMetadataWaitsUntilXlIsCompletelyOffScreen() = verifyDownwardMetadataWaitsForXlClearance(false)
    @Test fun compactMetadataRetainsItsOriginal220msFadeAfterCompleteClearance() {
        content(start = 2, summary = false)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        var firstFade = -1
        var fullAlpha = -1
        var landed = -1
        var cleared = -1
        var previousAlpha = 0f
        var intermediate = 0
        repeat(90) { frame ->
            advance(16)
            val time = (frame + 1) * 16
            val alpha = scene.exitMetadataAlpha
            if (scene.compactRowRested && landed < 0) landed = time
            if ((scene.outgoingXlBottom(list.layoutInfo) ?: 0f) <= 0f && cleared < 0) cleared = time
            if (alpha > 0f && firstFade < 0) {
                firstFade = time
                assertTrue(scene.compactRowRested)
                assertTrue((scene.outgoingXlBottom(list.layoutInfo) ?: 0f) <= 0f)
            }
            if (alpha in 0.001f..0.999f) intermediate++
            if (alpha >= 1f && fullAlpha < 0) fullAlpha = time
            assertTrue("The prepared block must retain a gradual fade, not jump to full alpha", alpha - previousAlpha < 0.2f)
            previousAlpha = alpha
        }
        assertTrue("Keep metadata hidden until both landing and complete XL clearance", firstFade >= maxOf(landed, cleared))
        assertTrue("Do not add a new fade debounce after clearance", firstFade - maxOf(landed, cleared) in 0..48)
        println("COMPACT_FADE landed=$landed cleared=$cleared first=$firstFade opaque=$fullAlpha partialFrames=$intermediate")
        assertTrue("Retain the 220ms fade with normal frame quantization", fullAlpha - firstFade in 176..256)
        assertTrue("The native clock observes the fade over several frames", intermediate >= 10)
        settle()
    }

    @Test fun summaryMetadataWaitsUntilXlIsCompletelyOffScreen() =
        verifyDownwardMetadataWaitsForXlClearance(true)

    @Test fun aRapidSecondDownKeepsXlClearanceAndTheOrdinaryMetadataDebounce() = verifyRapidSecondDown(false)

    @Test fun summaryRapidSecondDownKeepsXlClearanceAndTheOrdinaryMetadataDebounce() = verifyRapidSecondDown(true)

    private fun verifyRapidSecondDown(summary: Boolean) {
        content(start = 2, summary = summary, freezeHero = true)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(32)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("D", scene.selection?.rowKey)
        assertEquals("C", scene.stationaryMetadata?.rowKey)
        repeat(24) {
            advance(16)
            if ((scene.outgoingXlBottom(list.layoutInfo) ?: 0f) > 0f) {
                assertEquals("A second key cannot reveal metadata over XL", 0f, scene.exitMetadataAlpha, 0f)
            }
            compose.onNodeWithTag("ordinary-metadata-D", useUnmergedTree = true).assertDoesNotExist()
        }
        settle()
        compose.onNodeWithTag("ordinary-metadata-C", useUnmergedTree = true).assertExists()
        compose.runOnIdle { resolved.value = rows[4].items.first().heroPreview }
        advance(64)
        compose.onNodeWithTag("ordinary-metadata-D", useUnmergedTree = true).assertExists()
    }

    private fun visibleGapAboveXl(): Float {
        val rowBottom = y("heading-A") + checkNotNull(scene.rowHeights["A"]).value
        return y("heading-XL") - rowBottom
    }

    @Test fun landscapeAboveXlContractsPaintedGapWithoutResizingMeasuredClearance() {
        content(start = 2, landscapeAboveXl = true, ordinaryPosterHeight = 120.dp)
        val measuredGap = scene.gapPx("XL")
        assertTrue("The XL prefix must retain real clearance", measuredGap > 0)
        press(KeyEvent.KEYCODE_DPAD_UP)
        val motion = checkNotNull(scene.verticalMotion)
        assertEquals("XL", checkNotNull(motion.landscapePrefix).xlKey)
        val fixedOwnerSize = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "XL" }?.size
        var observed = 0
        repeat(35) {
            advance(16)
            if (scene.verticalMotion === motion) {
                assertEquals("Do not remeasure the XL prefix during the scroll", measuredGap, scene.gapPx("XL"))
                list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "XL" }?.let { item ->
                    assertEquals(fixedOwnerSize, item.size)
                }
                observed++
            }
        }
        assertTrue(observed >= 4)
        settle()
        assertEquals("The landscape row should have ordinary 24dp spacing", 24f, visibleGapAboveXl(), 2f)
        assertEquals(1f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)

        // The spring reverses the draw-only compression, restoring XL's
        // original clearance without manipulating the spacer on each frame.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        assertEquals(0f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)
        assertEquals(54f, y("heading-XL"), 2f)
        assertEquals(measuredGap, scene.gapPx("XL"))
    }

    @Test fun landscapeCollapseDuringEntryDoesNotOverscrollXl() {
        val height = mutableStateOf(160.dp)
        content(start = 1, landscapeAboveXl = true,
            ordinaryPosterHeight = 120.dp,
            changingLandscapeHeight = height)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertNotNull(scene.verticalMotion)
        advance(48)
        compose.runOnIdle { height.value = 140.dp }
        advance(48)
        compose.runOnIdle { height.value = 120.dp }
        settle()
        assertEquals("XL", scene.selection?.rowKey)
        assertEquals("Landing must account for the collapsing card",
            54f, y("heading-XL"), 2f)
    }

    @Test fun restoredLandscapeAboveXlStartsWithOrdinarySpacing() {
        content(start = 1, landscapeAboveXl = true, ordinaryPosterHeight = 120.dp)
        assertEquals(1f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)
        assertEquals("Already focused landscape row has the ordinary visual gap",
            24f, visibleGapAboveXl(), 2f)
        val fixed = scene.gapPx("XL")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        assertEquals("Entry must expand the same prefix, not change the scroll spring",
            1f, checkNotNull(motion.landscapePrefix).from, 0.001f)
        settle()
        assertEquals(54f, y("heading-XL"), 2f)
        assertEquals(0f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)
        assertEquals("The measured XL prefix never changes", fixed, scene.gapPx("XL"))
    }

    @Test fun landscapePrefixReturnsFromAnInterruptedScrollWithoutRestartingItsGap() {
        content(start = 2, landscapeAboveXl = true, ordinaryPosterHeight = 120.dp)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(80)
        val partial = scene.landscapePreXlCompression["XL"] ?: 0f
        assertTrue("Compression must be partway through the spring", partial in 0.01f..0.99f)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(16)
        val returning = scene.landscapePreXlCompression["XL"] ?: 0f
        assertTrue("Reverse direction must not restart from fully expanded", returning > 0.01f)
        settle()
        assertEquals(0f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)
        assertEquals(54f, y("heading-XL"), 2f)
    }

    @Test fun portraitAboveXlShowsOnlyItsTitleAtTheSamePositionAsAnyNextRow() {
        // Use the normal-height portrait row, not the shorter landscape test
        // fixture. The next-row preview is its heading at the normal 24dp
        // LazyColumn row gap; the poster and XL artwork stay offscreen.
        content(start = 1, landscapeAboveXl = false, ordinaryPosterHeight = 200.dp)
        val precedingHeading = y("heading-A")
        val precedingHeight = checkNotNull(scene.rowHeights["A"]).value
        val ordinaryNextRowTitleTop = precedingHeading + precedingHeight + 24f
        val measuredHeadroom = scene.gapPx("XL")
        val visibleRows = list.layoutInfo.visibleItemsInfo.joinToString {
            "${it.key}@${it.offset}+${it.size}"
        }
        assertEquals("Portrait focus must use the ordinary next-row gap, not XL clearance",
            0, measuredHeadroom)

        val headingNodes = compose.onAllNodes(
            hasTestTag("heading-XL"), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(
            "The XL next-row heading must be laid out: " +
                "portraitTop=$precedingHeading portraitHeight=$precedingHeight " +
                "expected=$ordinaryNextRowTitleTop rows=$visibleRows",
            headingNodes.isNotEmpty()
        )
        val heading = headingNodes.first().boundsInRoot
        assertEquals(
            "XL title must start where an ordinary next-row title starts",
            ordinaryNextRowTitleTop, heading.top, 1.1f
        )
        assertTrue("Only the next-row heading should reach the viewport edge",
            heading.top < 540f && heading.bottom >= 540f)

        // At the right side of the fixture, XL posters are solid magenta,
        // while the title belongs at the left. Pixel visibility matters more
        // than semantics bounds for a lazy item clipped by its viewport.
        assertTrue("XL's poster must not paint over the bottom title-only strip",
            pixel(700, 536) != android.graphics.Color.MAGENTA)
    }

    @Test fun portraitAboveXlUsesCompactMeasuredGapAfterTheSpring() {
        content(start = 2, landscapeAboveXl = false, ordinaryPosterHeight = 120.dp)
        val xlClearance = scene.gapPx("XL")
        assertTrue(xlClearance > 0)
        press(KeyEvent.KEYCODE_DPAD_UP)
        val active = checkNotNull(scene.verticalMotion)
        assertEquals(true, active.landscapePrefix?.portraitPrefix)
        var samples = 0
        repeat(28) {
            advance(16)
            if (scene.verticalMotion === active) {
                assertEquals("Keep XL clearance measured during the spring",
                    xlClearance, scene.gapPx("XL"))
                samples++
            }
        }
        assertTrue("Must observe the old, stable measured gap in flight", samples >= 4)
        settle()
        assertEquals("Release the measured prefix only after landing", 0, scene.gapPx("XL"))
        assertEquals("Peek has normal 24dp row spacing", 24f, visibleGapAboveXl(), 2f)
        assertEquals(1f, scene.landscapePreXlCompression["XL"] ?: -1f, 0.001f)
    }

    @Test fun portraitPeekHandsOffToFullXlClearanceWithoutAnySpringRelayout() {
        content(start = 1, landscapeAboveXl = false, ordinaryPosterHeight = 200.dp)
        assertEquals(0, scene.gapPx("XL"))
        val headingBefore = y("heading-XL")
        assertTrue("The heading must start visible before focus moves", headingBefore in 0f..539f)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val active = checkNotNull(scene.verticalMotion)
        assertTrue("The prefix is measured once before the first spring frame",
            active.fixedPrefixMeasurement)
        assertEquals("The one-time change must have happened before motion", 31, scene.gapPx("XL"))
        assertEquals("The focus handoff cannot visibly shift the incoming XL heading",
            headingBefore, y("heading-XL"), 1.1f)
        var samples = 0
        repeat(30) {
            advance(16)
            if (scene.verticalMotion === active) {
                assertEquals("No per-frame XL prefix measurement", 31, scene.gapPx("XL"))
                samples++
            }
        }
        assertTrue(samples >= 4)
        settle()
        assertEquals(54f, y("heading-XL"), 2f)
        assertEquals(31, scene.gapPx("XL"))

        press(KeyEvent.KEYCODE_DPAD_UP)
        settle()
        assertEquals(0, scene.gapPx("XL"))
        assertEquals(24f, visibleGapAboveXl(), 2f)
        assertTrue(y("heading-XL") < 540f)
    }

    @Test fun portraitPrefixReversesWithoutCollapsingTheMeasuredSpacerMidFlight() {
        content(start = 1, landscapeAboveXl = false, ordinaryPosterHeight = 200.dp)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(80)
        val partial = scene.landscapePreXlCompression["XL"] ?: 0f
        assertTrue("Entry must be partway into XL", partial in 0.01f..0.99f)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(16)
        assertEquals("A reversal retains physical clearance until the new scroll finishes",
            31, scene.gapPx("XL"))
        settle()
        assertEquals(0, scene.gapPx("XL"))
        assertEquals(24f, visibleGapAboveXl(), 2f)
    }

    @Test fun measuredHeadingHasNoCorrectionJumpAtTheEndOfAnXlExit() {
        content(start = 2, header = 46)
        press(KeyEvent.KEYCODE_DPAD_UP)
        awaitRows()
        val landing = y("ordinary-metadata-A")
        settle()
        assertEquals("The travelling block must land at its exact resting position", landing, y("ordinary-metadata-A"), 0.6f)
        assertEquals(24f, landing, 0.6f)
    }

    @Test fun xlExitRetainsTheOldBackdropUntilRowsSettle() {
        content(start = 2)
        val old = backdrop.token
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(112)
        assertEquals(old, backdrop.token)
        assertTrue(backdrop.blurred)
        assertFalse(checkNotNull(scene.transition).rowsSettled)
        awaitRows()
        settle()
        assertEquals("Backdrop A", backdrop.preview?.backdrop)
        assertFalse(backdrop.blurred)
    }

    @Test fun theXlExitBackdropHasAVisibleFadeAndFinishesBeforeTheOldFourHundredMillisecondReveal() {
        content(start = 2)
        press(KeyEvent.KEYCODE_DPAD_UP)
        awaitRows()
        // Measure the reveal from settlement, not from the key event.
        var previous = XL_BACKDROP_DIM_ALPHA
        var firstMovingFrame = -1
        var middleFrames = 0
        var finishedFrame = -1
        for (frame in 1..40) {
            advance(16)
            val dim = backdrop.dim.value
            assertTrue("Exit cannot insert a black beat: frame=$frame dim=$dim",
                dim in 0f..(XL_BACKDROP_DIM_ALPHA + 0.001f))
            assertTrue("Exit tint must decrease monotonically: frame=$frame previous=$previous dim=$dim",
                dim <= previous + 0.001f)
            if (dim < XL_BACKDROP_DIM_ALPHA - 0.0001f && firstMovingFrame < 0)
                firstMovingFrame = frame
            if (dim > 0.001f && dim < XL_BACKDROP_DIM_ALPHA - 0.001f) middleFrames++
            if (firstMovingFrame >= 0 && dim <= 0.001f) {
                finishedFrame = frame
                break
            }
            previous = dim
        }
        assertEquals(XL_VERTICAL_MIXED_BACKDROP_FADE_MS, backdrop.imageFadeMillis)
        assertTrue("Prepared backdrop must start revealing within 192ms: first=$firstMovingFrame",
            firstMovingFrame in 1..12)
        assertTrue("Exit must show a sustained fade, not a snap: middle=$middleFrames", middleFrames >= 8)
        assertTrue("The 220ms dissolve must finish in 170-272ms after motion begins: first=$firstMovingFrame end=$finishedFrame",
            finishedFrame >= 0 && (finishedFrame - firstMovingFrame) * 16 in 170..272)
        settle()
        assertEquals(0f, backdrop.dim.value, 0.001f)
    }

    @Test fun xlUsesTheBlurVariantAndExitingRestoresTheSharpVariantBeforeReveal() {
        content(start = 2)
        assertTrue(backdrop.blurred)
        press(KeyEvent.KEYCODE_DPAD_UP)
        awaitRows()
        advance(48)
        assertEquals("Backdrop A", backdrop.preview?.backdrop)
        assertFalse("Ordinary backdrop must be sharp while it is fading in", backdrop.blurred)
        settle()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        assertTrue(backdrop.blurred)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
    }

    @Test fun horizontalXlBackgroundChangesOnTheLandscapeCommitWithoutAnIdleDebounce() {
        content(start = 2)
        val initial = checkNotNull(scene.selection)
        val next = initial.copy(itemKey = "next", preview = initial.preview.copy(backdrop = "Next background"))
        compose.runOnIdle {
            scene.artwork.renderers["XL"] = true
            scene.artwork.frame = XlArtworkFrame("XL", initial.itemKey, initial.preview.backdrop)
            scene.focus(next, list.layoutInfo)
        }
        advance(112)
        assertEquals("Keep the old blur until its landscape partner is prepared", initial.preview, backdrop.preview)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        compose.runOnIdle { scene.artwork.frame = XlArtworkFrame("XL", next.itemKey, next.preview.backdrop) }
        advance(32)
        assertEquals("Commit on the next frame, without the ordinary-row debounce", next.preview, backdrop.preview)
        assertEquals("A horizontal handoff must not insert a black beat", XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertTrue(backdrop.blurred)
    }

    @Test fun incomingMetadataIsOpaqueWhileTheOutgoingBlurIsHeldForItsUnreadyBackdrop() {
        content(start = 2)
        frameReady.value = false
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(272)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        val bounds = compose.onNodeWithText("Synopsis A", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.bottom > 0f && bounds.top < 540f)
        var brightest = 0
        compose.runOnUiThread {
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            for (py in bounds.top.toInt().coerceAtLeast(0) until bounds.bottom.toInt().coerceAtMost(bitmap.height))
                for (px in bounds.left.toInt().coerceAtLeast(0) until bounds.right.toInt().coerceAtMost(bitmap.width))
                    brightest = maxOf(brightest, android.graphics.Color.red(bitmap.getPixel(px, py)))
            bitmap.recycle()
        }
        assertEquals("Metadata must arrive at its normal text brightness", 255.0, brightest.toDouble(), 3.0)
        frameReady.value = true
        settle()
    }

    @Test fun aSecondUpResumesAStationaryOrdinaryHero() {
        content(start = 2, freezeHero = true)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(80)
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Earlier", scene.selection?.rowKey)
        assertNull(scene.transition)
        advance(32)
        val top = y("ordinary-metadata-A")
        compose.onNodeWithTag("ordinary-metadata-Earlier", useUnmergedTree = true).assertDoesNotExist()
        advance(112)
        assertEquals(top, y("ordinary-metadata-A"), 0.1f)
        compose.runOnIdle { resolved.value = scene.selection?.preview }
        advance(32)
        assertEquals(top, y("ordinary-metadata-Earlier"), 0.1f)
        advance(700)
        assertFalse(backdrop.owned)
        assertNull(scene.stationaryMetadata)
        settle()
    }

    @Test fun ordinaryNavigationAfterACompletedXlExitStillWaitsForItsResolvedHero() {
        content(start = 2, freezeHero = true)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        val top = y("ordinary-metadata-C")
        assertEquals("C", scene.stationaryMetadata?.rowKey)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(96)
        assertEquals("D", scene.selection?.rowKey)
        assertNull(scene.transition)
        assertEquals(top, y("ordinary-metadata-C"), 0.1f)
        compose.onNodeWithTag("ordinary-metadata-D", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { resolved.value = rows[3].items.first().heroPreview }
        advance(32)
        assertEquals("An older resolved result must not release a newer pending row", "C", scene.stationaryMetadata?.rowKey)
        compose.runOnIdle { resolved.value = scene.selection?.preview }
        advance(32)
        assertEquals(top, y("ordinary-metadata-D"), 0.1f)
        assertNull(scene.stationaryMetadata)
        settle()
    }

    private fun verifyDoubleUpXlBackdropReveal(summary: Boolean) {
        content(start = 3, summary = summary)
        val destination = checkNotNull(rows[2].sceneSelection(0, 2))
        compose.runOnIdle {
            scene.beginFastReturn(destination, list.layoutInfo, rows)
            scene.finishFastReturn(destination, rows)
            // Production's Double-Up finally block calls this immediately,
            // before the destination backdrop's LaunchedEffect can run.
            scene.cancelFastReturn()
            assertEquals("Finish must retain the destination reveal event until composition",
                destination.rowKey, scene.pendingFastReturnXlBackdropKey)
            startsWithXl.value = true
            carouselFocused.value = true
            resolved.value = destination.preview
        }
        // Diagnose the first composition/animation frames. On a paused
        // Compose test clock, a LaunchedEffect can begin on the second frame.
        // A zero fade *after* four frames means the arrival path was missed,
        // not merely that the first frame had not yet dispatched.
        repeat(4) { frame ->
            advance(16)
            println("XL_DOUBLEUP_DIAG summary=$summary frame=$frame pending=${scene.pendingFastReturnXlBackdropKey} " +
                "selected=${scene.selection?.rowKey} blurred=${backdrop.blurred} owned=${backdrop.owned} " +
                "token=${backdrop.token} directEntry=${backdrop.directEntry} duration=${backdrop.imageFadeMillis} " +
                "dim=${backdrop.dim.value} gradient=${backdrop.gradientAlpha.value}")
        }
        assertEquals("Double-Up requires a real image crossfade; pending=${scene.pendingFastReturnXlBackdropKey} blurred=${backdrop.blurred} token=${backdrop.token}",
            XL_MIXED_BACKDROP_FADE_MS, backdrop.imageFadeMillis)
        assertTrue("XL arrival is an animated entry, not an initial render", backdrop.directEntry)
        assertEquals(destination.preview, backdrop.preview)
        assertTrue("The XL dimmer must not snap to full dark in its first frame",
            backdrop.dim.value < XL_BACKDROP_DIM_ALPHA - 0.01f)
        assertTrue("The ordinary backdrop gradient must fade, not disappear instantly",
            backdrop.gradientAlpha.value > 0.01f)

        advance(96)
        assertTrue("Dimmer should be moving toward XL in parallel with the image",
            backdrop.dim.value in 0.001f..(XL_BACKDROP_DIM_ALPHA - 0.001f))
        assertTrue("Ordinary gradient should be dissolving", backdrop.gradientAlpha.value in 0.001f..0.999f)
        advance(256)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.002f)
        assertEquals(0f, backdrop.gradientAlpha.value, 0.002f)
        assertFalse(backdrop.directEntry)
        assertFalse("The arrival is a one-shot event",
            scene.consumeFastReturnXlBackdropReveal(destination.rowKey))
    }

    @Test fun doubleUpPlatformFocusDoesNotRestartTheSameXlReveal() {
        content(start = 3, summary = true)
        val destination = checkNotNull(rows[2].sceneSelection(0, 2))
        compose.runOnIdle {
            startsWithXl.value = true
            scene.beginFastReturn(destination, list.layoutInfo, rows)
            scene.finishFastReturn(destination, rows)
            scene.cancelFastReturn()
            resolved.value = destination.preview
        }
        advance(64)
        val committedToken = backdrop.token
        assertTrue(backdrop.directEntry)
        val dimBeforeHandoff = backdrop.dim.value
        assertTrue(dimBeforeHandoff < XL_BACKDROP_DIM_ALPHA - 0.01f)
        compose.runOnIdle { carouselFocused.value = true }
        advance(16)
        assertEquals("Same target must retain its token when platform focus arrives", committedToken, backdrop.token)
        assertTrue("Platform handoff cannot end the active dissolve", backdrop.directEntry)
        assertTrue("Dimmer may advance but must not snap", backdrop.dim.value < XL_BACKDROP_DIM_ALPHA - 0.01f)
        advance(400)
        assertEquals(committedToken, backdrop.token)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertFalse(backdrop.directEntry)
    }

    @Test fun doubleUpIntoSummaryXlCrossfadesBackdrop() =
        verifyDoubleUpXlBackdropReveal(summary = true)

    @Test fun doubleUpIntoCompactXlCrossfadesBackdrop() =
        verifyDoubleUpXlBackdropReveal(summary = false)

    @Test fun initialXlBackdropRemainsImmediatelyInitializedWithoutDoubleUp() {
        content(start = 2, summary = true)
        assertEquals("A true initial XL render must not add an artificial transition",
            0, backdrop.imageFadeMillis)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertEquals(0f, backdrop.gradientAlpha.value, 0.001f)
    }

    @Test fun upwardXlEntryCrossfadesAfterRowsSettleWithoutBlack() {
        content(start = 3)
        val old = backdrop.token
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(32)
        assertEquals(old, backdrop.token)
        awaitRows()
        advance(32)
        assertEquals("XL", backdrop.preview?.title)
        assertTrue(backdrop.blurred)
        assertTrue(backdrop.directEntry)
        assertTrue(backdrop.revealing)
        assertTrue(checkNotNull(scene.transition).rowsSettled)
        var sawGradientFade = false
        repeat(16) {
            assertTrue("Upward entry must never dim through black", backdrop.dim.value in 0f..XL_BACKDROP_DIM_ALPHA + 0.001f)
            if (backdrop.gradientAlpha.value > 0f && backdrop.gradientAlpha.value < 1f) sawGradientFade = true
            advance(16)
        }
        settle()
        assertEquals("Ordinary shading is now included inside the dissolving image", 0f, backdrop.gradientAlpha.value, 0.001f)
    }

    @Test fun upwardXlEntryKeepsTheOldFrameUntilTheLandscapeAndBlurAreReady() {
        content(start = 3)
        compose.runOnIdle { scene.artwork.renderers["XL"] = true }
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(80)
        assertEquals("C", backdrop.preview?.title)
        assertFalse(backdrop.blurred)
        assertEquals(0f, backdrop.dim.value, 0.001f)
        assertEquals(1f, backdrop.gradientAlpha.value, 0.001f)
        compose.runOnIdle {
            val target = checkNotNull(scene.selection)
            scene.artwork.frame = XlArtworkFrame(target.rowKey, target.itemKey, target.preview.backdrop)
        }
        awaitRows()
        advance(32)
        assertEquals("XL", backdrop.preview?.title)
        assertTrue(backdrop.directEntry)
        assertTrue(checkNotNull(scene.transition).rowsSettled)
        assertTrue(backdrop.dim.value <= XL_BACKDROP_DIM_ALPHA)
        settle()
    }

    @Test fun fullWidthXlBalancesItsSummaryAndClearsThePreviousRow() {
        content(start = 2, fullWidth = true, metadataTop = 96)
        settle()
        val xlTop = y("heading-XL")
        val xlBodyHeight = checkNotNull(scene.rowHeights["XL"]).value
        assertEquals(xlTop - HOME_PLATFORM_SELECTOR_BOTTOM_DP, 540f - xlTop - xlBodyHeight, 2f)
        val previous = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "A" }
        assertTrue(previous == null || previous.offset + list.layoutInfo.beforeContentPadding + previous.size <= 0)
        // Both XL variants show a collapsed follower before focus.
        assertEquals("Summary XL must not reserve an ordinary hero gap at rest", 0, scene.gapPx("C"))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(112)
        val edge = checkNotNull(scene.outgoingXlBottom(list.layoutInfo))
        val mask = xlSceneMetadataMask(scene, list.layoutInfo, true, 260f, 1f)
        assertTrue("The mask must preserve the outgoing summary", mask == null || mask.first >= edge)
        settle()
        val outgoing = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "XL" }
        assertTrue(outgoing == null || outgoing.offset + list.layoutInfo.beforeContentPadding + outgoing.size <= 0)
    }

    @Test fun anXlFirstPlatformPageStaysDarkOnThePlatformIcons() {
        startsWithXl.value = true
        carouselFocused.value = true
        content(start = 2)
        settle()
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        carouselFocused.value = false
        advance(64)
        assertEquals("Down must not cause a second darkening", XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        settle()
        carouselFocused.value = true
        startsWithXl.value = false
        advance(160)
        assertTrue("Ordinary-first pages return to the visible backdrop", backdrop.dim.value < 0.9f)
        settle()
    }

    @Test fun enteringXlKeepsThePaintedOutgoingBlockAndSlidesItWithTheRow() {
        content()
        val oldTop = y("ordinary-metadata-A")
        val destinationTop = y("heading-XL")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Synopsis A", substring = true).assertExists()
        compose.onNodeWithText("Synopsis Earlier", substring = true).assertDoesNotExist()
        advance(32)
        assertEquals(y("heading-XL") - destinationTop, y("ordinary-metadata-A") - oldTop, 2f)
        settle()
        assertTrue(scene.selection?.isXl == true)
        assertEquals(0, metadataCount())
        compose.onNodeWithText("Synopsis A", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Synopsis XL", substring = true).assertExists()
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
    }

    @Test fun upwardExitBringsOrdinaryMetadataAndItsPostersDownTogether() {
        content(start = 2)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(32)
        val header = y("heading-A")
        val meta = y("ordinary-metadata-A")
        advance(80)
        assertEquals(y("heading-A") - header, y("ordinary-metadata-A") - meta, 2f)
        settle()
        assertEquals("A", scene.selection?.rowKey)
        assertEquals(1, metadataCount())
        assertEquals(260f, y("heading-A"), 2f)
    }

    @Test fun compactExitRetainsTheColorFieldWhileTheRegularBackdropIsCold() {
        content(start = 2, summary = false)
        frameReady.value = false
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        awaitRows()
        assertEquals("C", scene.selection?.rowKey)
        assertEquals(260f, y("heading-C"), 2f)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertTrue(backdrop.revealing)
        val outgoing = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "XL" }
        assertTrue("XL must be entirely above the screen", outgoing == null || outgoing.offset + list.layoutInfo.beforeContentPadding + outgoing.size <= 0)
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, list.layoutInfo, true, 260f, 1f))
        frameReady.value = true
        advance(112)
        assertTrue(backdrop.revealing)
        assertTrue(backdrop.dim.value in 0.01f..0.99f)
        settle()
        assertEquals(0f, backdrop.dim.value, 0.001f)
        assertEquals(1, metadataCount())
        assertEquals(0f to 260f, xlSceneMetadataMask(scene, list.layoutInfo, true, 260f, 1f))
    }

    @Test fun returnToCompactXlKeepsOutgoingMetadataUntilItHasMovedOffScreen() {
        content(start = 2, summary = false)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        settle()
        press(KeyEvent.KEYCODE_DPAD_UP)
        // The preceding XL row was correctly virtualized while off screen.
        advance(32)
        val oldTop = y("ordinary-metadata-C")
        val outgoingRowTop = y("heading-C")
        advance(80)
        assertEquals(y("heading-C") - outgoingRowTop, y("ordinary-metadata-C") - oldTop, 2f)
        settle()
        assertEquals("XL", scene.selection?.rowKey)
        assertEquals(0, metadataCount())
        assertEquals(0.dp, scene.headroomValues["C"])
    }

    @Test fun downwardXlEntryStartsAfterMotionWithoutADarkStage() {
        content()
        frameReady.value = false
        val old = backdrop.token
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(32)
        assertEquals(old, backdrop.token)
        awaitRows()
        advance(32)
        assertEquals("Backdrop XL", backdrop.preview?.backdrop)
        assertTrue(backdrop.revealing)
        assertTrue(backdrop.directEntry)
        assertEquals(XL_VERTICAL_MIXED_BACKDROP_FADE_MS, backdrop.imageFadeMillis)
        assertTrue(checkNotNull(scene.transition).rowsSettled)
        repeat(16) {
            assertTrue("Downward entry must never fade through black", backdrop.dim.value <= XL_BACKDROP_DIM_ALPHA + 0.001f)
            advance(16)
        }
        frameReady.value = true
        settle()
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
    }

    @Test fun downwardXlEntryKeepsTheOldBackdropWhileItsArtworkPairIsCold() {
        content()
        compose.runOnIdle { scene.artwork.renderers["XL"] = true }
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(80)
        assertEquals("A", backdrop.preview?.title)
        assertEquals(0f, backdrop.dim.value, 0.001f)
        compose.runOnIdle {
            val target = checkNotNull(scene.selection)
            scene.artwork.frame = XlArtworkFrame(target.rowKey, target.itemKey, target.preview.backdrop)
        }
        awaitRows()
        advance(32)
        assertEquals("XL", backdrop.preview?.title)
        assertTrue(backdrop.revealing)
        assertTrue(backdrop.dim.value <= XL_BACKDROP_DIM_ALPHA)
        settle()
    }

    @Test fun restoredXlFocusAlreadyHasItsBackdropWithoutReplayingAnEntryFade() {
        content(start = 2, freezeHero = true)
        assertEquals("XL", backdrop.preview?.title)
        assertTrue(backdrop.blurred)
        assertEquals(0, backdrop.imageFadeMillis)
        repeat(16) {
            assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
            assertEquals(0f, backdrop.gradientAlpha.value, 0.001f)
            advance(16)
        }
        assertNull(scene.transition)
    }

    @Test fun summaryExitOpensCollapsedHeadroomAndRevealsOnlyAfterLanding() {
        content(start = 2, summary = true)
        assertEquals(0, scene.gapPx("C"))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        assertTrue(motion.fixedFollowerMeasurement)
        assertEquals(0.dp, motion.fromGap)
        assertTrue(motion.toGap > 0.dp)
        assertEquals(0f, scene.exitMetadataAlpha, 0f)
        settle()
        assertEquals(260f, y("heading-C"), 2f)
        assertEquals(1f, scene.exitMetadataAlpha, 0f)
        assertEquals(1, metadataCount())
    }

    @Test fun ordinaryMetadataRemainsStationaryWithXlElsewhereInTheList() {
        content()
        val top = y("ordinary-metadata-A")
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(96)
        assertNull(scene.transition)
        assertEquals(top, y("ordinary-metadata-Earlier"), 0.1f)
        settle()
    }

    private fun verifyCompactReversal(exitMillis: Int) {
        content(start = 2, summary = false)
        frameReady.value = false
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(exitMillis)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(80)
        val move = checkNotNull(scene.transition)
        assertEquals("The reverse press must return to XL", "XL", scene.selection?.rowKey)
        if (move.outgoingMetadata != null) assertTrue(move.initialMetadataAlpha > 0f)
        val posterTop = y("poster-XL")
        val top = (posterTop + 3f).coerceAtLeast(0f).toInt()
        val bottom = (posterTop + 241f).coerceAtMost(540f).toInt()
        assertTrue("The reverse scroll must start promptly: top=$posterTop, motion=${scene.verticalMotion}, scrolling=${list.isScrollInProgress}, gap=${scene.headroomValues}", bottom > top)
        compose.runOnUiThread {
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            var altered = 0
            for (py in top until bottom) for (px in 60 until 440)
                if (bitmap.getPixel(px, py) != android.graphics.Color.MAGENTA) altered++
            bitmap.recycle()
            assertEquals("A reversed hero must not flash its clipped logo over XL", 0, altered)
        }
        frameReady.value = true
        settle()
        assertEquals("XL", scene.selection?.rowKey)
        assertEquals(0, metadataCount())
    }

    /**
     * Regression: while a compact XL is scrolling DOWN into a portrait row,
     * a quick UP must not materialize that row's virtual headroom, snap its
     * LazyColumn position, and then independently tween it back into place.
     */
    private fun verifyCompactPortraitReverseContinuity(exitMillis: Int, summary: Boolean = false) {
        content(start = 2, summary = summary, ordinaryPosterHeight = 200.dp)
        val originalCompactHeading = y("heading-C")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(exitMillis)
        val exiting = checkNotNull(scene.verticalMotion)
        assertTrue("The compact exit must use fixed follower geometry", exiting.fixedFollowerMeasurement)
        val fixedGap = scene.gapPx("C")
        val visualOffset = scene.fixedFollowerTranslationPx
        assertTrue("Reversal must happen while the painted follower is still moving: $visualOffset",
            visualOffset < -1f)
        val initialRowTop = compose.onAllNodesWithTag("heading-C", useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()?.layoutInfo?.coordinates?.positionInRoot()?.y

        press(KeyEvent.KEYCODE_DPAD_UP)
        val returning = checkNotNull(scene.verticalMotion)
        assertTrue("Return must inherit the existing fixed follower measurement",
            returning.fixedReturnFollowerMeasurement)
        assertEquals("Compact return must aim directly at zero resting gap",
            0.dp, checkNotNull(returning.secondaryGap).to)
        assertEquals("The compact follower's real height must not change at reversal",
            fixedGap, scene.gapPx("C"))
        assertEquals("Preserve the exact painted follower offset at handoff",
            visualOffset, scene.fixedFollowerTranslationPx, 1f)
        assertNull("Do not launch a competing preview gap tween on this reversal", scene.previewReturn)

        initialRowTop?.let { initial ->
            val after = compose.onAllNodesWithTag("heading-C", useUnmergedTree = true)
                .fetchSemanticsNodes().firstOrNull()?.layoutInfo?.coordinates?.positionInRoot()?.y
            if (after != null) assertTrue(
                "The portrait follower snapped as focus reversed: $initial -> $after",
                kotlin.math.abs(after - initial) < 8f)
        }

        var previousVisibleY: Float? = null
        var visibleFrames = 0
        var retainedGapFrames = 0
        repeat(28) {
            advance(16)
            if (scene.verticalMotion === returning) {
                assertEquals("Reversed follower must stay at constant measured height",
                    fixedGap, scene.gapPx("C"))
                retainedGapFrames++
            }
            val y = compose.onAllNodesWithTag("heading-C", useUnmergedTree = true)
                .fetchSemanticsNodes().firstOrNull()?.layoutInfo?.coordinates?.positionInRoot()?.y
            // A LazyColumn may keep the heading composed well below the
            // 540px viewport. The spring can settle by a few pixels there
            // (e.g. 782 -> 776) without any visible backwards movement.
            // Check monotonicity only while the heading is actually painted.
            if (y != null && y in 0f..539f) {
                previousVisibleY?.let { prior ->
                    assertTrue("VISIBLE reversed portrait row moved backwards: $prior -> $y at frame $it",
                        y >= prior - 2f)
                }
                previousVisibleY = y
                visibleFrames++
            } else {
                previousVisibleY = null
            }
        }
        assertTrue("The reverse spring must retain fixed follower geometry over multiple frames",
            retainedGapFrames >= 2)
        assertTrue("Inspect at least two on-screen frames of the returning portrait row",
            visibleFrames >= 2)
        println("COMPACT_REVERSE_CONTINUITY exitMs=$exitMillis visibleFrames=$visibleFrames fixedFrames=$retainedGapFrames")
        settle()
        assertEquals("XL", scene.selection?.rowKey)
        assertEquals(54f, y("heading-XL"), 2f)
        assertEquals("The compact row must finish with its normal 0dp resting gap",
            0, scene.gapPx("C"))
        assertEquals("The portrait heading must return to its ORIGINAL position, not overshoot and snap back",
            originalCompactHeading, y("heading-C"), 2f)
        assertEquals(0f, scene.fixedFollowerTranslationPx, 0.01f)
    }

    @Test fun compactPortraitQuickUpAfter80msKeepsFollowerContinuous() =
        verifyCompactPortraitReverseContinuity(80)

    @Test fun compactPortraitQuickUpAfter160msKeepsFollowerContinuous() =
        verifyCompactPortraitReverseContinuity(160)

    @Test fun summaryPortraitQuickUpAfter80msKeepsFollowerContinuous() =
        verifyCompactPortraitReverseContinuity(80, summary = true)

    @Test fun summaryPortraitQuickUpAfter160msKeepsFollowerContinuous() =
        verifyCompactPortraitReverseContinuity(160, summary = true)

    @Test fun reversingACompactExitCannotRevealTheHiddenPartOfItsPreparedHero() = verifyCompactReversal(80)

    @Test fun reversingACompactExitCanRecoverAnXlPosterThatAlreadyLeftTheViewport() = verifyCompactReversal(160)

    @Test fun clearingShortMetadataEarlyCannotUncoverAnOlderPosterBehindItsReservedSpace() {
        content(shortMetadata = true, fullWidth = true)
        assertTrue("Fixture needs a short hero", scene.metadataHeightPx < 140f)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        var checked = false
        repeat(12) {
            advance(16)
            if (!checked && scene.transition?.outgoingMetadataCleared == true) {
                val bottom = y("poster-Earlier") + 200f
                assertTrue("Fixture must still have a hidden older poster on screen", bottom > 4f)
                val sampleY = (bottom / 2).toInt()
                assertEquals("Clearing metadata must preserve the remaining poster exclusion", android.graphics.Color.BLACK, pixel(700, sampleY))
                checked = true
            }
        }
        assertTrue(checked)
        settle()
    }

    @Test fun restoredOrdinaryFocusBelowCompactXlCanReturnUpAsOneScene() {
        content(start = 3, summary = false)
        assertEquals(true, scene.expandedXlRows["XL"])
        assertEquals(260f, y("heading-C"), 2f)
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(32)
        val meta = y("ordinary-metadata-C")
        val outgoingRowTop = y("heading-C")
        advance(80)
        assertEquals(y("heading-C") - outgoingRowTop, y("ordinary-metadata-C") - meta, 2f)
        settle()
        assertEquals("XL", scene.selection?.rowKey)
        assertEquals(0, metadataCount())
    }

    @Test fun enteringXlDoesNotUncoverTheHiddenRowBehindTheOutgoingHero() {
        content()
        compose.onNodeWithTag("poster-Earlier").assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(32)
        val mask = checkNotNull(xlSceneMetadataMask(scene, list.layoutInfo, true, 260f, 1f))
        val sampleY = ((mask.first.coerceAtLeast(0f) + mask.second.coerceAtMost(540f)) / 2).toInt()
        assertEquals("Old posters must stay hidden behind the travelling hero space",
            android.graphics.Color.BLACK, pixel(700, sampleY))
        settle()
        val previous = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "A" }
        assertTrue(previous == null || previous.offset + list.layoutInfo.beforeContentPadding + previous.size <= 0)
    }

    @Test fun compactLandscapeExitUsesIncrementalScrollAndLandsOnTheRegularRow() {
        content(start = 2, summary = false, landscapeFollower = true)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("All downward XL exits use fixed-geometry incremental scrolling",
            checkNotNull(scene.verticalMotion).fixedFollowerMeasurement)
        var previous = y("heading-C")
        repeat(8) {
            advance(16)
            val current = y("heading-C")
            assertTrue("Incoming landscape row must not jump backward: $previous -> $current",
                current <= previous + 2f)
            previous = current
        }
        settle()
        assertEquals("C", scene.selection?.rowKey)
        assertEquals("The fixed landing position must be preserved", 260f, y("heading-C"), 2f)
    }

    @Test fun compactLandscapeExitKeepsMeasuredHeadroomFixedWhilePaintingTheSameLanding() {
        content(start = 2, summary = false, landscapeFollower = true)
        val before = y("heading-C")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        assertTrue(motion.fixedFollowerMeasurement)
        val fixedGap = (motion.toGap.value * scene.density).toInt()
        var movingFrames = 0
        var lastTop = before
        repeat(35) {
            advance(16)
            if (scene.verticalMotion != null && scene.fixedFollowerTranslationPx < -1f) {
                movingFrames++
                assertEquals("Headroom must not remeasure each spring frame", fixedGap, scene.gapPx("C"))
            }
            val top = y("heading-C")
            assertTrue("The incoming row must never jump backwards: $lastTop -> $top",
                top <= lastTop + 2f)
            lastTop = top
        }
        assertTrue("Exercise several frames with paint-only motion", movingFrames >= 4)
        settle()
        assertEquals("Lands at the original regular-row anchor", 260f, y("heading-C"), 2f)
        assertEquals(0f, scene.fixedFollowerTranslationPx, 0.01f)
    }

    @Test fun compactLandscapeExitPreservesSpacingBetweenAllOrdinaryRows() {
        // Make the regular cards short so row D becomes visible during the
        // transition, rather than only after row C has reached its final top.
        content(start = 2, summary = false, landscapeFollower = true, ordinaryPosterHeight = 80.dp)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val motion = checkNotNull(scene.verticalMotion)
        assertTrue(motion.fixedFollowerMeasurement)
        var observedDuringSpring = 0
        repeat(35) {
            advance(16)
            val cVisible = compose.onAllNodesWithTag("heading-C", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            val dVisible = compose.onAllNodesWithTag("heading-D", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            if (cVisible && dVisible && scene.verticalMotion === motion &&
                scene.fixedFollowerTranslationPx < -1f) {
                // 40dp heading + 80dp poster + 24dp normal LazyColumn gap.
                assertEquals("The lower ordinary row must travel with its preceding ordinary row", 144f, y("heading-D") - y("heading-C"), 2f)
                observedDuringSpring++
            }
        }
        assertTrue("Observe both ordinary rows together before landing", observedDuringSpring >= 1)
        settle()
        assertEquals(144f, y("heading-D") - y("heading-C"), 2f)
        assertEquals(260f, y("heading-C"), 2f)
    }

    @Test fun compactPortraitExitUsesTheSharedFixedGeometryScroll() {
        content(start = 2, summary = false)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(checkNotNull(scene.verticalMotion).fixedFollowerMeasurement)
        settle()
        assertEquals(260f, y("heading-C"), 2f)
    }

    @Test fun compactExitPosterCanPassThroughTheFormerLogoAreaWithoutClipping() {
        content(start = 2, summary = false)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(64)
        val mask = xlSceneMetadataMask(scene, list.layoutInfo, true, 260f, 1f)
        val outgoingBottom = checkNotNull(scene.outgoingXlBottom(list.layoutInfo))
        assertTrue(mask == null || mask.first >= outgoingBottom)
        val posterTop = y("poster-XL")
        val top = posterTop.coerceAtLeast(0f)
        val bottom = (posterTop + 244f).coerceAtMost(250f)
        assertTrue("The outgoing XL image crosses the ordinary hero region", bottom > top)
        assertEquals(android.graphics.Color.MAGENTA, pixel(700, ((top + bottom) / 2).toInt()))
        settle()
    }

    @Test fun compactExitKeepsDepartingPosterIntactBeforeBackdropReveal() {
        content(start = 2, summary = false)
        val old = backdrop.token
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(64)
        assertEquals(old, backdrop.token)
        assertFalse(checkNotNull(scene.transition).rowsSettled)
        val posterTop = y("poster-XL")
        val top = (posterTop + 3f).coerceAtLeast(0f).toInt()
        val bottom = (posterTop + 241f).coerceAtMost(250f).toInt()
        assertTrue(bottom > top)
        compose.runOnUiThread {
            val view = activity.get().findViewById<android.view.View>(android.R.id.content)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            var altered = 0
            for (py in top until bottom) for (px in 60 until 440)
                if (bitmap.getPixel(px, py) != android.graphics.Color.MAGENTA) altered++
            bitmap.recycle()
            assertEquals("The whole departing poster must stay intact during early reveal", 0, altered)
        }
        settle()
    }

    @Test fun skippingAcrossXlCannotReplaceTheStillVisibleOutgoingBlock() {
        content(summary = false)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        advance(32)
        val oldTop = y("ordinary-metadata-A")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Synopsis A", substring = true).assertExists()
        assertEquals("A", scene.transition?.outgoingMetadata?.rowKey)
        assertEquals(oldTop, y("ordinary-metadata-A"), 2f)
        settle()
        assertEquals("C", scene.selection?.rowKey)
        assertEquals(1, metadataCount())
        compose.onNodeWithText("Synopsis A", substring = true).assertDoesNotExist()
    }

    companion object {
        private fun row(name: String, index: Int, xl: Boolean = false, summary: Boolean = true, description: String = "Synopsis $name"): HeroCarouselRow {
            val preview = HeroPreview(name, null, description, "Movie", yearText = "2026", genres = emptyList(),
                poster = null, backdrop = "Backdrop $name", imageUrl = null)
            return HeroCarouselRow(name, name, index, listOf(ModernCarouselItem(name, name, null, null, preview,
                ModernPayload.Catalog(name, name, "movie", "", name, null, "movie"))), isXl = xl, showXlSummary = summary)
        }
    }

    private fun verifyNoExitStall(summary: Boolean) {
        content(start = 2, summary = summary)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        fun paintedBottom(): Int {
            var bottom = -1
            compose.runOnUiThread {
                val view = activity.get().findViewById<android.view.View>(android.R.id.content)
                val image = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(image))
                for (y in 0 until image.height) if (image.getPixel(700, y) == android.graphics.Color.MAGENTA) bottom = y
                image.recycle()
            }
            return bottom
        }
        var previous = checkNotNull(scene.outgoingXlBottom(list.layoutInfo))
        var painted = paintedBottom()
        var paintStarted = false
        var paintedFrames = 0
        var started = false
        var checked = 0
        repeat(30) {
            advance(16)
            val edge = scene.outgoingXlBottom(list.layoutInfo) ?: 0f
            val nextPainted = paintedBottom()
            if (nextPainted < painted) paintStarted = true
            if (paintStarted && nextPainted > 40) {
                assertTrue("The actual painted XL image cannot pause at focus handoff: edge=$nextPainted previous=$painted", nextPainted < painted)
                paintedFrames++
            }
            painted = nextPainted
            if (previous - edge > 0f) started = true
            if (started && edge > 40f) {
                assertTrue("After motion begins it cannot pause for focus: edge=$edge previous=$previous", edge < previous)
                checked++
            }
            previous = edge
        }
        assertTrue("Exercise multiple moving frames before XL clears", checked >= 3)
        assertTrue("Exercise the actual painted landscape edge", paintedFrames >= 3)
        settle()
    }
    @Test fun compactExitHasNoFocusHandoffStallAfterMovementBegins() = verifyNoExitStall(false)
    @Test fun summaryExitHasNoFocusHandoffStallAfterMovementBegins() = verifyNoExitStall(true)
    @Test fun continuousLandingOnXlCrossfadesOnlyTheFinalPreparedBackdrop() {
        content(start = 1)
        frameReady.value = false
        val oldToken = backdrop.token
        compose.runOnUiThread {
            scene.beginContinuousNavigation()
            scene.focus(checkNotNull(rows[2].sceneSelection(0, 2)), list.layoutInfo, rows = rows)
        }
        advance(96)
        assertEquals("A", backdrop.preview?.title)
        assertFalse(backdrop.blurred)
        assertEquals(oldToken, backdrop.token)
        assertEquals(0, metadataCount())
        compose.runOnUiThread {
            scene.prepareContinuousLanding(rows)
            scene.finishContinuousNavigation()
        }
        advance(96)
        assertTrue(backdrop.blurred)
        assertEquals(XL_VERTICAL_MIXED_BACKDROP_FADE_MS, backdrop.imageFadeMillis)
        assertEquals("XL", backdrop.preview?.title)
        assertEquals(0f, backdrop.dim.value, 0.001f)
        frameReady.value = true
        advance(112)
        assertTrue("The blurred landing animates instead of snapping", backdrop.dim.value in 0.001f..(XL_BACKDROP_DIM_ALPHA - 0.001f))
        advance(400)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertEquals(0, metadataCount())
    }

    @Test fun heldXlLandingWaitsForCompactGeometryToBeRestored() {
        content(start = 1)
        frameReady.value = false
        val destination = checkNotNull(rows[2].sceneSelection(0, 2))
        val oldToken = backdrop.token
        compose.runOnUiThread {
            scene.startHeldVerticalScroll()
            scene.focus(destination, list.layoutInfo, rows = rows)
        }
        advance(96)
        assertEquals(oldToken, backdrop.token)
        assertTrue(scene.backdropPresentationFrozen)
        compose.runOnUiThread {
            scene.noteVerticalRelease()
        }
        advance(96)
        assertTrue(scene.navigationPresentationFrozen)
        assertTrue(scene.continuousGapsCollapsed)
        assertTrue(scene.backdropPresentationFrozen)
        assertEquals(oldToken, backdrop.token)
        compose.runOnUiThread {
            scene.prepareContinuousLanding(rows)
            scene.finishContinuousNavigation()
        }
        advance(96)
        assertEquals(oldToken + 1, backdrop.token)
        assertTrue(backdrop.blurred)
        frameReady.value = true
        advance(400)
        assertEquals("Landing completion must not create another backdrop token", oldToken + 1, backdrop.token)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        assertFalse(backdrop.continuousReveal)
    }

    @Test fun doubleUpRetainsBlurredBackdropUntilTheFinalDestinationIsCommitted() {
        content(start = 2)
        val original = backdrop.preview
        val token = backdrop.token
        val destination = checkNotNull(rows[0].sceneSelection(0, 0))
        val intermediate = checkNotNull(rows[1].sceneSelection(0, 1))
        compose.runOnIdle {
            scene.armDoubleUpBackdrop()
            scene.focus(intermediate, list.layoutInfo, rows = rows)
            resolved.value = intermediate.preview
        }
        advance(64)
        assertTrue(scene.backdropPresentationFrozen)
        assertEquals("The first tap must not request the intermediate ordinary backdrop", token, backdrop.token)
        assertEquals(original, backdrop.preview)
        compose.runOnIdle { scene.beginFastReturn(destination, list.layoutInfo, rows) }
        advance(64)
        assertTrue(scene.backdropPresentationFrozen)
        compose.runOnIdle { resolved.value = destination.preview }
        advance(320)
        assertEquals("No intermediate sharp backdrop may be committed during travel", token, backdrop.token)
        assertEquals(original, backdrop.preview)
        assertTrue(backdrop.blurred)
        compose.runOnIdle { scene.finishFastReturn(destination, rows) }
        advance(96)
        assertFalse(scene.backdropPresentationFrozen)
        assertFalse(backdrop.blurred)
        assertEquals(token + 1, backdrop.token)
        assertEquals(XL_VERTICAL_MIXED_BACKDROP_FADE_MS, backdrop.imageFadeMillis)
        advance(400)
        assertEquals(0f, backdrop.dim.value, 0.001f)
    }

    @Test fun mixedEntryTintContinuesThroughSelectionFreezeWithoutASecondToken() {
        content(start = 1)
        frameReady.value = false
        val oldToken = backdrop.token
        val destination = checkNotNull(rows[2].sceneSelection(0, 2))
        compose.runOnUiThread {
            scene.beginContinuousNavigation()
            scene.focus(destination, list.layoutInfo, rows = rows)
            scene.prepareContinuousLanding(rows)
            scene.finishContinuousNavigation()
        }
        advance(96)
        assertEquals(oldToken + 1, backdrop.token)
        frameReady.value = true
        advance(112)
        val partial = backdrop.dim.value
        assertTrue("Exercise a partially visible tint", partial in 0.001f..(XL_BACKDROP_DIM_ALPHA - 0.001f))
        var epoch = 0
        compose.runOnIdle { epoch = scene.armDoubleUpBackdrop() }
        advance(80)
        assertTrue("Selection freeze cannot pause an already committed tint", backdrop.dim.value > partial)
        assertEquals(oldToken + 1, backdrop.token)
        advance(300)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
        compose.runOnIdle { scene.releaseDoubleUpBackdrop(epoch) }
        advance(320)
        assertEquals("Unfreezing the same image must not commit a second token", oldToken + 1, backdrop.token)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
    }

    @Test fun rapidLandingPastUnshownXlUsesTheOrdinaryBackdropDuration() {
        content(start = 1)
        val oldToken = backdrop.token
        val original = backdrop.preview
        val xl = checkNotNull(rows[2].sceneSelection(0, 2))
        val destination = checkNotNull(rows[3].sceneSelection(0, 3))
        compose.runOnIdle {
            scene.beginContinuousNavigation()
            scene.focus(xl, list.layoutInfo, rows = rows)
        }
        advance(96)
        assertEquals(oldToken, backdrop.token)
        assertEquals(original, backdrop.preview)
        assertFalse(backdrop.blurred)
        compose.runOnIdle {
            scene.focus(destination, list.layoutInfo, rows = rows)
            scene.prepareContinuousLanding(rows)
            scene.finishContinuousNavigation()
        }
        advance(96)
        assertEquals(oldToken + 1, backdrop.token)
        assertEquals(destination.preview, backdrop.preview)
        assertFalse(backdrop.blurred)
        assertFalse(backdrop.directExit)
        assertTrue(backdrop.continuousReveal)
        assertEquals(400, backdrop.imageFadeMillis)
        // The ordinary resolver may still hold the previous preview. Do not
        // switch to the zero-duration owned-image path while it catches up.
        advance(480)
        assertTrue(backdrop.continuousReveal)
        assertTrue(backdrop.owned)
        assertEquals(400, backdrop.imageFadeMillis)
        compose.runOnIdle { resolved.value = destination.preview }
        advance(64)
        assertFalse(backdrop.owned)
        assertFalse(backdrop.continuousReveal)
        assertEquals(0f, backdrop.dim.value, 0.001f)
        assertEquals(1f, backdrop.gradientAlpha.value, 0.001f)
    }

    @Test fun reversingBeforeXlBackdropAdmissionKeepsTheSharpRendererAndGradient() {
        content(start = 3)
        val initial = backdrop.preview
        val token = backdrop.token
        press(KeyEvent.KEYCODE_DPAD_UP)
        advance(80)
        assertFalse(backdrop.blurred)
        assertEquals(token, backdrop.token)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        repeat(70) {
            advance(16)
            assertFalse("The skipped XL image cannot require a blur exit", backdrop.directExit)
            assertFalse(backdrop.blurred)
            assertEquals(1f, backdrop.gradientAlpha.value, 0.001f)
        }
        settle()
        assertEquals(initial, backdrop.preview)
        assertEquals(token, backdrop.token)
    }

    @Test fun interruptedMixedLandingKeepsItsGradientRendererUntilTheNextBlurIsReady() {
        content(start = 2)
        val xl = checkNotNull(rows[2].sceneSelection(0, 2))
        val ordinary = checkNotNull(rows[1].sceneSelection(0, 1))
        frameReady.value = false
        compose.runOnIdle {
            scene.beginContinuousNavigation()
            scene.focus(ordinary, list.layoutInfo, rows = rows)
            scene.prepareContinuousLanding(rows)
            scene.finishContinuousNavigation()
            resolved.value = ordinary.preview
        }
        advance(96)
        assertFalse(backdrop.blurred)
        assertTrue(backdrop.directExit)
        assertEquals(0f, backdrop.gradientAlpha.value, 0.001f)
        val exitToken = backdrop.token
        // Interrupt after the sharp image is admitted, but before it can
        // complete its dissolve. The next XL artwork is not prepared.
        compose.runOnIdle {
            scene.artwork.renderers[xl.rowKey] = true
            scene.focus(xl, list.layoutInfo, rows = rows)
            resolved.value = xl.preview
        }
        repeat(24) {
            advance(16)
            assertEquals(exitToken, backdrop.token)
            assertFalse(backdrop.blurred)
            assertTrue("An interrupted exit must keep its shaded composite renderer",
                backdrop.directExit)
            assertEquals(0f, backdrop.gradientAlpha.value, 0.001f)
        }
        compose.runOnIdle {
            scene.artwork.frame = XlArtworkFrame(xl.rowKey, xl.itemKey, xl.preview.backdrop)
            scene.transition?.let { scene.rowsSettled(it.id) }
        }
        frameReady.value = true
        advance(96)
        assertTrue(backdrop.blurred)
        assertFalse(backdrop.directExit)
        advance(480)
        assertEquals(XL_BACKDROP_DIM_ALPHA, backdrop.dim.value, 0.001f)
    }

    @Test fun ordinaryDoubleUpArrivalKeeps400msRevealUntilResolverAndPlatformFocusCatchUp() {
        content(start = 3)
        val old = backdrop.preview
        val oldToken = backdrop.token
        val destination = checkNotNull(rows[0].sceneSelection(0, 0))
        compose.runOnIdle { scene.beginFastReturn(destination, list.layoutInfo, rows) }
        advance(96)
        assertEquals(old, backdrop.preview)
        assertEquals(oldToken, backdrop.token)
        compose.runOnIdle {
            scene.finishFastReturn(destination, rows)
            scene.cancelFastReturn()
        }
        advance(96)
        assertEquals(destination.preview, backdrop.preview)
        assertEquals(oldToken + 1, backdrop.token)
        assertEquals(400, backdrop.imageFadeMillis)
        assertTrue(backdrop.continuousReveal)
        assertTrue(backdrop.owned)
        compose.runOnIdle { carouselFocused.value = true }
        advance(480)
        assertEquals(oldToken + 1, backdrop.token)
        assertEquals(400, backdrop.imageFadeMillis)
        assertTrue(backdrop.continuousReveal)
        compose.runOnIdle { resolved.value = destination.preview }
        advance(96)
        assertFalse(backdrop.owned)
        assertFalse(backdrop.continuousReveal)
    }

    @Test fun boundarylessXlExitDoesNotAdmitAnyOrdinaryBackdropUntilPhysicalIdle() {
        val idle = mutableStateOf(false)
        content(start = 2, backdropIdle = { idle.value })
        val old = backdrop.preview
        val oldToken = backdrop.token
        val intermediate = checkNotNull(rows[1].sceneSelection(0, 1))
        val destination = checkNotNull(rows[0].sceneSelection(0, 0))
        compose.runOnIdle {
            scene.focus(intermediate, list.layoutInfo, animate = false, rows = rows)
            resolved.value = intermediate.preview
        }
        advance(96)
        assertNull(scene.transition)
        assertEquals(oldToken, backdrop.token)
        assertEquals(old, backdrop.preview)
        compose.runOnIdle { scene.focus(destination, list.layoutInfo, animate = false, rows = rows) }
        advance(240)
        assertNull(scene.transition)
        assertEquals(oldToken, backdrop.token)
        assertEquals(old, backdrop.preview)
        assertTrue(backdrop.blurred)
        compose.runOnIdle {
            resolved.value = destination.preview
            idle.value = true
        }
        advance(112)
        assertEquals(oldToken + 1, backdrop.token)
        assertEquals(destination.preview, backdrop.preview)
        assertFalse(backdrop.blurred)
    }

}
