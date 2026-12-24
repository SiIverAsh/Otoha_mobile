package io.github.otoha.ios

import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val MAX_FOLDER_DEPTH = 64
private val subtitleTypes = setOf("vtt", "srt", "lrc", "ass", "ssa")

/** Preserve order and keep subtitle matching within each folder. */
internal fun parseTracks(workId: String, tree: JsonArray): List<Track> = buildList {
    fun visit(nodes: JsonArray, directory: List<String>) {
        if (directory.size > MAX_FOLDER_DEPTH) throw CatalogException("作品目录嵌套过深")
        val files = nodes.filterIsInstance<JsonObject>()
        val subtitles = siblingSubtitles(files)
        val folders = FolderNames(files)
        val occurrences = mutableMapOf<String, Int>()
        // Length prefixes disambiguate literal and nested paths.
        val scope = directory.joinToString("") { "${it.length}:$it" }
        for (file in files) {
            val title = file.entryTitle()
            when (file.text("type")) {
                "folder" -> {
                    val children = file["children"] as? JsonArray ?: continue
                    visit(children, directory + folders.next(title))
                }
                "audio" -> {
                    val url = file.mediaUrl("mediaStreamUrl", "mediaDownloadUrl", "streamLowQualityUrl") ?: continue
                    val hash = file.text("hash")
                    val key = if (hash.isEmpty()) "name:$title" else "hash:$hash"
                    val occurrence = occurrences[key] ?: 0
                    occurrences[key] = occurrence + 1
                    val name = title.lowercase()
                    add(
                        Track(
                            id = "$workId/$scope/$key/$occurrence",
                            title = title,
                            url = url,
                            directory = directory,
                            durationMs = file.durationMs(),
                            subtitleUrl = subtitles[name.substringBeforeLast('.')] ?: subtitles[name],
                        ),
                    )
                }
            }
        }
    }
    visit(tree, emptyList())
}

private fun JsonObject.entryTitle(): String = text("title").ifEmpty { "未命名" }

// Preserve literal names such as "SE (2)" even if they appear later.
private class FolderNames(files: List<JsonObject>) {
    private val reserved = files.asSequence().filter { it.text("type") == "folder" }.map { it.entryTitle() }.toSet()
    private val lastIndex = mutableMapOf<String, Int>()

    fun next(title: String): String {
        var index = (lastIndex[title] ?: 0) + 1
        while (index > 1 && "$title ($index)" in reserved) index++
        lastIndex[title] = index
        return if (index == 1) title else "$title ($index)"
    }
}

private fun siblingSubtitles(files: List<JsonObject>): Map<String, String> = buildMap {
    for (file in files) {
        if (file.text("type") == "folder") continue
        val title = file.text("title").lowercase()
        if (title.substringAfterLast('.', "") !in subtitleTypes) continue
        val name = title.substringBeforeLast('.')
        if (name in this) continue
        val url = file.mediaUrl("mediaDownloadUrl", "mediaStreamUrl") ?: continue
        put(name, url)
    }
}

private fun JsonObject.durationMs(): Long {
    val seconds = (this["duration"] as? JsonPrimitive)?.doubleOrNull ?: return 0L
    return if (seconds.isFinite() && seconds > 0) (seconds * 1_000).toLong() else 0L
}

private const val MIN_TRACK_COUNT = 2
private const val MIN_DURATION_TOLERANCE_MS = 1_100L
private const val MAX_DURATION_TOLERANCE_MS = 5_000L
private const val DURATION_TOLERANCE_RATIO = 0.005
private const val NUMBERED_STEM =
    "^(?:(?:Track|Trk|Tr|Chapter|Ch|トラック|第)[ _.-]*)?([0-9]{1,4})(?:[ _.-]*[話章])?"
private const val VERSION_SUFFIX =
    "(?:[ _.-]*(?:(?:SE|BGM|環境音)[ _]*(?:あり|なし|有り|無し)|\\(No[ _]+SE\\))(?:[ _.-]*ver\\.?)?)?$"

