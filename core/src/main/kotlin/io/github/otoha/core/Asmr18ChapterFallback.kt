package io.github.otoha.core

import kotlin.math.abs
import kotlin.math.roundToLong
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val MIN_TRACK_COUNT = 2
private const val MILLIS_PER_SECOND = 1_000L
private const val BASE_MAX_DURATION_TOLERANCE_MS = 10_000L
private const val ABSOLUTE_MAX_DURATION_TOLERANCE_MS = 60_000L
private const val MAX_DURATION_TOLERANCE_RATIO = 0.005
private const val ROUNDING_ALLOWANCE_MS = 500L
private const val COMPATIBLE_START_TOLERANCE_MS = 2_000L
private const val DECISIVE_MATCH_MAX_DIFF_MS = 1_500L
private const val DECISIVE_MATCH_MARGIN_MS = 3_000L
// Media3 represents clip positions in microseconds.
private const val MAX_CLIP_POSITION_MS = Long.MAX_VALUE / 1_000L
private const val PLAYLIST_HEADER = "#EXTM3U"
private const val PLAYLIST_END = "#EXT-X-ENDLIST"
private const val SEGMENT_DURATION = "#EXTINF:"
private const val STREAM_INF = "#EXT-X-STREAM-INF:"

private val decimalSeconds = Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
private val trackWithoutEffects = Regex("(?i)(?:\\b(?:no[ _\\-]*(?:se|bgm)|(?:se|bgm)[ _\\-]*(?:off|none))\\b|(?:se|bgm|効果音|環境音)[ _\\-]*(?:なし|無し|無))")
private val trackWithEffects = Regex("(?i)(?:\\b(?:with[ _\\-]*(?:se|bgm)|(?:se|bgm)[ _\\-]*on)\\b|(?:se|bgm|効果音|環境音)[ _\\-]*(?:あり|有り|有))")
private val unsupportedTimelineTags = listOf(
    STREAM_INF,
    "#EXT-X-I-FRAME-STREAM-INF:",
    "#EXT-X-MEDIA:",
    "#EXT-X-SESSION-DATA:",
    "#EXT-X-SESSION-KEY:",
    "#EXT-X-CONTENT-STEERING:",
    "#EXT-X-I-FRAMES-ONLY",
    "#EXT-X-SKIP:",
    "#EXT-X-PART:",
    "#EXT-X-PRELOAD-HINT:",
)

private data class VerifiedSplit(
    val candidate: CandidateTrackList,
    val tracks: List<AudioTrack>,
    val diffMs: Long,
)

/** Selects the best duration-verified track split across candidate lists for the given HLS stream. */
internal fun splitAsmr18FromCandidateTrackLists(
    track: AudioTrack,
    candidates: List<CandidateTrackList>,
    playlist: String,
): List<AudioTrack> {
    if (!track.isHls || track.clipStartMs != null || candidates.isEmpty()) return listOf(track)
    val measuredDurationMs = finitePlaylistDurationMs(playlist) ?: return listOf(track)
    val verified = candidates.mapNotNull { candidate ->
        val split = splitWithMeasuredDuration(track, candidate.entries, measuredDurationMs) ?: return@mapNotNull null
        val publishedDurationMs = candidate.entries.sumOf { it.durationMs }
        VerifiedSplit(candidate, split, abs(publishedDurationMs - measuredDurationMs))
    }
    if (verified.isEmpty()) return listOf(track)
    if (verified.size == 1) return verified.single().tracks

    val hint = inferTrackVariantHint(track.title)
    val narrowed = if (hint != null && verified.any { it.candidate.variantHint == hint }) {
        verified.filter { it.candidate.variantHint == hint }
    } else {
        verified
    }
    val ordered = narrowed.sortedBy { it.diffMs }
    val best = ordered.first()
    val unambiguous = ordered.drop(1).all { other ->
        splitsHaveCompatibleBoundaries(best.tracks, other.tracks) ||
            (best.diffMs <= DECISIVE_MATCH_MAX_DIFF_MS && other.diffMs - best.diffMs >= DECISIVE_MATCH_MARGIN_MS)
    }
    return if (unambiguous) best.tracks else listOf(track)
}

/** Uses the published chapter order when the HLS duration agrees with the track list. */
internal fun splitAsmr18FromPublishedTracks(
    track: AudioTrack,
    entries: List<DlsiteTrack>,
    playlist: String,
): List<AudioTrack> {
    if (!track.isHls || track.clipStartMs != null || entries.size < MIN_TRACK_COUNT) return listOf(track)
    val measuredDurationMs = finitePlaylistDurationMs(playlist) ?: return listOf(track)
    return splitWithMeasuredDuration(track, entries, measuredDurationMs) ?: listOf(track)
}

