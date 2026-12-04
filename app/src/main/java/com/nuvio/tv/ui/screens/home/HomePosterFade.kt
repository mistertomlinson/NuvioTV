package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val HOME_POSTER_FADE_HEIGHT = 20.dp

@Stable
internal data class HomePosterFadeViewport(val scene: XlSceneState, val list: LazyListState,
    val enabled: Boolean,
    val ordinaryTop: Dp,
    val sharedMaskState: State<Pair<Float, Float>?>? = null,
    val bypassRowMask: Boolean = false
)

internal data class PosterFadeGeometry(
    val top: Float,
    val clearUntil: Float,
    val end: Float,
    val drawFeather: Boolean = true
)

internal val hiddenPoster = PosterFadeGeometry(
    0f,
    Float.POSITIVE_INFINITY,
    Float.POSITIVE_INFINITY,
    drawFeather = false
)

/**
 * Preserve the original visible mask and focused-card
 * overhang. Offscreen portions have no visible contribution
 * and must not cause additional feather rendering.
 */
internal fun posterFadeGeometry(
    top: Float,
    clearUntil: Float,
    end: Float,
    height: Float,
    overhang: Float
): PosterFadeGeometry? {
    val lowerBound = -overhang
    val upperBound = height + overhang

    return when {
        end <= lowerBound || top >= upperBound -> null

        top <= lowerBound &&
            clearUntil >= upperBound -> hiddenPoster

        clearUntil >= upperBound ->
            PosterFadeGeometry(
                top = top.coerceAtLeast(lowerBound),
                clearUntil = upperBound,
                end = upperBound,
                drawFeather = false
            )

        else -> PosterFadeGeometry(
            top = top.coerceAtLeast(lowerBound),
            clearUntil = clearUntil,
            end = end
        )
    }
}

/** Only the narrow feather strip needs a surface; both draws reuse the poster display list. */
@Composable
internal fun Modifier.homePosterFade(viewport: HomePosterFadeViewport?, rowKey: String): Modifier {
    if (viewport == null || viewport.bypassRowMask) return this
    val density = LocalDensity.current
    val mask by (
        viewport.sharedMaskState ?: rememberHomePosterMask(
            viewport.scene,
            viewport.list,
            viewport.enabled,
            viewport.ordinaryTop
        )
    )
    var bodyHeight by remember(rowKey) { mutableIntStateOf(0) }
    val geometry by remember(viewport, rowKey, density) {
        derivedStateOf {
            val bounds = mask ?: return@derivedStateOf null
            val info = viewport.list.layoutInfo
            val owner = info.visibleItemsInfo.firstOrNull { it.key == rowKey } ?: return@derivedStateOf null
            with(density) {
                // The mask is in screen space, but the follower's posters
                // are translated at draw time. Include that same translation
                // so the feather doesn't lag behind the actual poster edge.
                val bodyTop = owner.offset + info.beforeContentPadding +
                    (viewport.scene.headroomValues[rowKey]?.toPx() ?: 0f) +
                    (viewport.scene.headerHeights[rowKey] ?: 40.dp.toPx()) +
                    viewport.scene.fixedFollowerOffsetForIndex(owner.index) +
                    viewport.scene.previewReturnOffsetForIndex(owner.index) +
                    viewport.scene.continuousLandingOffsetPx(rowKey)
                val top = bounds.first - bodyTop
                val clearUntil = bounds.second + 12.dp.toPx() - bodyTop
                val end = clearUntil + HOME_POSTER_FADE_HEIGHT.toPx()
                val height = bodyHeight.takeIf { it > 0 }?.toFloat()
                    ?: (owner.size - (bodyTop - owner.offset - info.beforeContentPadding))
                val overhang = 48.dp.toPx()
                posterFadeGeometry(
                    top,
                    clearUntil,
                    end,
                    height,
                    overhang
                )
            }
        }
    }
    return onSizeChanged { bodyHeight = it.height }.drawWithCache {
        val paint = android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f,
                android.graphics.Color.TRANSPARENT, android.graphics.Color.WHITE, android.graphics.Shader.TileMode.CLAMP)
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        }
        val matrix = android.graphics.Matrix()
        val fadeHeight = HOME_POSTER_FADE_HEIGHT.toPx()
        val overhang = 48.dp.toPx()
        onDrawWithContent {
            val edge = geometry
            XlNavigationTrace.event("POSTER_MASK_DRAW") { "row=$rowKey mask=$mask edge=$edge body=$bodyHeight size=$size hidden=${edge === hiddenPoster}" }
            when {
                edge == null -> drawContent()
                edge === hiddenPoster -> Unit
                else -> {
                    // Fully opaque artwork needs no temporary render target.
                    clipRect(top = edge.top, bottom = edge.end, clipOp = ClipOp.Difference) {
                        this@onDrawWithContent.drawContent()
                    }
                    // Bound the destination-in operation to 20dp, not a row or
                    // the screen. The inner graphics layer caches actual cards.
                    if (edge.drawFeather) {
                        clipRect(
                            top = edge.clearUntil,
                            bottom = edge.end
                        ) {
                            val canvas =
                                drawContext.canvas.nativeCanvas

                            val saved = canvas.saveLayer(
                                -overhang,
                                edge.clearUntil,
                                size.width + overhang,
                                edge.end,
                                null
                            )

                            this@onDrawWithContent.drawContent()

                            matrix.setScale(1f, fadeHeight)
                            matrix.postTranslate(
                                0f,
                                edge.clearUntil
                            )

                            paint.shader.setLocalMatrix(matrix)

                            canvas.drawRect(
                                -overhang,
                                edge.clearUntil,
                                size.width + overhang,
                                edge.end,
                                paint
                            )

                            canvas.restoreToCount(saved)
                        }
                    }
                }
            }
        }
    }.graphicsLayer()
}

/** Stable ordinary boundaries do not observe list motion; XL boundaries follow their scene. */
@Composable
internal fun rememberHomePosterMask(scene: XlSceneState, list: LazyListState, enabled: Boolean,
    ordinaryTop: Dp): State<Pair<Float, Float>?> {
    val density = LocalDensity.current
    return remember(scene, list, enabled, ordinaryTop, density) {
        derivedStateOf {
            with(density) {
                when {
                    // The viewport retains its original geometry. The feather
                    // occupies its first 32dp, before the 40dp poster anchor.
                    !enabled -> 0f to 0f
                    scene.navigationPresentationFrozen -> scene.continuousPresentationMask(ordinaryTop.toPx(),
                        if (scene.heldMaskGeometryActive ||
                            (scene.retainedBurstIdentity != null &&
                                (scene.selection?.isXl == true ||
                                    scene.returningBurstToOrigin)))
                            list.layoutInfo else null)
                    scene.ordinaryVerticalHold != null && scene.selection?.isXl == false ->
                        scene.ordinaryVerticalHoldOffset to (scene.ordinaryVerticalHoldOffset + ordinaryTop.toPx())
                    scene.transition == null && scene.fastReturn == null ->
                        if (scene.selection?.isXl == true) null else 0f to ordinaryTop.toPx()
                    else -> list.layoutInfo.let { info ->
                        xlSceneMetadataMask(scene, info, true, ordinaryTop.toPx(), this.density, info.viewportSize.height.toFloat())
                    }
                }
            }
        }
    }
}
