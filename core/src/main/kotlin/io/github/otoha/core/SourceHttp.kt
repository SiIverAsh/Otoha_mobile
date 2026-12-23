package io.github.otoha.core

import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val SOURCE_USER_AGENT = "Mozilla/5.0 (compatible; OtohaMobile/0.1)"

class SourceException(
    message: String,
    val status: Int? = null,
    val retryAfter: String? = null,
    val challenge: Boolean = false,
) : IOException(message)

fun SourceId.requestHeaders(): Map<String, String> {
    val origin = if (this == SourceId.ASMR_ONE) "https://asmr.one" else "https://asmr18.fans"
    return mapOf("User-Agent" to SOURCE_USER_AGENT, "Referer" to "$origin/", "Origin" to origin)
}

class SourceHttp(private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
    .callTimeout(35, TimeUnit.SECONDS).build()) {
    private class Gate {
        val mutex = Mutex()
        var lastStartMs: Long? = null
    }
    private data class Payload(val bytes: ByteArray, val charset: Charset) {
        fun decodeText(): String = bytes.toString(charset).removePrefix("\uFEFF")
    }
    private val gates = SourceId.entries.associateWith { Gate() }
    private val dlsiteGate = Gate()

    suspend fun get(url: String, source: SourceId): String = fetch(url, source).decodeText()

    /** Reads credits without requesting the track list, playlists, or other playback data. */
    suspend fun getWorkMetadata(work: WorkSummary): WorkMetadata? = when (work.ref.source) {
        SourceId.ASMR18 -> getAsmr18Metadata(work.ref)
        SourceId.ASMR_ONE -> getDlsiteProduct(work, parse = ::parseDlsiteMetadata)
    }

    /**
     * Reads the ASMR18 edition's official release date without fetching audio.
     * A missing product or date returns null. Source failures are retryable.
     */
    suspend fun getAsmr18ReleaseDate(work: WorkSummary): String? {
        if (work.ref.source != SourceId.ASMR18) return null
        val number = AsmrOneParser.canonicalWorkNumber(work.ref.id.substringAfterLast('/'))
        if (!number.startsWith("RJ")) return null
        if (work.workNumber.isNotBlank() && AsmrOneParser.canonicalWorkNumber(work.workNumber) != number) {
            return null
        }
        return getDlsiteProduct(work, number) { body, edition, _ ->
            parseDlsiteProductReleaseDate(body, edition)
        }
    }

    suspend fun getAsmr18LanguageEditions(work: WorkSummary): WorkLanguageInfo? =
        getAsmr18LanguageEditions(work) { url -> get(url, SourceId.ASMR18) }

    /**
     * Resolves DLsite translation links for an ASMR18 work, probing candidate sibling RJ pages
     * on ASMR18 so only playable editions are returned.
     */
    suspend fun getAsmr18LanguageEditions(
        work: WorkSummary,
        readAsmr18Page: suspend (String) -> String,
    ): WorkLanguageInfo? {
        if (work.ref.source != SourceId.ASMR18) return null
        val parts = work.ref.id.split('/')
        if (parts.size != 2) return null
        val category = parts[0]
        if (category !in Asmr18Parser.categories) return null
        val currentNumber = AsmrOneParser.canonicalWorkNumber(parts[1])
        if (!currentNumber.startsWith("RJ")) return null
        if (work.workNumber.isNotBlank() && AsmrOneParser.canonicalWorkNumber(work.workNumber) != currentNumber) {
            return null
        }

        val currentRecord = getDlsiteProduct(work, currentNumber) { body, edition, _ ->
            parseDlsiteLanguageRecord(body, edition)
        } ?: return null
        val rootFromRecord = currentRecord.originalWorkNumber
        val declared = if (currentRecord.declaredEditions.isNotEmpty()) {
            currentRecord.declaredEditions
        } else if (rootFromRecord.isNotEmpty() && rootFromRecord != currentNumber) {
            getDlsiteProduct(work, rootFromRecord) { body, edition, _ ->
                parseDlsiteLanguageRecord(body, edition)
            }?.declaredEditions.orEmpty()
        } else emptyList()

        if (declared.size < 2 && rootFromRecord.isEmpty()) return null

        data class ProbeTarget(
            val workNumber: String,
            val parentWorkNumber: String = "",
            val lang: String = "",
            val label: String = "",
            val isOriginal: Boolean = false,
        )

        val probeTargets = LinkedHashMap<String, ProbeTarget>()
        if (rootFromRecord.isNotEmpty() && rootFromRecord != currentNumber) {
            probeTargets[rootFromRecord] = ProbeTarget(
                workNumber = rootFromRecord,
                lang = "JPN",
                label = "日本語",
                isOriginal = true,
            )
        }
        for (edition in declared.take(MAX_LANGUAGE_EDITION_BRANCHES)) {
            if (edition.workNumber == currentNumber) continue
            if (edition.workNumber == rootFromRecord) {
                probeTargets[rootFromRecord] = ProbeTarget(
                    workNumber = rootFromRecord,
                    lang = edition.lang.ifBlank { "JPN" },
                    label = edition.label.ifBlank { "日本語" },
                    isOriginal = true,
                )
                continue
            }
            val record = getDlsiteProduct(work, edition.workNumber) { body, target, _ ->
                parseDlsiteLanguageRecord(body, target)
            }
            if (record == null) {
                probeTargets.putIfAbsent(
                    edition.workNumber,
                    ProbeTarget(
                        workNumber = edition.workNumber,
                        lang = edition.lang,
                        label = edition.label,
                        isOriginal = edition.workNumber == rootFromRecord,
                    ),
                )
            } else if (record.isParent && record.childWorkNumbers.isNotEmpty()) {
                for (childNo in record.childWorkNumbers) {
                    if (childNo == currentNumber) continue
                    probeTargets.putIfAbsent(
                        childNo,
                        ProbeTarget(
                            workNumber = childNo,
                            parentWorkNumber = edition.workNumber,
                            lang = record.lang.ifBlank { edition.lang },
                            label = edition.label,
                            isOriginal = false,
                        ),
                    )
                }
            } else if (!record.isParent) {
                probeTargets[record.workNumber] = ProbeTarget(
                    workNumber = record.workNumber,
                    parentWorkNumber = record.parentWorkNumber,
                    lang = record.lang.ifBlank { edition.lang },
                    label = edition.label,
                    isOriginal = record.isOriginal || record.workNumber == rootFromRecord,
                )
            }
        }

        val siblings = mutableListOf<PlayableEditionCandidate>()
        for (target in probeTargets.values.take(MAX_ASMR18_EDITION_PROBES)) {
            val candidateUrl = "${Asmr18Parser.baseUrl}/$category/${target.workNumber.lowercase( java.util.Locale.ROOT )}/"
            val html = readPublishedPage { readAsmr18Page(candidateUrl) } ?: continue
            val parsed = withContext(Dispatchers.Default) {
                runCatching { Asmr18Parser.parseWork(candidateUrl, html) }.getOrNull()
            } ?: continue
            siblings += PlayableEditionCandidate(
                ref = parsed.summary.ref,
                workNumber = target.workNumber,
                parentWorkNumber = target.parentWorkNumber,
                lang = target.lang,
                label = target.label,
                title = parsed.summary.title,
                isOriginal = target.isOriginal,
            )
        }

        val info = WorkLanguageEditions.buildLanguageInfo(
            current = PlayableEditionCandidate(
                ref = work.ref,
                workNumber = currentNumber,
                parentWorkNumber = currentRecord.parentWorkNumber,
                lang = currentRecord.lang,
                title = work.title,
                isOriginal = currentRecord.isOriginal,
            ),
            explicitOriginalWorkNumber = rootFromRecord,
            isOriginalFlag = currentRecord.isOriginal,
            declaredEditions = declared,
            siblings = siblings,
        )
        return info.takeIf { it.originalWorkNumber.isNotEmpty() || it.languageEditions.isNotEmpty() }
    }

    private suspend fun getAsmr18Metadata(ref: WorkRef): WorkMetadata? {
        val url = try {
            Asmr18Parser.pageUrl(ref.pageUrl.ifBlank { "${Asmr18Parser.baseUrl}/${ref.id}/" })
        } catch (_: IllegalArgumentException) {
            return null
        }
        val html = readPublishedPage { get(url, SourceId.ASMR18) } ?: return null
        return withContext(Dispatchers.Default) { parseAsmr18Metadata(html, url) }
    }

    /** Reads only the published series of the requested DLsite edition. */
    internal suspend fun getDlsiteSeries(work: WorkSummary): FacetValue? =
        getDlsiteProduct(work, parse = ::parseDlsiteSeries)

    /** Confirms a sale on the original storefront, excluding preorders. */
    suspend fun isDlsiteReleased(announcement: DlsiteAnnouncement): Boolean {
        val section = announcement.url.toHttpUrl().pathSegments.first()
        return readDlsiteProduct(announcement.workNumber, section) { body, number, _ ->
            parseDlsiteSaleStatus(body, number)
        } == true
    }

    /** Fetches original text and illustrations only for the opened preview. */
    suspend fun getAnnouncementIntroduction(announcement: DlsiteAnnouncement): List<IntroductionBlock> {
        val url = announcement.url.toHttpUrl()
        require(url.isHttps && url.host == "www.dlsite.com" && url.port == 443)
        val html = readPublishedPage { fetchDlsitePage(url) } ?: return emptyList()
        return withContext(Dispatchers.Default) {
            parseDlsiteIntroduction(Jsoup.parse(html, url.toString()), announcement.workNumber)
        }
    }

    private suspend fun <T> getDlsiteProduct(
        work: WorkSummary,
        number: String = AsmrOneParser.canonicalWorkNumber(work.workNumber.ifBlank { work.ref.id }),
        parse: (String, String, String) -> T?,
    ): T? {
        if (number.isEmpty()) return null
        return readDlsiteProduct(number, dlsiteStorefront(number, work.rating), parse)
    }

    private suspend fun <T> readDlsiteProduct(
        number: String,
        section: String,
        parse: (String, String, String) -> T?,
    ): T? {
        val url = "https://www.dlsite.com".toHttpUrl().newBuilder()
            .addPathSegment(section)
            .addPathSegments("api/=/product.json")
            .addQueryParameter("workno", number)
            .addQueryParameter("locale", "ja_JP")
            .build()
        val request = Request.Builder().url(url).header("User-Agent", SOURCE_USER_AGENT).build()
        val body = readPublishedPage { fetch(request, dlsiteGate).decodeText() } ?: return null
        return withContext(Dispatchers.Default) { parse(body, number, section) }
    }

    /** A removed work has no record. Access challenges and transport failures remain retryable. */
    private suspend fun readPublishedPage(read: suspend () -> String): String? = try {
        read()
    } catch (error: SourceException) {
        if (!error.challenge && (error.status == 404 || error.status == 410)) null else throw error
    }

    /** Looks up edition numbers in the official series archive on the original storefront. */
    internal suspend fun getDlsiteSeriesPage(series: FacetValue, page: Int, order: ReleaseOrder): DlsiteSeriesPage {
        val request = Request.Builder().url(dlsiteSeriesUrl(series, page, order))
            .header("User-Agent", SOURCE_USER_AGENT)
            .header("Cookie", DLSITE_COOKIE)
            .build()
        val html = fetch(request, dlsiteGate).decodeText()
        return withContext(Dispatchers.Default) { parseDlsiteSeriesPage(html, page) }
    }

    /**
     * Reads releases for [facet] on [storefront], newest first.
     * @throws IOException if the page cannot be read or parsed.
     */
    suspend fun getDlsiteFollowWorks(
        facet: FacetValue,
        storefront: DlsiteStorefront,
    ): List<DlsiteFollowWork> {
        val profileWorks = dlsiteMakerId(facet)?.let { makerId ->
            getDlsiteCircleProfileWorks(facet, dlsiteCircleProfileUrl(makerId, storefront))
        }
        val works = profileWorks ?: run {
            val url = dlsiteFollowUrl(facet, storefront)
            val html = fetchDlsitePage(url)
            withContext(Dispatchers.Default) { parseDlsiteFollowWorks(html, url, facet) }
        }
        return works.sortedByDescending { it.releaseDate }
    }

    private suspend fun getDlsiteCircleProfileWorks(
        facet: FacetValue,
        url: HttpUrl,
    ): List<DlsiteFollowWork>? {
        val html = readPublishedPage { fetchDlsitePage(url) } ?: return null
        return withContext(Dispatchers.Default) { parseDlsiteCircleProfileWorks(html, url, facet) }
    }

    private suspend fun fetchDlsitePage(url: HttpUrl): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", SOURCE_USER_AGENT)
            .header("Cookie", DLSITE_COOKIE)
            .build()
        return fetch(request, dlsiteGate).decodeText()
    }

    /**
     * Reads one storefront's voice previews for [season] (1, 11 or 21).
     * [onPage] receives only new works as each page arrives.
     * @throws IOException if fetching or parsing any page fails.
     */
    suspend fun getDlsiteCalendar(
        month: YearMonth,
        storefront: String,
        season: Int,
        onPage: (List<DlsiteAnnouncement>) -> Unit = {},
    ): List<DlsiteAnnouncement> {
        val query = DlsiteCalendarQuery(month, storefront, season)
        val seen = mutableSetOf<String>()
        val works = mutableListOf<DlsiteAnnouncement>()
        var page = 1
        while (true) {
            val html = fetchDlsitePage(query.url(page))
            val result = withContext(Dispatchers.Default) { query.parse(html, page) }
            val additions = result.announcements.filter { seen.add(it.workNumber) }
            works += additions
            if (additions.isNotEmpty()) onPage(additions)
            if (!result.hasNext) return works
            page++
        }
    }

    /**
     * Reads the selected edition's original text and illustration URLs.
     * A missing page yields no blocks. Transport failures throw IOException.
     */
    suspend fun getWorkIntroduction(work: WorkSummary): List<IntroductionBlock> {
        val number = AsmrOneParser.canonicalWorkNumber(work.workNumber)
        if (number.isEmpty()) return emptyList()
        val html = readPublishedPage { getDlsiteTrackPage(number, work.rating) } ?: return emptyList()
        return withContext(Dispatchers.Default) {
            parseDlsiteIntroduction(Jsoup.parse(html, "https://www.dlsite.com/"), number)
        }
    }

    /** Reads the original product page shared by track and text lookups. */
    internal suspend fun getDlsiteTrackPage(
        workNumber: String,
        rating: ContentRating = ContentRating.UNKNOWN,
    ): String {
        val storefront = dlsiteStorefront(workNumber, rating)
        val url = "https://www.dlsite.com/$storefront/work/=/product_id/".toHttpUrl().newBuilder()
            .addPathSegment("$workNumber.html")
            .build()
        return fetchDlsitePage(url)
    }

    /** Subtitle encoding fallback is intentionally separate from JSON/HTML decoding. */
    suspend fun getSubtitle(url: String, source: SourceId): String = decodeSubtitle(fetch(url, source).bytes)

    private suspend fun fetch(url: String, source: SourceId): Payload {
        val request = Request.Builder().url(url).apply {
            source.requestHeaders().forEach { (key, value) -> header(key, value) }
        }.build()
        val gate = if (source == SourceId.ASMR18 && Asmr18Parser.validMediaUrl(url)) null else gates.getValue(source)
        return fetch(request, gate)
    }

    private suspend fun fetch(request: Request, gate: Gate?): Payload {
        val call = client.newCall(request)
        if (gate != null) {
            gate.mutex.withLock {
                val now = System.nanoTime() / 1_000_000
                val wait = gate.lastStartMs?.let { 500L - (now - it) } ?: 0L
                if (wait > 0) delay(wait)
                currentCoroutineContext().ensureActive()
                gate.lastStartMs = System.nanoTime() / 1_000_000
            }
        } else {
            currentCoroutineContext().ensureActive()
        }

        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val payload = response.use { readResponse(it) }
                        continuation.resume(payload)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun readResponse(response: Response): Payload {
        val retry = response.header("Retry-After")
        if (response.header("CF-Mitigated").equals("challenge", true)) {
            throw SourceException("音源返回访问验证，请稍后重试", response.code, retry, true)
        }
        val body = response.body ?: throw SourceException("音源返回空响应", response.code, retry)
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        if (!response.isSuccessful) {
            val preview = readPrefix(body.byteStream(), 8192).toString(charset).lowercase()
            if (isChallenge(preview)) throw SourceException("音源返回访问验证，请稍后重试", response.code, retry, true)
            throw SourceException("音源 HTTP ${response.code}" +
                (retry?.let { "，Retry-After: $it" } ?: ""), response.code, retry)
        }
        if (body.contentLength() > MAX_RESPONSE_BYTES) throw SourceException("音源响应过大", response.code)
        val bytes = readPrefix(body.byteStream(), MAX_RESPONSE_BYTES + 1)
        if (bytes.size > MAX_RESPONSE_BYTES) throw SourceException("音源响应过大", response.code)
        val preview = bytes.copyOfRange(0, minOf(bytes.size, 8192)).toString(charset).lowercase()
        if (isChallenge(preview)) throw SourceException("音源返回访问验证，请稍后重试", response.code, retry, true)
        return Payload(bytes, charset)
    }

    private fun readPrefix(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(limit, 8192))
        val buffer = ByteArray(8192)
        while (output.size() < limit) {
            val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun isChallenge(preview: String): Boolean =
        "<title>just a moment" in preview || "/cdn-cgi/challenge-platform/" in preview

    companion object {
        internal const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val DLSITE_COOKIE = "locale=ja-jp; adultchecked=1"
        private const val MAX_LANGUAGE_EDITION_BRANCHES = 8
        private const val MAX_ASMR18_EDITION_PROBES = 8

        // Adapted from Otoha internal/subtitle/parse.go (GPL-3.0). Legacy encodings are
        // necessarily heuristic; BOM and valid UTF-8 always take precedence.
        internal fun decodeSubtitle(bytes: ByteArray): String {
            if (bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            }
            if (bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            }
            val content = if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) bytes.copyOfRange(3, bytes.size) else bytes
            try {
                return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString()
            } catch (_: CharacterCodingException) {
                // Continue with the two legacy encodings commonly used for the source's subtitles.
            }
            val candidates = listOf("Shift_JIS" to true, "GB18030" to false).mapNotNull { (name, favorKana) ->
                runCatching {
                    val text = content.toString(Charset.forName(name))
                    text to scoreDecoded(text, favorKana)
                }.getOrNull()
            }
            return candidates.maxByOrNull { it.second }?.first ?: content.toString(Charsets.UTF_8)
        }

        private fun scoreDecoded(text: String, favorKana: Boolean): Int {
            var score = 0
            for (char in text) score += when {
                char == '\uFFFD' -> -200
                char in '\u3040'..'\u30FF' -> if (favorKana) 6 else 1
                char in '\u4E00'..'\u9FFF' -> 3
                char in '\uFF61'..'\uFF9F' -> -4
                char == '\n' || char == '\r' || char == '\t' || char in ' '..'~' -> 1
                char < ' ' -> -20
                else -> 0
            }
            return score
        }
    }
}
