package io.github.otoha.ios

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.SendCountExceedException
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLParserException
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.io.readByteArray

private const val REQUEST_TIMEOUT_MS = 20_000L
private const val MAX_TEXT_BYTES = 4 * 1024 * 1024
private const val DLSITE = "https://www.dlsite.com/"
private val restrictedStores = setOf("maniax", "girls", "bl", "pro", "aix")
private val catalogEndpoint = Regex("""/api/(?:workInfo|tracks|tags|circles|vas|search|works)(?:/|\?|$)""")
private const val USER_AGENT = "Mozilla/5.0 (compatible; OtohaMobile/0.1)"

/** Fetches catalog metadata and subtitles. AVPlayer owns media I/O. */
internal class CatalogNetwork(engine: HttpClientEngine? = null) {
    private val client = if (engine == null) {
        HttpClient { configureCatalog() }
    } else {
        HttpClient(engine) { configureCatalog() }
    }

    suspend fun fetch(url: String): String {
        if (!url.startsWith("https://", ignoreCase = true)) throw CatalogException("音源地址必须使用 HTTPS")
        val dlsite = url.startsWith(DLSITE)
        val store = if (dlsite) url.removePrefix(DLSITE).substringBefore('/') else ""
        val path = url.substringAfter("://").substringAfter('/', "").substringBefore('?')
        val origin = when {
            url.startsWith("https://asmr18.fans/") || approvedStream.matches(url) -> "https://asmr18.fans"
            catalogEndpoint.containsMatchIn("/$path") -> "https://asmr.one"
            else -> null
        }
        return try {
            client.prepareGet(url) {
                header(HttpHeaders.UserAgent, USER_AGENT)
                if (dlsite) {
                    val cookie = if (store in restrictedStores) "locale=ja-jp; adultchecked=1" else "locale=ja-jp"
                    header(HttpHeaders.AcceptLanguage, "ja-JP")
                    header(HttpHeaders.Cookie, cookie)
                } else if (origin != null) {
                    header(HttpHeaders.Referrer, "$origin/")
                    header(HttpHeaders.Origin, origin)
                }
            }.execute { response ->
                val missing = response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Gone
                if (missing && dlsite && path == "$store/api/=/product.json") {
                    "[]"
                } else {
                    response.readCatalogText()
                }
            }
        } catch (error: URLParserException) {
            throw CatalogException("音源地址无效，请重新打开作品", error)
        } catch (error: SendCountExceedException) {
            throw CatalogException("音源重定向过多，请稍后重试", error)
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            val message = if (error is HttpRequestTimeoutException) {
                "请求音源超时，请稍后重试"
            } else {
                "无法连接音源，请检查网络后重试"
            }
            throw CatalogException(message, error)
        }
    }

    fun close() = client.close()
}

private fun HttpClientConfig<*>.configureCatalog() {
    install(HttpTimeout) { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
    install(HttpRedirect) { allowHttpsDowngrade = false }
}

private suspend fun HttpResponse.readCatalogText(): String {
    if (headers["CF-Mitigated"].equals("challenge", ignoreCase = true)) {
        throw CatalogException("音源要求访问验证，请稍后重试", status = status.value, challenge = true)
    }
    if (status == HttpStatusCode.TooManyRequests) throw CatalogException("请求过于频繁，请稍后重试", status = status.value)
    if (!status.isSuccess()) throw CatalogException("音源返回 HTTP ${status.value}，请稍后重试", status = status.value)
    if ((contentLength() ?: 0L) > MAX_TEXT_BYTES) throw CatalogException("音源响应过大")
    // Streaming also caps chunked responses with no Content-Length.
    val bytes = bodyAsChannel().readRemaining(MAX_TEXT_BYTES + 1L).readByteArray()
    if (bytes.size > MAX_TEXT_BYTES) throw CatalogException("音源响应过大")
    return bytes.decodeToString().removePrefix("\uFEFF")
}
