package com.nuvio.tv.data.trailer

import android.net.Uri
import android.util.Log
import com.google.gson.Gson
import com.nuvio.tv.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "InAppYouTubeExtractor"
private const val EXTRACTOR_TIMEOUT_MS = 30_000L
private const val DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
private const val PREFERRED_SEPARATE_CLIENT = "visionos"
private const val FALLBACK_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
private const val HTTP_TOO_MANY_REQUESTS = 429

private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
private val API_KEY_REGEX = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
private val VISITOR_DATA_REGEX = Regex("\"VISITOR_DATA\":\"([^\"]+)\"")
private val QUALITY_LABEL_REGEX = Regex("(\\d{2,4})p")
private val BOT_CHECK_REGEX = Regex("\\bbot\\b", RegexOption.IGNORE_CASE)
private val AGE_CHECK_REGEX = Regex("\\bage\\b", RegexOption.IGNORE_CASE)

/** YouTube is refusing requests from this device; see [YouTubeRateLimitGate]. */
private class RateLimitedException(message: String) : Exception(message)

/** Every queried client asked to sign in, which a fresh visitor id can fix. */
private class StaleConfigException : Exception()

private data class YouTubeClient(
    val key: String,
    val id: String,
    val version: String,
    val userAgent: String,
    val context: Map<String, Any>,
    val priority: Int
)

private data class WatchConfig(
    val apiKey: String?,
    val visitorData: String?
)

private data class StreamCandidate(
    val client: String,
    val priority: Int,
    val url: String,
    val score: Double,
    val hasN: Boolean,
    val itag: String,
    val height: Int,
    val fps: Int,
    val ext: String,
    val isDefaultAudioTrack: Boolean = true,
    val codecs: String = ""
)

private data class ManifestBestVariant(
    val url: String,
    val width: Int,
    val height: Int,
    val bandwidth: Long
)

private data class ManifestCandidate(
    val client: String,
    val priority: Int,
    val manifestUrl: String,
    val selectedVariantUrl: String,
    val height: Int,
    val bandwidth: Long
)

private val DEFAULT_HEADERS = mapOf(
    "accept-language" to "en-US,en;q=0.9",
    "user-agent" to DEFAULT_USER_AGENT
)

private val CLIENTS = listOf(
    YouTubeClient(
        key = "visionos",
        id = "101",
        version = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        context = mapOf(
            "clientName" to "VISIONOS",
            "clientVersion" to "1.02",
            "deviceMake" to "Apple",
            "deviceModel" to "RealityDevice17,1",
            "osName" to "visionOS",
            "osVersion" to "26.5.23O471",
            "hl" to "en",
            "gl" to "US"
        ),
        priority = 0
    ),
    YouTubeClient(
        key = "android",
        id = "3",
        version = "20.10.35",
        userAgent = "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
        context = mapOf(
            "clientName" to "ANDROID",
            "clientVersion" to "20.10.35",
            "osName" to "Android",
            "osVersion" to "14",
            "platform" to "MOBILE",
            "androidSdkVersion" to 34,
            "hl" to "en",
            "gl" to "US"
        ),
        priority = 1
    ),
    YouTubeClient(
        key = "ios",
        id = "5",
        version = "20.10.1",
        userAgent = "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
        context = mapOf(
            "clientName" to "IOS",
            "clientVersion" to "20.10.1",
            "deviceModel" to "iPhone16,2",
            "osName" to "iPhone",
            "osVersion" to "17.4.0.21E219",
            "platform" to "MOBILE",
            "hl" to "en",
            "gl" to "US"
        ),
        priority = 2
    )
)

@Singleton
class InAppYouTubeExtractor @Inject constructor() {
    private val gson = Gson()

    private val rejectedFormatsLock = Any()

    private val rejectedFormats =
        LinkedHashMap<Pair<String, Int>, Long>()

    private val rejectedFormatTtlNanos =
        java.util.concurrent.TimeUnit.MINUTES.toNanos(30)

    private fun normalizedItag(value: String): Int? =
        value.toDoubleOrNull()
            ?.takeIf { it > 0 && it == it.toInt().toDouble() }
            ?.toInt()

    private fun pruneRejectedFormats(now: Long) {
        rejectedFormats.entries.removeAll {
            now - it.value >= rejectedFormatTtlNanos
        }
    }

    internal fun recordRejectedFormat(
        videoId: String,
        failedUrl: String
    ) {
        if (!VIDEO_ID_REGEX.matches(videoId)) return

        val uri = runCatching {
            Uri.parse(failedUrl)
        }.getOrNull() ?: return

        val host = uri.host.orEmpty().lowercase()

        if (
            host != "googlevideo.com" &&
            !host.endsWith(".googlevideo.com")
        ) return

        val itag =
            uri.getQueryParameter("itag")
                ?.let(::normalizedItag)
                ?: return

        val now = System.nanoTime()

        synchronized(rejectedFormatsLock) {
            pruneRejectedFormats(now)

            val key = videoId to itag

            rejectedFormats.remove(key)
            rejectedFormats[key] = now

            while (rejectedFormats.size > 128) {
                val oldest =
                    rejectedFormats.keys.firstOrNull()
                        ?: break

                rejectedFormats.remove(oldest)
            }
        }

        Log.w(
            TAG,
            "Recorded rejected format itag=$itag " +
                "video=***${videoId.takeLast(4)}"
        )
    }

    private fun rejectedItagsFor(videoId: String): Set<Int> =
        synchronized(rejectedFormatsLock) {
            pruneRejectedFormats(System.nanoTime())

            rejectedFormats.keys
                .filter { it.first == videoId }
                .map { it.second }
                .toSet()
        }

    // Allows deterministic network tests without altering production requests.
    private var testHttpClient: OkHttpClient? = null
    private var testUrlResolver: (suspend (String) -> String?)? = null

    internal constructor(
        httpClient: OkHttpClient,
        urlResolver: suspend (String) -> String? = { it }
    ) : this() {
        testHttpClient = httpClient
        testUrlResolver = urlResolver
    }

