package com.nuvio.tv.data.trailer

import android.util.Log
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbVideoResult
import com.nuvio.tv.data.remote.api.TrailerApi
import java.net.URI
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TAG = "TrailerService"
private const val TMDB_TRAILER_FALLBACK_LANGUAGE = "en-US"
private const val YOUTUBE_SOURCE_CACHE_TTL_MS = 3L * 60L * 60L * 1000L
private const val MAX_YOUTUBE_CANDIDATES = 3
private val YOUTUBE_VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")

@Singleton
class TrailerService @Inject constructor(
    private val trailerApi: TrailerApi,
    private val tmdbApi: TmdbApi,
    private val inAppYouTubeExtractor: InAppYouTubeExtractor,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val tmdbService: TmdbService
) {
    // Cache: "title|year|tmdbId|type" -> trailer playback source (NEGATIVE_CACHE sentinel for misses)
    private val cache = ConcurrentHashMap<String, TrailerPlaybackSource>()
    private val cacheStoredAtMs = ConcurrentHashMap<String, Long>()
    private val NEGATIVE_CACHE = TrailerPlaybackSource(videoUrl = "")

    // Time-bound cache: youtubeVideoId -> resolved playback source (success-only)
    private val youtubeSourceCache =
        ConcurrentHashMap<String, CachedTrailerPlaybackSource>()

    // Several Home/detail surfaces can ask for the same YouTube id at once.
    private val inFlightYoutubeSources =
        ConcurrentHashMap<String, CompletableDeferred<TrailerPlaybackSource?>>()

    /** A rate-limited miss must never be remembered as "this title has no trailer". */
    fun isRateLimited(): Boolean = inAppYouTubeExtractor.isRateLimited()

    /**
     * Search for a trailer by title, year, tmdbId, and type.
     * Returns the trailer playback source (video URL + optional separate audio URL) or null.
     */
    suspend fun getTrailerPlaybackSource(
        title: String,
        year: String? = null,
        tmdbId: String? = null,
        type: String? = null,
        network: String? = null
    ): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        val normalizedNetwork =
            network
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val cacheKey =
            "$title|$year|$tmdbId|$type|${normalizedNetwork?.lowercase()}"

        cache[cacheKey]?.let { cached ->
            if (cached === NEGATIVE_CACHE) {
                Log.d(TAG, "Cache hit for $cacheKey: false")
                return@withContext null
            }

            val cachedAtMs = cacheStoredAtMs[cacheKey] ?: 0L
            if (isPlaybackSourceExpired(cached, cachedAtMs)) {
                Log.d(TAG, "Cache hit for $cacheKey: expired — re-resolving")
                cache.remove(cacheKey)
                cacheStoredAtMs.remove(cacheKey)
            } else {
                Log.d(TAG, "Cache hit for $cacheKey: true")
                return@withContext cached
            }
        }

        try {
            Log.d(
                TAG,
                "Searching trailer: title=$title, year=$year, tmdbId=$tmdbId, " +
                    "type=$type, network=$normalizedNetwork"
            )

            // 1) TMDB-first path (independent of TMDB enrichment settings).
            val tmdbSource = getTrailerPlaybackSourceFromTmdbId(
                tmdbId = tmdbId,
                type = type,
                title = title,
                year = year
            )
            if (tmdbSource != null) {
                cache[cacheKey] = tmdbSource
                cacheStoredAtMs[cacheKey] = System.currentTimeMillis()
                return@withContext tmdbSource
            }
            // Automatic YouTube title search is intentionally disabled.
            // Only TMDB-linked candidates are attempted here. Callers still
            // try their explicit addon-provided YouTube IDs when this returns null.
            // Do not cache temporary 429/bot-challenge misses, or a miss before
            // a usable TMDB ID has been resolved.
            if (inAppYouTubeExtractor.isRateLimited()) {
                Log.w(TAG, "TMDB trailer lookup rate-limited; not caching miss for '$title'")
                return@withContext null
            }

            Log.d(TAG, "No TMDB trailer resolved for '$title'; allowing caller's explicit trailer-ID fallback")
            if (tmdbId != null) {
                cache[cacheKey] = NEGATIVE_CACHE
                cacheStoredAtMs.remove(cacheKey)
            }
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching trailer for $title: ${e.message}", e)
            null
        }
    }

    /**
     * Search for a trailer and return its primary video URL for existing call sites.
     */
    suspend fun getTrailerUrl(
        title: String,
        year: String? = null,
        tmdbId: String? = null,
        type: String? = null
    ): String? {
        return getTrailerPlaybackSource(
            title = title,
            year = year,
            tmdbId = tmdbId,
            type = type
        )?.videoUrl
    }

    /**
     * TMDB-first resolution using /movie/{id}/videos or /tv/{id}/videos.
     */
    suspend fun getTrailerPlaybackSourceFromTmdbId(
        tmdbId: String?,
        type: String?,
        title: String? = null,
        year: String? = null
    ): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        val numericTmdbId = tmdbId?.toIntOrNull() ?: return@withContext null
        val mediaType = normalizeTmdbMediaType(type)
        val tmdbLanguage = getPreferredTmdbTrailerLanguage()
        Log.d(
            TAG,
            "TMDB trailer lookup start: tmdbId=$numericTmdbId type=${mediaType ?: "unknown"} language=$tmdbLanguage"
        )

        val tmdbResults = when (mediaType) {
            "movie" -> fetchTmdbMovieVideos(numericTmdbId, tmdbLanguage)
            "tv" -> fetchTmdbTvVideos(numericTmdbId, tmdbLanguage)
            else -> fetchTmdbMovieVideos(numericTmdbId, tmdbLanguage) + fetchTmdbTvVideos(numericTmdbId, tmdbLanguage)
        }

        val candidates = rankTmdbVideoCandidates(tmdbResults, preferredLanguageCode = tmdbLanguage)
        Log.d(TAG, "TMDB candidate count: ${candidates.size}")

        for (candidate in candidates.take(MAX_YOUTUBE_CANDIDATES)) {
            if (inAppYouTubeExtractor.isRateLimited()) {
                Log.w(TAG, "YouTube is rate limiting, not trying remaining TMDB trailer candidates")
                break
            }
            val key = candidate.key?.trim().orEmpty()
            if (key.isBlank()) continue
            Log.d(
                TAG,
                "TMDB selected candidate: type=${candidate.type.orEmpty()} " +
                    "official=${candidate.official == true} key=${obfuscateYoutubeKey(key)}"
            )

            val youtubeUrl = "https://www.youtube.com/watch?v=$key"
            val source = getTrailerPlaybackSourceFromYouTubeUrl(
                youtubeUrl = youtubeUrl,
                title = title,
                year = year
            )
            if (source != null) {
                return@withContext source
            }

            Log.d(
                TAG,
                "TMDB candidate extraction failed, trying next: key=${obfuscateYoutubeKey(key)}"
            )
        }

        null
    }

    /**
     * Resolve a YouTube trailer URL to a playback source (prefers in-app extraction).
     */
    suspend fun getTrailerPlaybackSourceFromYouTubeUrl(
        youtubeUrl: String,
        title: String? = null,
        year: String? = null
    ): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        try {
            val youtubeKey = extractYouTubeVideoId(youtubeUrl)
            if (youtubeKey.isNullOrBlank()) {
                return@withContext resolveYouTubeSource(
                    youtubeUrl = youtubeUrl,
                    youtubeKey = null,
                    title = title,
                    year = year
                )
            }

            getValidCachedYoutubeSource(youtubeKey)?.let { cached ->
                Log.d(TAG, "YouTube cache hit for key=${obfuscateYoutubeKey(youtubeKey)}")
                return@withContext cached
            }

            resolveYouTubeSourceOnce(youtubeKey) {
                // Another Home/detail caller may have completed while we were waiting.
                getValidCachedYoutubeSource(youtubeKey)
                    ?: resolveYouTubeSource(
                        youtubeUrl = youtubeUrl,
                        youtubeKey = youtubeKey,
                        title = title,
                        year = year
                    )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error getting trailer from YouTube: ${e.message}", e)
            null
        }
    }

    /**
     * Deduplicate simultaneous extraction of the same YouTube video. If the caller doing
     * the work is cancelled, a waiting caller takes ownership instead of inheriting it.
     */
    private suspend fun resolveYouTubeSourceOnce(
        youtubeKey: String,
        resolve: suspend () -> TrailerPlaybackSource?
    ): TrailerPlaybackSource? {
        while (true) {
            val pending = CompletableDeferred<TrailerPlaybackSource?>()
            val inFlight = inFlightYoutubeSources.putIfAbsent(youtubeKey, pending)
            if (inFlight == null) {
                try {
                    return resolve().also { pending.complete(it) }
                } catch (e: Throwable) {
                    pending.completeExceptionally(e)
                    throw e
                } finally {
                    inFlightYoutubeSources.remove(youtubeKey, pending)
                }
            }

            try {
                return inFlight.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Rethrow if this waiter itself was cancelled. Otherwise the owner was
                // cancelled; loop so this caller can take over the extraction.
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun resolveYouTubeSource(
        youtubeUrl: String,
        youtubeKey: String?,
        title: String?,
        year: String?
    ): TrailerPlaybackSource? {
        Log.d(TAG, "Attempting in-app YouTube extraction for ${summarizeUrl(youtubeUrl)}")
        val localSource = inAppYouTubeExtractor.extractPlaybackSource(youtubeUrl)
        if (localSource != null) {
            if (!youtubeKey.isNullOrBlank()) {
                youtubeSourceCache[youtubeKey] = CachedTrailerPlaybackSource(
                    playbackSource = localSource,
                    cachedAtMs = System.currentTimeMillis(),
                    expiresAt = extractPlaybackSourceExpireInstant(localSource)
                )
            }
            Log.d(
                TAG,
                "Using in-app YouTube source for ${summarizeUrl(youtubeUrl)} " +
                    "(audioPresent=${!localSource.audioUrl.isNullOrBlank()})"
            )
            return localSource
        }

        // This fallback uses the backend resolver for the already-known YouTube id. It
        // does not perform the fork's local title-search fallback and is kept unchanged.
        Log.w(TAG, "In-app extraction failed, falling back to backend resolver for ${summarizeUrl(youtubeUrl)}")
        val response = trailerApi.getTrailer(youtubeUrl = youtubeUrl, title = title, year = year)
        if (!response.isSuccessful) {
            Log.w(TAG, "Backend trailer fallback failed (${response.code()}) for ${summarizeUrl(youtubeUrl)}")
            return null
        }

        val fallbackUrl = response.body()?.url ?: return null
        if (!isValidUrl(fallbackUrl)) return null

        val fallbackSource = TrailerPlaybackSource(videoUrl = fallbackUrl)
        if (!youtubeKey.isNullOrBlank()) {
            youtubeSourceCache[youtubeKey] = CachedTrailerPlaybackSource(
                playbackSource = fallbackSource,
                cachedAtMs = System.currentTimeMillis(),
                expiresAt = extractPlaybackSourceExpireInstant(fallbackSource)
            )
        }
        Log.d(TAG, "Using backend fallback source for ${summarizeUrl(youtubeUrl)}")
        return fallbackSource
    }

    /**
     * Compatibility method for existing callers expecting a single URL.
     */
    suspend fun getTrailerFromYouTubeUrl(
        youtubeUrl: String,
        title: String? = null,
        year: String? = null
    ): String? {
        return getTrailerPlaybackSourceFromYouTubeUrl(
            youtubeUrl = youtubeUrl,
            title = title,
            year = year
        )?.videoUrl
    }

    private suspend fun fetchTmdbMovieVideos(tmdbId: Int, preferredLanguage: String): List<TmdbVideoResult> {
        val localized = fetchTmdbMovieVideosOnce(tmdbId, preferredLanguage)
        if (localized.isNotEmpty() || preferredLanguage.equals(TMDB_TRAILER_FALLBACK_LANGUAGE, ignoreCase = true)) {
            return localized
        }
        Log.d(TAG, "TMDB movie videos localized miss for $tmdbId ($preferredLanguage), retrying $TMDB_TRAILER_FALLBACK_LANGUAGE")
        return fetchTmdbMovieVideosOnce(tmdbId, TMDB_TRAILER_FALLBACK_LANGUAGE)
    }

    private suspend fun fetchTmdbTvVideos(tmdbId: Int, preferredLanguage: String): List<TmdbVideoResult> {
        val localized = fetchTmdbTvVideosOnce(tmdbId, preferredLanguage)
        if (localized.isNotEmpty() || preferredLanguage.equals(TMDB_TRAILER_FALLBACK_LANGUAGE, ignoreCase = true)) {
            return localized
        }
        Log.d(TAG, "TMDB tv videos localized miss for $tmdbId ($preferredLanguage), retrying $TMDB_TRAILER_FALLBACK_LANGUAGE")
        return fetchTmdbTvVideosOnce(tmdbId, TMDB_TRAILER_FALLBACK_LANGUAGE)
    }

    private suspend fun fetchTmdbMovieVideosOnce(tmdbId: Int, language: String): List<TmdbVideoResult> {
        return try {
            val response = tmdbApi.getMovieVideos(
                movieId = tmdbId,
                apiKey = tmdbService.apiKey(),
                language = language
            )
            if (!response.isSuccessful) {
                Log.w(TAG, "TMDB movie videos request failed ($tmdbId/$language): ${response.code()}")
                emptyList()
            } else {
                response.body()?.results.orEmpty()
            }
        } catch (e: Exception) {
            Log.w(TAG, "TMDB movie videos error ($tmdbId/$language): ${e.message}")
            emptyList()
        }
    }

    private suspend fun fetchTmdbTvVideosOnce(tmdbId: Int, language: String): List<TmdbVideoResult> {
        return try {
            val response = tmdbApi.getTvVideos(
                tvId = tmdbId,
                apiKey = tmdbService.apiKey(),
                language = language
            )
            if (!response.isSuccessful) {
                Log.w(TAG, "TMDB tv videos request failed ($tmdbId/$language): ${response.code()}")
                emptyList()
            } else {
                response.body()?.results.orEmpty()
            }
        } catch (e: Exception) {
            Log.w(TAG, "TMDB tv videos error ($tmdbId/$language): ${e.message}")
            emptyList()
        }
    }

    private suspend fun getPreferredTmdbTrailerLanguage(): String {
        val rawLanguage = runCatching { tmdbSettingsDataStore.settings.first().language }.getOrNull()
        return normalizeTmdbTrailerLanguage(rawLanguage)
    }

    private fun isValidUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://") || url.startsWith("https://")
    }

    private fun summarizeUrl(url: String): String {
        return runCatching {
            val uri = URI(url)
            val host = uri.host ?: "unknown-host"
            val path = uri.path ?: "/"
            "$host$path"
        }.getOrDefault(url.take(80))
    }

    private fun obfuscateYoutubeKey(key: String): String {
        if (key.length <= 4) return "****"
        return "***${key.takeLast(4)}"
    }

    private fun getValidCachedYoutubeSource(
        youtubeKey: String
    ): TrailerPlaybackSource? {
        val cached = youtubeSourceCache[youtubeKey] ?: return null

        val expired = cached.expiresAt?.let { expiresAt ->
            !Instant.now().isBefore(expiresAt)
        } ?: (
            System.currentTimeMillis() - cached.cachedAtMs >
                YOUTUBE_SOURCE_CACHE_TTL_MS
        )

        if (!expired) {
            return cached.playbackSource
        }

        youtubeSourceCache.remove(youtubeKey, cached)
        return null
    }

    private fun isPlaybackSourceExpired(
        source: TrailerPlaybackSource,
        cachedAtMs: Long
    ): Boolean {
        val explicitExpiry = extractPlaybackSourceExpireInstant(source)
        if (explicitExpiry != null) {
            return !Instant.now().isBefore(explicitExpiry)
        }

        return System.currentTimeMillis() - cachedAtMs >
            YOUTUBE_SOURCE_CACHE_TTL_MS
    }

    /*
     * Googlevideo URLs have used both query and path expiration forms.
     * For separate adaptive video/audio, expire at the earlier timestamp.
     */
    private fun extractPlaybackSourceExpireInstant(
        source: TrailerPlaybackSource
    ): Instant? {
        return listOfNotNull(
            extractUrlExpireInstant(source.videoUrl),
            extractUrlExpireInstant(source.audioUrl)
        ).minOrNull()
    }

    private fun extractUrlExpireInstant(url: String?): Instant? {
        if (url.isNullOrBlank()) return null

        val epoch = sequenceOf(
            Regex("[?&]expire=(\\d+)").find(url),
            Regex("/expire/(\\d+)(?:/|$)").find(url)
        )
            .mapNotNull { match ->
                match?.groupValues?.getOrNull(1)?.toLongOrNull()
            }
            .firstOrNull()
            ?: return null

        return runCatching {
            Instant.ofEpochSecond(epoch)
        }.getOrNull()
    }

    fun invalidatePlaybackSource(
        videoUrl: String,
        audioUrl: String?,
        rejectedStreamUrl: String? = null
    ) {
        fun matches(source: TrailerPlaybackSource): Boolean =
            source.videoUrl == videoUrl ||
                (
                    !audioUrl.isNullOrBlank() &&
                        source.audioUrl == audioUrl
                )

        var removed = 0

        cache.forEach { (key, source) ->
            if (matches(source) && cache.remove(key, source)) {
                cacheStoredAtMs.remove(key)
                removed++
            }
        }

        youtubeSourceCache.forEach { (key, cached) ->
            val source = cached.playbackSource

            if (matches(source)) {
                if (
                    rejectedStreamUrl != null &&
                    (
                        rejectedStreamUrl == source.videoUrl ||
                            rejectedStreamUrl == source.audioUrl
                    )
                ) {
                    inAppYouTubeExtractor.recordRejectedFormat(
                        videoId = key,
                        failedUrl = rejectedStreamUrl
                    )
                }

                if (youtubeSourceCache.remove(key, cached)) {
                    removed++
                }
            }
        }

        Log.d(
            TAG,
            "Invalidated failed trailer source: entries=$removed"
        )
    }

    fun clearCache() {
        cache.clear()
        cacheStoredAtMs.clear()
        youtubeSourceCache.clear()
    }

    private data class CachedTrailerPlaybackSource(
        val playbackSource: TrailerPlaybackSource,
        val cachedAtMs: Long,
        val expiresAt: Instant?
    )

    private fun extractYouTubeVideoId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.matches(YOUTUBE_VIDEO_ID_REGEX)) return trimmed

        return runCatching {
            val uri = URI(trimmed)
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return@runCatching null
            when {
                host == "youtu.be" -> {
                    val id = uri.path?.trim('/')?.substringBefore('/')?.trim().orEmpty()
                    id.takeIf { it.matches(YOUTUBE_VIDEO_ID_REGEX) }
                }

                host == "youtube.com" || host.endsWith(".youtube.com") -> {
                    val path = uri.path.orEmpty()
                    val query = uri.rawQuery.orEmpty()

                    if (path.startsWith("/watch")) {
                        query.split("&")
                            .asSequence()
                            .mapNotNull { entry ->
                                val index = entry.indexOf('=')
                                if (index <= 0) return@mapNotNull null
                                val key = entry.substring(0, index)
                                val value = entry.substring(index + 1)
                                if (key == "v") value else null
                            }
                            .firstOrNull { it.matches(YOUTUBE_VIDEO_ID_REGEX) }
                    } else {
                        val segments = path.trim('/').split("/")
                        val candidate = when (segments.firstOrNull()?.lowercase()) {
                            "embed", "shorts", "live" -> segments.getOrNull(1)
                            else -> null
                        }
                        candidate?.takeIf { it.matches(YOUTUBE_VIDEO_ID_REGEX) }
                    }
                }

                else -> null
            }
        }.getOrNull()
    }
}

