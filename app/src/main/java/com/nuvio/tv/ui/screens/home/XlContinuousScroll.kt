package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal inline fun <T> xlPerfTrace(
    section: String,
    block: () -> T
): T {
    android.os.Trace.beginSection(section)
    try {
        return block()
    } finally {
        android.os.Trace.endSection()
    }
}

internal const val XL_BURST_SPEED_DP_PER_SEC = 1200f
internal const val XL_BURST_ACCEL_DP_PER_SEC2 = 6000f
// Only the ordinary-to-XL Down takeover gets the faster entrance profile.
internal fun xlBurstEntrySpeedScale(fastDownEntry: Boolean): Float = if (fastDownEntry) 1.5f else 1f

// A remote item, an unmeasured item or a logical list boundary is not an
// aligned anchor. Only a measured physical distance can complete a landing.
internal fun xlLandingAligned(remainingPx: Float?): Boolean =
    remainingPx != null && remainingPx.isFinite() && abs(remainingPx) <= 1f

/** A bounded-acceleration controller, shared by repeated taps and held navigation. */
internal fun xlApproachVelocity(current: Float, desired: Float, acceleration: Float, dt: Float): Float =
    current + (desired - current).coerceIn(-acceleration * dt, acceleration * dt)

internal fun xlTargetVelocity(distance: Float, speed: Float, acceleration: Float): Float =
    sign(distance) * minOf(speed, sqrt(2f * acceleration * abs(distance)))

// Explicit D-pad reversals are not fling gestures: stop the abandoned
// direction at the current position, then accelerate toward the new target.
internal fun xlRetargetVelocity(velocity: Float, direction: Int): Float =
    if (direction != 0 && velocity * direction < 0f) 0f else velocity

// A reversed linear fade traverses only the fraction already painted.
// A tiny nonzero remainder still gets at least one animation interval.
internal fun xlReversalDurationMs(fullMs: Int, current: Float, target: Float): Int =
    if (fullMs <= 0 || current == target) 0 else
        (fullMs * abs(target - current).coerceIn(0f, 1f)).toInt().coerceAtLeast(1)

/**
 * Ordinary Compose bring-into-view motion does not publish its velocity to
 * the XL controller. Sample actual list offsets while that motion owns the
 * list. Discard stale samples and never treat an index change or relayout as
 * a giant scroll delta. The object is UI-thread confined and non-observable.
 */
internal class XlOrdinaryScrollVelocity {
    private var index = -1
    private var offset = 0
    private var timeMs = -1L
    private var velocity = 0f
    private var velocityTimeMs = -1L

    fun reset() {
        index = -1
        timeMs = -1L
        velocity = 0f
        velocityTimeMs = -1L
    }

    fun sample(index: Int, offset: Int, nowMs: Long) {
        val dt = nowMs - timeMs
        if (index == this.index && dt in 1L..100L) {
            velocity = (offset - this.offset) * 1000f / dt
            velocityTimeMs = nowMs
        } else if (dt > 100L || dt < 0L) {
            velocity = 0f
            velocityTimeMs = -1L
        }
        this.index = index
        this.offset = offset
        timeMs = nowMs
    }

    fun current(nowMs: Long): Float =
        if (velocityTimeMs >= 0L && nowMs - velocityTimeMs in 0L..100L) velocity else 0f
}

/**
 * No animateScrollToItem on a retarget: that API can teleport across uncomposed
 * rows and restarts the animation velocity. This owner moves only by bounded
 * scroll deltas, retaining velocity when a new key changes its destination.
 * All commands are issued on Home's UI thread.
 */
