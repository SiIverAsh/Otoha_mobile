package io.github.otoha.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

class GoogleTranslateClientTest {
    private val server = MockWebServer()
    private val urls = mutableListOf<HttpUrl>()
    private val canceled = CompletableDeferred<Unit>()
    private val client = GoogleTranslateClient(
        OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) {
                    canceled.complete(Unit)
                }
            })
            .addInterceptor { chain ->
                val request = chain.request()
                urls += request.url
                val local = server.url(request.url.encodedPath).newBuilder()
                    .encodedQuery(request.url.encodedQuery).build()
                chain.proceed(request.newBuilder().url(local).build())
            }
            .build(),
    )

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.shutdown()

    @Test fun requestsDistinctNamesAndReassemblesSentenceFragmentsBeforeSplittingLines() = runBlocking {
        server.enqueue(MockResponse().setBody("""[[["你好。","こんにちは。"],["晚安。\n","おやすみ。\n"],[" 海浪 "]]]"""))
        val names = listOf("こんにちは。おやすみ。", "波 & +?#", "波 & +?#")
        val result = client.translate(names)
        assertEquals(mapOf(names[0] to "你好。晚安。", names[1] to "海浪"), result)
        val url = urls.single()
        assertEquals("https", url.scheme)
        assertEquals("translate.googleapis.com", url.host)
        assertEquals("/translate_a/single", url.encodedPath)
        assertEquals("gtx", url.queryParameter("client"))
        assertEquals("ja", url.queryParameter("sl"))
        assertEquals("zh-CN", url.queryParameter("tl"))
        assertEquals("t", url.queryParameter("dt"))
        val received = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl)
        assertEquals("こんにちは。おやすみ。\n波 & +?#", received.queryParameter("q"))
    }

    @Test fun emptyInvalidAndOverlongInputDoNotReachTheNetwork() = runBlocking {
        assertTrue(client.translate(emptyList()).isEmpty())
        for (name in listOf(" ", "一\n二", "一\r二")) {
            assertFailsWith<IllegalArgumentException> { client.translate(listOf(name)) }
        }
        assertFailsWith<IOException> { client.translate(listOf("あ".repeat(500))) }
        assertEquals(0, server.requestCount)
    }

    @Test fun splitsOnEncodedLengthWithoutSplittingIndividualNames() = runBlocking {
        val names = listOf("あ".repeat(300), "い".repeat(300))
        server.enqueue(MockResponse().setBody("""[[["甲"]]]"""))
        server.enqueue(MockResponse().setBody("""[[["乙"]]]"""))
        assertEquals(mapOf(names[0] to "甲", names[1] to "乙"), client.translate(names))
        assertEquals(names, urls.map { it.queryParameter("q") })
        assertTrue(urls.all { it.toString().length <= 4096 })
    }

    @Test fun selectedLanguageDeterminesBatchSizeAndAppliesOnlyToTheCurrentCall() = runBlocking {
        // The encoded URL fits exactly with tl=en. With tl=zh-TW it
        // exceeds the limit by three bytes and requires two requests.
        val names = listOf("あ".repeat(444) + "123456", "い")
        server.enqueue(MockResponse().setBody("""[[["Wind\nCloud"]]]"""))
        server.enqueue(MockResponse().setBody("""[[["風"]]]"""))
        server.enqueue(MockResponse().setBody("""[[["雲"]]]"""))
        server.enqueue(MockResponse().setBody("""[[["风"]]]"""))

        val english = client.translate(names, TranslationLanguage.ENGLISH)
        val traditional = client.translate(names, TranslationLanguage.TRADITIONAL_CHINESE)
        val default = client.translate(listOf(names.first()))

        assertEquals(mapOf(names[0] to "Wind", names[1] to "Cloud"), english)
        assertEquals(mapOf(names[0] to "風", names[1] to "雲"), traditional)
        assertEquals(mapOf(names[0] to "风"), default)
        assertEquals(4096, urls.first().toString().length)
        assertTrue(urls.all { it.toString().length <= 4096 && it.queryParameter("sl") == "ja" })
        assertEquals(listOf("en", "zh-TW", "zh-TW", "zh-CN"), urls.map { it.queryParameterValues("tl").single() })
    }

    @Test fun malformedOrMisalignedResponsesNeverAssignNamesByGuessing() = runBlocking {
        val responses = listOf(
            "{", "[]", """[[[null]]]""", """[[[1]]]""",
            """[[["合并"]]]""", """[[["甲\n乙\n丙"]]]""", """[[["甲\n "]]]""",
        )
        for (body in responses) {
            server.enqueue(MockResponse().setBody(body))
            assertFailsWith<IOException> { client.translate(listOf("あ", "い")) }
        }
    }

    @Test fun limitsDeclaredAndChunkedResponseSizes() = runBlocking {
        val response = """[[["${"甲".repeat(50_000)}"]]]"""
        server.enqueue(MockResponse().setBody(response))
        server.enqueue(MockResponse().setChunkedBody(response, 8192))
        repeat(2) { assertFailsWith<IOException> { client.translate(listOf("あ")) } }
    }

    @Test fun rateLimitAbortsSubsequentBatchesWithoutRetrying() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429))
        assertFailsWith<GoogleTranslateClient.RateLimitException> {
            client.translate(List(17) { "名前$it" })
        }
        assertEquals(16, urls.single().queryParameter("q")?.lines()?.size)
        assertEquals(1, server.requestCount)
    }

    @Test fun neverRedirectsOrReplaysFailedRequests() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setBody("""[[["意外请求"]]]"""))
        repeat(2) { assertFailsWith<IOException> { client.translate(listOf("あ")) } }
        assertEquals(2, server.requestCount)
    }

    @Test fun cancellationStopsTheInFlightCall() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(start = CoroutineStart.UNDISPATCHED) { client.translate(listOf("こんにちは")) }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        job.cancelAndJoin()
        withTimeout(2_000) { canceled.await() }
    }
}
