package io.github.otoha.mobile

import io.github.otoha.core.SourceException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

private val READ_BACKOFF_MS = listOf(1_000L, 2_000L)
private const val MAX_RETRY_WAIT_MS = 10_000L
private val RETRYABLE_STATUS = setOf(408, 429, 500, 502, 503, 504)

/** Retries a transient read failure within the server's cooldown limits. */
internal suspend fun <T> retryIdempotentRead(
    wait: suspend (Long) -> Unit = ::delay,
    request: suspend () -> T,
): T {
    for (backoffMs in READ_BACKOFF_MS) {
        try {
            return request()
        } catch (error: IOException) {
            wait(error.readRetryDelay(backoffMs) ?: throw error)
        }
    }
    return request()
}

/** A network change must not bypass a server's Retry-After directive. */
internal fun IOException.canRetryOnReconnect(): Boolean =
    readRetryDelay(READ_BACKOFF_MS.first()) != null &&
        generateSequence<Throwable>(this) { it.cause }.none { it is SourceException && it.retryAfter != null }

private fun IOException.readRetryDelay(backoffMs: Long): Long? {
    // ASMR.one wraps the last mirror failure in an IOException.
    val causes = generateSequence<Throwable>(this) { it.cause }
    val response = causes.filterIsInstance<SourceException>().firstOrNull()
    if (response?.challenge == true) return null
    if (response?.status != null) {
        if (response.status !in RETRYABLE_STATUS) return null
        val header = response.retryAfter ?: return backoffMs
        val requestedMs = retryAfterMillis(header.trim()) ?: return null
        // Defer a long cooldown to a later check instead of retrying early.
        return maxOf(backoffMs, requestedMs).takeIf { it <= MAX_RETRY_WAIT_MS }
    }
    val transient = causes.any {
        it is InterruptedIOException || it is SocketException || it is UnknownHostException || it is EOFException
    }
    return if (transient) backoffMs else null
}

private fun retryAfterMillis(header: String): Long? {
    header.toLongOrNull()?.let { return TimeUnit.SECONDS.toMillis(it) }
    return try {
        val deadline = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
        deadline.toInstant().toEpochMilli() - System.currentTimeMillis()
    } catch (_: DateTimeParseException) {
        null
    }
}
