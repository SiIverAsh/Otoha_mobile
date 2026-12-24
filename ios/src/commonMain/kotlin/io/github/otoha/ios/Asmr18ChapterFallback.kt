package io.github.otoha.ios

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

private const val MIN_TRACK_COUNT = 2
private const val MILLIS_PER_SECOND = 1_000L
private const val BASE_MAX_DURATION_TOLERANCE_MS = 10_000L
private const val ABSOLUTE_MAX_DURATION_TOLERANCE_MS = 60_000L
private const val MAX_DURATION_TOLERANCE_RATIO = 0.01
private const val ROUNDING_ALLOWANCE_MS = 500L
private const val COMPATIBLE_START_TOLERANCE_MS = 2_000L
private const val DECISIVE_MATCH_MAX_DIFF_MS = 1_500L
private const val DECISIVE_MATCH_MARGIN_MS = 3_000L
private const val MAX_CLIP_POSITION_MS = Long.MAX_VALUE / 1_000L
private const val PLAYLIST_HEADER = "#EXTM3U"
private const val PLAYLIST_END = "#EXT-X-ENDLIST"
private const val SEGMENT_DURATION = "#EXTINF:"
private const val STREAM_INF = "#EXT-X-STREAM-INF:"

private val decimalSeconds = Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
private val trackWithoutEffects = Regex("(?i:\\b(?:no[ _\\-]*(?:se|bgm)(?:[ _\\-]*ver\\.?)?|(?:se|bgm)[ _\\-]*(?:off|none))\\b)|(?i:se|bgm|効果音|環境音)[ _\\-]*(?:なし|無し|無)(?:[ _\\-]*(?i:ver\\.?|版))?")
private val trackWithEffects = Regex("(?i:\\b(?:with[ _\\-]*(?:se|bgm)|(?:se|bgm)[ _\\-]*on|(?:se|bgm)[ _\\-]+ver\\.?)\\b)|\\b(?:SE|BGM)(?i:ver\\.?)|(?i:se|bgm|効果音|環境音)[ _\\-]*(?:(?:あり|有り|有)(?:[ _\\-]*(?i:ver\\.?|版))?|版)")
private val asmrOneTrackOrdinal = Regex("^(?:[A-Za-z]{1,6}[0-9]{1,4}[_\\-. ]+)?(?:(?i:track|trk|tr|ch(?:apter)?|ep(?:isode)?)|トラック|第)?[_\\-. 　]*([0-9０-９]{1,4})(?![0-9０-９])")
private val audioExtensions = setOf("mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "mp4", "wma")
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
    val tracks: List<Track>,
    val diffMs: Long,
)

/** Selects the best duration-verified track split across candidate lists for the given HLS stream. */
internal fun splitAsmr18FromCandidateTrackLists(
    track: Track,
    candidates: List<CandidateTrackList>,
    playlist: String,
): List<Track> {
    if (!track.isHls || ":chapter:" in track.id || candidates.isEmpty()) return listOf(track)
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
    val base = playlistUrl.substringBefore('?')
    val child = variants.first()
    val resolved = when {
        child.startsWith("https://") -> child
        child.startsWith('/') -> base.substringBefore("/file/") + child
        else -> base.substringBeforeLast('/') + "/" + child
    }
    if (resolved.split('/').any { it == ".." || it == "." }) return null
    return resolved.takeIf { it != playlistUrl && approvedStream.matches(it) }
}

private fun splitWithMeasuredDuration(
    track: Track,
    entries: List<DlsiteTrack>,
    measuredDurationMs: Long,
): List<Track>? {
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
            startMs = startMs,
        )
    }
}

