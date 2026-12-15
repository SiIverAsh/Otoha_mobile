package io.github.otoha.core

import java.io.IOException
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** Total network wait for optional metadata once tracks are playable. */
internal val TRACK_LOOKUP_TIMEOUT = 4.seconds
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
    val untimedTrackLists: List<List<String>> = emptyList(),
    val japaneseEditionWorkNumber: String = "",
)

/** Loads the optional public track list within the detail request's lookup budget. */
internal suspend fun loadDlsiteTrackList(
    workNumber: String,
    requestTrackPage: suspend (String) -> String,
): List<DlsiteTrack> = loadDlsiteWorkPage(workNumber, TRACK_LOOKUP_TIMEOUT, requestTrackPage)?.tracks.orEmpty()

/** Reads both fields without issuing a second request for the release date. */
internal suspend fun loadDlsiteWorkPage(
    workNumber: String,
    timeout: Duration,
    requestTrackPage: suspend (String) -> String,
): DlsiteWorkPage? = try {
    val workPage = withTimeoutOrNull(timeout) {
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
    private const val VERSION_DURATION_TOLERANCE_MS = 10_000L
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
    private const val TRACK_PREFIX = "(?:トラック|チャプター|(?i:tr(?:ack|k)?|ch(?:apter)?|ep(?:isode)?|no))[ \\t　._\\-]*"
    private const val HEADING_BODY = "(?:$TRACK_PREFIX|第[ \\t　]*)?$TRACK_NUMBER(?:[ \\t　]*[話章回])?"
    private const val EFFECT_WITH = "(?:(?:(?i:SE|BGM)|効果音|環境音)[ \\t　]*(?:(?:あり|有り|有)(?:[ \\t　._\\-]*(?i:ver\\.?|版))?|版)|(?:SE|BGM)[ \\t　._\\-]*(?i:ver\\.?)|(?i:(?:se|bgm)[ \\t　._\\-]+ver\\.?|with[ \\t　]*(?:SE|BGM)))"
    private const val EFFECT_WITHOUT = "(?:(?:(?i:SE|BGM)|効果音|環境音)[ \\t　]*(?:なし|無し|無)(?:[ \\t　._\\-]*(?i:ver\\.?|版))?|(?i:No[ \\t　._\\-]*(?:SE|BGM)(?:[ \\t　._\\-]*ver\\.?)?))"
    private const val EFFECT_LABEL = "(?:$EFFECT_WITH|$EFFECT_WITHOUT)"
    private const val DURATION_LABEL = "(?:(?:再生|収録)?時間|尺|(?i:time|length|duration))[ \\t　:：]*"
    private const val CUE_TAIL = "(?:[ \\t　]*[,、/／][ \\t　]*(?:フィニッシュ|射精|絶頂|イキ|(?i:finish|climax))[^)）\\]］】〕]*)?"
    private const val INNER_SINGLE_TIME = "[ \\t　]*(?:($EFFECT_LABEL)[ \\t　]*[/／:：\\-]?[ \\t　]*)?(?:$DURATION_LABEL)?($TIME_FORMAT)$CUE_TAIL[ \\t　]*"
    private const val WRAPPED_ROUND_TIME = "[(（]$INNER_SINGLE_TIME[)）]"
    private const val WRAPPED_SQUARE_TIME = "\\[$INNER_SINGLE_TIME\\]"
    private const val WRAPPED_FULL_SQUARE_TIME = "［$INNER_SINGLE_TIME］"
    private const val WRAPPED_LENTICULAR_TIME = "【$INNER_SINGLE_TIME】"
    private const val WRAPPED_TORTOISE_TIME = "〔$INNER_SINGLE_TIME〕"
    private const val UNCLOSED_COLON_TIME = "[(（][ \\t　]*(?:($EFFECT_LABEL)[ \\t　]*[/／:：\\-]?[ \\t　]*)?($COLON_TIME)[ \\t　]*"
    private const val OPEN_BRACKET = "[(（\\[［【〔]"
    private const val CLOSE_BRACKET = "[)）\\]］】〕]"
    private const val DUAL_PART = "[ \\t　]*($EFFECT_LABEL)?[ \\t　]*[/／:：\\-]?[ \\t　]*($TIME_FORMAT)[ \\t　]*"
    private const val DUAL_LABELED_PART = "[ \\t　]*($EFFECT_LABEL)[ \\t　]*[/／:：\\-]?[ \\t　]*($TIME_FORMAT)[ \\t　]*"
    private const val DUAL_DIVIDER = "[ \\t　]*[/／,、・][ \\t　]*"
    private const val SPECIAL_KEYWORDS = "エピローグ|エンディング|フリートーク|キャストトーク|アフタートーク|ボーナストラック|スペシャル|番外編|おまけ|特典|あとがき|後書き|(?:トラック|(?i:track|tr))[ \\t　._\\-]*(?i:sp|ex)|(?i:sp)[ \\t　._\\-]*(?:トラック|(?i:track))|(?i:epilogue|ending|bonus(?:[ _\\-]*track)?|free[ _\\-]*talk|cast[ _\\-]*talk|ex(?:[ _\\-]*track|トラック)?)"
    private const val SPECIAL_MODIFIER = "(?:[(（][^()（）]{1,24}[)）])?"

    private val durationPattern = Regex("$TIME_FORMAT")
    private val effectWithPattern = Regex("^$EFFECT_WITH$")
    private val effectWithoutPattern = Regex("^$EFFECT_WITHOUT$")
    private val trailingVersionTag = Regex("(?:$OPEN_BRACKET[ \\t　]*($EFFECT_LABEL)[ \\t　]*$CLOSE_BRACKET|[ \\t　_\\-]+($EFFECT_LABEL))$")
    private val wrappedEndingTimes = listOf(
        Regex("$WRAPPED_ROUND_TIME$"),
        Regex("$WRAPPED_SQUARE_TIME$"),
        Regex("$WRAPPED_FULL_SQUARE_TIME$"),
        Regex("$WRAPPED_LENTICULAR_TIME$"),
        Regex("$WRAPPED_TORTOISE_TIME$"),
    )
    private val unclosedColonEndingTime = Regex("$UNCLOSED_COLON_TIME$")
    private val bareEndingTime = Regex("(?<![0-9０-９:：])($TIME_FORMAT)$")
    private val arrowCueSuffix = Regex("[ \\t　]*(?:→|⇒|➡|->).*$")
    private val trailingParenNote = Regex("[ \\t　]*[(（][^()（）]{1,48}[)）]$")
    private val wrappedLeadingTimes = listOf(
        Regex("^$WRAPPED_ROUND_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_SQUARE_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_FULL_SQUARE_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_LENTICULAR_TIME[ \\t　:：\\-–—・]*(.+)$"),
        Regex("^$WRAPPED_TORTOISE_TIME[ \\t　:：\\-–—・]*(.+)$"),
    )
    private val standaloneWrappedTimes = listOf(
        Regex("^$WRAPPED_ROUND_TIME$"),
        Regex("^$WRAPPED_SQUARE_TIME$"),
        Regex("^$WRAPPED_FULL_SQUARE_TIME$"),
        Regex("^$WRAPPED_LENTICULAR_TIME$"),
        Regex("^$WRAPPED_TORTOISE_TIME$"),
    )
    private val dualSeparatedEndingTime = Regex("$OPEN_BRACKET$DUAL_PART$CLOSE_BRACKET$DUAL_DIVIDER$OPEN_BRACKET$DUAL_PART$CLOSE_BRACKET$")
    private val dualInsideEndingTime = Regex("$OPEN_BRACKET$DUAL_LABELED_PART$DUAL_DIVIDER$DUAL_LABELED_PART$CLOSE_BRACKET$")
    private val approximate = Regex("(?i)(?:約|およそ|\\babout|\\bapprox(?:\\.|imately)?)$")
    private val rangeBeforeTiming = Regex("$TIME_FORMAT[ \\t　]*[~～〜\\-–—]|(?i:$TIME_FORMAT[ \\t　]+to)$")
    private val calendarDateSuffix = Regex("(?:$DIGIT{4}[/／年][ \\t　]*)?$DIGIT{1,2}[/／月][ \\t　]*$DIGIT{1,2}日?$")
    private val baseTitleOrdinalPrefix = Regex("^(?:[a-z]{1,6}[0-9]{1,4}[_\\-. ]+)?(?:track|trk|tr|ch(?:apter)?|ep(?:isode)?|トラック|チャプター|第)?[_\\-. 　]*[0-9]{1,4}(?:[話章回])?[_\\-. 　:：]*")
    private val baseTitleIgnoredChars = Regex("[\\p{Z}\\s'\"『』「」【】()（）\\[\\]［］_\\-・!！?？~～〜…]+")

    private val bracketedRows = listOf(
        Regex("^$LEADING_MARK?【[ \\t　]*($HEADING_BODY)[ \\t　]*】(.*)$"),
        Regex("^$LEADING_MARK?\\[[ \\t　]*($HEADING_BODY)[ \\t　]*\\](.*)$"),
        Regex("^$LEADING_MARK?［[ \\t　]*($HEADING_BODY)[ \\t　]*］(.*)$"),
        Regex("^$LEADING_MARK?◤[ \\t　]*($HEADING_BODY)[ \\t　]*◢(.*)$"),
    )
    private val prefixedRow = Regex("^$LEADING_MARK?($TRACK_PREFIX($TRACK_NUMBER))[ .．、_|｜:：\\t　\\-–—]*([^0-9０-９A-Za-z].*|)$")
    private val subTrackRow = Regex("^$LEADING_MARK?(?:$TRACK_PREFIX)?($TRACK_NUMBER)([A-Za-z])[ .．、_|｜:：\\t　\\-–—]+([^0-9０-９].*|)$")
    private val hashRow = Regex("^$LEADING_MARK?(#($TRACK_NUMBER))[ .．、_|｜:：\\t　\\-–—]+([^0-9０-９].*|)$")
    private val episodeSpacedRow = Regex("^$LEADING_MARK?(第?[ \\t　]*($TRACK_NUMBER)[ \\t　]*[話章])[ .．、_|｜:：\\t　\\-–—]+([^0-9０-９].*|)$")
    private val episodeCompactRow = Regex("^$LEADING_MARK?(第?[ \\t　]*($TRACK_NUMBER)[ \\t　]*[話章])($OPEN_BRACKET.*|[『「].*|)$")
    private val circledRow = Regex("^$LEADING_MARK?($CIRCLED_NUMBER)[ .．、_|｜:：\\t　\\-–—]*(.*)$")
    private val separatedNumberRow = Regex("^$LEADING_MARK?($TRACK_NUMBER)[ .．、_|｜:：\\t　]+([^0-9０-９].*|)$")
    private val compactNumberRow = Regex("^$LEADING_MARK?($TRACK_NUMBER)([^0-9０-９A-Za-z,，/／%％].*)$")
    private val digitsInHeading = Regex("$TRACK_NUMBER")
    private val keywordInHeading = Regex("(?:トラック|チャプター|[話章回]|(?i:tr|ch|ep|no))")
    private val prologueHeading = Regex("^$LEADING_MARK?(?:【[ \\t　]*((?:プロローグ|オープニング|導入|(?i:prologue|opening))$SPECIAL_MODIFIER)[ \\t　]*】|(プロローグ|オープニング|導入|(?i:prologue|opening)))(.*)$")
    private val trailingSpecialPrefix = Regex("^$LEADING_MARK?(?:【[ \\t　]*((?:$SPECIAL_KEYWORDS)$SPECIAL_MODIFIER)[ \\t　]*】|◤[ \\t　]*((?:$SPECIAL_KEYWORDS)$SPECIAL_MODIFIER)[ \\t　]*◢|($SPECIAL_KEYWORDS))(.*)$")
    private val trailingSpecialAnywhere = Regex("(?:エピローグ|フリートーク|キャストトーク|アフタートーク|ボーナストラック|(?i:free[ _\\-]*talk|cast[ _\\-]*talk))")
    private val bonusSectionDivider = Regex("(?:早期特典|購入特典|限定特典|特典トラック|ボーナストラック|おまけトラック)")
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
        val isSubTrack: Boolean = false,
    )

    private data class ParsedTiming(
        val title: String,
        val firstDurationMs: Long,
        val firstHint: TrackVariantHint? = null,
        val secondDurationMs: Long? = null,
        val secondHint: TrackVariantHint? = null,
        val usedLenientSyntax: Boolean = false,
    )

    private data class BlockParseResult(
        val firstOrdinal: Int = -1,
        val lastNextOrdinal: Int = -1,
        val firstEntries: List<DlsiteTrack> = emptyList(),
        val firstHint: TrackVariantHint? = null,
        val secondEntries: List<DlsiteTrack>? = null,
        val secondHint: TrackVariantHint? = null,
        val hasDualTimings: Boolean = false,
        val usedLenientSyntax: Boolean = false,
        val bonusSplitCounts: List<Int> = emptyList(),
        val invalid: Boolean = false,
        val prologues: List<DlsiteTrack> = emptyList(),
        val trailings: List<DlsiteTrack> = emptyList(),
        val bulletTracks: List<DlsiteTrack> = emptyList(),
        val untimedTitles: List<String> = emptyList(),
    )

    private data class StitchedSequence(
        val firstEntries: List<DlsiteTrack>,
        val firstHint: TrackVariantHint?,
        val secondEntries: List<DlsiteTrack>?,
        val secondHint: TrackVariantHint?,
        val hasDualTimings: Boolean,
        val usedLenientSyntax: Boolean,
        val bonusSplitCounts: List<Int>,
        val prologues: List<DlsiteTrack>,
        val trailings: List<DlsiteTrack>,
    )

    /** Returns the one complete timed list, or an empty list for ambiguous pages. */
    fun parse(html: String): List<DlsiteTrack> {
        val document = Jsoup.parse(html)
        return parseTracks(document)
    }

    /** Reads product metadata using the same DOM as the timed track list. */
    fun parseWorkPage(html: String, workNumber: String): DlsiteWorkPage {
        val document = Jsoup.parse(html, "https://www.dlsite.com/")
        if (!canonicalIsValidDlsiteProduct(document)) {
            return DlsiteWorkPage(tracks = emptyList(), releaseDate = "", candidateTrackLists = emptyList())
        }
        val blocks = document.select(TRACK_DESCRIPTION_SELECTOR).flatMap(::parseDescriptionBlock)
        val primary = parseTracks(document, blocks)
        val candidates = parseCandidateTrackLists(document, primary, blocks)
        val untimed = parseUntimedTrackLists(document, blocks)
        val releaseDate = if (canonicalMatchesEdition(document, workNumber)) parseReleaseDate(document) else ""
        return DlsiteWorkPage(
            tracks = primary,
            releaseDate = releaseDate,
            candidateTrackLists = candidates,
            untimedTrackLists = untimed,
            japaneseEditionWorkNumber = parseJapaneseEditionWorkNumber(document, workNumber),
        )
    }

    private fun parseTracks(
        document: Document,
        precomputedBlocks: List<BlockParseResult>? = null,
    ): List<DlsiteTrack> {
        val tables = document.select(TRACK_LIST_SELECTOR).map(::parseTable).filter { it.size >= MIN_TRACK_COUNT }
        if (tables.isNotEmpty()) return tables.singleOrNull().orEmpty()

        val blocks = precomputedBlocks ?: document.select(TRACK_DESCRIPTION_SELECTOR).flatMap(::parseDescriptionBlock)
        val sequences = stitchBlocks(blocks)
            .filter { !it.hasDualTimings && !it.usedLenientSyntax && it.firstEntries.size >= MIN_TRACK_COUNT }
            .map { it.firstEntries }
        return deduplicateSameTitleLists(sequences).singleOrNull().orEmpty()
    }

    private fun parseCandidateTrackLists(
        document: Document,
        primary: List<DlsiteTrack>,
        blocks: List<BlockParseResult>,
    ): List<CandidateTrackList> {
        val results = mutableListOf<CandidateTrackList>()
        fun addRawCandidate(entries: List<DlsiteTrack>, hint: TrackVariantHint? = null) {
            if (entries.size < MIN_TRACK_COUNT) return
            if (results.none { it.entries == entries && it.variantHint == hint }) {
                results += CandidateTrackList(entries, hint)
            }
        }
        fun addCandidateWithDecompositions(entries: List<DlsiteTrack>, hint: TrackVariantHint? = null) {
            addRawCandidate(entries, hint)
            for (slice in decomposeConcatenatedVersions(entries)) {
                addRawCandidate(slice.entries, slice.variantHint)
            }
        }
        if (primary.isNotEmpty()) addCandidateWithDecompositions(primary)

        val tables = document.select(TRACK_LIST_SELECTOR).mapNotNull { table ->
            val entries = parseTable(table)
            if (entries.size < MIN_TRACK_COUNT) null else CandidateTrackList(entries, tableVariantHint(table))
        }
        tables.forEach { addCandidateWithDecompositions(it.entries, it.variantHint) }
        if (tables.size == 2) addRawCandidate(tables[0].entries + tables[1].entries)

        if (tables.size == 1) {
            val tableTrailings = blocks.flatMap { it.trailings }.distinct()
            for (count in 1..tableTrailings.size) {
                addRawCandidate(tables[0].entries + tableTrailings.take(count), tables[0].variantHint)
            }
        }
        val stitched = stitchBlocks(blocks)
        for (sequence in stitched) {
            addSequenceCandidates(sequence, ::addCandidateWithDecompositions)
        }
        val distinctSequences = stitched.filter { !it.hasDualTimings && it.firstEntries.size >= MIN_TRACK_COUNT }
        if (distinctSequences.size in 2..4 &&
            distinctSequences.mapNotNull { it.firstHint }.distinct().size <= 1 &&
            deduplicateSameTitleLists(distinctSequences.map { it.firstEntries }).size == distinctSequences.size
        ) {
            val combinedCore = distinctSequences.flatMap { it.firstEntries }
            val combinedHint = distinctSequences.firstNotNullOfOrNull { it.firstHint }
            addRawCandidate(combinedCore, combinedHint)
            val tailExtras = distinctSequences.last().trailings
            if (tailExtras.isNotEmpty()) {
                addRawCandidate(combinedCore + tailExtras, combinedHint)
            }
        }
        for (block in blocks) {
            if (block.firstEntries.isEmpty() && !block.invalid && block.bulletTracks.size >= MIN_TRACK_COUNT) {
                addCandidateWithDecompositions(block.bulletTracks)
            }
        }
        return results
    }

    private fun parseUntimedTrackLists(document: Document, blocks: List<BlockParseResult>): List<List<String>> {
        val lists = mutableListOf<List<String>>()
        for (table in document.select(TRACK_LIST_SELECTOR)) {
            val untimed = parseUntimedTable(table)
            if (untimed.size >= MIN_TRACK_COUNT && untimed !in lists) lists += untimed
        }
        for (block in blocks) {
            if (block.untimedTitles.size >= MIN_TRACK_COUNT && block.untimedTitles !in lists) {
                lists += block.untimedTitles
            }
        }
        return lists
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
            for (splitCount in sequence.bonusSplitCounts) {
                if (splitCount in MIN_TRACK_COUNT until core.size) {
                    addCandidate(core.take(splitCount), hint)
                    if (sequence.prologues.isNotEmpty()) {
                        addCandidate(sequence.prologues + core.take(splitCount), hint)
                    }
                }
            }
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

    /** Splits a single list containing 2–4 concatenated versions (e.g. No-SE + SEver) into per-version candidates. */
    internal fun decomposeConcatenatedVersions(entries: List<DlsiteTrack>): List<CandidateTrackList> {
        if (entries.size < MIN_TRACK_COUNT * 2) return emptyList()
        for (versionCount in 2..4) {
            if (entries.size % versionCount != 0) continue
            val chunkSize = entries.size / versionCount
            if (chunkSize < MIN_TRACK_COUNT) continue
            val chunks = entries.chunked(chunkSize)
            val analyzed = chunks.map { chunk -> chunk.map { entry -> splitTitleVersionTag(entry.title) } }
            val firstNormTitles = analyzed.first().map { normalizeBaseTitle(it.first) }
            val firstSortedTitles = firstNormTitles.sorted()
            val firstSortedDurations = chunks.first().map { it.durationMs }.sorted()
            val chunkHints = analyzed.map(::uniformChunkVariantHint)

            val allMatch = (1 until versionCount).all { index ->
                val normTitles = analyzed[index].map { normalizeBaseTitle(it.first) }
                val sameMultiset = normTitles.sorted() == firstSortedTitles && firstNormTitles.all { it.isNotEmpty() }
                val positionalMatches = firstNormTitles.zip(normTitles).count { (a, b) -> a.isNotEmpty() && a == b }
                val titleMatches = sameMultiset ||
                    (chunkSize >= 4 && positionalMatches >= chunkSize - 2 && positionalMatches * 2 > chunkSize)
                if (!titleMatches) return@all false

                val hasDistinctHint = chunkHints[index] != null && chunkHints[index] != chunkHints.first()
                val positionalDurationMatches = chunks.first().zip(chunks[index]).all { (a, b) ->
                    abs(a.durationMs - b.durationMs) <= VERSION_DURATION_TOLERANCE_MS
                }
                val multisetDurationMatches = sameMultiset &&
                    firstSortedDurations.zip(chunks[index].map { it.durationMs }.sorted()).all { (a, b) ->
                        abs(a - b) <= VERSION_DURATION_TOLERANCE_MS
                    }
                hasDistinctHint || positionalDurationMatches || multisetDurationMatches
            }
            if (!allMatch) continue

            val resolvedHints = if (versionCount == 2) {
                when {
                    chunkHints[0] == null && chunkHints[1] == TrackVariantHint.WITH_EFFECTS ->
                        listOf(TrackVariantHint.WITHOUT_EFFECTS, TrackVariantHint.WITH_EFFECTS)
                    chunkHints[0] == null && chunkHints[1] == TrackVariantHint.WITHOUT_EFFECTS ->
                        listOf(TrackVariantHint.WITH_EFFECTS, TrackVariantHint.WITHOUT_EFFECTS)
                    chunkHints[0] == TrackVariantHint.WITH_EFFECTS && chunkHints[1] == null ->
                        listOf(TrackVariantHint.WITH_EFFECTS, TrackVariantHint.WITHOUT_EFFECTS)
                    chunkHints[0] == TrackVariantHint.WITHOUT_EFFECTS && chunkHints[1] == null ->
                        listOf(TrackVariantHint.WITHOUT_EFFECTS, TrackVariantHint.WITH_EFFECTS)
                    else -> chunkHints
                }
            } else {
                chunkHints
            }
            return chunks.mapIndexed { index, chunk -> CandidateTrackList(chunk, resolvedHints[index]) }
        }
        return emptyList()
    }

    private fun splitTitleVersionTag(title: String): Pair<String, TrackVariantHint?> {
        val trimmed = title.trim()
        val match = trailingVersionTag.find(trimmed) ?: return trimmed to null
        val label = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val hint = parseVariantHint(label) ?: return trimmed to null
        val base = trimmed.substring(0, match.range.first).trim()
        return (base.ifEmpty { trimmed }) to hint
    }

    private fun uniformChunkVariantHint(items: List<Pair<String, TrackVariantHint?>>): TrackVariantHint? {
        val nonNull = items.mapNotNull { it.second }
        if (nonNull.isEmpty()) return null
        val distinct = nonNull.distinct()
        if (distinct.size != 1) return null
        return distinct.single().takeIf { nonNull.size * 2 >= items.size }
    }

    private fun normalizeBaseTitle(title: String): String {
        val folded = Normalizer.normalize(title, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
        val withoutOrdinal = baseTitleOrdinalPrefix.replaceFirst(folded, "")
        return (withoutOrdinal.ifEmpty { folded }).replace(baseTitleIgnoredChars, "")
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
            var usedLenient = block.usedLenientSyntax
            val bonusSplitCounts = block.bonusSplitCounts.toMutableList()
            var expectedNext = block.lastNextOrdinal
            val trailings = block.trailings.toMutableList()
            var cursor = index + 1
            while (cursor < blocks.size) {
                val next = blocks[cursor]
                if (!next.invalid && next.firstEntries.isNotEmpty() && next.firstOrdinal == expectedNext) {
                    val offset = firstEntries.size
                    val mergedSecond = when {
                        secondEntries == null && next.secondEntries == null -> null
                        else -> (secondEntries ?: firstEntries) + (next.secondEntries ?: next.firstEntries)
                    }
                    firstEntries = firstEntries + next.firstEntries
                    if (firstHint == null) firstHint = next.firstHint
                    secondEntries = mergedSecond
                    if (secondHint == null) secondHint = next.secondHint
                    hasDual = hasDual || next.hasDualTimings
                    usedLenient = usedLenient || next.usedLenientSyntax
                    bonusSplitCounts += next.bonusSplitCounts.map { offset + it }
                    expectedNext = next.lastNextOrdinal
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
                usedLenientSyntax = usedLenient,
                bonusSplitCounts = bonusSplitCounts.distinct(),
                prologues = if (block.firstOrdinal in 0..1) block.prologues else emptyList(),
                trailings = trailings,
            )
            index = cursor
        }
        return sequences
    }

    private fun canonicalIsValidDlsiteProduct(document: Document): Boolean {
        val canonicalLink = document.selectFirst("link[rel=canonical][href]") ?: return true
        val url = canonicalLink.absUrl("href").toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host !in setOf("www.dlsite.com", "dlsite.com")) return false
        return productPath.matches(url.encodedPath)
    }

    private fun canonicalMatchesEdition(document: Document, workNumber: String): Boolean {
        val canonicalLink = document.selectFirst("link[rel=canonical][href]") ?: return true
        val url = canonicalLink.absUrl("href").toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host !in setOf("www.dlsite.com", "dlsite.com")) return false
        val edition = productPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
        return workNumber.equals(edition, ignoreCase = true)
    }

    private fun parseJapaneseEditionWorkNumber(document: Document, workNumber: String): String {
        for (link in document.select("[data-component=work-language-link][data-work-no]")) {
            val candidate = AsmrOneParser.canonicalWorkNumber(link.attr("data-work-no"))
            if (!candidate.startsWith("RJ") || candidate.equals(workNumber, ignoreCase = true)) continue
            val label = link.selectFirst(".c-workEdition__itemLabel")?.text()?.trim()
                ?: link.text().trim()
            if (label == "日本語" || label.startsWith("日本語")) return candidate
        }
        return ""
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

    private fun parseUntimedTable(table: Element): List<String> {
        val rows = table.children().filter { it.normalName() == "li" && it.hasClass(TRACK_ITEM_CLASS) }
        val titles = mutableListOf<String>()
        var anyMissingTime = false
        for ((index, row) in rows.withIndex()) {
            val title = row.select(TRACK_TITLE_SELECTOR).singleOrNull()?.text()?.trim().orEmpty()
            if (index == rows.lastIndex && isTrailingTotalTitle(title)) continue
            if (title.isEmpty()) return emptyList()
            val timing = row.select(TRACK_TIME_SELECTOR).singleOrNull()?.text()?.trim().orEmpty()
            if (timing.isEmpty() && parseSingleEndingTrack(title, null, null) == null) {
                anyMissingTime = true
            }
            titles += title
        }
        return if (anyMissingTime) titles else emptyList()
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

    private fun parseDescriptionBlock(description: Element): List<BlockParseResult> {
        val lines = extractLines(description)
        val subBlocks = mutableListOf<BlockParseResult>()

        var firstEntries = mutableListOf<DlsiteTrack>()
        var secondEntries = mutableListOf<DlsiteTrack>()
        var firstOrdinal = -1
        var currentOrdinal = -1
        var expectedNextOrdinal = -1
        var firstHint: TrackVariantHint? = null
        var secondHint: TrackVariantHint? = null
        var hasDual = false
        var usedLenient = false
        var bonusSplits = mutableListOf<Int>()
        var prologues = mutableListOf<DlsiteTrack>()
        var preTrailings = mutableListOf<DlsiteTrack>()
        var postTrailings = mutableListOf<DlsiteTrack>()
        var blockHint: TrackVariantHint? = null
        var footerReached = false
        var currentBulletRun = mutableListOf<DlsiteTrack>()
        var bestBulletRun = emptyList<DlsiteTrack>()
        var untimedTitles = mutableListOf<String>()
        var untimedFirstOrdinal = -1
        var untimedValid = true

        fun flushSubBlock() {
            subBlocks += BlockParseResult(
                firstOrdinal = firstOrdinal,
                lastNextOrdinal = expectedNextOrdinal,
                firstEntries = firstEntries.toList(),
                firstHint = firstHint ?: blockHint,
                secondEntries = secondEntries.toList().takeIf { hasDual },
                secondHint = secondHint,
                hasDualTimings = hasDual,
                usedLenientSyntax = usedLenient,
                bonusSplitCounts = bonusSplits.toList(),
                prologues = prologues.toList(),
                trailings = if (firstEntries.isEmpty()) preTrailings.distinct() else postTrailings.toList(),
                bulletTracks = bestBulletRun,
                untimedTitles = if (firstEntries.isEmpty() && untimedValid) untimedTitles.toList() else emptyList(),
            )
            firstEntries = mutableListOf()
            secondEntries = mutableListOf()
            firstOrdinal = -1
            currentOrdinal = -1
            expectedNextOrdinal = -1
            firstHint = null
            secondHint = null
            hasDual = false
            usedLenient = false
            bonusSplits = mutableListOf()
            prologues = mutableListOf()
            preTrailings = mutableListOf()
            postTrailings = mutableListOf()
            blockHint = null
            footerReached = false
            currentBulletRun = mutableListOf()
            bestBulletRun = emptyList()
            untimedTitles = mutableListOf()
            untimedFirstOrdinal = -1
            untimedValid = true
        }

        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val heading = matchHeading(line)
            if (heading != null) {
                currentBulletRun = mutableListOf()
                var consumedNextLine = false
                var parsed = parseNumberedTrack(heading.label, heading.fallbackTitle, heading.ornament)
                if (parsed == null) {
                    val nextLine = lines.getOrNull(index + 1)
                    if (nextLine != null && matchHeading(nextLine) == null &&
                        parseSpecialTrack(nextLine, null, true) == null &&
                        parseSpecialTrack(nextLine, null, false) == null
                    ) {
                        val twoLine = parseContinuationTiming(heading, nextLine)
                        if (twoLine != null) {
                            parsed = twoLine
                            consumedNextLine = true
                        }
                    }
                }
                if (parsed == null) {
                    parsed = parseUnclosedColonTrack(heading.label, heading.fallbackTitle, heading.ornament)
                }

                if (footerReached) {
                    if (parsed != null) return listOf(BlockParseResult(invalid = true))
                    index++
                    continue
                }

                // Restart a fresh sub-block when numbering resets to 0/1 after a complete timed list.
                if (firstEntries.size >= MIN_TRACK_COUNT && !heading.isSubTrack &&
                    heading.ordinal in 0..1 && heading.ordinal != expectedNextOrdinal && parsed != null
                ) {
                    flushSubBlock()
                }

                if (parsed == null) {
                    if (firstEntries.isNotEmpty()) {
                        if (firstEntries.size >= MIN_TRACK_COUNT && !heading.isSubTrack && heading.ordinal == 1) {
                            footerReached = true
                            index++
                            continue
                        }
                        return listOf(BlockParseResult(invalid = true))
                    }
                    val untimed = cleanUntimedHeadingTitle(heading)
                    if (untimed == null) {
                        untimedValid = false
                    } else if (untimedTitles.isEmpty()) {
                        if (heading.ordinal in 0..1 && !heading.isSubTrack) {
                            untimedFirstOrdinal = heading.ordinal
                            untimedTitles += untimed
                        } else {
                            untimedValid = false
                        }
                    } else if (heading.ordinal == untimedFirstOrdinal + untimedTitles.size && !heading.isSubTrack) {
                        untimedTitles += untimed
                    } else {
                        untimedValid = false
                    }
                    index++
                    continue
                }

                if (untimedTitles.isNotEmpty()) {
                    return listOf(BlockParseResult(invalid = true))
                }

                if (firstEntries.isEmpty()) {
                    if (heading.isSubTrack) return listOf(BlockParseResult(invalid = true))
                    firstOrdinal = heading.ordinal
                    currentOrdinal = heading.ordinal
                    expectedNextOrdinal = heading.ordinal + 1
                } else if (heading.isSubTrack && heading.ordinal == currentOrdinal) {
                    // Sub-numbered variant track (e.g. 01 -> 01H) keeps expectedNextOrdinal unchanged.
                } else if (!heading.isSubTrack && heading.ordinal == expectedNextOrdinal) {
                    currentOrdinal = heading.ordinal
                    expectedNextOrdinal = heading.ordinal + 1
                } else {
                    return listOf(BlockParseResult(invalid = true))
                }

                firstEntries += DlsiteTrack(parsed.title, parsed.firstDurationMs)
                if (parsed.usedLenientSyntax) usedLenient = true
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
                index += if (consumedNextLine) 2 else 1
                continue
            }

            if (firstEntries.size >= MIN_TRACK_COUNT && !footerReached && bonusSectionDivider.containsMatchIn(line)) {
                bonusSplits += firstEntries.size
            }

            val nextLine = lines.getOrNull(index + 1)?.takeIf {
                matchHeading(it) == null && parseSpecialTrack(it, null, true) == null &&
                    parseSpecialTrack(it, null, false) == null
            }
            var consumedSpecialNext = false
            if (firstEntries.isEmpty()) {
                val hintOnLine = lineVariantHint(line)
                if (hintOnLine != null) blockHint = hintOnLine
                val prologueResult = parseSpecialTrack(line, nextLine, prologue = true)
                if (prologueResult != null) {
                    prologues += prologueResult.first
                    if (prologueResult.second) consumedSpecialNext = true
                }
                val preTrailingResult = parseSpecialTrack(line, nextLine, prologue = false)
                if (preTrailingResult != null) {
                    preTrailings += preTrailingResult.first
                    if (preTrailingResult.second) consumedSpecialNext = true
                }
                if (untimedTitles.isNotEmpty() && untimedValid) {
                    parseUntimedSpecialTitle(line)?.let { untimedTitles += it }
                }
            } else if (!footerReached) {
                val hintOnLine = lineVariantHint(line)
                if (hintOnLine != null && firstEntries.size >= MIN_TRACK_COUNT) {
                    flushSubBlock()
                    blockHint = hintOnLine
                    index++
                    continue
                }
                val postTrailingResult = parseSpecialTrack(line, nextLine, prologue = false)
                if (postTrailingResult != null) {
                    postTrailings += postTrailingResult.first
                    if (postTrailingResult.second) consumedSpecialNext = true
                }
            }

            val bulletTrack = parseBulletedTrack(line)
            if (bulletTrack != null) {
                currentBulletRun += bulletTrack
                if (currentBulletRun.size > bestBulletRun.size) bestBulletRun = currentBulletRun.toList()
            } else {
                currentBulletRun = mutableListOf()
            }
            index += if (consumedSpecialNext) 2 else 1
        }

        flushSubBlock()
        return subBlocks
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
        subTrackRow.matchEntire(line)?.let { match ->
            val ordinal = Normalizer.normalize(match.groupValues[1], Normalizer.Form.NFKC).toInt()
            val suffix = match.groupValues[2]
            return HeadingMatch(ordinal, match.groupValues[3], "$ordinal$suffix", ornament, isSubTrack = true)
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

    private fun stripTrailingCueAnnotation(rawLabel: String): String {
        var label = rawLabel.trim()
        val arrowMatch = arrowCueSuffix.find(label)
        if (arrowMatch != null) {
            val beforeArrow = label.substring(0, arrowMatch.range.first).trim()
            if (wrappedEndingTimes.any { it.containsMatchIn(beforeArrow) }) {
                label = beforeArrow
            }
        }
        val noteMatch = trailingParenNote.find(label)
        if (noteMatch != null && wrappedEndingTimes.none { it.containsMatchIn(noteMatch.value.trim()) }) {
            val beforeNote = label.substring(0, noteMatch.range.first).trim()
            if (wrappedEndingTimes.any { it.containsMatchIn(beforeNote) }) {
                label = beforeNote
            }
        }
        return label
    }

    private fun parseNumberedTrack(
        rawLabel: String,
        fallbackTitle: String?,
        ornament: Char?,
    ): ParsedTiming? {
        val label = rawLabel.trim()
        parseDualEndingTrack(label, fallbackTitle, ornament)?.let { return it }
        val normalized = stripTrailingCueAnnotation(label)
        parseSingleEndingTrack(normalized, fallbackTitle, ornament)?.let { return it }
        return parseLeadingWrappedTrack(normalized, ornament)
    }

    private fun parseUnclosedColonTrack(
        rawLabel: String,
        fallbackTitle: String?,
        ornament: Char?,
    ): ParsedTiming? {
        val label = rawLabel.trim()
        val match = unclosedColonEndingTime.find(label) ?: return null
        val rawTitle = label.substring(0, match.range.first)
        val title = cleanTrackTitle(rawTitle, fallbackTitle, ornament) ?: return null
        val hint = parseVariantHint(match.groupValues[1])
        val durationMs = parseDuration(match.groupValues[2]) ?: return null
        return ParsedTiming(title, durationMs, hint, usedLenientSyntax = true)
    }

    private fun parseContinuationTiming(heading: HeadingMatch, nextLine: String): ParsedTiming? {
        val headingTitle = cleanUntimedHeadingTitle(heading) ?: return null
        val standalone = parseStandaloneTiming(nextLine)
        if (standalone != null) {
            return ParsedTiming(headingTitle, standalone.first, standalone.second)
        }
        val cleanedNext = stripTrailingCueAnnotation(nextLine)
        for (pattern in wrappedEndingTimes) {
            val match = pattern.find(cleanedNext) ?: continue
            val prefix = cleanedNext.substring(0, match.range.first).trim()
            if (prefix.isEmpty() || approximate.containsMatchIn(prefix) || rangeBeforeTiming.containsMatchIn(prefix)) {
                continue
            }
            val hint = parseVariantHint(match.groupValues[1])
            val durationMs = parseDuration(match.groupValues[2]) ?: continue
            val useNextAsTitle = headingTitle == heading.fallbackTitle
            val title = if (useNextAsTitle) cleanTrackTitle(prefix, headingTitle, null) ?: headingTitle else headingTitle
            return ParsedTiming(title, durationMs, hint)
        }
        return null
    }

    private fun parseStandaloneTiming(line: String): Pair<Long, TrackVariantHint?>? {
        val cleaned = stripTrailingCueAnnotation(line)
        for (pattern in standaloneWrappedTimes) {
            val match = pattern.matchEntire(cleaned) ?: continue
            val hint = parseVariantHint(match.groupValues[1])
            val durationMs = parseDuration(match.groupValues[2]) ?: continue
            return durationMs to hint
        }
        return null
    }

    private fun cleanUntimedHeadingTitle(heading: HeadingMatch): String? {
        val trimmed = heading.label.trim().trimStart('.', '．', ':', '：', '_', '-', '–', '—').trim()
        if (trimmed.isEmpty()) return heading.fallbackTitle?.takeIf { it.isNotBlank() }
        if (durationPattern.containsMatchIn(trimmed)) return null
        return cleanTrackTitle(trimmed, heading.fallbackTitle, heading.ornament)
    }

    private fun extractSpecialHeading(line: String, prologue: Boolean): Pair<String, String>? {
        if (prologue) {
            val match = prologueHeading.matchEntire(line) ?: return null
            val keyword = match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
            return keyword to match.groupValues[3]
        }
        val match = trailingSpecialPrefix.matchEntire(line) ?: return null
        val keyword = match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { match.groupValues[3] }.trim()
        return keyword to match.groupValues[4]
    }

    private fun parseUntimedSpecialTitle(line: String): String? {
        val (keyword, rawRemainder) = extractSpecialHeading(line, prologue = false) ?: return null
        val remainder = rawRemainder.trim().trimStart('.', '．', ':', '：', '_', '-', '–', '—').trim()
        if (durationPattern.containsMatchIn(remainder)) return null
        if (remainder.isEmpty()) return keyword
        val title = cleanTrackTitle(remainder, keyword, leadingOrnament(line)) ?: return null
        return if (title == keyword || title.startsWith(keyword, ignoreCase = true)) title else "$keyword $title"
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

    private fun parseSpecialTrack(
        line: String,
        nextLine: String?,
        prologue: Boolean,
    ): Pair<DlsiteTrack, Boolean>? {
        val extracted = extractSpecialHeading(line, prologue)
        if (extracted != null) {
            val (keyword, rawRemainder) = extracted
            val remainder = rawRemainder.trim()
                .trimStart('.', '．', ':', '：', '_', '-', '–', '—')
                .trim()
            val normalizedRemainder = stripTrailingCueAnnotation(remainder)
            val inlineParsed = parseSingleEndingTrack(normalizedRemainder, keyword, leadingOrnament(line))
                ?: parseLeadingWrappedTrack(normalizedRemainder, leadingOrnament(line))?.let {
                    it.copy(title = "$keyword ${it.title}".trim())
                }
            if (inlineParsed != null) {
                val fullTitle = formatSpecialTitle(keyword, inlineParsed.title)
                if (isTrailingTotalTitle(fullTitle)) return null
                return DlsiteTrack(fullTitle, inlineParsed.firstDurationMs) to false
            }
            if (nextLine != null && !durationPattern.containsMatchIn(remainder)) {
                val standalone = parseStandaloneTiming(nextLine)
                if (standalone != null) {
                    val base = if (remainder.isEmpty()) keyword else {
                        cleanTrackTitle(remainder, keyword, leadingOrnament(line)) ?: return null
                    }
                    val fullTitle = formatSpecialTitle(keyword, base)
                    if (isTrailingTotalTitle(fullTitle)) return null
                    return DlsiteTrack(fullTitle, standalone.first) to true
                }
            }
            return null
        }
        if (!prologue && trailingSpecialAnywhere.containsMatchIn(line)) {
            val body = stripTrailingCueAnnotation(bulletedLine.matchEntire(line)?.groupValues?.get(1) ?: line)
            val parsed = parseSingleEndingTrack(body, null, leadingOrnament(line))
                ?: parseUnclosedColonTrack(body, null, leadingOrnament(line))
                ?: return null
            if (isTrailingTotalTitle(parsed.title)) return null
            return DlsiteTrack(parsed.title, parsed.firstDurationMs) to false
        }
        return null
    }

    private fun formatSpecialTitle(keyword: String, parsedTitle: String): String =
        if (parsedTitle == keyword || parsedTitle.startsWith(keyword, ignoreCase = true)) {
            parsedTitle
        } else {
            "$keyword $parsedTitle".trim()
        }

    private fun parseBulletedTrack(line: String): DlsiteTrack? {
        val body = bulletedLine.matchEntire(line)?.groupValues?.get(1)?.trim() ?: return null
        val normalized = stripTrailingCueAnnotation(body)
        val parsed = parseSingleEndingTrack(normalized, null, leadingOrnament(line)) ?: return null
        if (isTrailingTotalTitle(parsed.title)) return null
        return DlsiteTrack(parsed.title, parsed.firstDurationMs)
    }

    private fun cleanTrackTitle(rawTitle: String, fallbackTitle: String?, ornament: Char?): String? {
        var cleaned = rawTitle.replace("\uFE0F", "").trim()
        if (ornament != null) {
            cleaned = cleaned.trimEnd(ornament).trimStart(ornament).trim()
        }
        cleaned = cleaned.trimEnd('・', '…').trimEnd()
        if (cleaned.isEmpty()) return fallbackTitle?.takeIf { it.isNotBlank() }
        val last = cleaned.last()
        if (last in "+＋:：(（[［【〔") return null
        if (last in "~～〜-–—－") {
            val preceding = cleaned.dropLast(1).trimEnd().lastOrNull()
            if (preceding == null || preceding in '0'..'9' || preceding in '０'..'９') return null
            if (last in "-–—－") {
                cleaned = cleaned.dropLast(1).trimEnd()
                if (cleaned.isEmpty()) return fallbackTitle?.takeIf { it.isNotBlank() }
            }
        }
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
