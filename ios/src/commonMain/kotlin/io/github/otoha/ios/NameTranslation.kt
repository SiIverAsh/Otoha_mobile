package io.github.otoha.ios

import io.ktor.http.encodeURLQueryComponent
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

private const val BASE = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&dt=t"
private const val BATCH_SIZE = 16
private const val MAX_URL = 4096
private const val MAX_RESPONSE = 128 * 1024
private val japanese = Regex("[ぁ-ヿ一-鿿]")

internal fun WorkDetail.names(editions: List<Work>): List<String> = buildList {
    add(work.title)
    editions.forEach { add(it.title) }
    tracks.forEach { track ->
        addAll(track.directory)
        add(track.title)
        track.chapters.forEach { add(it.title) }
    }
}.distinct().filter(japanese::containsMatchIn)

private fun translations(body: String, count: Int): List<String> {
    if (body.encodeToByteArray().size > MAX_RESPONSE) throw CatalogException("Google 翻译响应过大")
    val root = try {
        Json.parseToJsonElement(body) as? JsonArray
    } catch (_: SerializationException) {
        throw CatalogException("无法解析 Google 翻译响应")
    }
    val segments = root?.firstOrNull() as? JsonArray ?: throw CatalogException("Google 翻译缺少译文")
    val lines = segments.joinToString("") {
        val value = (it as? JsonArray)?.firstOrNull() as? JsonPrimitive
        if (value?.isString != true) throw CatalogException("Google 翻译片段格式无效")
        value.content
    }.trim().lines().map { it.trim() }
    if (lines.size != count || lines.any { it.isBlank() }) throw CatalogException("译文行数与原文不符，请重试")
    return lines
}

/** Send names only. Never apply an incomplete or misaligned translation. */
internal suspend fun translateNames(
    names: List<String>, language: String, fetch: suspend (String) -> String,
): Map<String, String> {
    require(language in translationLanguages)
    fun url(batch: List<String>): String {
        val query = batch.joinToString("\n") { it.lines().joinToString(" ") }.encodeURLQueryComponent(encodeFull = true)
        return "$BASE&tl=$language&q=$query"
    }
    val result = mutableMapOf<String, String>()
    val batch = mutableListOf<String>()
    suspend fun flush() {
        if (batch.isEmpty()) return
        val request = url(batch)
        if (request.length > MAX_URL) throw CatalogException("单个名称过长，无法翻译")
        result.putAll(batch.zip(translations(fetch(request), batch.size)))
        batch.clear()
    }
    for (name in names) {
        if (batch.size == BATCH_SIZE || url(batch + name).length > MAX_URL) flush()
        batch += name
    }
    flush()
    return result
}
