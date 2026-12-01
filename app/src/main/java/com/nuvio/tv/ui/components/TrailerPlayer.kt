package com.nuvio.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import com.nuvio.tv.LocalAppInForeground
import com.nuvio.tv.data.trailer.YoutubeChunkedDataSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.view.LayoutInflater
import com.nuvio.tv.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

internal val LocalHomeTrailerFailure =
    androidx.compose.runtime.staticCompositionLocalOf<
        ((String, String?, String?) -> Unit)?
    > { null }

@androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class
)
private class TrailerLoadErrorPolicy :
    androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(
        loadErrorInfo:
            androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
    ): Long {
        val rejected = generateSequence<Throwable>(
            loadErrorInfo.exception
        ) { it.cause }.any {
            it is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException &&
                it.responseCode == 403
        }

        // The DataSource has already attempted its bounded audio fallback.
        // Do not repeatedly retry a URL the server has rejected.
        return if (rejected) {
            C.TIME_UNSET
        } else {
            super.getRetryDelayMsFor(loadErrorInfo)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun TrailerPlayer(
    trailerUrl: String?,
    trailerAudioUrl: String? = null,
    isPlaying: Boolean,
    isPaused: Boolean = false,
    onEnded: () -> Unit,
    onFirstFrameRendered: () -> Unit = {},
    muted: Boolean = false,
    seekRequestToken: Int = 0,
    seekDeltaMs: Long = 0L,
    onProgressChanged: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onRemoteKey: (keyCode: Int, action: Int, repeatCount: Int) -> Boolean = { _, _, _ -> false },
    cropToFill: Boolean = false,
    overscanZoom: Float = 1f,
    externalPlayer: androidx.media3.exoplayer.ExoPlayer? = null,
    detachPlayerOnViewRelease: Boolean = false,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(animationSpec = tween(800)),
    exit: ExitTransition = fadeOut(animationSpec = tween(500))
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val appInForeground = LocalAppInForeground.current
    val currentIsPlaying by rememberUpdatedState(isPlaying && appInForeground)
    val currentTrailerUrl by rememberUpdatedState(trailerUrl)
    val currentTrailerAudioUrl by rememberUpdatedState(trailerAudioUrl)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentHomeTrailerFailure by rememberUpdatedState(
        LocalHomeTrailerFailure.current
    )
    val currentOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)
    val currentOnProgressChanged by rememberUpdatedState(onProgressChanged)
    val currentOnRemoteKey by rememberUpdatedState(onRemoteKey)
    val zoomScale = if (cropToFill) overscanZoom.coerceAtLeast(1f) else 1f
    var hasRenderedFirstFrame by remember(trailerUrl) { mutableStateOf(false) }
    val playerAlphaState = animateFloatAsState(
        targetValue = if (isPlaying && hasRenderedFirstFrame) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "trailerFirstFrameAlpha"
    )

    val isExternalPlayer = externalPlayer != null
    val trailerPlayer = if (isExternalPlayer) {
        externalPlayer
    } else {
        remember(trailerUrl, trailerAudioUrl) {
            if (trailerUrl != null) {
                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 30_000,
                        /* maxBufferMs = */ 120_000,
                        /* bufferForPlaybackMs = */ 5_000,
                        /* bufferForPlaybackAfterRebufferMs = */ 10_000
                    )
                    .build()
                ExoPlayer.Builder(context)
                    .setLoadControl(loadControl)
                    .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                    .build()
                    .apply {
                        repeatMode = Player.REPEAT_MODE_OFF
                        volume = if (muted) 0f else 1f
                        videoScalingMode = if (cropToFill) {
                            C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                        } else {
                            C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                        }
                    }
            } else {
                null
            }
        }
    }
    val releaseCalled = remember(trailerPlayer) { AtomicBoolean(false) }

    /*
     * Volume tracks the FIRST FRAME, not the load. Audio and video decode
     * independently - audio buffers first, video waits for a keyframe - and
     * the view is transparent until onRenderedFirstFrame. Raising volume at
     * load time therefore plays sound over an invisible player. Most audible
     * when the media is already cached (e.g. reopening after the sidebar
     * closes), where audio is ready almost immediately.
     */
    LaunchedEffect(muted, trailerPlayer, hasRenderedFirstFrame) {
        trailerPlayer?.volume = if (muted || !hasRenderedFirstFrame) 0f else 1f
    }

    LaunchedEffect(isPlaying, trailerUrl, trailerAudioUrl) {
        val player = trailerPlayer ?: return@LaunchedEffect
        // Start silent; the volume effect above raises it on first frame.
        player.volume = 0f
        if (isPlaying && trailerUrl != null) {
            hasRenderedFirstFrame = false
            if (!trailerAudioUrl.isNullOrBlank()) {
                val mediaSourceFactory = DefaultMediaSourceFactory(YoutubeChunkedDataSourceFactory()).setLoadErrorHandlingPolicy(TrailerLoadErrorPolicy())
                val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(trailerUrl))
                val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(trailerAudioUrl))
                player.setMediaSource(MergingMediaSource(videoSource, audioSource))
            } else {
                player.setMediaItem(MediaItem.fromUri(trailerUrl))
            }
            player.prepare()
            player.playWhenReady = true
        } else {
            hasRenderedFirstFrame = false
            player.stop()
            player.clearMediaItems()
        }
    }

    LaunchedEffect(trailerPlayer, cropToFill) {
        val player = trailerPlayer ?: return@LaunchedEffect
        player.videoScalingMode = if (cropToFill) {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        } else {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
    }

    LaunchedEffect(isPaused, trailerPlayer) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (!isPlaying) return@LaunchedEffect
        player.playWhenReady = !isPaused
    }

    LaunchedEffect(seekRequestToken, seekDeltaMs, trailerPlayer) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (seekRequestToken <= 0) return@LaunchedEffect
        val duration = player.duration.takeIf { it > 0 } ?: 0L
        val current = player.currentPosition
        val target = (current + seekDeltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
        player.seekTo(target)
    }

    LaunchedEffect(trailerPlayer, isPlaying) {
        val player = trailerPlayer ?: return@LaunchedEffect
        while (isPlaying) {
            val position = player.currentPosition.coerceAtLeast(0L)
            val duration = player.duration.takeIf { it > 0 } ?: 0L
            currentOnProgressChanged(position, duration)
            delay(250)
        }
        currentOnProgressChanged(0L, 0L)
    }

    DisposableEffect(lifecycleOwner, trailerPlayer) {
        val player = trailerPlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    currentOnEnded()
                }
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                currentOnFirstFrameRendered()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.e(
                    "TrailerPlayer",
                    "Playback error: " + error.errorCodeName + " / " + error.message,
                    error
                )

                val failedVideoUrl = currentTrailerUrl
                val failedAudioUrl = currentTrailerAudioUrl
                val homeFailure = currentHomeTrailerFailure

                val activeMediaUrl =
                    player.currentMediaItem
                        ?.localConfiguration
                        ?.uri
                        ?.toString()

                if (
                    currentIsPlaying &&
                    failedVideoUrl != null &&
                    homeFailure != null &&
                    (
                        activeMediaUrl == null ||
                            activeMediaUrl == failedVideoUrl
                    )
                ) {
                    // Reuse the existing normal trailer-exit behavior.
                    // Do not start a replacement trailer automatically.
                    player.volume = 0f
                    currentOnEnded()
                    val rejectedRequestUrl =
                        generateSequence<Throwable>(error) {
                            it.cause
                        }
                            .filterIsInstance<
                                androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                            >()
                            .firstOrNull { it.responseCode == 403 }
                            ?.dataSpec
                            ?.uri
                            ?.toString()

                    val rejectedStreamUrl =
                        rejectedRequestUrl?.takeIf {
                            it == failedVideoUrl ||
                                it == failedAudioUrl
                        }

                    homeFailure(
                        failedVideoUrl,
                        failedAudioUrl,
                        rejectedStreamUrl
                    )

                    android.util.Log.w(
                        "TrailerPlayer",
                        "Failed Home trailer dismissed"
                    )
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (currentIsPlaying && !currentTrailerUrl.isNullOrBlank()) {
                        if (player.currentMediaItem == null) {
                            if (!currentTrailerAudioUrl.isNullOrBlank()) {
                                val mediaSourceFactory = DefaultMediaSourceFactory(YoutubeChunkedDataSourceFactory()).setLoadErrorHandlingPolicy(TrailerLoadErrorPolicy())
                                val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(currentTrailerUrl!!))
                                val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(currentTrailerAudioUrl!!))
                                player.setMediaSource(MergingMediaSource(videoSource, audioSource))
                            } else {
                                player.setMediaItem(MediaItem.fromUri(currentTrailerUrl!!))
                            }
                            player.prepare()
                        }
                        player.playWhenReady = true
                    }
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    player.playWhenReady = false
                    player.pause()
                    player.stop()
                    player.clearMediaItems()
                }
                Lifecycle.Event.ON_DESTROY -> {
                    if (!isExternalPlayer && releaseCalled.compareAndSet(false, true)) {
                        runCatching { player.stop() }
                        runCatching { player.clearMediaItems() }
                        runCatching { player.release() }
                    }
                }
                else -> Unit
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            runCatching { lifecycleOwner.lifecycle.removeObserver(observer) }
            runCatching { player.removeListener(listener) }
            if (!isExternalPlayer && releaseCalled.compareAndSet(false, true)) {
                runCatching { player.stop() }
                runCatching { player.clearMediaItems() }
                runCatching { player.release() }
            } else if (isExternalPlayer) {
                /*
                 * Shared singleton: never release it, but DO clear it. Both
                 * hero paths use this instance now, so toggling letterboxing
                 * mid-playback disposes one composable while the other mounts
                 * - without this the new one inherits a stale media item.
                 */
                runCatching { player.stop() }
                runCatching { player.clearMediaItems() }
            }
        }
    }

    if (trailerPlayer != null) {
        AnimatedVisibility(
            visible = isPlaying,
            enter = enter,
            exit = exit
        ) {
            AndroidView(
                onReset = null,
                onRelease = { view ->
                    if (detachPlayerOnViewRelease) {
                        // A retained Home player must not retain the removed
                        // view, listener, key callback, or TextureView surface.
                        // Media3 only clears the surface if it still belongs
                        // to this view, so a later card's surface stays intact.
                        view.player = null
                        view.setOnKeyListener(null)
                        view.keepScreenOn = false
                    }
                },
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.trailer_player_view, null) as PlayerView).apply {
                        player = trailerPlayer
                        isFocusable = true
                        isFocusableInTouchMode = true
                        setOnKeyListener { _, keyCode, event ->
                            currentOnRemoteKey(keyCode, event.action, event.repeatCount)
                        }
                        keepScreenOn = true
                        resizeMode = if (cropToFill) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    }
                },
                update = { view ->
                    view.resizeMode = if (cropToFill) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = modifier
                    .clipToBounds()
                    .graphicsLayer {
                        alpha = playerAlphaState.value
                        scaleX = zoomScale
                        scaleY = zoomScale
                    }
            )
        }
    }
}