private fun splitsHaveCompatibleBoundaries(first: List<Track>, second: List<Track>): Boolean =
    first.size == second.size && first.zip(second).all { (a, b) ->
        abs(a.startMs - b.startMs) <= COMPATIBLE_START_TOLERANCE_MS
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

/** Pairs untimed localized track titles with duration-verified candidate lists of the exact same length. */
internal fun localizeCandidateTrackLists(
    candidates: List<CandidateTrackList>,
    untimedTitleLists: List<List<String>>,
): List<CandidateTrackList> {
    if (candidates.isEmpty() || untimedTitleLists.isEmpty()) return candidates
    val results = mutableListOf<CandidateTrackList>()
    for (candidate in candidates) {
        val matchingTitles = untimedTitleLists.firstOrNull { it.size == candidate.entries.size }
        if (matchingTitles != null) {
            val localized = candidate.entries.zip(matchingTitles) { entry, title ->
                entry.copy(title = title.ifBlank { entry.title })
            }
            val localizedCandidate = CandidateTrackList(localized, candidate.variantHint)
            if (localizedCandidate !in results) results += localizedCandidate
        }
        if (candidate !in results) results += candidate
    }
    return results
}

/** Converts complete ASMR.one directory groups into duration-verified candidate lists for ASMR18 streams. */
internal fun candidateTrackListsFromAsmrOneTracks(tracks: List<Track>): List<CandidateTrackList> {
    val results = mutableListOf<CandidateTrackList>()
    fun addCandidate(entries: List<DlsiteTrack>, hint: TrackVariantHint?) {
        if (entries.size < MIN_TRACK_COUNT) return
        if (results.none { it.entries == entries && it.variantHint == hint }) {
            results += CandidateTrackList(entries, hint)
        }
        for (slice in DlsiteTrackListParser.decomposeConcatenatedVersions(entries)) {
            if (results.none { it.entries == slice.entries && it.variantHint == slice.variantHint }) {
                results += slice
            }
        }
    }

    val groups = tracks.filter { it.durationMs > 0 }
        .groupBy { track -> track.directory to track.title.substringAfterLast('.', "").lowercase() }
    for ((groupKey, group) in groups) {
        if (group.size < MIN_TRACK_COUNT) continue
        val ordered = orderAsmrOneDirectoryTracks(group)
        val entries = ordered.mapNotNull { track ->
            val cleanTitle = stripAudioExtension(track.title).trim()
            if (cleanTitle.isEmpty()) null else DlsiteTrack(cleanTitle, track.durationMs)
        }
        if (entries.size != ordered.size) continue
        val folderHint = inferTrackVariantHint(groupKey.first.joinToString(" "))
        addCandidate(entries, folderHint)
    }
    return results
}

private fun orderAsmrOneDirectoryTracks(group: List<Track>): List<Track> {
    val numbered = group.map { track ->
        val stem = stripAudioExtension(track.title)
        val match = asmrOneTrackOrdinal.find(stem) ?: return group
        val ordinal = match.groupValues[1].foldAsciiWidth().toIntOrNull() ?: return group
        ordinal to track
    }.sortedBy { it.first }
    val first = numbered.first().first
    if (first !in 0..1) return group
    if (numbered.withIndex().any { (index, item) -> item.first != first + index }) return group
    return numbered.map { it.second }
}

private fun stripAudioExtension(title: String): String {
    val dot = title.lastIndexOf('.')
    if (dot <= 0) return title
    val ext = title.substring(dot + 1).lowercase()
    return if (ext in audioExtensions) title.substring(0, dot) else title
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

private const val CHAPTER_BUDGET_MS = 4_000L

/** Verify published timings against finite manifests. Never request media segments. */
internal suspend fun inferChapters(
    detail: WorkDetail,
    fetch: suspend (String) -> String,
    one: AsmrOneCatalog,
): WorkDetail {
    val whole = detail.tracks.filter { it.isHls && ":chapter:" !in it.id }
    if (whole.isEmpty()) return detail

    val started = TimeSource.Monotonic.markNow()
    fun remaining(): Long = CHAPTER_BUDGET_MS - started.elapsedNow().inWholeMilliseconds
    val work = detail.work
    val section = storefront(work.workNumber, work.restricted)
    var current = detail
    var warning: String? = null

    suspend fun product(number: String): DlsiteWorkPage? {
        val url = "https://www.dlsite.com/$section/work/=/product_id/$number.html"
        val html = try {
            withTimeoutOrNull(remaining()) { fetch(url) } ?: return null
        } catch (error: CatalogException) {
            warning = error.message
            return null
        }
        val page = DlsiteTrackListParser.parseWorkPage(html, number)
        if (number == work.workNumber) {
            val published = work.copy(releaseDate = page.releaseDate.ifBlank { work.releaseDate })
            current = detail.copy(work = published, productHtml = html)
        }
        return page
    }

    val page = product(work.workNumber)
    val localized = page?.untimedTrackLists.orEmpty()
    val japanese = page?.japaneseEditionWorkNumber.orEmpty()
    val verified = mutableMapOf<String, List<Track>>()
    var manifests: Map<String, String>? = null

    suspend fun trySplit(candidates: List<CandidateTrackList>) {
        if (candidates.isEmpty() || remaining() <= 0L) return
        val playlists = manifests ?: coroutineScope {
            whole.map { track ->
                async {
                    val playlist = try {
                        withTimeoutOrNull(remaining()) {
                            val initial = fetch(track.url)
                            val variant = resolveAsmr18VariantPlaylistUrl(track.url, initial)
                            if (variant == null) initial else fetch(variant)
                        }
                    } catch (error: CatalogException) {
                        return@async Triple(track.id, null, error.message)
                    }
                    Triple(track.id, playlist, null)
                }
            }.awaitAll().mapNotNull { (id, playlist, failure) ->
                if (failure != null) warning = failure
                playlist?.let { id to it }
            }.toMap()
        }.also { manifests = it }
        for (track in whole) {
            if (track.id in verified) continue
            val playlist = playlists[track.id] ?: continue
            val split = splitAsmr18FromCandidateTrackLists(track, candidates, playlist)
            if (split.size > 1) verified[track.id] = split
        }
    }

    trySplit(page?.candidateTrackLists.orEmpty())
    if (verified.size < whole.size && japanese.isNotEmpty()) {
        val original = product(japanese)?.candidateTrackLists.orEmpty()
        trySplit(localizeCandidateTrackLists(original, localized))
    }
    if (verified.size < whole.size && remaining() > 0L) {
        val timings = try {
            withTimeoutOrNull(remaining()) { one.trackTimings(work.workNumber) }.orEmpty()
        } catch (error: CatalogException) {
            warning = error.message
            emptyList()
        }
        trySplit(localizeCandidateTrackLists(timings, localized))
    }
    val message = when {
        verified.size == whole.size -> null
        remaining() <= 0L -> "章节时间查询超时，已保留完整音轨"
        warning != null -> "部分章节时间暂不可用，已保留完整音轨"
        else -> null
    }
    return current.copy(
        tracks = detail.tracks.flatMap { verified[it.id] ?: listOf(it) },
        metadataWarning = message,
    )
}