internal fun normalizeTmdbTrailerLanguage(language: String?): String {
    val normalized = language
        ?.trim()
        ?.replace('_', '-')
        ?.takeIf { it.isNotBlank() }
        ?: return TMDB_TRAILER_FALLBACK_LANGUAGE

    if (normalized.contains('-')) {
        val parts = normalized.split("-", limit = 2)
        val locale = parts[0].lowercase()
        val region = parts.getOrNull(1)?.uppercase()?.takeIf { it.isNotBlank() }
        return if (region != null) "$locale-$region" else locale
    }

    if (normalized.equals("en", ignoreCase = true)) return TMDB_TRAILER_FALLBACK_LANGUAGE
    return normalized.lowercase()
}

internal fun normalizeTmdbMediaType(type: String?): String? {
    return when (type?.lowercase()) {
        "movie", "film" -> "movie"
        "tv", "series", "show", "tvshow" -> "tv"
        else -> null
    }
}

internal fun rankTmdbVideoCandidates(
    results: List<TmdbVideoResult>,
    preferredLanguageCode: String = TMDB_TRAILER_FALLBACK_LANGUAGE
): List<TmdbVideoResult> {
    val preferredLanguage =
        preferredLanguageCode.substringBefore('-').lowercase()

    fun languageRank(iso6391: String?): Int {
        val language = iso6391?.trim()?.lowercase()
        return when {
            language == preferredLanguage -> 0
            language == "en" -> 1
            else -> 2
        }
    }

    return results
        .asSequence()
        .filter { (it.site ?: "").equals("YouTube", ignoreCase = true) }
        .filter { !it.key.isNullOrBlank() }
        .filter {
            val normalizedType = it.type?.trim()?.lowercase()
            normalizedType == "trailer" || normalizedType == "teaser"
        }
        .distinctBy { it.key }
        .sortedWith(
            compareBy<TmdbVideoResult> { videoTypePriority(it.type) }
                .thenBy { languageRank(it.iso6391) }
                .thenBy { if (it.official == true) 0 else 1 }
                .thenByDescending { it.size ?: 0 }
                .thenByDescending { parsePublishedAtEpoch(it.publishedAt) }
        )
        .toList()
}

private fun videoTypePriority(type: String?): Int {
    return when (type?.trim()?.lowercase()) {
        "trailer" -> 0
        "teaser" -> 1
        else -> 2
    }
}

private fun parsePublishedAtEpoch(value: String?): Long {
    if (value.isNullOrBlank()) return Long.MIN_VALUE
    return runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(Long.MIN_VALUE)
}
