package io.github.otoha.core

import java.io.IOException
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private const val TRACK_LIST_TIMEOUT_MS = 6_000L
private val logger: Logger = Logger.getLogger(DlsiteTrackListParser::class.java.name)

/** A title and duration published in a DLsite work's track list. */
internal data class DlsiteTrack(val title: String, val durationMs: Long)

/** Track timing and release date from one DLsite product page. */
internal data class DlsiteWorkPage(val tracks: List<DlsiteTrack>, val releaseDate: String)

/** Loads the optional public track list within the detail request's lookup budget. */
internal suspend fun loadDlsiteTrackList(
    workNumber: String,
    requestTrackPage: suspend (String) -> String,
): List<DlsiteTrack> = loadDlsiteWorkPage(workNumber, requestTrackPage)?.tracks.orEmpty()

/** Reads both fields without issuing a second request for the release date. */
internal suspend fun loadDlsiteWorkPage(
    workNumber: String,
    requestTrackPage: suspend (String) -> String,
): DlsiteWorkPage? = try {
    val workPage = withTimeoutOrNull(TRACK_LIST_TIMEOUT_MS) {
        val page = requestTrackPage(workNumber)
        withContext(Dispatchers.Default) { DlsiteTrackListParser.parseWorkPage(page, workNumber) }
    }
    if (workPage == null) logger.log(Level.WARNING, "DLsite work page lookup timed out for {0}", workNumber)
    workPage
} catch (error: IOException) {
    logger.log(Level.WARNING, "DLsite work page could not be loaded for {0}: {1}",
        arrayOf(workNumber, error.javaClass.simpleName))
    null
}

/** Reads complete track lists following the desktop Otoha DLsite parser. */
internal object DlsiteTrackListParser {
    private const val MIN_TRACK_COUNT = 2
    private const val SECONDS_PER_MINUTE = 60
    private const val MILLIS_PER_SECOND = 1_000L
    private const val TRACK_LIST_SELECTOR = "ul.c-productContent__trackList"
    private const val TRACK_ITEM_CLASS = "c-productContent__trackListItem"
    private const val TRACK_TITLE_SELECTOR = ".c-productContent__trackItemTitle"
    private const val TRACK_TIME_SELECTOR = ".c-productContent__trackItemTime"
    private const val TRACK_DESCRIPTION_SELECTOR = ".c-productContent__text"
    private const val DIGIT = "[0-9０-９]"
    private const val SEXAGESIMAL = "[0-5０-５]$DIGIT"
    private const val COLON_TIME = "$DIGIT{1,4}[:：](?:$SEXAGESIMAL[:：])?$SEXAGESIMAL"
    private const val JAPANESE_TIME = "(?:$DIGIT{1,4}時間[ \\t　]*)?$DIGIT{1,4}分[ \\t　]*[0-5０-５]?${DIGIT}秒"
    private const val TIME_FORMAT = "(?:$COLON_TIME|$JAPANESE_TIME)"
    private const val TRACK_NUMBER = "[0-9０-９]{1,3}"
    private const val TRACK_PREFIX = "(?:トラック|(?i:track))[ \\t　]*"

    private val durationPattern = Regex("$TIME_FORMAT")
    private val endingTime = Regex(
        "(?:[(（](?:SE(?:あり|なし)[/／])?$TIME_FORMAT[)）]|(?<![0-9０-９:：])$TIME_FORMAT)$",
    )
    private val approximate = Regex("(?i)(?:約|およそ|\\babout|\\bapprox(?:\\.|imately)?)$")
    private val numberedRows = listOf(
        Regex("^($TRACK_NUMBER)[ .．、_　\\t]*([^0-9０-９].*|)$"),
        Regex("^【[ \\t　]*$TRACK_PREFIX($TRACK_NUMBER)[ \\t　]*】(.*)$"),
        Regex("^(?:★[ \\t　]*)?$TRACK_PREFIX($TRACK_NUMBER)[ .．、_　\\t:：-]*([^0-9０-９].*|)$"),
    )
    private val totalTitles = setOf("総収録時間", "合計収録時間", "合計時間", "総再生時間", "合計")
    private val releaseDateLabels = setOf("販売日", "贩卖日", "販賣日", "Release date", "판매일")
    private val releaseDateFormats = listOf(
        Regex("""([0-9]{4})年\s*([0-9]{1,2})月\s*([0-9]{1,2})日"""),
        Regex("""([0-9]{4})-([0-9]{2})-([0-9]{2})"""),
    )

    private val productPath = Regex(
        """/[^/]+/work/=/product_id/(RJ[0-9]{6}(?:[0-9]{2})?)(?:\.html)?/?""",
        RegexOption.IGNORE_CASE,
    )

    /** Returns the one complete timed list, or an empty list for ambiguous pages. */
    fun parse(html: String): List<DlsiteTrack> = parseTracks(Jsoup.parse(html))

