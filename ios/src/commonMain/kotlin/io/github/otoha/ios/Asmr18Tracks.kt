package io.github.otoha.ios

import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.TextNode

private const val MAX_TABLE_ENTRIES = 100_000
private const val MAX_EXPANSION = 4 * 1024 * 1024
private const val MAX_CHAPTER_START_MS = Long.MAX_VALUE / 1_000
internal val approvedStream = Regex("""https://cdn[0-9]+\.cloudintech\.net/file/[^?#\s\\]+\.m3u8(?:\?[^\s\\#]*)?""")
private val packed = Regex("\\}\\('(.*?)',(\\d+),(\\d+),'(.*?)'\\.split\\('\\|'\\),0,\\{\\}\\)\\)", RegexOption.DOT_MATCHES_ALL)
private val word = Regex("\\b[0-9a-zA-Z]+\\b")
private val mediaUrl = Regex("https?://[^\\s'\"\\\\<>]+\\.m3u8(?:\\?[^\\s'\"\\\\<>]*)?")

internal fun hasAsmr18Stream(document: Document): Boolean = mediaUrl.findAll(unpack(document.html()))
    .any { approvedStream.matches(it.value) }

/** Static player metadata adapted from Otoha Mobile (GPL-3.0). */
internal fun asmr18Tracks(summary: Work, document: Document): List<Track> {
    val title = summary.title
    val number = summary.workNumber
    val directories = mutableSetOf<String>()
    val selectedTabs = document.select(".tab_content")
    val tabs: List<Element> = if (selectedTabs.isEmpty()) listOf(document) else selectedTabs.toList()
    val chapterAnchors = document.select("#chapter a[data-value]").groupBy { it.closest(".tab_content") }
    val seen = mutableSetOf<String>()
    val slots = mutableSetOf<String>()
    val tracks = mutableListOf<Track>()
    tabs.forEachIndexed { index, tab ->
        val decoded = unpack(tab.html())
        val urls = mediaUrl.findAll(decoded).map { it.value }.filter(approvedStream::matches)
            .filter { seen.add(it) }.toList()
        if (urls.isEmpty()) return@forEachIndexed
        val chapters = if (tab === document) emptyList() else {
            parseChapterAnchors(chapterAnchors[tab].orEmpty())
                .ifEmpty { parseAsmr18DescriptionChapters(tab) }
        }
        val slot = tab.id().ifBlank { "file${index + 1}" }
        var identifier = slot
        var occurrence = 2
        while (!slots.add(identifier)) identifier = "$slot.${occurrence++}"
        val labelFor = slot.removeSuffix("_content")
        val label = document.select("label[for]").firstOrNull { it.attr("for") == labelFor }
            ?.text().orEmpty().trim().takeUnless { it == number || it.isBlank() } ?: title
        urls.forEachIndexed { urlIndex, url ->
            val stableId = "${summary.id}/$identifier-${urlIndex + 1}"
            val name = if (urls.size > 1) "$label (${urlIndex + 1})" else label
            var directory = name
            var copy = 2
            while (!directories.add(directory)) directory = "$name (${copy++})"
            tracks += Track(
                id = stableId,
                title = name,
                url = url,
                // Keep each version in a separate queue.
                directory = listOf(directory),
                durationMs = 0L,
                subtitleUrl = null,
                isHls = true,
                chapters = chapters,
            )
        }
    }
    if (tracks.isEmpty()) throw CatalogException("ASMR18 未找到受支持的 HLS 播放源，页面或 CDN 可能已变化")
    // Page-level cues are ambiguous when multiple versions exist.
    val onlyTrack = tracks.singleOrNull()
    val scopedTracks = if (onlyTrack != null && onlyTrack.chapters.isEmpty()) {
        val chapters = parseChapterAnchors(chapterAnchors[null].orEmpty())
            .ifEmpty { parseAsmr18DescriptionChapters(document) }
        listOf(onlyTrack.copy(chapters = chapters))
    } else {
        tracks
    }
    return scopedTracks.flatMap { track ->
        splitChapters(track) ?: listOf(
            track.copy(chapters = track.chapters.distinctBy { it.startMs }.sortedBy { it.startMs }),
        )
    }
}

// Follow Otoha's ASMR18SegmentsFromChapters: source cues must cover the
// entire stream in order. The player can determine the final end.
private fun splitChapters(track: Track): List<Track>? {
    val cues = track.chapters.filterIndexed { index, chapter ->
        track.chapters.getOrNull(index - 1) != chapter
    }
    if (cues.size < 2 || cues.first().startMs != 0L || cues.any { it.title.isBlank() }) return null
    if (cues.zipWithNext().any { (chapter, next) -> chapter.startMs >= next.startMs }) return null
    return cues.mapIndexed { index, chapter ->
        val endMs = cues.getOrNull(index + 1)?.startMs
        track.copy(
            id = "${track.id}:chapter:${chapter.startMs}",
            title = chapter.title,
            durationMs = endMs?.minus(chapter.startMs) ?: 0,
            chapters = emptyList(),
            startMs = chapter.startMs,
        )
    }
}

