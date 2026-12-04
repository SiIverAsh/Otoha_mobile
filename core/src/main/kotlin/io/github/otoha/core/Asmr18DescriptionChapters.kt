package io.github.otoha.core

import java.text.Normalizer
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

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
internal fun parseAsmr18DescriptionChapters(scope: Element): List<Chapter> {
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
    // A zero-based, strictly ordered list distinguishes starts from ordinary track durations.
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
    val parts = Normalizer.normalize(clockText, Normalizer.Form.NFKC).split(':')
    val seconds = parts.fold(0L) { total, part -> total * SECONDS_PER_MINUTE + part.toLong() }
    return Chapter(title, seconds * MILLIS_PER_SECOND)
}