    /** Reads product metadata using the same DOM as the timed track list. */
    fun parseWorkPage(html: String, workNumber: String): DlsiteWorkPage {
        val document = Jsoup.parse(html, "https://www.dlsite.com/")
        return DlsiteWorkPage(tracks = parseTracks(document), releaseDate = parseReleaseDate(document, workNumber))
    }

    private fun parseTracks(document: Document): List<DlsiteTrack> {
        val tables = document.select(TRACK_LIST_SELECTOR).map(::parseTable).filter { it.size >= MIN_TRACK_COUNT }
        if (tables.isNotEmpty()) return tables.singleOrNull().orEmpty()

        val descriptions = document.select(TRACK_DESCRIPTION_SELECTOR)
            .map(::parseNumberedList)
            .filter { it.size >= MIN_TRACK_COUNT }
        return descriptions.singleOrNull().orEmpty()
    }

    private fun parseReleaseDate(document: Document, workNumber: String): String {
        val canonicalLink = document.selectFirst("link[rel=canonical][href]")
        if (canonicalLink != null) {
            val url = canonicalLink.absUrl("href").toHttpUrlOrNull() ?: return ""
            if (!url.isHttps || url.host !in setOf("www.dlsite.com", "dlsite.com")) return ""
            val edition = productPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
            if (!workNumber.equals(edition, ignoreCase = true)) return ""
        }
        return document.select("#work_outline tr").mapNotNull { row ->
            val label = row.selectFirst("th")?.text() ?: return@mapNotNull null
            if (label !in releaseDateLabels) return@mapNotNull null
            val value = row.selectFirst("td")?.text() ?: return@mapNotNull null
            parseReleaseDate(value)
        }.distinct().singleOrNull().orEmpty()
    }

    private fun parseReleaseDate(value: String): String? {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).trim()
        val match = releaseDateFormats.firstNotNullOfOrNull { it.matchEntire(normalized) } ?: return null
        val (year, month, day) = match.destructured
        if (year == "0000") return null
        return try {
            LocalDate.of(year.toInt(), month.toInt(), day.toInt()).toString()
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun parseTable(table: Element): List<DlsiteTrack> {
        val rows = table.children().filter { it.normalName() == "li" && it.hasClass(TRACK_ITEM_CLASS) }
        return rows.mapIndexedNotNull { index, row ->
            val title = row.select(TRACK_TITLE_SELECTOR).singleOrNull()?.text()?.trim().orEmpty()
            if (index == rows.lastIndex && title.trimEnd(':', '：') in totalTitles) return@mapIndexedNotNull null
            if (title.isEmpty()) return emptyList()
            val timing = row.select(TRACK_TIME_SELECTOR).singleOrNull()?.text()?.trim() ?: return emptyList()
            val durationMs = parseDuration(timing) ?: return emptyList()
            DlsiteTrack(title, durationMs)
        }
    }

    private fun parseNumberedList(description: Element): List<DlsiteTrack> {
        val entries = mutableListOf<DlsiteTrack>()
        var firstNumber = 0
        for (rawLine in description.wholeText().lineSequence()) {
            val line = rawLine.trim()
            val match = numberedRows.firstNotNullOfOrNull { it.matchEntire(line) } ?: continue
            val (ordinal, label) = match.destructured
            val number = Normalizer.normalize(ordinal, Normalizer.Form.NFKC).toInt()
            if (entries.isEmpty()) {
                if (number > 1) return emptyList()
                firstNumber = number
            }
            if (number != firstNumber + entries.size) return emptyList()
            entries += parseNumberedTrack(label) ?: return emptyList()
        }
        return entries
    }

    private fun parseNumberedTrack(label: String): DlsiteTrack? {
        val timing = endingTime.find(label) ?: return null
        val title = label.substring(0, timing.range.first).trim().trimEnd('・', '…').trimEnd()
        if (title.isEmpty() || title.last() in "~～〜-–－+＋:：(（") return null
        if (approximate.containsMatchIn(title) || durationPattern.containsMatchIn(title)) return null

        val duration = timing.value.trim('(', ')', '（', '）').substringAfterLast('/').substringAfterLast('／')
        val durationMs = parseDuration(duration) ?: return null
        return DlsiteTrack(title, durationMs)
    }

    private fun parseDuration(label: String): Long? {
        val timing = Normalizer.normalize(label, Normalizer.Form.NFKC).removeSurrounding("(", ")").trim()
        if (!durationPattern.matches(timing)) return null
        val parts = timing.removeSuffix("秒").replace("時間", ":").replace('分', ':').split(':')
        val seconds = parts.fold(0L) { total, part -> total * SECONDS_PER_MINUTE + part.trim().toLong() }
        return (seconds * MILLIS_PER_SECOND).takeIf { it > 0L }
    }
}
