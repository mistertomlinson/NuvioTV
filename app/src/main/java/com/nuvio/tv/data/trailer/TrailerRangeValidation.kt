package com.nuvio.tv.data.trailer

internal data class TrailerProbeRange(
    val start: Long,
    val endInclusive: Long
)

internal fun trailerValidationRanges(
    contentLength: Long,
    audio: Boolean
): List<TrailerProbeRange> {
    if (contentLength <= 1L) return emptyList()

    val audioChunk = 64L * 1024L
    val videoChunk = 10L * 1024L * 1024L

    if (!audio) {
        val start =
            if (contentLength > videoChunk) {
                videoChunk
            } else {
                contentLength / 2L
            }

        return listOf(
            TrailerProbeRange(
                start,
                minOf(start + 1023L, contentLength - 1L)
            )
        )
    }

    // Sample an early later chunk, the middle, and the tail.
    // Align audio probes to the actual small-chunk boundaries.
    val lastChunkStart =
        ((contentLength - 1L) / audioChunk) * audioChunk

    val middleChunkStart =
        ((contentLength / 2L) / audioChunk) * audioChunk

    val earlyChunkStart =
        minOf(
            14L * audioChunk,
            lastChunkStart
        )

    return listOf(
        earlyChunkStart,
        middleChunkStart,
        lastChunkStart
    )
        .filter { it > 0L }
        .distinct()
        .map { start ->
            TrailerProbeRange(
                start,
                minOf(
                    start + audioChunk - 1L,
                    contentLength - 1L
                )
            )
        }
}

internal fun trailerContentRangeMatches(
    header: String?,
    requested: TrailerProbeRange
): Boolean {
    if (header == null) return false

    val match = Regex(
        "^bytes ([0-9]+)-([0-9]+)/([0-9]+|[*])$",
        RegexOption.IGNORE_CASE
    ).matchEntire(header.trim()) ?: return false

    val start =
        match.groupValues[1].toLongOrNull() ?: return false

    val end =
        match.groupValues[2].toLongOrNull() ?: return false

    val total = match.groupValues[3].toLongOrNull()

    return start == requested.start &&
        end == requested.endInclusive &&
        (total == null || total > end)
}
