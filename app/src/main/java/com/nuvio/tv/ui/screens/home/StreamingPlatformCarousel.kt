package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import com.nuvio.tv.R
import com.nuvio.tv.LocalSidebarRootNavigationActive
import com.nuvio.tv.ui.theme.NuvioGradients
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class StreamingPlatform(
    val id: String,
    val drawableRes: Int?,
    val brandColor: Color?,
    val brandColorEnd: Color? = null,
    val iconHeight: androidx.compose.ui.unit.Dp = 18.dp,
    val iconMaxWidth: androidx.compose.ui.unit.Dp = 60.dp,
    val verticalOffset: androidx.compose.ui.unit.Dp = 0.dp,
    val fontSize: Float = 13f
)

val streamingPlatforms = listOf(
    StreamingPlatform("home",      null,                             Color(0xFF5822B4),  Color(0xFF00A8E0), fontSize = 21.06f),
    StreamingPlatform("netflix",   R.drawable.platform_netflix,      Color(0xFFE50914), null),
    StreamingPlatform("disney",    R.drawable.platform_disney_p,     Color(0xFF113CCF), null, iconHeight = 27.dp, iconMaxWidth = 90.dp),
    StreamingPlatform("hbo",       R.drawable.platform_hbo_max,      Color(0xFF5822B4), null, iconHeight = 14.4.dp, iconMaxWidth = 57.6.dp),
    StreamingPlatform("hulu",      R.drawable.platform_hulu,         Color(0xFF1CE783), null, verticalOffset = (-1).dp),
    StreamingPlatform("amazon",    R.drawable.platform_amazon_prime, Color(0xFF00A8E0), null, iconHeight = 22.dp, iconMaxWidth = 72.dp),
    StreamingPlatform("apple",     R.drawable.platform_apple_tv,     Color(0xFF555555), null, verticalOffset = (-1).dp),
    StreamingPlatform("paramount", R.drawable.platform_paramount_p,  Color(0xFF0064FF), null, iconHeight = 24.2.dp, iconMaxWidth = 79.2.dp),
    StreamingPlatform("peacock",   R.drawable.platform_peacock,      Color(0xFFF2A900), null),
    StreamingPlatform("criterion", R.drawable.platform_criterion,    Color(0xFF8A8A8A), null, iconHeight = 26.dp, iconMaxWidth = 90.dp),
)

private fun advanceHomeFocusSeed(
    seed: Int
): Int =
    seed * 1_664_525 + 1_013_904_223

