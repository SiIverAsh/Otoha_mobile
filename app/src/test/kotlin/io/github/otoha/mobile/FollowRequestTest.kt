package io.github.otoha.mobile

import io.github.otoha.core.SourceException
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class FollowRequestTest {
    @Test fun `wrapped rate limits respect Retry-After and stop after two retries`() {
        val waits = mutableListOf<Long>()
        var attempts = 0
        val failure = assertThrows(IOException::class.java) {
            runBlocking {
                retryFollowRequest(wait = { waits += it }) {
                    attempts++
                    if (attempts == 1) throw IOException(SourceException("limited", 429, "4"))
                    throw SourceException("unavailable", 503)
                }
            }
        }
        assertEquals(3, attempts)
        assertEquals(listOf(4_000L, 2_000L), waits)
        assertEquals("unavailable", failure.message)
    }

    @Test fun `permanent errors and long cooldowns do not retry`() {
        val failures = listOf(
            SourceException("invalid page"),
            SourceException("forbidden", 403),
            SourceException("verification", 503, challenge = true),
            SourceException("limited", 429, "60"),
        )
        for (failure in failures) {
            val thrown = assertThrows(SourceException::class.java) {
                runBlocking { retryFollowRequest(wait = { error("Unexpected retry") }) { throw failure } }
            }
            assertSame(failure, thrown)
        }
    }
}