private fun parseChapterAnchors(anchors: List<Element>): List<Chapter> = anchors
    .mapNotNull { anchor ->
        val seconds = anchor.attr("data-value").toDoubleOrNull()
        if (seconds == null || !seconds.isFinite() || seconds < 0) return@mapNotNull null
        val startMs = (seconds * 1_000).toLong()
        if (startMs > MAX_CHAPTER_START_MS) return@mapNotNull null
        val title = anchor.clone().apply { select("span").remove() }.text().trim()
        Chapter(title, startMs)
    }

/** Decodes the specific Dean Edwards string-table wrapper, never executing it. */
private fun unpack(script: String): String {
    var remaining = MAX_EXPANSION
    return packed.replace(script) { match ->
        val base = match.groupValues[2].toIntOrNull() ?: return@replace ""
        if (base !in 2..62) return@replace ""
        // A short packed page can expand into a much larger document.
        val words = match.groupValues[4].split('|', limit = MAX_TABLE_ENTRIES + 1)
        if (words.size > MAX_TABLE_ENTRIES) return@replace ""
        val lookup = words.mapIndexedNotNull { index, value ->
            if (value.isBlank()) null else encode(index, base) to value
        }.toMap()
        word.replace(match.groupValues[1]) { token ->
            val decoded = lookup[token.value] ?: token.value
            remaining -= decoded.length
            if (remaining < 0) throw CatalogException("ASMR18 页面脚本过大")
            decoded
        }
    }
}

private fun encode(value: Int, base: Int): String {
    val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    return if (value < base) alphabet[value].toString() else encode(value / base, base) + alphabet[value % base]
}

private const val DESCRIPTION_BLOCKS = "#chapter, #post-info, #post-content, .post-content, .entry-content"
private const val MIN_CHAPTER_COUNT = 2
private const val SECONDS_PER_MINUTE = 60
private const val MILLIS_PER_SECOND = 1_000L
private const val CLOCK = "[0-9０-９]{1,4}[:：](?:[0-5０-５][0-9０-９][:：])?[0-5０-５][0-9０-９]"
private const val WRAPPED_CLOCK = """(?:\[$CLOCK]|【$CLOCK】|\($CLOCK\)|（$CLOCK）)"""
private const val SEPARATOR = """(?:[\p{Zs}\t]+|[\p{Zs}\t]*[|:：–—-][\p{Zs}\t]*)"""
private val clock = Regex(CLOCK)
private val startsWithTimestamp = Regex("^($WRAPPED_CLOCK$SEPARATOR?|$CLOCK$SEPARATOR)(.+)$")
private val endsWithTimestamp = Regex("^(.+?)($SEPARATOR?$WRAPPED_CLOCK|$SEPARATOR$CLOCK)$")

/** Reads an unambiguous timestamp list from work information in the given player scope. */
private fun parseAsmr18DescriptionChapters(scope: Element): List<Chapter> {
    val player = scope.closest(".tab_content")
    val blocks = scope.select(DESCRIPTION_BLOCKS).filter { it.closest(".tab_content") === player }
    val candidates = blocks.ifEmpty { listOfNotNull(player) }
    return candidates.mapNotNull(::parseDescriptionBlock).distinct().singleOrNull().orEmpty()
}

private fun parseDescriptionBlock(block: Element): List<Chapter>? {
    val content = block.clone()
    content.select(".tab_content, #comments, .comments-area, script, style")
        .filterNot { it === content }.forEach { it.remove() }
    content.select("div, p, li, tr, h2, h3, h4, h5, h6")
        .filterNot { it === content }.forEach { it.after(TextNode("\n")) }
    content.select("td, th").forEach { it.after(TextNode(" ")) }
    val chapters = content.wholeText().lineSequence().mapNotNull(::parseDescriptionRow).toList()
    // Ignore duration lists that do not start at zero.
    if (chapters.size < MIN_CHAPTER_COUNT || chapters.first().startMs != 0L) return null
    if (chapters.zipWithNext().any { (start, next) -> start.startMs >= next.startMs }) return null
    return chapters
}

private fun parseDescriptionRow(raw: String): Chapter? {
    val row = raw.trim()
    val leading = startsWithTimestamp.matchEntire(row)
    val trailing = if (leading == null) endsWithTimestamp.matchEntire(row) else null
    val timestamp = leading?.groupValues?.get(1) ?: trailing?.groupValues?.get(2) ?: return null
    val title = (leading?.groupValues?.get(2) ?: trailing?.groupValues?.get(1)).orEmpty()
        .trim().trim('-', '–', '—', '|', ':', '：').trim()
    if (title.isBlank() || clock.containsMatchIn(title)) return null

    val clockText = checkNotNull(clock.find(timestamp)).value
    val parts = clockText.map { ch ->
        when (ch) {
            in '０'..'９' -> '0' + (ch - '０')
            '：' -> ':'
            else -> ch
        }
    }.joinToString("").split(':')
    val seconds = parts.fold(0L) { total, part -> total * SECONDS_PER_MINUTE + part.toLong() }
    return Chapter(title, seconds * MILLIS_PER_SECOND)
}
