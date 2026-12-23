package io.github.otoha.mobile

import io.github.otoha.core.SourceException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.delay

/** Avoid exception messages, which can contain URLs or response bodies. */
internal fun IOException.networkFailureReason(): String? {
    val causes = generateSequence<Throwable>(this) { it.cause }
    val response = causes.filterIsInstance<SourceException>().firstOrNull()
    val status = response?.status
    return when {
        response?.challenge == true -> if (status == null) "访问验证" else "访问验证（HTTP $status）"
        status != null && status !in 200..299 -> "HTTP $status"
        causes.any { it is InterruptedIOException } -> "请求超时"
        causes.any { it is UnknownHostException } -> "DNS 解析失败"
        causes.any { it is SSLException } -> "TLS 连接失败"
        causes.any { it is ConnectException } -> "无法连接服务器"
        causes.any { it is SocketException || it is EOFException } -> "连接中断"
        else -> null
    }
}

internal fun IOException.followFailureReason(): String {
    networkFailureReason()?.let { return it }
    val response = generateSequence<Throwable>(this) { it.cause }
        .filterIsInstance<SourceException>().firstOrNull() ?: return javaClass.simpleName
    val frame = response.stackTrace.firstOrNull { it.className.startsWith("io.github.otoha.core.") }
    return if (frame == null) "音源数据异常" else "音源数据异常（${frame.fileName}:${frame.lineNumber}）"
}

/** Retries a single idempotent read, never the checkpoint write. */
internal suspend fun <T> retryFollowRequest(
    wait: suspend (Long) -> Unit = ::delay,
    request: suspend () -> T,
): T = retryIdempotentRead(wait, request)
