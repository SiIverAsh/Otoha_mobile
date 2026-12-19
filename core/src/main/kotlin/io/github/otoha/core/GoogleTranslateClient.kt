package io.github.otoha.core

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val MAX_BATCH_SIZE = 16
private const val MAX_URL_LENGTH = 4096
private const val MAX_RESPONSE_BYTES = 128 * 1024L
private const val HTTP_TOO_MANY_REQUESTS = 429
private val googleTranslateUrl =
    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&dt=t".toHttpUrl()

/** Target languages offered for Japanese work and track names. */
@Serializable
enum class TranslationLanguage(val code: String, val label: String) {
    SIMPLIFIED_CHINESE("zh-CN", "简体中文"),
    TRADITIONAL_CHINESE("zh-TW", "繁體中文"),
    ENGLISH("en", "英语"),
    KOREAN("ko", "韩语"),
    FRENCH("fr", "法语"),
    GERMAN("de", "德语"),
    SPANISH("es", "西班牙语"),
    PORTUGUESE("pt", "葡萄牙语"),
    RUSSIAN("ru", "俄语"),
    THAI("th", "泰语"),
    VIETNAMESE("vi", "越南语"),
    INDONESIAN("id", "印度尼西亚语"),
}

/** Translates Japanese names via Google's unofficial web endpoint. */
class GoogleTranslateClient(client: OkHttpClient) {
    /** A 429 response stops all remaining batches. */
    class RateLimitException : IOException("Google 翻译请求过于频繁，请稍后再试")

    private val http = client.newBuilder()
        .cache(null)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        // Stop OkHttp from replaying a 503 with Retry-After: 0.
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (!response.isSuccessful) {
                response.close()
                if (response.code == HTTP_TOO_MANY_REQUESTS) throw RateLimitException()
                throw IOException("Google 翻译返回 HTTP ${response.code}")
            }
            response
        }
        .build()

    /**
     * Maps distinct, nonblank single-line names to [target].
     * @throws IllegalArgumentException for blank or multiline names.
     * @throws IOException if a batch fails or cannot be aligned.
     */
    suspend fun translate(
        texts: List<String>,
        target: TranslationLanguage = TranslationLanguage.SIMPLIFIED_CHINESE,
    ): Map<String, String> {
        val endpoint = googleTranslateUrl.newBuilder().addQueryParameter("tl", target.code).build()
        val translated = linkedMapOf<String, String>()
        val batch = mutableListOf<String>()
        for (text in texts.distinct()) {
            require(text.isNotBlank() && '\n' !in text && '\r' !in text) { "翻译名称必须为非空单行文本" }
            if (batch.size == MAX_BATCH_SIZE || endpoint.withNames(batch + text).toString().length > MAX_URL_LENGTH) {
                if (batch.isNotEmpty()) translated.putAll(translateBatch(endpoint, batch))
                batch.clear()
            }
            batch += text
        }
        if (batch.isNotEmpty()) translated.putAll(translateBatch(endpoint, batch))
        return translated
    }

    private fun HttpUrl.withNames(names: List<String>): HttpUrl =
        newBuilder().addQueryParameter("q", names.joinToString("\n")).build()

    private suspend fun translateBatch(endpoint: HttpUrl, names: List<String>): Map<String, String> {
        val url = endpoint.withNames(names)
        if (url.toString().length > MAX_URL_LENGTH) throw IOException("单个名称过长，无法翻译")
        val request = Request.Builder().url(url).build()
        return suspendCancellableCoroutine { waiting ->
            val call = http.newCall(request)
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val lines = response.use { readTranslations(it, names.size) }
                        waiting.resume(names.zip(lines).toMap())
                    } catch (e: IOException) {
                        waiting.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun readTranslations(response: Response, expected: Int): List<String> {
        val body = response.body ?: throw IOException("Google 翻译返回空响应")
        val source = body.source()
        if (body.contentLength() > MAX_RESPONSE_BYTES || source.request(MAX_RESPONSE_BYTES + 1)) {
            throw IOException("Google 翻译响应过大")
        }
        val text = source.readByteArray().decodeToString(throwOnInvalidSequence = true)
        val root = try {
            Json.parseToJsonElement(text) as? JsonArray
        } catch (_: SerializationException) {
            // Parser errors can expose names echoed by Google.
            throw IOException("Google 翻译响应格式无效")
        }
        val segments = root?.firstOrNull() as? JsonArray ?: throw IOException("Google 翻译缺少译文")
        // Sentence boundaries need not coincide with the input lines.
        val result = segments.joinToString("") { segment ->
            val value = (segment as? JsonArray)?.firstOrNull() as? JsonPrimitive
            if (value?.isString != true) throw IOException("Google 翻译片段格式无效")
            value.content
        }
        val lines = result.lines().map(String::trim)
        if (lines.size != expected || lines.any(String::isEmpty)) {
            throw IOException("Google 翻译结果与原文行数不匹配")
        }
        return lines
    }
}