    private val httpClient by lazy {
        testHttpClient ?: OkHttpClient.Builder()
            .dns(com.nuvio.tv.core.network.IPv4FirstDns())
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    // --- Cached watch config (api key + visitor data) ---
    private data class CachedConfig(
        val apiKey: String,
        val visitorData: String?,
        val fetchedAt: Long = System.currentTimeMillis(),
        val ttlMs: Long = CONFIG_TTL_MS
    )

    private val cachedConfig = AtomicReference<CachedConfig?>(null)
    private val configMutex = Mutex()
    private val rateLimitGate = YouTubeRateLimitGate()

    companion object {
        /** How long cached visitor_data stays valid before a proactive refresh. */
        private const val CONFIG_TTL_MS = 3 * 60 * 60 * 1000L // 3 hours

        /** Avoid hammering the watch page when its HTML bootstrap is unavailable. */
        private const val FALLBACK_CONFIG_TTL_MS = 10 * 60 * 1000L // 10 minutes
    }

    /** True while YouTube has asked this process to back off. */
    fun isRateLimited(): Boolean = rateLimitGate.isBlocked()

    /**
     * Returns cached watch config, fetching from watch page only if:
     *  - No cached config exists yet (first call)
     *  - Cache is older than CONFIG_TTL_MS
     *  - [forceRefresh] is true (e.g. after LOGIN_REQUIRED)
     */
    private suspend fun ensureWatchConfig(forceRefresh: Boolean = false): CachedConfig {
        // Fast path: return valid cache without locking
        if (!forceRefresh) {
            val current = cachedConfig.get()
            if (current != null && !isConfigStale(current)) {
                return current
            }
        }

        // Slow path: fetch new config under mutex (only one fetch at a time)
        return configMutex.withLock {
            // Double-check after acquiring lock
            if (!forceRefresh) {
                val current = cachedConfig.get()
                if (current != null && !isConfigStale(current)) {
                    return@withLock current
                }
            }

            Log.d(TAG, "Fetching watch page for visitor_data (forceRefresh=$forceRefresh)")
            val watchUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&hl=en"
            val watchResponse = performRequest(
                url = watchUrl,
                method = "GET",
                headers = DEFAULT_HEADERS
            )
            if (watchResponse.status == HTTP_TOO_MANY_REQUESTS) {
                throw RateLimitedException("watch page returned 429")
            }
            if (!watchResponse.ok) {
                // If we have a stale config, prefer it over failing.
                val stale = cachedConfig.get()
                if (stale != null) {
                    Log.w(TAG, "Watch page failed (${watchResponse.status}), using stale config")
                    return@withLock stale
                }

                // The player API can remain usable after the HTML watch page is challenged.
                // Cache the public fallback key briefly so every trailer does not refetch HTML.
                Log.w(TAG, "Watch page failed (${watchResponse.status}), using fallback key")
                val fallback = CachedConfig(
                    apiKey = FALLBACK_API_KEY,
                    visitorData = null,
                    ttlMs = FALLBACK_CONFIG_TTL_MS
                )
                cachedConfig.set(fallback)
                return@withLock fallback
            }

            val parsed = getWatchConfig(watchResponse.body)
            val apiKey = parsed.apiKey ?: FALLBACK_API_KEY
            val newConfig = CachedConfig(
                apiKey = apiKey,
                visitorData = parsed.visitorData
            )
            cachedConfig.set(newConfig)
            Log.d(TAG, "Watch config cached (visitor=${!parsed.visitorData.isNullOrBlank()})")
            newConfig
        }
    }

    private fun isConfigStale(config: CachedConfig): Boolean {
        return System.currentTimeMillis() - config.fetchedAt > config.ttlMs
    }

    /** Invalidate cached config so next extraction re-fetches watch page. */
    fun invalidateConfig() {
        cachedConfig.set(null)
        Log.d(TAG, "Watch config invalidated")
    }

    suspend fun extractPlaybackSource(youtubeUrl: String): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        if (youtubeUrl.isBlank()) return@withContext null
        if (rateLimitGate.isBlocked()) {
            Log.w(
                TAG,
                "YouTube is rate limiting, skipping extraction for another " +
                    "${rateLimitGate.remainingMs() / 1000}s: ${summarizeUrl(youtubeUrl)}"
            )
            return@withContext null
        }

        Log.d(TAG, "Starting Kotlin extraction for ${summarizeUrl(youtubeUrl)}")
        var source: TrailerPlaybackSource? = null
        try {
            source = try {
                withTimeout(EXTRACTOR_TIMEOUT_MS) {
                    extractPlaybackSourceInternal(youtubeUrl, forceRefreshConfig = false)
                }
            } catch (e: StaleConfigException) {
                // A fresh visitor id only helps when every client explicitly asked for login.
                // Do not blindly double every other failed extraction.
                Log.d(TAG, "Every client asked to sign in, retrying with fresh watch config")
                withTimeout(EXTRACTOR_TIMEOUT_MS) {
                    extractPlaybackSourceInternal(youtubeUrl, forceRefreshConfig = true)
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w(TAG, "Kotlin extractor timed out for $youtubeUrl")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: RateLimitedException) {
            val cooldownMs = rateLimitGate.onRateLimited()
            Log.w(
                TAG,
                "YouTube is rate limiting (${e.message}), pausing extraction for ${cooldownMs / 1000}s"
            )
        } catch (e: StaleConfigException) {
            Log.w(TAG, "Every client still asks to sign in with fresh watch config for $youtubeUrl")
        } catch (error: Exception) {
            Log.w(TAG, "Kotlin extractor failed for $youtubeUrl: ${error.message}")
        }

        if (source == null) {
            Log.w(TAG, "Kotlin extraction returned no playable source for ${summarizeUrl(youtubeUrl)}")
        } else {
            rateLimitGate.onSuccess()
            Log.d(
                TAG,
                "Kotlin extraction success for ${summarizeUrl(youtubeUrl)} " +
                    "(video=${summarizeUrl(source.videoUrl)}, audioPresent=${!source.audioUrl.isNullOrBlank()})"
            )
        }

        source
    }

    private suspend fun extractPlaybackSourceInternal(
        youtubeUrl: String,
        forceRefreshConfig: Boolean
    ): TrailerPlaybackSource? {
        val videoId = extractVideoId(youtubeUrl) ?: return null

        val rejectedItags = rejectedItagsFor(videoId)

        fun formatAllowed(candidate: StreamCandidate): Boolean =
            normalizedItag(candidate.itag) !in rejectedItags

        if (rejectedItags.isNotEmpty()) {
            Log.d(
                TAG,
                "Failure-aware selection: excluding itags=$rejectedItags " +
                    "video=***${videoId.takeLast(4)}"
            )
        }

        val config = ensureWatchConfig(forceRefresh = forceRefreshConfig)
        Log.d(
            TAG,
            "Using config: apiKey=${config.apiKey.take(10)}... visitor=${!config.visitorData.isNullOrBlank()}"
        )

        val progressive = mutableListOf<StreamCandidate>()
        val adaptiveVideo = mutableListOf<StreamCandidate>()
        val adaptiveAudio = mutableListOf<StreamCandidate>()
        val manifestUrls = mutableListOf<Triple<String, Int, String>>()
        val failedAdaptiveVideoUrls = mutableSetOf<String>()
        val failedAdaptiveAudioUrls = mutableSetOf<String>()

        val rejectedPreflightAudioItags = mutableSetOf<String>()
        val rejectedPreflightVideoItags = mutableSetOf<String>()

        // Local to this extraction; never repeatedly validate the
        // same healthy video when considering alternative audio.
        val preflightResults = mutableMapOf<String, Boolean>()
        val pendingClients = CLIENTS.iterator()

        var loginRequiredCount = 0
        var botCheckCount = 0
        var queriedClientCount = 0

        suspend fun queryNextClient() {
            kotlinx.coroutines.yield()
            val client = pendingClients.next()
            queriedClientCount++

            try {
                val playerResponse = fetchPlayerResponse(
                    apiKey = config.apiKey,
                    videoId = videoId,
                    client = client,
                    visitorData = config.visitorData,
                    cookieHeader = null
                )

                val playabilityStatus = playerResponse.mapValue("playabilityStatus")
                val status = playabilityStatus?.stringValue("status")
                if (status == "LOGIN_REQUIRED") {
                    val reason = playabilityStatus?.stringValue("reason").orEmpty()
                    when {
                        BOT_CHECK_REGEX.containsMatchIn(reason) -> {
                            botCheckCount++
                            Log.w(TAG, "Client ${client.key}: bot check ($reason)")
                        }

                        AGE_CHECK_REGEX.containsMatchIn(reason) ->
                            Log.d(TAG, "Client ${client.key}: age restricted")

                        else -> {
                            loginRequiredCount++
                            Log.w(
                                TAG,
                                "Client ${client.key}: LOGIN_REQUIRED (visitor may be stale)"
                            )
                        }
                    }
                    return
                }

                if (status != null && status != "OK") return

                val streamingData = playerResponse.mapValue("streamingData") ?: return

                // Record HLS URLs, but do NOT download manifests here.
                // Adaptive playback gets the first chance.
                streamingData.stringValue("hlsManifestUrl")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { manifestUrls += Triple(client.key, client.priority, it) }

                for (format in streamingData.listMapValue("formats")) {
                    val url = format.stringValue("url") ?: continue
                    val mimeType = format.stringValue("mimeType").orEmpty()
                    if (!mimeType.contains("video/") && mimeType.isNotBlank()) continue

                    val height = (
                        format.numberValue("height")
                            ?: parseQualityLabel(format.stringValue("qualityLabel"))?.toDouble()
                            ?: 0.0
                        ).toInt()
                    val fps = (format.numberValue("fps") ?: 0.0).toInt()
                    val bitrate =
                        format.numberValue("bitrate")
                            ?: format.numberValue("averageBitrate")
                            ?: 0.0

                    progressive += StreamCandidate(
                        client = client.key,
                        priority = client.priority,
                        url = url,
                        score = videoScore(height, fps, bitrate),
                        hasN = hasNParam(url),
                        itag = format.stringValue("itag").orEmpty(),
                        height = height,
                        fps = fps,
                        ext = if (mimeType.contains("webm")) "webm" else "mp4",
                        codecs = parseCodecs(mimeType)
                    )
                }

                for (format in streamingData.listMapValue("adaptiveFormats")) {
                    val url = format.stringValue("url") ?: continue
                    val mimeType = format.stringValue("mimeType").orEmpty()
                    val hasVideo = mimeType.contains("video/")
                    val hasAudio =
                        mimeType.contains("audio/") || mimeType.startsWith("audio/")

                    if (hasVideo) {
                        val height = (
                            format.numberValue("height")
                                ?: parseQualityLabel(format.stringValue("qualityLabel"))?.toDouble()
                                ?: 0.0
                            ).toInt()
                        val fps = (format.numberValue("fps") ?: 0.0).toInt()
                        val bitrate =
                            format.numberValue("bitrate")
                                ?: format.numberValue("averageBitrate")
                                ?: 0.0

                        adaptiveVideo += StreamCandidate(
                            client = client.key,
                            priority = client.priority,
                            url = url,
                            score = videoScore(height, fps, bitrate),
                            hasN = hasNParam(url),
                            itag = format.stringValue("itag").orEmpty(),
                            height = height,
                            fps = fps,
                            ext = if (mimeType.contains("webm")) "webm" else "mp4",
                            codecs = parseCodecs(mimeType)
                        )
                    } else if (hasAudio) {
                        val bitrate =
                            format.numberValue("bitrate")
                                ?: format.numberValue("averageBitrate")
                                ?: 0.0
                        val asr = format.numberValue("audioSampleRate") ?: 0.0
                        val isDefaultAudioTrack =
                            format.mapValue("audioTrack")
                                ?.booleanValue("audioIsDefault") ?: true

                        adaptiveAudio += StreamCandidate(
                            client = client.key,
                            priority = client.priority,
                            url = url,
                            score = audioScore(bitrate, asr),
                            hasN = hasNParam(url),
                            itag = format.stringValue("itag").orEmpty(),
                            height = 0,
                            fps = 0,
                            ext = if (mimeType.contains("webm")) "webm" else "m4a",
                            isDefaultAudioTrack = isDefaultAudioTrack
                        )
                    }
                }
            } catch (e: RateLimitedException) {
                throw e
            } catch (error: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Client ${client.key} failed: ${error.message}")
                }
            }
        }

        fun selectableVideoCandidates(): List<StreamCandidate> {
            val remaining = adaptiveVideo.filter {
                it.url !in failedAdaptiveVideoUrls &&
                    it.itag !in rejectedPreflightVideoItags &&
                    formatAllowed(it)
            }
            val decodable = remaining.filter { isDecodableByDevice(it.codecs) }

            if (decodable.size != remaining.size) {
                Log.d(
                    TAG,
                    "Dropped ${remaining.size - decodable.size} undecodable video candidates of ${remaining.size}"
                )
            }

            return decodable.ifEmpty { remaining }
        }

        fun chooseBestVideo(): StreamCandidate? {
            val selectableVideo = selectableVideoCandidates()
            val preferred =
                pickBestForClient(
                    selectableVideo,
                    PREFERRED_SEPARATE_CLIENT
                ) ?: return null

            val highLevelAvc =
                (preferred.codecs.startsWith("avc1") ||
                    preferred.codecs.startsWith("avc3")) &&
                    ((avcLevelConstant(preferred.codecs) ?: 0) >= 16384)

            if (!highLevelAvc) return preferred

            val equivalentNonAvc =
                sortCandidates(selectableVideo)
                    .firstOrNull { candidate ->
                        candidate.height == preferred.height &&
                            candidate.fps >= preferred.fps &&
                            !candidate.codecs.startsWith("avc1") &&
                            !candidate.codecs.startsWith("avc3")
                    }

            if (equivalentNonAvc != null) {
                Log.d(
                    TAG,
                    "COMPAT_EQUIVALENT replacing " +
                        "client=${preferred.client} itag=${preferred.itag} " +
                        "h=${preferred.height} fps=${preferred.fps} " +
                        "codecs=${preferred.codecs} with " +
                        "client=${equivalentNonAvc.client} " +
                        "itag=${equivalentNonAvc.itag} " +
                        "h=${equivalentNonAvc.height} " +
                        "fps=${equivalentNonAvc.fps} " +
                        "codecs=${equivalentNonAvc.codecs}"
                )
                return equivalentNonAvc
            }

            return preferred
        }

        fun shouldKeepLookingForCompatibilityAlternative(): Boolean {
            if (!pendingClients.hasNext()) return false

            val selectableVideo = selectableVideoCandidates()
            val preferred =
                pickBestForClient(
                    selectableVideo,
                    PREFERRED_SEPARATE_CLIENT
                ) ?: return false

            val highLevelAvc =
                (preferred.codecs.startsWith("avc1") ||
                    preferred.codecs.startsWith("avc3")) &&
                    ((avcLevelConstant(preferred.codecs) ?: 0) >= 16384)

            if (!highLevelAvc) return false

            val equivalentExists =
                selectableVideo.any { candidate ->
                    candidate.height == preferred.height &&
                        candidate.fps >= preferred.fps &&
                        !candidate.codecs.startsWith("avc1") &&
                        !candidate.codecs.startsWith("avc3")
                }

            return !equivalentExists
        }

        fun chooseBestAudio(): StreamCandidate? =
            pickBestForClient(
                adaptiveAudio.filter {
                    it.url !in failedAdaptiveAudioUrls &&
                        it.itag !in rejectedPreflightAudioItags &&
                        formatAllowed(it)
                },
                PREFERRED_SEPARATE_CLIENT
            )

        fun hasCompleteAdaptivePair(): Boolean =
            chooseBestVideo() != null && chooseBestAudio() != null

        suspend fun tryAdaptive(): TrailerPlaybackSource? {
            // Try other already-known candidates before asking another client.
            while (true) {
                val bestVideo = chooseBestVideo() ?: return null
                val bestAudio = chooseBestAudio() ?: return null

                Log.d(
                    TAG,
                    "SELECTED video itag=${bestVideo.itag} " +
                        "h=${bestVideo.height} codecs=${bestVideo.codecs} " +
                        "client=${bestVideo.client} | audio itag=${bestAudio.itag} " +
                        "audioClient=${bestAudio.client}"
                )

                val resolvedVideo = resolveReachableUrl(bestVideo.url)
                if (resolvedVideo == null) {
                    failedAdaptiveVideoUrls += bestVideo.url
                    continue
                }

                val resolvedAudio = resolveReachableUrl(bestAudio.url)
                if (resolvedAudio == null) {
                    failedAdaptiveAudioUrls += bestAudio.url
                    continue
                }

                // Validate both streams concurrently, before
                // handing either URL to the player.
                val (videoAccepted, audioAccepted) = coroutineScope {
                    val videoValidation = async {
                        preflightResults[resolvedVideo]
                            ?: validateTrailerRanges(
                                resolvedVideo,
                                audio = false
                            )
                    }

                    val audioValidation = async {
                        preflightResults[resolvedAudio]
                            ?: validateTrailerRanges(
                                resolvedAudio,
                                audio = true
                            )
                    }

                    videoValidation.await() to
                        audioValidation.await()
                }

                preflightResults[resolvedVideo] = videoAccepted
                preflightResults[resolvedAudio] = audioAccepted

                if (!videoAccepted) {
                    failedAdaptiveVideoUrls += bestVideo.url
                    rejectedPreflightVideoItags += bestVideo.itag

                    Log.w(
                        TAG,
                        "Preflight rejected video itag=${bestVideo.itag}"
                    )
                }

                if (!audioAccepted) {
                    failedAdaptiveAudioUrls += bestAudio.url
                    rejectedPreflightAudioItags += bestAudio.itag

                    Log.w(
                        TAG,
                        "Preflight rejected audio itag=${bestAudio.itag}"
                    )
                }

                if (!videoAccepted || !audioAccepted) {
                    // Resolve a different format of this same video
                    // before playback ever begins.
                    continue
                }

                return TrailerPlaybackSource(
                    videoUrl = resolvedVideo,
                    audioUrl = resolvedAudio
                )
            }
        }

        /*
         * Query clients lazily in priority order:
         * visionOS -> Android -> iOS.
         *
         * The common path stops after visionOS if it provides a usable adaptive
         * pair. Android/iOS are queried only if the preferred source is absent,
         * unreachable, or we need the existing non-AVC compatibility escape hatch.
         */
        while (pendingClients.hasNext()) {
            queryNextClient()

            if (!hasCompleteAdaptivePair()) continue

            if (shouldKeepLookingForCompatibilityAlternative()) {
                Log.d(
                    TAG,
                    "Preferred stream is high-level AVC; checking next client for equivalent non-AVC"
                )
                continue
            }

            tryAdaptive()?.let { return it }
        }

        val noStreams =
            manifestUrls.isEmpty() &&
                progressive.isEmpty() &&
                adaptiveVideo.isEmpty() &&
                adaptiveAudio.isEmpty()

        if (noStreams && botCheckCount > 0) {
            throw RateLimitedException(
                "$botCheckCount of $queriedClientCount queried clients hit the bot check"
            )
        }

        if (
            queriedClientCount == CLIENTS.size &&
            loginRequiredCount == CLIENTS.size
        ) {
            Log.w(
                TAG,
                "All ${CLIENTS.size} clients returned LOGIN_REQUIRED, invalidating config"
            )
            invalidateConfig()
            throw StaleConfigException()
        }

        if (noStreams) return null

        // One final adaptive attempt after all useful clients have been queried.
        tryAdaptive()?.let { return it }

        /*
         * Adaptive failed. Only now download HLS manifests.
         * This removes an unnecessary network request from the normal autoplay path.
         */
        var bestManifest: ManifestCandidate? = null
        for ((clientKey, priority, manifestUrl) in manifestUrls) {
            try {
                val variant = parseHlsManifest(manifestUrl) ?: continue
                val candidate = ManifestCandidate(
                    client = clientKey,
                    priority = priority,
                    manifestUrl = manifestUrl,
                    selectedVariantUrl = variant.url,
                    height = variant.height,
                    bandwidth = variant.bandwidth
                )

                if (
                    bestManifest == null ||
                    candidate.height > bestManifest.height ||
                    (
                        candidate.height == bestManifest.height &&
                            candidate.bandwidth > bestManifest.bandwidth
                        )
                ) {
                    bestManifest = candidate
                }
            } catch (e: RateLimitedException) {
                throw e
            } catch (error: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Manifest parse failed: ${error.message}")
                }
            }
        }

        if (bestManifest != null) {
            return TrailerPlaybackSource(
                videoUrl = bestManifest.manifestUrl,
                audioUrl = null
            )
        }

        // Last resort: combined progressive source.
        val allowedProgressive =
            progressive.filter { formatAllowed(it) }

        val bestProgressive =
            sortCandidates(
                allowedProgressive
                    .filter { isDecodableByDevice(it.codecs) }
                    .ifEmpty { allowedProgressive }
            ).firstOrNull()

        val resolvedProgressive =
            bestProgressive?.url?.let { resolveReachableUrl(it) }

        return resolvedProgressive?.let {
            TrailerPlaybackSource(
                videoUrl = it,
                audioUrl = null
            )
        }
    }