/** Resolves the first allowed media variant URL when the initial playlist is an HLS master manifest. */
internal fun resolveAsmr18VariantPlaylistUrl(playlistUrl: String, playlist: String): String? {
    if (finitePlaylistDurationMs(playlist) != null) return null
    val lines = playlist.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != PLAYLIST_HEADER) return null
    val variants = mutableListOf<String>()
    var awaitingVariantUri = false
    for (rawLine in lines) {
        val line = rawLine.trim()
        when {
            line.isEmpty() -> continue
            line == PLAYLIST_HEADER || line == PLAYLIST_END -> return null
            line.startsWith(SEGMENT_DURATION) -> return null
            line.startsWith(STREAM_INF) -> {
                if (awaitingVariantUri) return null
                awaitingVariantUri = true
            }
            line.startsWith('#') -> continue
            awaitingVariantUri -> {
                variants += line
                awaitingVariantUri = false
            }
            else -> return null
        }
    }
    if (awaitingVariantUri || variants.isEmpty()) return null
    val base = playlistUrl.toHttpUrlOrNull() ?: return null
    val resolved = base.resolve(variants.first())?.toString() ?: return null
    return resolved.takeIf { it != playlistUrl && Asmr18Parser.validMediaUrl(it) }
}

private fun splitWithMeasuredDuration(
    track: AudioTrack,
    entries: List<DlsiteTrack>,
    measuredDurationMs: Long,
): List<AudioTrack>? {
    if (entries.size < MIN_TRACK_COUNT) return null
    var publishedDurationMs = 0L
    val starts = entries.map { entry ->
        if (entry.title.isBlank() || entry.durationMs !in 1..(MAX_CLIP_POSITION_MS - publishedDurationMs)) {
            return null
        }
        val startMs = publishedDurationMs
        publishedDurationMs += entry.durationMs
        startMs
    }
    // Each published duration may be rounded to whole seconds; scale cap modestly for multi-hour albums.
    val maxToleranceMs = maxOf(
        BASE_MAX_DURATION_TOLERANCE_MS,
        (publishedDurationMs * MAX_DURATION_TOLERANCE_RATIO).roundToLong()
            .coerceAtMost(ABSOLUTE_MAX_DURATION_TOLERANCE_MS),
    )
    val toleranceMs = (entries.size * MILLIS_PER_SECOND + ROUNDING_ALLOWANCE_MS)
        .coerceAtMost(maxToleranceMs)
    if (abs(publishedDurationMs - measuredDurationMs) > toleranceMs || starts.last() >= measuredDurationMs) {
        return null
    }

    return entries.mapIndexed { index, entry ->
        val startMs = starts[index]
        val endMs = starts.getOrNull(index + 1) ?: measuredDurationMs
        track.copy(
            id = "${track.id}:chapter:$startMs",
            title = entry.title,
            durationMs = endMs - startMs,
            chapters = emptyList(),
            clipStartMs = startMs,
            sourceTrackId = track.id,
            sourceTrackTitle = track.title,
        )
    }
}

private fun splitsHaveCompatibleBoundaries(first: List<AudioTrack>, second: List<AudioTrack>): Boolean =
    first.size == second.size && first.zip(second).all { (a, b) ->
        abs((a.clipStartMs ?: 0L) - (b.clipStartMs ?: 0L)) <= COMPATIBLE_START_TOLERANCE_MS
    }

private fun inferTrackVariantHint(title: String): TrackVariantHint? {
    val without = trackWithoutEffects.containsMatchIn(title)
    val with = trackWithEffects.containsMatchIn(title)
    return when {
        without && !with -> TrackVariantHint.WITHOUT_EFFECTS
        with && !without -> TrackVariantHint.WITH_EFFECTS
        else -> null
    }
}

private fun finitePlaylistDurationMs(playlist: String): Long? {
    val lines = playlist.lineSequence().iterator()
    if (!lines.hasNext() || lines.next() != PLAYLIST_HEADER) return null

    var hasEnd = false
    var durationSeconds = 0.0
    var pendingSegmentSeconds: Double? = null
    for (line in lines) {
        when {
            line == PLAYLIST_HEADER -> return null
            line == PLAYLIST_END -> {
                if (hasEnd) return null
                // ENDLIST may appear before the last EXTINF entry.
                hasEnd = true
            }
            line.startsWith(SEGMENT_DURATION) -> {
                if (pendingSegmentSeconds != null || ',' !in line) return null
                val timing = line.removePrefix(SEGMENT_DURATION).substringBefore(',')
                if (!decimalSeconds.matches(timing)) return null
                val seconds = timing.toDoubleOrNull() ?: return null
                if (!seconds.isFinite() || seconds <= 0) return null
                pendingSegmentSeconds = seconds
            }
            unsupportedTimelineTags.any { line.startsWith(it) } -> return null
            line.isBlank() || line.startsWith('#') -> continue
            else -> {
                durationSeconds += pendingSegmentSeconds ?: return null
                pendingSegmentSeconds = null
            }
        }
    }
    if (!hasEnd || pendingSegmentSeconds != null) return null
    return (durationSeconds * MILLIS_PER_SECOND).roundToLong().takeIf { it in 1..MAX_CLIP_POSITION_MS }
}
