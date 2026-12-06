package io.github.otoha.core

import java.io.IOException
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

private const val TRACK_LIST_TIMEOUT_MS = 6_000L
private val logger: Logger = Logger.getLogger(DlsiteTrackListParser::class.java.name)

/** A title and duration published in a DLsite work's track list. */
internal data class DlsiteTrack(val title: String, val durationMs: Long)

internal enum class TrackVariantHint { WITH_EFFECTS, WITHOUT_EFFECTS }

internal data class CandidateTrackList(
    val entries: List<DlsiteTrack>,
    val variantHint: TrackVariantHint? = null,
)

/** Track timing and release date from one DLsite product page. */
internal data class DlsiteWorkPage(
    val tracks: List<DlsiteTrack>,
    val releaseDate: String,
    val candidateTrackLists: List<CandidateTrackList> =
        listOfNotNull(tracks.takeIf { it.isNotEmpty() }?.let { CandidateTrackList(it) }),
)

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
    private const val SAME_LIST_TOLERANCE_MS = 2_000L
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
    private const val CIRCLED_NUMBER = "[\\u24EA\\u2460-\\u2473]"
    private const val LEADING_MARK = "(?:[★☆■□●○◆◇♦♢▼▽▶▷▸▹❖✦✧♪♫〇・]\\uFE0F?[ \\t　]*)"
    private const val TRACK_PREFIX = "(?:トラック|チャプター|(?i:tr(?:ack|k)?|ch(?:apter)?|no))[ \\t　._\\-]*"
    private const val HEADING_BODY = "(?:$TRACK_PREFIX|第[ \\t　]*)?$TRACK_NUMBER(?:[ \\t　]*[話章回])?"
    private const val EFFECT_WITH = "(?:(?:(?i:SE|BGM)|効果音|環境音)[ \\t　]*(?:あり|有り|有)|(?i:with[ \\t　]*(?:SE|BGM)))"
    private const val EFFECT_WITHOUT = "(?:(?:(?i:SE|BGM)|効果音|環境音)[ \\t　]*(?:なし|無し|無)|(?i:No[ \\t　]*(?:SE|BGM)))"
    private const val EFFECT_LABEL = "(?:$EFFECT_WITH|$EFFECT_WITHOUT)"
    private const val EFFECT_PREFIX = "(?:$EFFECT_LABEL[ \\t　]*[/／:：\\-]?[ \\t　]*)"
    private const val INNER_SINGLE_TIME = "[ \\t　]*($EFFECT_LABEL)?[ \\t　]*[/／:：\\-]?[ \\t　]*($TIME_FORMAT)[ \\t　]*"
    private const val WRAPPED_ROUND_TIME = "[(（]$INNER_SINGLE_TIME[)）]"
    private const val WRAPPED_SQUARE_TIME = "\\[$INNER_SINGLE_TIME\\]"
    private const val WRAPPED_FULL_SQUARE_TIME = "［$INNER_SINGLE_TIME］"
    private const val WRAPPED_LENTICULAR_TIME = "【$INNER_SINGLE_TIME】"
    private const val WRAPPED_TORTOISE_TIME = "〔$INNER_SINGLE_TIME〕"
    private const val OPEN_BRACKET = "[(（\\[［【〔]"
    private const val CLOSE_BRACKET = "[)）\\]］】〕]"
    private const val DUAL_PART = "[ \\t　]*($EFFECT_LABEL)?[ \\t　]*[/／:：\\-]?[ \\t　]*($TIME_FORMAT)[ \\t　]*"
    private const val DUAL_LABELED_PART = "[ \\t　]*($EFFECT_LABEL)[ \\t　]*[/／:：\\-]?[ \\t　]*($TIME_FORMAT)[ \\t　]*"
    private const val DUAL_DIVIDER = "[ \\t　]*[/／,、・][ \\t　]*"
    private const val SPECIAL_KEYWORDS = "エピローグ|エンディング|フリートーク|キャストトーク|アフタートーク|ボーナストラック|おまけ|特典|あとがき|後書き|(?i:epilogue|ending|bonus(?:[ _\\-]*track)?|free[ _\\-]*talk|cast[ _\\-]*talk|ex(?:[ _\\-]*track|トラック)?)"

    private val durationPattern = Regex("$TIME_FORMAT")
    private val effectWithPattern = Regex("^$EFFECT_WITH$")
    private val effectWithoutPattern = Regex("^$EFFECT_WITHOUT$")
    private val wrappedEndingTimes = listOf(
        Regex("$WRAPPED_ROUND_TIME$"),
        Regex("$WRAPPED_SQUARE_TIME$"),
        Regex("$WRAPPED_FULL_SQUARE_TIME$"),
        Regex("$WRAPPED_LENTICULAR_TIME$"),
        Regex("$WRAPPED_TORTOISE_TIME$"),
    )
    private val bareEndingTime = Regex("(?<![0-9０-９:：])($TIME_FORMAT)$")
    private val wrappedLeadingTimes = listOf(
        Regex("^$WRAPPED_ROUND_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_SQUARE_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_FULL_SQUARE_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_LENTICULAR_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_TORTOISE_TIME[ \\t　:：\\-–—・]*(.+)$"),
    )
    private val dualSeparatedEndingTime = Regex("$OPEN_BRACKET$DUAL_PART$CLOSE_BRACKET$DUAL_DIVIDER$OPEN_BRACKET$DUAL_PART$CLOSE_BRACKET$")
    private val dualInsideEndingTime = Regex("$OPEN_BRACKET$DUAL_LABELED_PART$DUAL_DIVIDER$DUAL_LABELED_PART$CLOSE_BRACKET$")
    private val approximate = Regex("(?i)(?:約|およそ|\\babout|\\bapprox(?:\\.|imately)?)$")
    private val calendarDateSuffix = Regex("(?:$DIGIT{4}[/／年][ \\t　]*)?$DIGIT{1,2}[/／月][ \\t　]*$DIGIT{1,2}日?$")

    private val bracketedRows = listOf(
        Regex("^$LEADING_MARK?【[ \\t　]*($HEADING_BODY)[ \\t　]*】(.*)$"),
        Regex("^$LEADING_MARK?\\[[ \\t　]*($HEADING_BODY)[ \\t　]*\\](.*)$"),
        Regex("^$LEADING_MARK?［[ \\t　]*($HEADING_BODY)[ \\t　]*］(.*)$"),
        Regex("^$LEADING_MARK?◤[ \\t　]*($HEADING_BODY)[ \\t　]*◢(.*)$"),
    )
    private val prefixedRow = Regex("^$LEADING_MARK?($TRACK_PREFIX($TRACK_NUMBER))[ .．、_|｜:：\\t　\\-–—]*([^0-9０-９].*|)$")
    private val hashRow = Regex("^$LEADING_MARK?(#($TRACK_NUMBER))[ .．、_|｜:：\\t　\\-–—]+([^0-9０-９].*|)$")
    private val episodeSpacedRow = Regex("^$LEADING_MARK?(第?[ \\t　]*($TRACK_NUMBER)[ \\t　]*[話章])[ .．、_|｜:：\\t　\\-–—]+([^0-9０-９].*|)$")
    private val episodeCompactRow = Regex("^$LEADING_MARK?(第?[ \\t　]*($TRACK_NUMBER)[ \\t　]*[話章])($OPEN_BRACKET.*|[『「].*|)$")
    private val circledRow = Regex("^$LEADING_MARK?($CIRCLED_NUMBER)[ .．、_|｜:：\\t　\\-–—]*(.*)$")
    private val separatedNumberRow = Regex("^$LEADING_MARK?($TRACK_NUMBER)[ .．、_|｜:：\\t　]+([^0-9０-９].*|)$")
    private val compactNumberRow = Regex("^$LEADING_MARK?($TRACK_NUMBER)([^0-9０-９,，/／%％].*)$")
    private val digitsInHeading = Regex("$TRACK_NUMBER")
    private val keywordInHeading = Regex("(?:トラック|チャプター|[話章回]|(?i:tr|ch|no))")
    private val prologueHeading = Regex("^$LEADING_MARK?(?:【[ \\t　]*)?(プロローグ|オープニング|導入|(?i:prologue|opening))(?:[ \\t　]*】)?(.*)$")
    private val trailingSpecialPrefix = Regex("^$LEADING_MARK?(?:【[ \\t　]*|◤[ \\t　]*)?($SPECIAL_KEYWORDS)(?:[ \\t　]*】|[ \\t　]*◢)?(.*)$")
    private val trailingSpecialAnywhere = Regex("(?:エピローグ|フリートーク|キャストトーク|アフタートーク|ボーナストラック|(?i:free[ _\\-]*talk|cast[ _\\-]*talk))")
    private val bulletedLine = Regex("^$LEADING_MARK([^0-9０-９].*)$")
    private val trailingTableTotalTitle = Regex(
        "^(?:本編|全編|全)?(?:総収録時間|合計収録時間|合計時間|総再生時間|合計再生時間|収録時間合計|総尺|合計)(?:$|[:：\\s　(（\\[])",
    )

    private val totalTitles = setOf("総収録時間", "合計収録時間", "合計時間", "総再生時間", "合計再生時間", "収録時間合計", "合計")
    private val unitPrefixes = listOf(
        "時間", "週間", "ヶ月", "か月", "カ月", "箇月", "トラック",
        "年", "月", "日", "時", "分", "秒", "歳", "才", "人", "名", "個", "つ",
        "本", "枚", "曲", "作", "円", "倍", "位", "回", "週", "万", "千", "億",
    )
    private val asciiUnitPrefixes = listOf("dl", "off", "khz", "hz", "bit", "kbps", "mb", "gb", "cm", "kg", "mm")
    private val releaseDateLabels = setOf("販売日", "贩卖日", "販賣日", "Release date", "판매일")
    private val releaseDateFormats = listOf(
        Regex("""([0-9]{4})年\s*([0-9]{1,2})月\s*([0-9]{1,2})日"""),
        Regex("""([0-9]{4})-([0-9]{2})-([0-9]{2})"""),
    )

    private val productPath = Regex(
        """/[^/]+/work/=/product_id/(RJ[0-9]{6}(?:[0-9]{2})?)(?:\.html)?/?""",
        RegexOption.IGNORE_CASE,
    )

    private data class HeadingMatch(
        val ordinal: Int,
        val label: String,
        val fallbackTitle: String?,
        val ornament: Char?,
    )

    private data class ParsedTiming(
        val title: String,
        val firstDurationMs: Long,
        val firstHint: TrackVariantHint? = null,
        val secondDurationMs: Long? = null,
        val secondHint: TrackVariantHint? = null,
    )

    private data class BlockParseResult(
        val firstOrdinal: Int = -1,
        val firstEntries: List<DlsiteTrack> = emptyList(),
        val firstHint: TrackVariantHint? = null,
        val secondEntries: List<DlsiteTrack>? = null,
        val secondHint: TrackVariantHint? = null,
        val hasDualTimings: Boolean = false,
        val invalid: Boolean = false,
        val prologues: List<DlsiteTrack> = emptyList(),
        val trailings: List<DlsiteTrack> = emptyList(),
        val bulletTracks: List<DlsiteTrack> = emptyList(),
    )

    private data class StitchedSequence(
        val firstEntries: List<DlsiteTrack>,
        val firstHint: TrackVariantHint?,
        val secondEntries: List<DlsiteTrack>?,
        val secondHint: TrackVariantHint?,
        val hasDualTimings: Boolean,
        val prologues: List<DlsiteTrack>,
        val trailings: List<DlsiteTrack>,
    )

    /** Returns the one complete timed list, or an empty list for ambiguous pages. */
    fun parse(html: String): List<DlsiteTrack> = parseTracks(Jsoup.parse(html))

    /** Reads product metadata using the same DOM as the timed track list. */
    fun parseWorkPage(html: String, workNumber: String): DlsiteWorkPage {
        val document = Jsoup.parse(html, "https://www.dlsite.com/")
        if (!canonicalMatchesEdition(document, workNumber)) {
            return DlsiteWorkPage(tracks = emptyList(), releaseDate = "", candidateTrackLists = emptyList())
        }
        val primary = parseTracks(document)
        val candidates = parseCandidateTrackLists(document, primary)
        return DlsiteWorkPage(
            tracks = primary,
            releaseDate = parseReleaseDate(document),
            candidateTrackLists = candidates,
        )
    }

    private fun parseTracks(document: Document): List<DlsiteTrack> {
        val tables = document.select(TRACK_LIST_SELECTOR).map(::parseTable).filter { it.size >= MIN_TRACK_COUNT }
        if (tables.isNotEmpty()) return tables.singleOrNull().orEmpty()

        val sequences = stitchBlocks(document.select(TRACK_DESCRIPTION_SELECTOR).map(::parseDescriptionBlock))
            .filter { !it.hasDualTimings && it.firstEntries.size >= MIN_TRACK_COUNT }
            .map { it.firstEntries }
        return deduplicateSameTitleLists(sequences).singleOrNull().orEmpty()
    }

    private fun parseCandidateTrackLists(document: Document, primary: List<DlsiteTrack>): List<CandidateTrackList> {
        val results = mutableListOf<CandidateTrackList>()
        fun addCandidate(entries: List<DlsiteTrack>, hint: TrackVariantHint? = null) {
            if (entries.size < MIN_TRACK_COUNT) return
            if (results.none { it.entries == entries && it.variantHint == hint }) {
                results += CandidateTrackList(entries, hint)
            }
        }
        if (primary.isNotEmpty()) addCandidate(primary)

        val tables = document.select(TRACK_LIST_SELECTOR).mapNotNull { table ->
            val entries = parseTable(table)
            if (entries.size < MIN_TRACK_COUNT) null else CandidateTrackList(entries, tableVariantHint(table))
        }
        tables.forEach { addCandidate(it.entries, it.variantHint) }
        if (tables.size == 2) addCandidate(tables[0].entries + tables[1].entries)

        val blocks = document.select(TRACK_DESCRIPTION_SELECTOR).map(::parseDescriptionBlock)
        if (tables.size == 1) {
            val tableTrailings = blocks.flatMap { it.trailings }.distinct()
            for (count in 1..tableTrailings.size) {
                addCandidate(tables[0].entries + tableTrailings.take(count), tables[0].variantHint)
            }
        }
        for (sequence in stitchBlocks(blocks)) {
            addSequenceCandidates(sequence, ::addCandidate)
        }
        for (block in blocks) {
            if (block.firstEntries.isEmpty() && !block.invalid && block.bulletTracks.size >= MIN_TRACK_COUNT) {
                addCandidate(block.bulletTracks)
            }
        }
        return results
    }

    private fun addSequenceCandidates(
        sequence: StitchedSequence,
        addCandidate: (List<DlsiteTrack>, TrackVariantHint?) -> Unit,
    ) {
        val variants = buildList {
            add(sequence.firstEntries to sequence.firstHint)
            if (sequence.secondEntries != null) add(sequence.secondEntries to sequence.secondHint)
        }
        for ((core, hint) in variants) {
            addCandidate(core, hint)
            for (count in 1..sequence.trailings.size) {
                addCandidate(core + sequence.trailings.take(count), hint)
            }
            if (sequence.prologues.isNotEmpty()) {
                val withPrologue = sequence.prologues + core
                addCandidate(withPrologue, hint)
                for (count in 1..sequence.trailings.size) {
                    addCandidate(withPrologue + sequence.trailings.take(count), hint)
                }
            }
        }
    }

    private fun deduplicateSameTitleLists(lists: List<List<DlsiteTrack>>): List<List<DlsiteTrack>> {
        if (lists.size <= 1) return lists
        val first = lists.first()
        val allEquivalent = lists.drop(1).all { other ->
            other.size == first.size && first.zip(other).all { (a, b) ->
                a.title == b.title && abs(a.durationMs - b.durationMs) <= SAME_LIST_TOLERANCE_MS
            }
        }
        return if (allEquivalent) listOf(first) else lists
    }

    private fun stitchBlocks(blocks: List<BlockParseResult>): List<StitchedSequence> {
        val sequences = mutableListOf<StitchedSequence>()
        var index = 0
        while (index < blocks.size) {
            val block = blocks[index]
            if (block.invalid || block.firstEntries.isEmpty()) {
                index++
                continue
            }
            if (block.firstOrdinal !in 0..1) {
                index++
                continue
            }
            var firstEntries = block.firstEntries
            var firstHint = block.firstHint
            var secondEntries = block.secondEntries
            var secondHint = block.secondHint
            var hasDual = block.hasDualTimings
            var expectedNext = block.firstOrdinal + firstEntries.size
            val trailings = block.trailings.toMutableList()
            var cursor = index + 1
            while (cursor < blocks.size) {
                val next = blocks[cursor]
                if (!next.invalid && next.firstEntries.isNotEmpty() && next.firstOrdinal == expectedNext) {
                    val mergedSecond = when {
                        secondEntries == null && next.secondEntries == null -> null
                        else -> (secondEntries ?: firstEntries) + (next.secondEntries ?: next.firstEntries)
                    }
                    firstEntries = firstEntries + next.firstEntries
                    if (firstHint == null) firstHint = next.firstHint
                    secondEntries = mergedSecond
                    if (secondHint == null) secondHint = next.secondHint
                    hasDual = hasDual || next.hasDualTimings
                    expectedNext += next.firstEntries.size
                    trailings.clear()
                    trailings.addAll(next.trailings)
                    cursor++
                } else {
                    break
                }
            }
            if (cursor < blocks.size && blocks[cursor].firstEntries.isEmpty() && !blocks[cursor].invalid) {
                trailings.addAll(blocks[cursor].trailings)
            }
            sequences += StitchedSequence(
                firstEntries = firstEntries,
                firstHint = firstHint,
                secondEntries = secondEntries,
                secondHint = secondHint,
                hasDualTimings = hasDual,
                prologues = if (block.firstOrdinal == 1) block.prologues else emptyList(),
                trailings = trailings,
            )
            index = cursor
        }
        return sequences
    }

    private fun canonicalMatchesEdition(document: Document, workNumber: String): Boolean {
        val canonicalLink = document.selectFirst("link[rel=canonical][href]") ?: return true
        val url = canonicalLink.absUrl("href").toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host !in setOf("www.dlsite.com", "dlsite.com")) return false
        val edition = productPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
        return workNumber.equals(edition, ignoreCase = true)
    }

    private fun parseReleaseDate(document: Document): String =
        document.select("#work_outline tr").mapNotNull { row ->
            val label = row.selectFirst("th")?.text() ?: return@mapNotNull null
            if (label !in releaseDateLabels) return@mapNotNull null
            val value = row.selectFirst("td")?.text() ?: return@mapNotNull null
            parseReleaseDate(value)
        }.distinct().singleOrNull().orEmpty()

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
            if (index == rows.lastIndex && isTrailingTotalTitle(title)) return@mapIndexedNotNull null
            if (title.isEmpty()) return emptyList()
            val timing = row.select(TRACK_TIME_SELECTOR).singleOrNull()?.text()?.trim() ?: return emptyList()
            if (timing.isEmpty()) {
                val inline = parseSingleEndingTrack(title, null, null) ?: return emptyList()
                return@mapIndexedNotNull DlsiteTrack(inline.title, inline.firstDurationMs)
            }
            val durationMs = parseDuration(timing) ?: return emptyList()
            DlsiteTrack(title, durationMs)
        }
    }

    private fun isTrailingTotalTitle(title: String): Boolean {
        val trimmed = title.trimEnd(':', '：').trim()
        return trimmed in totalTitles || trailingTableTotalTitle.containsMatchIn(trimmed)
    }

    private fun extractLines(description: Element): List<String> {
        val content = description.clone()
        content.select("script, style").forEach { it.remove() }
        content.select("div, p, li, tr, h1, h2, h3, h4, h5, h6")
            .filterNot { it === content }
            .forEach { it.after(TextNode("\n")) }
        content.select("td, th").forEach { it.after(TextNode(" ")) }
        return content.wholeText().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    private fun parseDescriptionBlock(description: Element): BlockParseResult {
        val lines = extractLines(description)
        val firstEntries = mutableListOf<DlsiteTrack>()
        val secondEntries = mutableListOf<DlsiteTrack>()
        var firstOrdinal = -1
        var firstHint: TrackVariantHint? = null
        var secondHint: TrackVariantHint? = null
        var hasDual = false
        val prologues = mutableListOf<DlsiteTrack>()
        val preTrailings = mutableListOf<DlsiteTrack>()
        val postTrailings = mutableListOf<DlsiteTrack>()
        var blockHint: TrackVariantHint? = null
        var footerReached = false
        var currentBulletRun = mutableListOf<DlsiteTrack>()
        var bestBulletRun = emptyList<DlsiteTrack>()

        for (line in lines) {
            val heading = matchHeading(line)
            if (heading != null) {
                currentBulletRun = mutableListOf()
                val parsed = parseNumberedTrack(heading.label, heading.fallbackTitle, heading.ornament)
                if (footerReached) {
                    if (parsed != null) return BlockParseResult(invalid = true)
                    continue
                }
                if (firstEntries.isEmpty()) {
                    firstOrdinal = heading.ordinal
                } else if (heading.ordinal != firstOrdinal + firstEntries.size) {
                    if (firstEntries.size >= MIN_TRACK_COUNT && heading.ordinal == 1 && parsed == null) {
                        footerReached = true
                        continue
                    }
                    return BlockParseResult(invalid = true)
                }
                if (parsed == null) return BlockParseResult(invalid = true)
                firstEntries += DlsiteTrack(parsed.title, parsed.firstDurationMs)
                if (firstHint == null && parsed.firstHint != null) firstHint = parsed.firstHint
                if (parsed.secondDurationMs != null) {
                    hasDual = true
                    if (secondEntries.size < firstEntries.size - 1) {
                        secondEntries.clear()
                        secondEntries.addAll(firstEntries.dropLast(1))
                    }
                    secondEntries += DlsiteTrack(parsed.title, parsed.secondDurationMs)
                    if (secondHint == null && parsed.secondHint != null) secondHint = parsed.secondHint
                } else if (hasDual) {
                    secondEntries += DlsiteTrack(parsed.title, parsed.firstDurationMs)
                }
                continue
            }

            if (firstEntries.isEmpty()) {
                if (blockHint == null) blockHint = lineVariantHint(line)
                parseSpecialTrack(line, prologue = true)?.let { prologues += it }
                parseSpecialTrack(line, prologue = false)?.let { preTrailings += it }
            } else if (!footerReached) {
                parseSpecialTrack(line, prologue = false)?.let { postTrailings += it }
            }

            val bulletTrack = parseBulletedTrack(line)
            if (bulletTrack != null) {
                currentBulletRun += bulletTrack
                if (currentBulletRun.size > bestBulletRun.size) bestBulletRun = currentBulletRun.toList()
            } else {
                currentBulletRun = mutableListOf()
            }
        }

        return BlockParseResult(
            firstOrdinal = firstOrdinal,
            firstEntries = firstEntries,
            firstHint = firstHint ?: blockHint,
            secondEntries = secondEntries.takeIf { hasDual },
            secondHint = secondHint,
            hasDualTimings = hasDual,
            prologues = prologues,
            trailings = if (firstEntries.isEmpty()) preTrailings.distinct() else postTrailings,
            bulletTracks = bestBulletRun,
        )
    }

    private fun tableVariantHint(table: Element): TrackVariantHint? {
        val label = table.previousElementSibling()?.text().orEmpty()
            .ifBlank { table.parent()?.previousElementSibling()?.text().orEmpty() }
        return lineVariantHint(label)
    }

    private fun lineVariantHint(line: String): TrackVariantHint? {
        val cleaned = line.trim().trim('【', '】', '[', ']', '［', '］', '(', ')', '（', '）', '■', '●', '◆', '★')
        return parseVariantHint(cleaned)
    }

    private fun matchHeading(line: String): HeadingMatch? {
        val ornament = leadingOrnament(line)
        for (pattern in bracketedRows) {
            val match = pattern.matchEntire(line) ?: continue
            val heading = match.groupValues[1].trim()
            val numberText = digitsInHeading.find(heading)?.value ?: continue
            val ordinal = Normalizer.normalize(numberText, Normalizer.Form.NFKC).toInt()
            val fallback = heading.takeIf { keywordInHeading.containsMatchIn(it) }
            return HeadingMatch(ordinal, match.groupValues[2], fallback, ornament)
        }
        for ((pattern, hasKeyword) in listOf(
            prefixedRow to true,
            hashRow to false,
            episodeSpacedRow to true,
            episodeCompactRow to true,
        )) {
            val match = pattern.matchEntire(line) ?: continue
            val heading = match.groupValues[1].trim().trimEnd('_', '.', '-')
            val ordinal = Normalizer.normalize(match.groupValues[2], Normalizer.Form.NFKC).toInt()
            val fallback = heading.takeIf { hasKeyword }
            return HeadingMatch(ordinal, match.groupValues[3], fallback, ornament)
        }
        circledRow.matchEntire(line)?.let { match ->
            val char = match.groupValues[1].first()
            val ordinal = if (char == '\u24EA') 0 else (char.code - '\u2460'.code + 1)
            return HeadingMatch(ordinal, match.groupValues[2], null, ornament)
        }
        separatedNumberRow.matchEntire(line)?.let { match ->
            val ordinal = Normalizer.normalize(match.groupValues[1], Normalizer.Form.NFKC).toInt()
            return HeadingMatch(ordinal, match.groupValues[2], null, ornament)
        }
        compactNumberRow.matchEntire(line)?.let { match ->
            val rest = match.groupValues[2]
            if (startsWithUnitWord(rest)) return null
            val ordinal = Normalizer.normalize(match.groupValues[1], Normalizer.Form.NFKC).toInt()
            return HeadingMatch(ordinal, rest, null, ornament)
        }
        return null
    }

    private fun startsWithUnitWord(rest: String): Boolean {
        val normalized = Normalizer.normalize(rest, Normalizer.Form.NFKC).trimStart()
        if (unitPrefixes.any { normalized.startsWith(it) }) return true
        val lower = normalized.lowercase(Locale.ROOT)
        for (unit in asciiUnitPrefixes) {
            if (lower.startsWith(unit)) {
                val next = lower.getOrNull(unit.length)
                if (next == null || !next.isLetter()) return true
            }
        }
        return false
    }

    private fun leadingOrnament(line: String): Char? =
        line.firstOrNull()?.takeIf { it in "★☆■□●○◆◇♦♢❖✦✧♪♫" }

    private fun parseNumberedTrack(
        rawLabel: String,
        fallbackTitle: String?,
        ornament: Char?,
    ): ParsedTiming? {
        val label = rawLabel.trim()
        parseDualEndingTrack(label, fallbackTitle, ornament)?.let { return it }
        parseSingleEndingTrack(label, fallbackTitle, ornament)?.let { return it }
        return parseLeadingWrappedTrack(label, ornament)
    }

    private fun parseDualEndingTrack(
        label: String,
        fallbackTitle: String?,
        ornament: Char?,
    ): ParsedTiming? {
        val match = dualSeparatedEndingTime.find(label) ?: dualInsideEndingTime.find(label) ?: return null
        val rawTitle = label.substring(0, match.range.first)
        val title = cleanTrackTitle(rawTitle, fallbackTitle, ornament) ?: return null
        val firstHint = parseVariantHint(match.groupValues[1])
        val firstDuration = parseDuration(match.groupValues[2]) ?: return null
        val secondHint = parseVariantHint(match.groupValues[3])
        val secondDuration = parseDuration(match.groupValues[4]) ?: return null
        if (firstDuration == secondDuration && firstHint == null && secondHint == null) {
            return ParsedTiming(title, firstDuration)
        }
        return ParsedTiming(title, firstDuration, firstHint, secondDuration, secondHint)
    }

    private fun parseSingleEndingTrack(
        label: String,
        fallbackTitle: String?,
        ornament: Char?,
    ): ParsedTiming? {
        for (pattern in wrappedEndingTimes) {
            val match = pattern.find(label) ?: continue
            val rawTitle = label.substring(0, match.range.first)
            val title = cleanTrackTitle(rawTitle, fallbackTitle, ornament) ?: return null
            val hint = parseVariantHint(match.groupValues[1])
            val durationMs = parseDuration(match.groupValues[2]) ?: return null
            return ParsedTiming(title, durationMs, hint)
        }
        val bare = bareEndingTime.find(label) ?: return null
        val rawTitle = label.substring(0, bare.range.first)
        val title = cleanTrackTitle(rawTitle, fallbackTitle, ornament) ?: return null
        val durationMs = parseDuration(bare.groupValues[1]) ?: return null
        return ParsedTiming(title, durationMs)
    }

    private fun parseLeadingWrappedTrack(label: String, ornament: Char?): ParsedTiming? {
        for (pattern in wrappedLeadingTimes) {
            val match = pattern.matchEntire(label) ?: continue
            val hint = parseVariantHint(match.groupValues[1])
            val durationMs = parseDuration(match.groupValues[2]) ?: continue
            val title = cleanTrackTitle(match.groupValues[3], null, ornament) ?: continue
            return ParsedTiming(title, durationMs, hint)
        }
        return null
    }

    private fun parseSpecialTrack(line: String, prologue: Boolean): DlsiteTrack? {
        val prefixPattern = if (prologue) prologueHeading else trailingSpecialPrefix
        val prefixMatch = prefixPattern.matchEntire(line)
        if (prefixMatch != null) {
            val keyword = prefixMatch.groupValues[1].trim()
            val remainder = prefixMatch.groupValues[2].trim()
            val parsed = parseSingleEndingTrack(remainder, keyword, leadingOrnament(line))
                ?: parseLeadingWrappedTrack(remainder, leadingOrnament(line))?.let {
                    it.copy(title = "$keyword ${it.title}".trim())
                }
                ?: return null
            val fullTitle = if (parsed.title == keyword || parsed.title.startsWith(keyword, ignoreCase = true)) {
                parsed.title
            } else {
                "$keyword ${parsed.title}".trim()
            }
            if (fullTitle.trimEnd(':', '：') in totalTitles) return null
            return DlsiteTrack(fullTitle, parsed.firstDurationMs)
        }
        if (!prologue && trailingSpecialAnywhere.containsMatchIn(line)) {
            val body = bulletedLine.matchEntire(line)?.groupValues?.get(1) ?: line
            val parsed = parseSingleEndingTrack(body, null, leadingOrnament(line)) ?: return null
            if (parsed.title.trimEnd(':', '：') in totalTitles) return null
            return DlsiteTrack(parsed.title, parsed.firstDurationMs)
        }
        return null
    }

    private fun parseBulletedTrack(line: String): DlsiteTrack? {
        val body = bulletedLine.matchEntire(line)?.groupValues?.get(1)?.trim() ?: return null
        val parsed = parseSingleEndingTrack(body, null, leadingOrnament(line)) ?: return null
        if (parsed.title.trimEnd(':', '：') in totalTitles) return null
        return DlsiteTrack(parsed.title, parsed.firstDurationMs)
    }

    private fun cleanTrackTitle(rawTitle: String, fallbackTitle: String?, ornament: Char?): String? {
        var cleaned = rawTitle.replace("\uFE0F", "").trim()
        if (ornament != null) {
            cleaned = cleaned.trimEnd(ornament).trimStart(ornament).trim()
        }
        cleaned = cleaned.trimEnd('・', '…').trimEnd()
        if (cleaned.isEmpty()) return fallbackTitle?.takeIf { it.isNotBlank() }
        if (cleaned.last() in "~～〜-–－+＋:：(（[［【〔") return null
        if (approximate.containsMatchIn(cleaned) || durationPattern.containsMatchIn(cleaned)) return null
        if (calendarDateSuffix.containsMatchIn(cleaned)) return null
        return cleaned
    }

    private fun parseVariantHint(raw: String): TrackVariantHint? {
        val label = raw.trim()
        if (label.isEmpty()) return null
        return when {
            effectWithoutPattern.matches(label) -> TrackVariantHint.WITHOUT_EFFECTS
            effectWithPattern.matches(label) -> TrackVariantHint.WITH_EFFECTS
            else -> null
        }
    }

    private fun parseDuration(label: String): Long? {
        val timing = Normalizer.normalize(label, Normalizer.Form.NFKC)
            .trim()
            .removeSurrounding("(", ")")
            .removeSurrounding("[", "]")
            .removeSurrounding("【", "】")
            .removeSurrounding("〔", "〕")
            .trim()
        if (!durationPattern.matches(timing)) return null
        val parts = timing.removeSuffix("秒").replace("時間", ":").replace('分', ':').split(':')
        val seconds = parts.fold(0L) { total, part -> total * SECONDS_PER_MINUTE + part.trim().toLong() }
        return (seconds * MILLIS_PER_SECOND).takeIf { it > 0L }
    }
}