    private fun extractVideoId(input: String): String? {
        val trimmed = input.trim()
        if (VIDEO_ID_REGEX.matches(trimmed)) return trimmed

        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }

        return runCatching {
            val uri = Uri.parse(normalized)
            val host = uri.host?.lowercase().orEmpty()
            if (host.endsWith("youtu.be")) {
                val id = uri.pathSegments.firstOrNull()
                if (!id.isNullOrBlank() && VIDEO_ID_REGEX.matches(id)) {
                    return id
                }
            }

            val queryId = uri.getQueryParameter("v")
            if (!queryId.isNullOrBlank() && VIDEO_ID_REGEX.matches(queryId)) {
                return queryId
            }

            val segments = uri.pathSegments
            if (segments.size >= 2) {
                val first = segments[0]
                val second = segments[1]
                if ((first == "embed" || first == "shorts" || first == "live") && VIDEO_ID_REGEX.matches(second)) {
                    return second
                }
            }

            null
        }.getOrNull()
    }

    private fun getWatchConfig(html: String): WatchConfig {
        val apiKey = API_KEY_REGEX.find(html)?.groupValues?.getOrNull(1)
        val visitorData = VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)
        return WatchConfig(apiKey = apiKey, visitorData = visitorData)
    }

    private fun fetchPlayerResponse(
        apiKey: String,
        videoId: String,
        client: YouTubeClient,
        visitorData: String?,
        cookieHeader: String?
    ): Map<*, *> {
        val endpoint = "https://www.youtube.com/youtubei/v1/player?key=${Uri.encode(apiKey)}"

        val headers = buildMap {
            putAll(DEFAULT_HEADERS)
            put("content-type", "application/json")
            put("origin", "https://www.youtube.com")
            put("x-youtube-client-name", client.id)
            put("x-youtube-client-version", client.version)
            put("user-agent", client.userAgent)
            if (!visitorData.isNullOrBlank()) put("x-goog-visitor-id", visitorData)
            if (!cookieHeader.isNullOrBlank()) put("cookie", cookieHeader)
        }

        val payload = buildMap<String, Any> {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put("context", mapOf("client" to client.context))
            put("playbackContext", mapOf(
                "contentPlaybackContext" to mapOf("html5Preference" to "HTML5_PREF_WANTS")
            ))
        }

        val response = performRequest(
            url = endpoint,
            method = "POST",
            headers = headers,
            body = gson.toJson(payload)
        )
        if (response.status == HTTP_TOO_MANY_REQUESTS) {
            throw RateLimitedException("player API ${client.key} returned 429")
        }
        if (!response.ok) {
            throw IllegalStateException("player API ${client.key} failed (${response.status})")
        }

        val parsed = gson.fromJson(response.body, Map::class.java)
        return parsed ?: emptyMap<String, Any>()
    }

    private fun parseHlsManifest(manifestUrl: String): ManifestBestVariant? {
        val response = performRequest(
            url = manifestUrl,
            method = "GET",
            headers = DEFAULT_HEADERS
        )
        if (response.status == HTTP_TOO_MANY_REQUESTS) {
            throw RateLimitedException("HLS manifest returned 429")
        }
        if (!response.ok) {
            throw IllegalStateException("Failed to fetch HLS manifest (${response.status})")
        }

        val lines = response.body
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()

        var bestVariant: ManifestBestVariant? = null

        for (i in lines.indices) {
            val line = lines[i]
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue

            val attrs = parseHlsAttributeList(line)
            val nextLine = lines.getOrNull(i + 1) ?: continue
            if (nextLine.startsWith("#")) continue

            val resolution = attrs["RESOLUTION"].orEmpty()
            val (width, height) = parseResolution(resolution)
            val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L

            val candidate = ManifestBestVariant(
                url = absolutizeUrl(manifestUrl, nextLine),
                width = width,
                height = height,
                bandwidth = bandwidth
            )

            if (
                bestVariant == null ||
                candidate.height > bestVariant.height ||
                (candidate.height == bestVariant.height && candidate.bandwidth > bestVariant.bandwidth) ||
                (
                    candidate.height == bestVariant.height &&
                        candidate.bandwidth == bestVariant.bandwidth &&
                        candidate.width > bestVariant.width
                    )
            ) {
                bestVariant = candidate
            }
        }

        return bestVariant
    }

    private fun parseHlsAttributeList(line: String): Map<String, String> {
        val index = line.indexOf(':')
        if (index == -1) return emptyMap()

        val raw = line.substring(index + 1)
        val out = LinkedHashMap<String, String>()
        val key = StringBuilder()
        val value = StringBuilder()
        var inKey = true
        var inQuote = false

        for (ch in raw) {
            if (inKey) {
                if (ch == '=') {
                    inKey = false
                } else {
                    key.append(ch)
                }
                continue
            }

            if (ch == '"') {
                inQuote = !inQuote
                continue
            }

            if (ch == ',' && !inQuote) {
                val k = key.toString().trim()
                if (k.isNotEmpty()) {
                    out[k] = value.toString().trim()
                }
                key.clear()
                value.clear()
                inKey = true
                continue
            }

            value.append(ch)
        }

        val lastKey = key.toString().trim()
        if (lastKey.isNotEmpty()) {
            out[lastKey] = value.toString().trim()
        }

        return out
    }

    private fun parseResolution(raw: String): Pair<Int, Int> {
        val parts = raw.split('x')
        if (parts.size != 2) return 0 to 0
        val width = parts[0].toIntOrNull() ?: 0
        val height = parts[1].toIntOrNull() ?: 0
        return width to height
    }

    private fun parseQualityLabel(label: String?): Int? {
        if (label.isNullOrBlank()) return null
        val match = QUALITY_LABEL_REGEX.find(label) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()
    }

    private fun hasNParam(url: String): Boolean {
        return runCatching {
            !Uri.parse(url).getQueryParameter("n").isNullOrBlank()
        }.getOrDefault(false)
    }

    /*
     * Some uploads tag every AVC rung as level 6.2 (the 8K tier), which most
     * TV boxes reject. The stream resolves fine, then the decoder discards
     * every frame -- no first frame, no expansion, no audio, and ExoPlayer
     * never treats it as fatal so nothing retries. Drop what the device
     * cannot decode before ranking; equal-resolution VP9/AV1 rungs remain.
     */
    private val codecSupportCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun parseCodecs(mimeType: String): String {
        val raw = mimeType.substringAfter("codecs=", "")
        if (raw.isBlank()) return ""
        return raw.trim().trim('"').split(",").firstOrNull().orEmpty().trim().trim('"').lowercase()
    }

    private fun isDecodableByDevice(codecs: String): Boolean {
        if (codecs.isBlank()) return true
        return codecSupportCache.getOrPut(codecs) { computeDecodable(codecs) }
    }

    private fun computeDecodable(codecs: String): Boolean {
        val mime = when {
            codecs.startsWith("avc1") || codecs.startsWith("avc3") -> "video/avc"
            codecs.startsWith("vp9") || codecs.startsWith("vp09") -> "video/x-vnd.on2.vp9"
            codecs.startsWith("av01") -> "video/av01"
            codecs.startsWith("hev1") || codecs.startsWith("hvc1") -> "video/hevc"
            else -> return true
        }
        val requiredLevel = if (mime == "video/avc") avcLevelConstant(codecs) else null

        var found = false
        var deviceMaxLevel = 0
        val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
        for (info in list.codecInfos) {
            if (info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue
            found = true
            if (requiredLevel == null) break
            val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
            for (pl in caps.profileLevels) {
                if (pl.level > deviceMaxLevel) deviceMaxLevel = pl.level
            }
        }

        if (!found) {
            Log.d(TAG, "No decoder for " + mime + " (codecs=" + codecs + ")")
            return false
        }
        if (requiredLevel == null) return true
        val ok = deviceMaxLevel >= requiredLevel
        if (!ok) {
            Log.d(TAG, "Level unsupported: codecs=" + codecs + " needs=" + requiredLevel +
                " deviceMax=" + deviceMaxLevel)
        }
        return ok
    }

    private fun avcLevelConstant(codecs: String): Int? {
        val suffix = codecs.substringAfter('.', "")
        if (suffix.length < 6) return null
        val levelIdc = suffix.takeLast(2).toIntOrNull(16) ?: return null
        return when (levelIdc) {
            10 -> 1
            11 -> 4
            12 -> 8
            13 -> 16
            20 -> 32
            21 -> 64
            22 -> 128
            30 -> 256
            31 -> 512
            32 -> 1024
            40 -> 2048
            41 -> 4096
            42 -> 8192
            50 -> 16384
            51 -> 32768
            52 -> 65536
            60 -> 131072
            61 -> 262144
            62 -> 524288
            else -> null
        }
    }

    private fun videoScore(height: Int, fps: Int, bitrate: Double): Double {
        return height * 1_000_000_000.0 + fps * 1_000_000.0 + bitrate
    }

    private fun audioScore(bitrate: Double, audioSampleRate: Double): Double {
        return bitrate * 1_000_000.0 + audioSampleRate
    }

    private fun sortCandidates(items: List<StreamCandidate>): List<StreamCandidate> {
        return items.sortedWith(
            compareBy<StreamCandidate> { if (it.isDefaultAudioTrack) 0 else 1 }
                .thenByDescending { it.score }
                .thenBy { if (it.hasN) 1 else 0 }
                .thenBy { containerPreference(it.ext) }
                .thenBy { it.priority }
        )
    }

    private fun containerPreference(ext: String): Int {
        return when (ext.lowercase()) {
            "mp4", "m4a" -> 0
            "webm" -> 1
            else -> 2
        }
    }

    private fun pickBestForClient(items: List<StreamCandidate>, clientKey: String): StreamCandidate? {
        val sameClient = items.filter { it.client == clientKey }
        if (sameClient.isNotEmpty()) {
            return sortCandidates(sameClient).firstOrNull()
        }
        return sortCandidates(items).firstOrNull()
    }

    /**
     * Probes CDN nodes for the given googlevideo URL and returns the first reachable one.
     * Returns null if no CDN node responds successfully (all return 403/timeout).
     */
    private suspend fun resolveReachableUrl(url: String): String? {
        testUrlResolver?.let { return it(url) }
        if (!url.contains("googlevideo.com")) return url
        val uri = Uri.parse(url)
        val mnParam = uri.getQueryParameter("mn") ?: return url
        val servers = mnParam.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (servers.size < 2) return url

        val candidates = mutableListOf(url)
        for (server in servers) {
            val mviIndex = servers.indexOf(server)
            val altHost = uri.host?.replaceFirst(
                Regex("^rr\\d+---"),
                "rr${mviIndex + 1}---"
            )?.replaceFirst(
                Regex("sn-[a-z0-9]+-[a-z0-9]+"),
                server
            ) ?: continue
            if (altHost == uri.host) continue
            candidates += url.replace(uri.host!!, altHost)
        }

        if (candidates.size == 1) {
            // Single candidate — verify it's reachable
            return if (isUrlReachable(candidates[0])) candidates[0] else null
        }

        return coroutineScope {
            val result = CompletableDeferred<String?>()

            val remaining =
                java.util.concurrent.atomic.AtomicInteger(
                    candidates.size
                )

            val jobs = candidates.map { candidate ->
                launch {
                    try {
                        if (isUrlReachable(candidate)) {
                            result.complete(candidate)
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            result.complete(null)
                        }
                    }
                }
            }

            try {
                withTimeoutOrNull(2_000L) {
                    result.await()
                }
            } finally {
                jobs.forEach { it.cancel() }
            }
        }
    }

    // A singleton extractor shares this limit across all
    // simultaneous trailer-resolution callers.
    private val probePermits = Semaphore(3)

    private val probeClient by lazy {
        OkHttpClient.Builder()
            .dns(com.nuvio.tv.core.network.IPv4FirstDns())
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private enum class ProbeVerdict {
        ACCEPTED,
        REJECTED,
        INCONCLUSIVE
    }

    private suspend fun probeRange(
        url: String,
        range: TrailerProbeRange,
        strict: Boolean
    ): ProbeVerdict {
        return withTimeoutOrNull(1_500L) {
            probePermits.withPermit {
                suspendCancellableCoroutine<ProbeVerdict> { continuation ->
                    val request = Request.Builder()
                        .url(url)
                        .get()
                        .headers(buildHeaders(DEFAULT_HEADERS))
                        .header("Accept-Encoding", "identity")
                        .header(
                            "Range",
                            "bytes=${range.start}-${range.endInclusive}"
                        )
                        .build()

                    val call = probeClient.newCall(request)

                    continuation.invokeOnCancellation {
                        call.cancel()
                    }

                    call.enqueue(
                        object : okhttp3.Callback {
                            override fun onFailure(
                                call: okhttp3.Call,
                                e: java.io.IOException
                            ) {
                                if (continuation.isActive) {
                                    continuation.resume(
                                        ProbeVerdict.INCONCLUSIVE
                                    )
                                }
                            }

                            override fun onResponse(
                                call: okhttp3.Call,
                                response: okhttp3.Response
                            ) {
                                val verdict = response.use {
                                    when {
                                        it.code == 403 ||
                                            it.code == 416 ->
                                            ProbeVerdict.REJECTED

                                        !strict &&
                                            (
                                                it.code == 200 ||
                                                it.code == 206
                                            ) ->
                                            ProbeVerdict.ACCEPTED

                                        it.code == 206 ->
                                            if (
                                                trailerContentRangeMatches(
                                                    it.header("Content-Range"),
                                                    range
                                                )
                                            ) {
                                                ProbeVerdict.ACCEPTED
                                            } else {
                                                ProbeVerdict.REJECTED
                                            }

                                        strict && it.code == 200 ->
                                            ProbeVerdict.REJECTED

                                        else ->
                                            ProbeVerdict.INCONCLUSIVE
                                    }
                                }

                                if (continuation.isActive) {
                                    continuation.resume(verdict)
                                }
                            }
                        }
                    )
                }
            }
        } ?: ProbeVerdict.INCONCLUSIVE
    }

    private suspend fun isUrlReachable(url: String): Boolean =
        probeRange(
            url,
            TrailerProbeRange(0L, 0L),
            strict = false
        ) == ProbeVerdict.ACCEPTED

    private suspend fun validateTrailerRanges(
        url: String,
        audio: Boolean
    ): Boolean {
        // Existing deterministic extractor tests supply their
        // own resolver and must never make real CDN requests.
        if (testUrlResolver != null) return true

        val uri = Uri.parse(url)
        val host = uri.host.orEmpty().lowercase()

        if (
            host != "googlevideo.com" &&
            !host.endsWith(".googlevideo.com")
        ) return true

        val contentLength =
            uri.getQueryParameter("clen")
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: return true

        val ranges =
            trailerValidationRanges(contentLength, audio)

        if (ranges.isEmpty()) return true

        val verdicts = coroutineScope {
            ranges.map { range ->
                async {
                    probeRange(url, range, strict = true)
                }
            }.map { it.await() }
        }

        val rejectedIndex =
            verdicts.indexOf(ProbeVerdict.REJECTED)

        if (rejectedIndex >= 0) {
            val rejected = ranges[rejectedIndex]

            Log.w(
                TAG,
                "Trailer preflight rejected " +
                    "itag=${uri.getQueryParameter("itag")} " +
                    "range=${rejected.start}-${rejected.endInclusive}"
            )

            return false
        }

        // A transient timeout isn't proof that the format is
        // defective. Retain the normal playback recovery path
        // instead of blocking autoplay indefinitely.
        Log.d(
            TAG,
            "Trailer preflight " +
                "itag=${uri.getQueryParameter("itag")} " +
                "accepted=${verdicts.count { it == ProbeVerdict.ACCEPTED }} " +
                "inconclusive=${verdicts.count { it == ProbeVerdict.INCONCLUSIVE }}"
        )

        return true
    }

    private fun absolutizeUrl(baseUrl: String, maybeRelative: String): String {
        return runCatching {
            URL(URL(baseUrl), maybeRelative).toString()
        }.getOrElse { maybeRelative }
    }

    private fun summarizeUrl(url: String): String {
        return runCatching {
            val parsed = URL(url)
            val host = parsed.host ?: "unknown-host"
            val path = parsed.path ?: "/"
            "$host$path"
        }.getOrDefault(url.take(80))
    }

    private fun performRequest(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String? = null
    ): RequestResponse {
        val requestBuilder = Request.Builder()
            .url(url)
            .headers(buildHeaders(headers))

        when (method.uppercase()) {
            "POST" -> requestBuilder.post((body ?: "").toRequestBody())
            "PUT" -> requestBuilder.put((body ?: "").toRequestBody())
            "DELETE" -> requestBuilder.delete()
            else -> requestBuilder.get()
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            return RequestResponse(
                ok = response.isSuccessful,
                status = response.code,
                statusText = response.message,
                url = response.request.url.toString(),
                body = response.body?.string().orEmpty()
            )
        }
    }

    private fun buildHeaders(source: Map<String, String>): Headers {
        val headers = Headers.Builder()
        source.forEach { (name, value) ->
            if (!name.equals("Accept-Encoding", ignoreCase = true)) {
                headers.add(name, value)
            }
        }
        if (source.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            headers.add("User-Agent", DEFAULT_USER_AGENT)
        }
        return headers.build()
    }

    /**
     * Search YouTube for the best validated trailer/promo candidate.
     * Used only as a fallback when TMDB has no trailer candidates for a title.
     *
     * TV searches use media type, year, and an already-known network when
     * available so ambiguous names do not blindly inherit YouTube's first hit.
     */
    suspend fun searchForTrailerVideoId(
        title: String,
        year: String?,
        type: String? = null,
        network: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (rateLimitGate.isBlocked()) {
            Log.w(TAG, "YouTube is rate limiting; skipping title-search fallback for '$title'")
            return@withContext null
        }
        try {
            val normalizedType = type?.trim()?.lowercase()
            val isTv =
                normalizedType in setOf(
                    "tv",
                    "series",
                    "show",
                    "tvshow"
                )
            val isMovie = normalizedType == "movie"
            val queryNetwork =
                network
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }

            val query = buildString {
                append(title)
                if (!year.isNullOrBlank()) append(" $year")
                if (isTv) {
                    if (queryNetwork != null) append(" $queryNetwork")
                    append(" season 1 official trailer")
                } else if (isMovie) {
                    append(" movie official trailer")
                } else {
                    append(" official trailer")
                }
            }
            val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://www.youtube.com/results?search_query=$encodedQuery"

            val request = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", DEFAULT_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()

            val html = httpClient.newCall(request).execute().use { response ->
                if (response.code == HTTP_TOO_MANY_REQUESTS) {
                    val cooldownMs = rateLimitGate.onRateLimited()
                    Log.w(TAG, "YouTube search returned 429; backing off for ${cooldownMs / 1000}s")
                    return@withContext null
                }
                if (!response.isSuccessful) {
                    Log.w(TAG, "YouTube search failed (${response.code}) for: $query")
                    return@withContext null
                }
                response.body?.string() ?: return@withContext null
            }

            if (
                html.contains("confirm you're not a bot", ignoreCase = true) ||
                html.contains("unusual traffic", ignoreCase = true)
            ) {
                val cooldownMs = rateLimitGate.onRateLimited()
                Log.w(TAG, "YouTube search returned a bot challenge; backing off for ${cooldownMs / 1000}s")
                return@withContext null
            }

            // YouTube serves ytInitialData in one of two shapes depending on the
            // response variant: (a) a hex-escaped single-quote JS string
            // (ytInitialData = '...'), or (b) a plain JS object (ytInitialData = {...}).
            // Older code only handled (a); when YouTube serves (b) we must isolate the
            // JSON object, otherwise we fall through to raw 1MB+ HTML where videoIds and
            // renderers are too far apart to pair correctly (every candidate gets dropped).
            val rawDataMatch = Regex("ytInitialData = '(.*?)';", RegexOption.DOT_MATCHES_ALL).find(html)
            val plainObjectMatch = if (rawDataMatch == null) {
                Regex("ytInitialData\\s*=\\s*(\\{.*?\\})\\s*;\\s*</script>", RegexOption.DOT_MATCHES_ALL).find(html)
                    ?: Regex("var ytInitialData\\s*=\\s*(\\{.*?\\})\\s*;", RegexOption.DOT_MATCHES_ALL).find(html)
            } else null
            val searchableHtml = if (plainObjectMatch != null) {
                Log.d(TAG, "Using plain-object ytInitialData for search")
                plainObjectMatch.groupValues[1]
            } else if (rawDataMatch != null) {
                // Decode \xNN hex escapes to readable characters
                val raw = rawDataMatch.groupValues[1]
                val sb = StringBuilder()
                var i = 0
                while (i < raw.length) {
                    if (i + 3 < raw.length && raw[i] == '\\' && raw[i + 1] == 'x') {
                        val hex = raw.substring(i + 2, i + 4)
                        sb.append(hex.toInt(16).toChar())
                        i += 4
                    } else {
                        sb.append(raw[i])
                        i++
                    }
                }
                sb.toString()
            } else html
val videoIdRegex = Regex("\"videoId\":\"([a-zA-Z0-9_-]{11})\"")
            // Container-agnostic extraction. YouTube serves different structures by
            // client: desktop uses "videoRenderer" + "title":{"runs"}, mobile uses
            // "videoWithContextRenderer" + "headline":{"runs"}. Rather than depend on a
            // container name (which varies and broke extraction before), pair each
            // videoId with the NEAREST PRECEDING title/headline run. Reads both field
            // names so it works on whatever variant the device receives.
            val titleRunRegex = Regex("\"(?:headline|title)\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*?)\"")
            val shortsIndicators = listOf("reelWatchEndpoint", "shortsLockupViewModel", "\"shorts\"")

            // Curated set: "trailer" plus real-world misspellings. Hard set (not fuzzy)
            // so lookalikes like "trainer"/"trawler" can never false-positive.
            val trailerVariants = setOf(
                "trailer", "trialer", "traler", "trailor", "trailerr", "traeler", "trailr"
            )
            val tvPromoVariants = setOf(
                "promo", "preview", "teaser"
            )

            fun normalizeForMatch(s: String): String =
                s.replace("\\u0026", "&")
                    .lowercase()
                    .replace(Regex("[^a-z0-9]+"), " ")
                    .trim()

            fun hasTrailerWord(normalized: String): Boolean =
                normalized.split(" ").any { it in trailerVariants }

            fun hasTvPromoWord(normalized: String): Boolean =
                normalized
                    .split(" ")
                    .any { it in trailerVariants || it in tvPromoVariants }

            fun containsNormalizedPhrase(
                normalizedText: String,
                normalizedPhrase: String
            ): Boolean {
                if (normalizedPhrase.isBlank()) return false
                return " $normalizedText ".contains(" $normalizedPhrase ")
            }

            val normalizedTitle = normalizeForMatch(title)
            val normalizedNetwork = normalizeForMatch(network.orEmpty())
            val normalizedYear =
                year
                    ?.trim()
                    ?.takeIf { it.matches(Regex("\\d{4}")) }

            /*
             * Single meaningful-word TV titles are especially ambiguous:
             * "Conan", "Survivor", "The Bear", etc. Do not accept a generic
             * title hit for these unless year or network corroborates identity.
             */
            val titleIdentityWords =
                normalizedTitle
                    .split(" ")
                    .filter { it.isNotBlank() }
                    .filterNot { it in setOf("the", "a", "an") }

            val ambiguousTvTitle =
                isTv && titleIdentityWords.size <= 1

            val ambiguousMovieTitle =
                isMovie && titleIdentityWords.size <= 2

            // All title/headline run positions, in document order.
            val titlePositions = titleRunRegex.findAll(searchableHtml)
                .map { it.range.first to it.groupValues[1] }
                .toList()

            var candidateCount = 0
            var selectedId: String? = null
            var selectedTitle: String? = null
            var selectedTier = Int.MIN_VALUE
            val seen = HashSet<String>()

            for (idMatch in videoIdRegex.findAll(searchableHtml)) {
                val id = idMatch.groupValues[1]
                if (!seen.add(id)) continue
                val idPos = idMatch.range.first
                // Nearest title/headline whose position precedes this videoId.
                val prior = titlePositions.lastOrNull { it.first < idPos } ?: continue
                val (titlePos, rawTitle) = prior
                // If a Shorts marker sits between that title and this videoId, the id
                // belongs to a Shorts shelf, not this result — skip.
                val between = searchableHtml.substring(titlePos, idPos)
                if (shortsIndicators.any { it in between }) continue

                // The TV selector below was validated against the first 20
                // YouTube results. Do not let increasingly remote search results
                // override a strong early match.
                if ((isTv || ambiguousMovieTitle) && candidateCount >= 20) break
                candidateCount++

                val normalizedResult = normalizeForMatch(rawTitle)
                val resultWords =
                    normalizedResult
                        .split(" ")
                        .filter { it.isNotBlank() }

                // Gate 1: requested title must appear as complete normalized words.
                val hasFullTitle =
                    containsNormalizedPhrase(
                        normalizedText = normalizedResult,
                        normalizedPhrase = normalizedTitle
                    )

                /*
                 * Movies retain the existing trailer requirement.
                 * TV may also use promo / preview / teaser terminology.
                 */
                val hasPromoWord =
                    if (isTv) {
                        hasTvPromoWord(normalizedResult)
                    } else {
                        hasTrailerWord(normalizedResult)
                    }

                /*
                 * Inspect identity words outside the requested movie title.
                 * This avoids treating title words themselves as medium markers
                 * (for example a movie whose actual title contains "Season").
                 */
                val movieIdentityRemainder =
                    if (isMovie && normalizedTitle.isNotBlank()) {
                        normalizedResult
                            .replaceFirst(normalizedTitle, " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                    } else {
                        ""
                    }

                val movieRemainderWords =
                    movieIdentityRemainder
                        .split(" ")
                        .filter { it.isNotBlank() }

                val hasExplicitMovieIdentity =
                    isMovie &&
                        movieRemainderWords.any { word ->
                            word == "movie" || word == "film"
                        }

                val hasExplicitTvIdentity =
                    isMovie &&
                        (
                            containsNormalizedPhrase(movieIdentityRemainder, "tv show") ||
                                containsNormalizedPhrase(movieIdentityRemainder, "tv shows") ||
                                containsNormalizedPhrase(movieIdentityRemainder, "tv series") ||
                                containsNormalizedPhrase(movieIdentityRemainder, "television show") ||
                                containsNormalizedPhrase(movieIdentityRemainder, "television series") ||
                                (
                                    movieRemainderWords.any { it == "season" } &&
                                        movieRemainderWords.any { word ->
                                            word.toIntOrNull() != null
                                        }
                                )
                        )

                /*
                 * Do not cross media types merely because two works share a name.
                 */
                val wrongMedium =
                    when {
                        isTv ->
                            resultWords.any { word ->
                                word == "movie" || word == "film"
                            }
                        isMovie -> hasExplicitTvIdentity
                        else -> false
                    }

                val yearMatches =
                    normalizedYear != null &&
                        resultWords.any { word ->
                            word == normalizedYear
                        }

                val networkMatches =
                    normalizedNetwork.isNotBlank() &&
                        containsNormalizedPhrase(
                            normalizedText = normalizedResult,
                            normalizedPhrase = normalizedNetwork
                        )

                val hasSeasonOne =
                    isTv &&
                        resultWords.any { word -> word == "season" } &&
                        resultWords.any { word -> word == "1" }

                /*
                 * A leading title match is stronger than merely containing the
                 * requested title somewhere later in the result. This lets launch
                 * material such as "Survivor: Borneo (Season 1 Trailer)" and
                 * "Conan O'Brien: TBS Promo" qualify without requiring the year to
                 * be printed in the YouTube title.
                 */
                val titleLeading =
                    normalizedResult == normalizedTitle ||
                        normalizedResult.startsWith("$normalizedTitle ")

                /*
                 * Ambiguous one-word TV titles still need a meaningful identity
                 * signal. A title-leading Season 1 trailer or title-leading promo
                 * is accepted, while unrelated containing-title results remain
                 * rejected.
                 */
                val strongLeadingTvIdentity =
                    isTv &&
                        titleLeading &&
                        (
                            (hasSeasonOne && hasTrailerWord(normalizedResult)) ||
                                normalizedResult
                                    .split(" ")
                                    .any { it in tvPromoVariants }
                        )

                val identityCorroborated =
                    !ambiguousTvTitle ||
                        networkMatches ||
                        strongLeadingTvIdentity

                /*
                 * A short movie title is too easy to collide with another work.
                 * Require either the requested year or an explicit movie/film
                 * identity signal. Prefer no trailer over a confident mismatch.
                 */
                val movieIdentityCorroborated =
                    !ambiguousMovieTitle ||
                        yearMatches ||
                        hasExplicitMovieIdentity

                if (
                    hasFullTitle &&
                    hasPromoWord &&
                    !wrongMedium &&
                    identityCorroborated &&
                    movieIdentityCorroborated
                ) {
                    if (!isTv) {
                        // Movies still preserve YouTube order among validated results.
                        selectedId = id
                        selectedTitle = rawTitle
                        selectedTier = 0
                        break
                    }

                    /*
                     * TV fallback uses semantic tiers while preserving YouTube
                     * order inside each tier:
                     *
                     * 4 = title-leading Season 1 trailer
                     * 3 = known-network match
                     * 2 = title-leading promo / preview / teaser
                     * 1 = requested-year match
                     * 0 = otherwise-valid non-ambiguous TV result
                     *
                     * This favors actual launch material over poor archival uploads
                     * without another HTTP request or video-quality probe.
                     */
                    val hasExplicitTvPromo =
                        normalizedResult
                            .split(" ")
                            .any { it in tvPromoVariants }

                    val candidateTier =
                        when {
                            titleLeading &&
                                hasSeasonOne &&
                                hasTrailerWord(normalizedResult) -> 4
                            networkMatches -> 3
                            titleLeading && hasExplicitTvPromo -> 2
                            yearMatches -> 1
                            else -> 0
                        }

                    // Iteration is already YouTube order, so only replace the
                    // selection when a strictly stronger tier appears.
                    if (candidateTier > selectedTier) {
                        selectedTier = candidateTier
                        selectedId = id
                        selectedTitle = rawTitle
                        Log.d(
                            TAG,
                            "Best TV fallback candidate for '$title' updated " +
                                "(tier=$candidateTier year=$yearMatches " +
                                "network=$networkMatches season1=$hasSeasonOne " +
                                "videoId=$id resultTitle='$rawTitle')"
                        )
                    }
                } else {
                    Log.d(
                        TAG,
                        "Rejecting fallback candidate for '$title' " +
                            "(fullTitle=$hasFullTitle promo=$hasPromoWord " +
                            "wrongMedium=$wrongMedium year=$yearMatches " +
                            "network=$networkMatches season1=$hasSeasonOne " +
                            "ambiguous=$ambiguousTvTitle)"
                    )
                }

            }

            val decodeBranch = when {
                plainObjectMatch != null -> "plain-object"
                rawDataMatch != null -> "hex-string"
                else -> "raw-html"
            }
            Log.w(TAG, "Fallback search: decode=$decodeBranch titles=${titlePositions.size} candidates=$candidateCount selected=${selectedId != null}")

            val videoId = selectedId
            if (videoId != null) {
                Log.d(
                    TAG,
                    "YouTube search found videoId for '$title': $videoId " +
                        "resultTitle='${selectedTitle.orEmpty()}' tier=$selectedTier"
                )
            } else {
                Log.w(TAG, "YouTube search returned no videoId for '$title'")
            }
            videoId
        } catch (e: Exception) {
            Log.e(TAG, "YouTube search error for '$title': ${e.message}")
            null
        }
    }
}

private data class RequestResponse(
    val ok: Boolean,
    val status: Int,
    val statusText: String,
    val url: String,
    val body: String
)

private fun Map<*, *>.mapValue(key: String): Map<*, *>? {
    return this[key] as? Map<*, *>
}

private fun Map<*, *>.listMapValue(key: String): List<Map<*, *>> {
    val raw = this[key] as? List<*> ?: return emptyList()
    return raw.mapNotNull { it as? Map<*, *> }
}

private fun Map<*, *>.stringValue(key: String): String? {
    val value = this[key] ?: return null
    return value.toString()
}

private fun Map<*, *>.booleanValue(key: String): Boolean? {
    return this[key] as? Boolean
}

private fun Map<*, *>.numberValue(key: String): Double? {
    val value = this[key] ?: return null
    return when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> null
    }
}
