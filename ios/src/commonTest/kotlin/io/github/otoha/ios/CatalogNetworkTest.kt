package io.github.otoha.ios

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException

private const val TEST_URL = "https://api.example/api/works"
private const val TEXT_LIMIT = 4 * 1024 * 1024

class CatalogNetworkTest {
    @Test
    fun dlsiteUsesJapaneseAndOnlyMissingProductsAreTreatedAsNotOnSale() = runTest {
        val engine = MockEngine { request ->
            assertEquals("ja-JP", request.headers[HttpHeaders.AcceptLanguage])
            assertEquals("locale=ja-jp", request.headers[HttpHeaders.Cookie])
            assertEquals(null, request.headers[HttpHeaders.Origin])
            assertEquals(null, request.headers[HttpHeaders.Referrer])
            respond("", status = HttpStatusCode.NotFound)
        }
        val home = "https://www.dlsite.com/home/"
        assertEquals("[]", engine.fetchOnce(home + "api/=/product.json?workno=RJ123456"))
        val missing = MockEngine { respond("", status = HttpStatusCode.NotFound) }
        assertFailsWith<CatalogException> { missing.fetchOnce(home + "announce/list/") }
    }

    @Test
    fun sendsSourceHeadersAndReadsUtf8() = runTest {
        val engine = MockEngine { request ->
            assertEquals("https://asmr.one/", request.headers["Referer"])
            assertEquals("https://asmr.one", request.headers[HttpHeaders.Origin])
            assertTrue("OtohaMobile" in request.headers[HttpHeaders.UserAgent].orEmpty())
            respond("\uFEFF雨音")
        }
        assertEquals("雨音", engine.fetchOnce())
    }

    @Test
    fun headersStayScopedToEachSourceAndStorefront() = runTest {
        MockEngine { request ->
            assertEquals("https://asmr18.fans", request.headers[HttpHeaders.Origin])
            respond("")
        }.fetchOnce("https://asmr18.fans/allages/")
        MockEngine { request ->
            assertEquals("locale=ja-jp; adultchecked=1", request.headers[HttpHeaders.Cookie])
            respond("")
        }.fetchOnce("https://www.dlsite.com/girls/announce/list/")
        MockEngine { request ->
            assertEquals(null, request.headers[HttpHeaders.Origin])
            assertEquals(null, request.headers[HttpHeaders.Referrer])
            assertEquals(null, request.headers[HttpHeaders.Cookie])
            respond("")
        }.fetchOnce("https://api.github.com/repos/test/releases")
    }

    @Test
    fun rejectsCleartextAndDoesNotFollowRedirectDowngrades() = runTest {
        val cleartext = "http://cdn.example/subtitle"
        val direct = MockEngine { error("Cleartext should never reach the engine") }
        assertFailsWith<CatalogException> { direct.fetchOnce(cleartext) }
        val redirect = MockEngine { request ->
            assertEquals(TEST_URL, request.url.toString())
            respondRedirect(cleartext)
        }
        assertFailsWith<CatalogException> { redirect.fetchOnce() }
        assertEquals(1, redirect.requestHistory.size)
    }

    @Test
    fun rejectsOversizedDeclaredAndUnboundedBodies() = runTest {
        val declared = MockEngine {
            respond("", headers = headersOf(HttpHeaders.ContentLength, (TEXT_LIMIT + 1).toString()))
        }
        assertFailsWith<CatalogException> { declared.fetchOnce() }
        val unbounded = MockEngine { respond(ByteArray(TEXT_LIMIT + 1)) }
        assertFailsWith<CatalogException> { unbounded.fetchOnce() }
        val exact = MockEngine { respond(ByteArray(TEXT_LIMIT)) }
        assertEquals(TEXT_LIMIT, exact.fetchOnce().length)
    }

    @Test
    fun reportsStatusAndTransportErrorsWithoutLeakingRequestData() = runTest {
        val unavailable = MockEngine { respond("sensitive", status = HttpStatusCode.ServiceUnavailable) }
        val http = assertFailsWith<CatalogException> { unavailable.fetchOnce() }
        assertTrue("503" in http.message.orEmpty())
        val timeout = MockEngine { request -> throw HttpRequestTimeoutException(request) }
        val timedOut = assertFailsWith<CatalogException> { timeout.fetchOnce() }
        assertTrue("超时" in timedOut.message.orEmpty())
        val offline = MockEngine { throw IOException("sensitive") }
        val error = assertFailsWith<CatalogException> { offline.fetchOnce() }
        assertTrue("网络" in error.message.orEmpty())
        assertTrue(listOf(http, timedOut, error).none { "sensitive" in it.message.orEmpty() })
    }

    @Test
    fun propagatesCancellation() = runTest {
        val cancelled = MockEngine { throw CancellationException("cancel") }
        assertFailsWith<CancellationException> { cancelled.fetchOnce() }
    }

    private suspend fun MockEngine.fetchOnce(url: String = TEST_URL): String {
        val network = CatalogNetwork(this)
        return try {
            network.fetch(url)
        } finally {
            network.close()
            close()
        }
    }
}