@Composable
fun StreamingPlatformCarousel(
    selectedPlatformId: String,
    visiblePlatformIds: Set<String> = emptySet(),
    isCarouselFocused: Boolean,
    onCarouselFocusChanged: (Boolean) -> Unit,
    onKeepVisibleForSidebarChanged: (Boolean) -> Unit = {},
    onPlatformSelected: (String) -> Unit,
    onNavigationDirection: (Int) -> Unit = {},
    onDpadHeldChanged: (Boolean) -> Unit = {},
    focusRequester: FocusRequester,
    fullWidthMode: Boolean = false,
    dimOnRowExit: Boolean = false,
    modifier: Modifier = Modifier,
    onRequestRowsFocus: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val activePlatforms = remember(visiblePlatformIds) {
        streamingPlatforms.filter { it.id == "home" || visiblePlatformIds.isEmpty() || it.id in visiblePlatformIds }
    }
    val contentFocusRequester = com.nuvio.tv.LocalContentFocusRequester.current
    val rowFocusRestorer = com.nuvio.tv.LocalRowFocusRestorer.current
    val sidebarOpenRequest = com.nuvio.tv.LocalSidebarOpenRequest.current
    val scope = rememberCoroutineScope()

    var focusedIndex by remember { mutableStateOf(activePlatforms.indexOfFirst { it.id == selectedPlatformId }.coerceAtLeast(0)) }

    /*
     * Only the Home selector owns an organic seed.
     *
     * The row itself is one Compose focus target, so changing from Home to
     * Netflix does not fire the outer onFocusChanged callback. Track whether
     * the currently active item is specifically Home instead.
     */
    val homeIsActivelyFocused =
        isCarouselFocused &&
            activePlatforms
                .getOrNull(focusedIndex)
                ?.id == "home"

    var activeHomeFocusSeed by remember {
        mutableIntStateOf(
            System.nanoTime().toInt()
        )
    }

    /*
     * Prepare the next pattern when Home loses focus, but do not display it
     * while the old Home selector is still retained/dimmed behind another
     * focus surface such as the sidebar.
     */
    var queuedHomeFocusSeed by remember {
        mutableIntStateOf(
            activeHomeFocusSeed
        )
    }

    var homeWasActivelyFocused by remember {
        mutableStateOf(
            homeIsActivelyFocused
        )
    }

    LaunchedEffect(
        homeIsActivelyFocused
    ) {
        when {
            homeWasActivelyFocused &&
                !homeIsActivelyFocused -> {
                queuedHomeFocusSeed =
                    advanceHomeFocusSeed(
                        activeHomeFocusSeed
                    )
            }

            !homeWasActivelyFocused &&
                homeIsActivelyFocused -> {
                activeHomeFocusSeed =
                    queuedHomeFocusSeed
            }
        }

        homeWasActivelyFocused =
            homeIsActivelyFocused
    }

    /*
     * On the first frame Home regains focus, use the queued seed immediately.
     * The effect above then promotes it to active state. This avoids showing
     * the previous pattern for one frame before the new one appears.
     */
    val homeFocusSeedForDraw =
        if (homeIsActivelyFocused) {
            queuedHomeFocusSeed
        } else {
            activeHomeFocusSeed
        }

    val homeFocusBrush =
        remember(
            homeFocusSeedForDraw
        ) {
            NuvioGradients.homeFocus(
                homeFocusSeedForDraw
            )
        }
    var containerWidthPx by remember { mutableStateOf(0f) }
    val itemWidths = remember(activePlatforms) { HashMap<Int, Float>() }
    val itemOffsets = remember(activePlatforms) { HashMap<Int, Float>() }  // actual X in full width mode
    var itemLayoutCount by remember(activePlatforms) { mutableStateOf(0) }
    val itemOffsetsReady = itemLayoutCount >= activePlatforms.size
    val spacingPx = with(density) { 4.dp.toPx() }

    fun defaultW() = with(density) { 88.dp.toPx() }

    fun itemAbsoluteX(idx: Int): Float {
        var x = 0f
        for (i in 0 until idx) x += (itemWidths[i] ?: defaultW()) + spacingPx
        return x
    }

    fun totalContentWidth(): Float {
        var w = 0f
        for (i in activePlatforms.indices) w += (itemWidths[i] ?: defaultW()) + spacingPx
        return (w - spacingPx).coerceAtLeast(0f)
    }

    fun centeredScrollFor(idx: Int): Float {
        val absX = itemAbsoluteX(idx)
        val w = itemWidths[idx] ?: defaultW()
        val maxScroll = (totalContentWidth() - containerWidthPx).coerceAtLeast(0f)
        return (absX + w / 2f - containerWidthPx / 2f).coerceIn(0f, maxScroll)
    }

    // Scroll is just a float we control — no ScrollState, no Compose scroll container
    val scrollState = rememberScrollState()
    val selectorXAnim = remember { Animatable(0f) }
    val selectorWAnim = remember { Animatable(defaultW()) }

    var snapNextNavigation by remember { mutableStateOf(true) }
    var lastRepeatTimeMs by remember { mutableStateOf(0L) }
    var holdScrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var holdDidMove by remember { mutableStateOf(false) }

    /*
     * The sidebar can own actual Compose focus while the platform row
     * remains Home's return target. Preserve the exact focused visual
     * presentation during that temporary handoff.
     */
    var retainFocusedAppearanceForSidebar by remember {
        mutableStateOf(false)
    }
    val sidebarRootNavigationActive =
        LocalSidebarRootNavigationActive.current
    val showFocusedAppearance =
        !sidebarRootNavigationActive &&
            (isCarouselFocused || retainFocusedAppearanceForSidebar)

    // Color
    val displayIndex = if (showFocusedAppearance) focusedIndex else
        activePlatforms.indexOfFirst { it.id == selectedPlatformId }.coerceAtLeast(0)
    val focusedPlatform = activePlatforms.getOrNull(displayIndex)
    val targetSolidColor = focusedPlatform?.brandColor ?: Color(0xFF5822B4)
    val animatedSelectorColor by animateColorAsState(targetSolidColor, tween(250), label = "selCol")
    val selectorBoxAlpha by animateFloatAsState(
        if (showFocusedAppearance) 1f else 0.5f,
        tween(250),
        label = "selAlpha"
    )

    val currentSelectorX by selectorXAnim.asState()
    val currentSelectorW by selectorWAnim.asState()

    // Open/close
    LaunchedEffect(isCarouselFocused) {
        if (isCarouselFocused) {
            val idx = activePlatforms.indexOfFirst { it.id == selectedPlatformId }.coerceAtLeast(0)
            snapNextNavigation = true
            focusedIndex = idx
        }
    }

    // Drive scroll and selector from focusedIndex changes
    LaunchedEffect(focusedIndex, snapNextNavigation, fullWidthMode, itemOffsetsReady) {
        if (containerWidthPx <= 0f) return@LaunchedEffect
        val selX = if (fullWidthMode) {
            itemOffsets[focusedIndex] ?: itemAbsoluteX(focusedIndex)
        } else {
            itemAbsoluteX(focusedIndex)
        }
        val selW = itemWidths[focusedIndex] ?: defaultW()
        if (fullWidthMode) {
            if (snapNextNavigation) {
                selectorXAnim.snapTo(selX)
                selectorWAnim.snapTo(selW)
            } else {
                val dist = kotlin.math.abs(selectorXAnim.value - selX)
                val dur = if (dist > 300f) 80 else 250
                launch { selectorXAnim.animateTo(selX, tween(dur, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) }
                launch { selectorWAnim.animateTo(selW, tween(dur, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) }
            }
        } else {
            val scroll = centeredScrollFor(focusedIndex)
            if (snapNextNavigation) {
                scrollState.scrollTo(scroll.roundToInt())
                selectorXAnim.snapTo(selX)
                selectorWAnim.snapTo(selW)
            } else {
                val dist = kotlin.math.abs(selectorXAnim.value - selX)
                val dur = if (dist > 300f) 80 else 250
                launch { scrollState.animateScrollTo(scroll.roundToInt(), tween(dur, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) }
                launch { selectorXAnim.animateTo(selX, tween(dur, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) }
                launch { selectorWAnim.animateTo(selW, tween(dur, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) }
            }
        }
    }

    // Outer container — the only focusable thing, handles all key events
    Box(
        modifier = modifier
            .then(if (fullWidthMode) Modifier.fillMaxWidth() else Modifier.wrapContentSize())
            .onGloballyPositioned { containerWidthPx = it.size.width.toFloat() }
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                /*
                 * Keep logical carousel focus synchronized with actual Compose
                 * focus. In particular, Back keeps the carousel active until
                 * the sidebar really receives focus, avoiding an intermediate
                 * handoff to the first Home row.
                 */
                if (state.isFocused) {
                    retainFocusedAppearanceForSidebar = false
                    onCarouselFocusChanged(true)
                    onKeepVisibleForSidebarChanged(false)
                } else if (!state.hasFocus) {
                    onCarouselFocusChanged(false)
                }
            }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (!isCarouselFocused) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    if (event.nativeKeyEvent.repeatCount > 0 && holdScrollJob?.isActive == true) return@onPreviewKeyEvent true
                    val now = System.currentTimeMillis()
                    if (event.nativeKeyEvent.repeatCount > 0 && now - lastRepeatTimeMs < 120) return@onPreviewKeyEvent true
                    if (event.nativeKeyEvent.repeatCount > 0) lastRepeatTimeMs = now
                    when (event.key) {
                        Key.DirectionRight -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                holdScrollJob?.cancel()
                                onDpadHeldChanged(true)
                                // Move immediately on press
                                val first = (focusedIndex + 1).coerceAtMost(activePlatforms.size - 1)
                                if (first != focusedIndex) {
                                    snapNextNavigation = false
                                    focusedIndex = first
                                    onNavigationDirection(1)
                                    onPlatformSelected(activePlatforms[first].id)
                                }
                                holdDidMove = true
                                holdScrollJob = scope.launch {
                                    kotlinx.coroutines.delay(250)
                                    while (true) {
                                        val n = (focusedIndex + 1).coerceAtMost(activePlatforms.size - 1)
                                        if (n != focusedIndex) {
                                            snapNextNavigation = false
                                            focusedIndex = n
                                            onNavigationDirection(1)
                                            onPlatformSelected(activePlatforms[n].id)
                                        } else break
                                        kotlinx.coroutines.delay(120)
                                    }
                                }
                            }
                            true
                        }
                        Key.DirectionLeft -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                holdScrollJob?.cancel()
                                onDpadHeldChanged(true)
                                // Move immediately on press
                                val first = (focusedIndex - 1).coerceAtLeast(0)
                                if (first != focusedIndex) {
                                    snapNextNavigation = false
                                    focusedIndex = first
                                    onNavigationDirection(-1)
                                    onPlatformSelected(activePlatforms[first].id)
                                }
                                holdDidMove = true
                                holdScrollJob = scope.launch {
                                    kotlinx.coroutines.delay(250)
                                    while (true) {
                                        val n = (focusedIndex - 1).coerceAtLeast(0)
                                        if (n != focusedIndex) {
                                            snapNextNavigation = false
                                            focusedIndex = n
                                            onNavigationDirection(-1)
                                            onPlatformSelected(activePlatforms[n].id)
                                        } else break
                                        kotlinx.coroutines.delay(120)
                                    }
                                }
                            }
                            true
                        }
                        Key.DirectionDown -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                if (onRequestRowsFocus != null) {
                                    onRequestRowsFocus()
                                } else {
                                    onCarouselFocusChanged(false)
                                    try {
                                        contentFocusRequester.requestFocus()
                                    } catch (_: Exception) { }
                                }
                            }
                            true
                        }
                        Key.Back -> {
                            /*
                             * Preserve the carousel as the exact Home return
                             * target, then invoke the same sidebar-open path
                             * directly. Consuming Back here prevents Compose
                             * focus from briefly falling into the first Home
                             * row before the sidebar receives focus.
                             *
                             * onFocusChanged above still marks the carousel
                             * inactive once the sidebar steals actual focus,
                             * while the separate visibility hold keeps the
                             * platform row visually down until focus returns.
                             */
                            rowFocusRestorer.value = focusRequester
                            retainFocusedAppearanceForSidebar = true
                            onKeepVisibleForSidebarChanged(true)
                            sidebarOpenRequest()
                            true
                        }
                        else -> false
                    }
                } else if (event.type == KeyEventType.KeyUp) {
                    holdScrollJob?.cancel()
                    holdScrollJob = null
                    onDpadHeldChanged(false)
                    if (!holdDidMove) {
                        when (event.key) {
                            Key.DirectionRight -> {
                                val n = (focusedIndex + 1).coerceAtMost(activePlatforms.size - 1)
                                if (n != focusedIndex) {
                                    snapNextNavigation = false
                                    focusedIndex = n
                                    onNavigationDirection(1)
                                    onPlatformSelected(activePlatforms[n].id)
                                }
                            }
                            Key.DirectionLeft -> {
                                val n = (focusedIndex - 1).coerceAtLeast(0)
                                if (n != focusedIndex) {
                                    snapNextNavigation = false
                                    focusedIndex = n
                                    onNavigationDirection(-1)
                                    onPlatformSelected(activePlatforms[n].id)
                                }
                            }
                            else -> {}
                        }
                    }
                    holdDidMove = false
                    false
                } else false
            }
    ) {
        if (fullWidthMode) {
            // Full width mode — evenly spaced, no scroll, no fade edges
            // Selector box positioned absolutely behind icons
            Box(modifier = Modifier.fillMaxWidth().height(34.dp)) {
                // Selector box
                Box(
                    modifier = Modifier
                        .offset { IntOffset(currentSelectorX.roundToInt(), 0) }
                        .width(with(density) { currentSelectorW.toDp() })
                        .height(34.dp)
                        .alpha(selectorBoxAlpha)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (focusedPlatform?.id == "home") homeFocusBrush else Brush.linearGradient(listOf(animatedSelectorColor, animatedSelectorColor))
                        )
                )
                // Icons row — evenly spaced across full width
                Row(
                    modifier = Modifier.fillMaxWidth().height(34.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    activePlatforms.forEachIndexed { index, platform ->
                        val iconAlpha by animateFloatAsState(
                            targetValue = when {
                                !dimOnRowExit -> 1f
                                !showFocusedAppearance && platform.id == selectedPlatformId -> 0.75f
                                !showFocusedAppearance -> 0.35f
                                else -> 1f
                            },
                            animationSpec = tween(200),
                            label = "iconAlpha$index"
                        )
                        Box(
                            modifier = Modifier
                                .onGloballyPositioned { coords ->
                                    val wasSet = itemOffsets.containsKey(index)
                                    itemWidths[index] = coords.size.width.toFloat()
                                    itemOffsets[index] = coords.positionInParent().x
                                    if (!wasSet) itemLayoutCount++
                                }
                                .height(34.dp)
                                .padding(horizontal = 14.dp)
                                .alpha(iconAlpha),
                            contentAlignment = Alignment.Center
                        ) {
                            PlatformIconContent(platform)
                        }
                    }
                }
            }
        } else {
            // Fade edges
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val edgeW = 48.dp.toPx()
                        val leftAlpha = (scrollState.value / 80f).coerceIn(0f, 1f)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Black.copy(alpha = 1f - leftAlpha), Color.Black),
                                startX = 0f, endX = edgeW
                            ),
                            blendMode = BlendMode.DstIn
                        )
                        if (scrollState.maxValue > 0) {
                            val rightAlpha = ((scrollState.maxValue - scrollState.value) / 80f).coerceIn(0f, 1f)
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - rightAlpha)),
                                    startX = size.width - edgeW, endX = size.width
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                    }
            ) {
                // Scrollable container — no focusable children so bringIntoView never fires
                Box(
                    modifier = Modifier
                        .horizontalScroll(scrollState, enabled = false)
                ) {
                    // Selector box — in content space, behind icons
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(currentSelectorX.roundToInt(), 0) }
                            .width(with(density) { currentSelectorW.toDp() })
                            .height(34.dp)
                            .alpha(selectorBoxAlpha)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (focusedPlatform?.id == "home") homeFocusBrush else Brush.linearGradient(listOf(animatedSelectorColor, animatedSelectorColor))
                            )
                    )

                    // Icons row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        activePlatforms.forEachIndexed { index, platform ->
                            val iconAlpha by animateFloatAsState(
                                targetValue = when {
                                    !dimOnRowExit -> 1f
                                    !showFocusedAppearance && platform.id == selectedPlatformId -> 0.75f
                                    !showFocusedAppearance -> 0.35f
                                    else -> 1f
                                },
                                animationSpec = tween(200),
                                label = "iconAlpha$index"
                            )
                            Box(
                                modifier = Modifier
                                    .onGloballyPositioned { coords ->
                                        val wasSet = itemWidths.containsKey(index)
                                        itemWidths[index] = coords.size.width.toFloat()
                                        if (!wasSet) itemLayoutCount++
                                    }
                                    .height(34.dp)
                                    .padding(horizontal = 14.dp)
                                    .alpha(iconAlpha),
                                contentAlignment = Alignment.Center
                            ) {
                                PlatformIconContent(platform)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformIconContent(platform: StreamingPlatform) {
    if (platform.drawableRes == null) {
        androidx.compose.material3.Text(
            text = "home", color = Color.White,
            style = androidx.compose.ui.text.TextStyle(
                fontSize = androidx.compose.ui.unit.TextUnit(platform.fontSize, androidx.compose.ui.unit.TextUnitType.Sp),
                fontFamily = FontFamily(Font(R.font.surgena_semibold)),
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
            )
        )
    } else {
        Image(
            painter = painterResource(id = platform.drawableRes),
            contentDescription = platform.id,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(Color.White),
            modifier = Modifier
                .height(platform.iconHeight)
                .widthIn(max = platform.iconMaxWidth)
                .offset(y = platform.verticalOffset)
        )
    }
}
