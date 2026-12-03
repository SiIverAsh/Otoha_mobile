package io.github.otoha.mobile

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateReleaseTest {
    private val repo = "https://github.com/SiIverAsh/Otoha_mobile"
    private val digest = "ab".repeat(32)

    @Test fun `highest published numeric tag includes project prereleases and selects its APK`() {
        val releases = listOf(
            release("v1.9.9"), release("v2.0.0", draft = true),
            release("nightly"), release("v1.10.0", prerelease = true),
        )
        val update = check(releases)
        assertEquals(
            UpdateRelease("1.10.0", "$repo/releases/download/v1.10.0/Otoha-Mobile-v1.10.0.apk",
                100L, digest, isPrerelease = true),
            update,
        )
    }

    @Test fun `equal older and empty release lists do not offer an install`() {
        assertNull(check(listOf(release("v1.2.3"), release("v1.2.2"))))
        assertNull(check(emptyList()))
    }

    @Test fun `older assets without a GitHub digest are still available`() {
        val asset = apk("v1.3.0", hash = null)
        val update = requireNotNull(check(listOf(release("v1.3.0", assets = asset))))
        assertEquals("1.3.0", update.versionName)
        assertNull(update.sha256)
    }

    @Test fun `invalid assets on a newer release report an error`() {
        val tag = "v1.3.0"
        for (assets in listOf(
            "", apk(tag, name = "debug.apk"), apk(tag, base = "https://example.org/fork"),
            apk(tag, hash = "sha256:123"), apk(tag).replace("uploaded", "starter"),
            apk(tag).replace("\"size\":100", "\"size\":0"),
        )) {
            assertThrows(IOException::class.java) {
                check(listOf(release(tag, assets = assets)))
            }
        }
    }

    @Test fun `additional release pages are considered`() {
        val client = client { request ->
            assertEquals("api.github.com", request.url.host)
            assertEquals("/repos/SiIverAsh/Otoha_mobile/releases", request.url.encodedPath)
            val pageSize = requireNotNull(request.url.queryParameter("per_page")).toInt()
            when (request.url.queryParameter("page")) {
                "1" -> List(pageSize) { release("v1.2.0") }.joinToString(",", "[", "]")
                "2" -> "[${release("v1.3.0")}]"
                else -> throw AssertionError("Unexpected page: ${request.url}")
            }
        }
        assertEquals("1.3.0", runBlocking { client.check("1.2.3") }?.versionName)
    }

    @Test fun `rate limits explain when to retry and prefer Retry-After`() {
        val exhausted = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1061")
        assertEquals("GitHub 请求已达限额，请在 2 分钟后重试", errorMessage(403, exhausted))
        assertEquals("GitHub 请求已达限额，请在 15 秒后重试",
            errorMessage(429, exhausted + ("Retry-After" to "15")))
        assertEquals("GitHub 请求已达限额，请稍后重试",
            errorMessage(429, mapOf("Retry-After" to "invalid")))
    }

    @Test fun `ordinary forbidden responses and malformed metadata remain errors`() {
        assertEquals("GitHub 返回 HTTP 403，请稍后重试", errorMessage(403, emptyMap()))
        assertThrows(IOException::class.java) { check(listOf("""{"tag_name":false}""")) }
    }

    private fun errorMessage(status: Int, headers: Map<String, String>): String? {
        val client = client(status, headers) { "{}" }
        return assertThrows(IOException::class.java) { runBlocking { client.check("1.2.3") } }.message
    }

    private fun check(releases: List<String>): UpdateRelease? = runBlocking {
        client { releases.joinToString(",", "[", "]") }.check("1.2.3")
    }

    private fun client(
        status: Int = 200,
        headers: Map<String, String> = emptyMap(),
        response: (Request) -> String,
    ): UpdateReleaseClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Test").headers(headers.toHeaders())
                .receivedResponseAtMillis(1_000_000L).body(
                    response(chain.request()).toResponseBody("application/json".toMediaType()),
                ).build()
        }.build()
        return UpdateReleaseClient(http)
    }

    private fun release(
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: String = apk(tag),
    ): String = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[$assets]}
    """.trimIndent()

    private fun apk(
        tag: String,
        name: String = "Otoha-Mobile-$tag.apk",
        base: String = repo,
        hash: String? = "sha256:$digest",
    ): String = """
        {"name":"$name","size":100,"state":"uploaded","digest":${hash?.let { "\"$it\"" }},
         "browser_download_url":"$base/releases/download/$tag/$name"}
    """.trimIndent()
}