private val genericName = Regex("$NUMBERED_STEM$VERSION_SUFFIX", RegexOption.IGNORE_CASE)
private val namedTrack = Regex("${NUMBERED_STEM}[ ._、・:–—-]+.*\\p{L}", RegexOption.IGNORE_CASE)

private data class NumberedTrack(
    val index: Int,
    val ordinal: Int,
    val durationMs: Long,
    val isGeneric: Boolean,
)

/** Adds official display names only to complete ASMR.one groups verified by timing. */
internal suspend fun fillAsmrOneTrackTitles(
    detail: WorkDetail,
    requestTrackPage: suspend (String) -> String,
): WorkDetail {
    if (!detail.work.workNumber.startsWith("RJ")) return detail
    // Independent versions can share a directory in different formats.
    val groups = detail.tracks.withIndex()
        .groupBy { (_, track) -> track.directory to track.title.substringAfterLast('.', "").lowercase() }
        .values.mapNotNull(::completeNumberedGroup)
    if (groups.isEmpty()) return detail

    val number = canonicalNumber(detail.work.workNumber).ifBlank { return detail }
    val section = storefront(number, detail.work.restricted)
    val url = "https://www.dlsite.com/$section/work/=/product_id/$number.html"
    val html = try {
        withTimeoutOrNull(TITLE_LOOKUP_MS) { requestTrackPage(url) }
            ?: return detail.copy(metadataWarning = "DLsite 曲名查询超时，已保留原文件名")
    } catch (error: CatalogException) {
        return detail.copy(metadataWarning = "DLsite 曲名暂不可用，${error.message.orEmpty()}")
    }
    val page = DlsiteTrackListParser.parseWorkPage(html, number)
    val tables = page.candidateTrackLists.map { it.entries }
    val titlesByIndex = mutableMapOf<Int, String>()
    for (group in groups) {
        val entries = tables.filter { entries ->
            entries.size == group.size && group.zip(entries).all { (track, entry) ->
                durationMatches(track.durationMs, entry.durationMs)
            }
        }.distinctBy { entries -> entries.map { it.title } }.singleOrNull() ?: continue
        for ((track, entry) in group.zip(entries)) {
            if (track.isGeneric) titlesByIndex[track.index] = entry.title
        }
    }
    val tracks = detail.tracks.mapIndexed { index, track ->
        titlesByIndex[index]?.let { track.copy(title = it) } ?: track
    }
    return detail.copy(tracks = tracks, productHtml = html)
}

private const val TITLE_LOOKUP_MS = 4_000L
private fun completeNumberedGroup(group: List<IndexedValue<Track>>): List<NumberedTrack>? {
    if (group.size < MIN_TRACK_COUNT) return null
    val tracks = group.map { (index, track) ->
        if (track.durationMs <= 0) return null
        val stem = track.title.substringBeforeLast('.').foldAsciiWidth()
        val generic = genericName.matchEntire(stem)
        val match = generic ?: namedTrack.find(stem) ?: return null
        NumberedTrack(index, match.groupValues[1].toInt(), track.durationMs, generic != null)
    }.sortedBy(NumberedTrack::ordinal)
    val first = tracks.first().ordinal
    if (first !in 0..1 || tracks.none(NumberedTrack::isGeneric)) return null
    if (tracks.withIndex().any { (index, track) -> track.ordinal != first + index }) return null
    return tracks
}

internal fun String.foldAsciiWidth(): String = buildString(length) {
    for (character in this@foldAsciiWidth) {
        append(when (character) {
            in '！'..'～' -> '!' + (character - '！')
            '　' -> ' '
            else -> character
        })
    }
}

private fun durationMatches(actualMs: Long, publishedMs: Long): Boolean {
    val tolerance = (publishedMs * DURATION_TOLERANCE_RATIO)
        .coerceIn(MIN_DURATION_TOLERANCE_MS.toDouble(), MAX_DURATION_TOLERANCE_MS.toDouble())
    return abs(actualMs - publishedMs) <= tolerance
}
