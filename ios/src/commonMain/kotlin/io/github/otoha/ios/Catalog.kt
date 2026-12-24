package io.github.otoha.ios

import io.ktor.http.encodeURLQueryComponent
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

private const val API = "https://api.asmr.one/api"
private const val PAGE_SIZE = 30
private const val GENERAL_FILTER = "\$age:general\$"
private val webHost = Regex("""(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}(?::443)?""")

/** Persist work metadata only. Refresh playback URLs on open. */
@Serializable
internal data class Work(
    val id: String,
    val title: String,
    val circle: String,
    val coverUrl: String?,
    val voices: List<String>,
    val tags: List<String>,
)

internal data class CatalogPage(val works: List<Work>, val hasMore: Boolean)

internal data class WorkDetail(val work: Work, val tracks: List<Track>)

internal data class Track(
    val id: String,
    val title: String,
    val url: String,
    val directory: List<String>,
    val durationMs: Long,
    val subtitleUrl: String?,
)

internal class CatalogException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** ASMR.one API and age rules adapted from Otoha and Otoha Mobile. */
internal class Catalog(private val fetch: suspend (url: String) -> String) {
    suspend fun browse(query: String = "", page: Int = 1): CatalogPage {
        require(page > 0) { "页码必须大于 0" }
        // An unfiltered /works page often contains no all-ages results.
        val keyword = query.trim().let { if (it.isEmpty()) GENERAL_FILTER else "$it $GENERAL_FILTER" }
        // The entire query occupies one path segment.
        val segment = keyword.encodeURLQueryComponent(encodeFull = true)
        val url = "$API/search/$segment?order=release&sort=desc" +
            "&page=$page&pageSize=$PAGE_SIZE&includeTranslationWorks=true"
        val root = fetchJson(url) as? JsonObject ?: throw CatalogException("ASMR.one 目录格式异常")
        val items = root["works"] as? JsonArray ?: throw CatalogException("ASMR.one 目录缺少作品列表")
        val pagination = root["pagination"] as? JsonObject
        val current = pagination?.number("currentPage")?.takeIf { it > 0 } ?: page
        val size = pagination?.number("pageSize")?.takeIf { it > 0 } ?: PAGE_SIZE
        val total = pagination?.number("totalCount")
        // Pagination includes editions hidden by the local filter.
        val hasMore = if (total == null) items.size >= size else current.toLong() * size < total
        return CatalogPage(items.mapNotNull { (it as? JsonObject)?.toWork() }.distinctBy { it.id }, hasMore)
    }

    suspend fun detail(id: String): WorkDetail {
        if (id.toIntOrNull()?.takeIf { it > 0 }?.toString() != id) {
            throw CatalogException("无效的 ASMR.one 作品编号")
        }
        val item = fetchJson("$API/workInfo/$id") as? JsonObject ?: throw CatalogException("作品详情格式异常")
        val work = item.toWork() ?: throw CatalogException("作品信息不完整或未明确标注为全年龄")
        if (work.id != id) throw CatalogException("作品编号不匹配，请重新选择作品")
        val tree = fetchJson("$API/tracks/$id") as? JsonArray ?: throw CatalogException("作品音轨格式异常")
        return WorkDetail(work, parseTracks(id, tree))
    }

    suspend fun subtitles(url: String): List<Cue> {
        val address = httpsUrl(url) ?: throw CatalogException("字幕地址无效")
        return parseCues(fetch(address))
    }

    private suspend fun fetchJson(url: String): JsonElement {
        val body = fetch(url)
        return try {
            Json.parseToJsonElement(body)
        } catch (error: SerializationException) {
            throw CatalogException("ASMR.one 返回了无效数据，请稍后重试", error)
        }
    }
}

private fun JsonObject.toWork(): Work? {
    val age = text("age_category_string").lowercase()
    if (age != "general" && age != "all_ages") return null
    val nsfw = this["nsfw"]
    if (nsfw != null && nsfw != JsonNull && text("nsfw").lowercase() != "false") return null
    val id = number("id")?.takeIf { it > 0 } ?: return null
    val title = text("title").ifEmpty { return null }
    val circle = (this["circle"] as? JsonObject)?.text("name").orEmpty().ifEmpty { text("name") }
    return Work(
        id = id.toString(),
        title = title,
        circle = circle,
        coverUrl = mediaUrl("mainCoverUrl", "samCoverUrl", "thumbnailCoverUrl"),
        voices = labels("vas"),
        tags = labels("tags"),
    )
}

private fun JsonObject.labels(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { node ->
        val item = node as? JsonObject ?: return@mapNotNull null
        val localized = (item["i18n"] as? JsonObject)?.get("zh-cn") as? JsonObject
        val name = localized?.text("name").orEmpty().ifEmpty { item.text("name") }
        name.takeUnless { it.isBlank() || it.equals("N/A", ignoreCase = true) }
    }.distinct()

private fun JsonObject.number(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

internal fun JsonObject.mediaUrl(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key -> httpsUrl(text(key)) }

private fun httpsUrl(raw: String): String? {
    val url = if (raw.startsWith("//")) "https:$raw" else raw
    if (!url.startsWith("https://", ignoreCase = true)) return null
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val authority = url.substringAfter("://").substringBefore('/')
    return url.takeIf { webHost.matches(authority) }
}