internal class XlContinuousScroll(
    private val scope: CoroutineScope,
    private val list: LazyListState,
    private val density: () -> Float,
    private val distanceTo: (XlSceneSelection) -> Float?,
    private val forwardRemaining: () -> Float,
    private val onVelocity: (Float) -> Unit,
    // The final paint-only separation shares this frame clock. Return true
    // to retain the owner after its list offset reaches the target.
    private val onTargetFrame: (XlSceneSelection, Float, Float) -> Boolean = { _, _, _ -> false },
    private val onHeldFrame: (Float) -> Unit = {},
    private val onScrollDelta: (Float) -> Unit = {}
) {
    private var job: Job? = null
    private var target: XlSceneSelection? = null
    private var heldSign = 0
    private var fastDownEntry = false
    private var velocity = 0f
    private var generation = 0

    fun retarget(selection: XlSceneSelection, inheritedVelocity: Float = 0f, direction: Int = 0,
        ordinaryDownHandoff: Boolean = false) {
        fastDownEntry = if (ordinaryDownHandoff && direction > 0 && selection.isXl) true
            else fastDownEntry && target?.rowKey == selection.rowKey && selection.isXl && direction >= 0
        if (direction != 0 && job?.isActive == true) {
            val redirected = xlRetargetVelocity(velocity, direction)
            if (redirected != velocity) {
                velocity = redirected
                onVelocity(velocity)
                XlNavigationTrace.event("REVERSAL_VELOCITY") { "target=${selection.rowKey} direction=$direction" }
            }
        }
        target = selection
        heldSign = 0
        start(xlRetargetVelocity(inheritedVelocity, direction))
    }

    fun hold(sign: Int, inheritedVelocity: Float = 0f) {
        fastDownEntry = false
        heldSign = sign
        target = null
        start(inheritedVelocity)
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        target = null
        heldSign = 0
        fastDownEntry = false
        velocity = 0f
        onVelocity(0f)
    }

    private fun start(inheritedVelocity: Float) {
        if (job?.isActive == true) return
        val speed = XL_BURST_SPEED_DP_PER_SEC * density() * xlBurstEntrySpeedScale(fastDownEntry)
        velocity = inheritedVelocity.coerceIn(-speed, speed)
        val owner = ++generation
        job = scope.launch {
            // A compact anchor request may have been issued in the same
            // key event. Acquire the scroll mutex after its measure commits.
            var lastFrame = withFrameNanos { it }
            try {
                list.scroll(MutatePriority.PreventUserInput) {
                    while (true) {
                        val now = withFrameNanos { it }
                        // Preserve elapsed motion time across delayed frames
                        // during held navigation, without changing tap landings.
                        val maxFrameSeconds =
                            if (heldSign != 0) 0.050f else 0.024f
                        val dt = ((now - lastFrame) / 1_000_000_000f)
                            .coerceIn(0f, maxFrameSeconds)
                        lastFrame = now
                        if (dt <= 0f) continue
                        val entryScale = xlBurstEntrySpeedScale(fastDownEntry)
                        val speedNow = XL_BURST_SPEED_DP_PER_SEC * density() * entryScale
                        val acceleration = XL_BURST_ACCEL_DP_PER_SEC2 * density() * entryScale
                        val selected = target
                        val distance = if (heldSign == 0) selected?.let(distanceTo)
                            else if (heldSign > 0) forwardRemaining() else Float.NEGATIVE_INFINITY
                        if (distance == null) break
                        val remaining = if (heldSign > 0) distance.coerceAtLeast(0f) else distance
                        val desired = xlTargetVelocity(remaining, speedNow, acceleration)
                        if (heldSign != 0) {
                            xlPerfTrace("NuvioXL:HeldPaint") {
                                onHeldFrame(dt.coerceAtMost(0.024f))
                            }
                        }
                        if (abs(remaining) <= 0.5f && abs(velocity) <= 1f) {
                            if (heldSign == 0 && (selected == null || !onTargetFrame(selected, remaining, dt))) break
                            continue
                        }
                        val next = xlApproachVelocity(velocity, desired, acceleration, dt)
                        var delta = (velocity + next) * 0.5f * dt
                        // Prevent overshoot without teleporting to a target
                        // that isn't yet composed. Explicit opposite D-pad
                        // input has already stopped abandoned momentum.
                        if (remaining.isFinite() && sign(delta) == sign(remaining) && abs(delta) > abs(remaining))
                            delta = remaining
                        if (heldSign > 0 && delta > 0f) delta = minOf(delta, remaining)
                        if (heldSign == 0 && abs(remaining) <= 0.5f) {
                            velocity = 0f
                            onVelocity(0f)
                            if (selected == null || !onTargetFrame(selected, remaining, dt)) break
                            continue
                        }
                        if (heldSign != 0 && abs(remaining) <= 0.5f && sign(velocity) == heldSign.toFloat()) {
                            velocity = 0f
                            onVelocity(0f)
                            continue
                        }
                        val consumed = if (heldSign != 0) {
                            xlPerfTrace(
                                if (heldSign < 0)
                                    "NuvioXL:ScrollByUp"
                                else "NuvioXL:ScrollByDown"
                            ) {
                                scrollBy(delta)
                            }
                        } else scrollBy(delta)

                        if (heldSign != 0) {
                            xlPerfTrace("NuvioXL:AdvanceMask") {
                                onScrollDelta(consumed)
                            }
                        } else onScrollDelta(consumed)
                        val hitLimit = abs(delta) > 1f && abs(consumed) < 0.5f
                        velocity = if (hitLimit || abs(remaining - delta) <= 0.5f) 0f else next
                        onVelocity(velocity)
                        XlNavigationTrace.event("CONTINUOUS_STEP") { "target=${selected?.rowKey} held=$heldSign remaining=$remaining delta=$delta consumed=$consumed velocity=$velocity entryScale=$entryScale" }
                        if (heldSign == 0 && selected != null) {
                            val after = remaining - consumed
                            val keep = onTargetFrame(selected, after, dt)
                            if (hitLimit && (kotlin.math.abs(after) > 1f || !keep)) break
                        } else if (heldSign == 0 && hitLimit) break
                    }
                }
            } finally {
                if (generation == owner) {
                    velocity = 0f
                    onVelocity(0f)
                }
            }
        }
    }
}
