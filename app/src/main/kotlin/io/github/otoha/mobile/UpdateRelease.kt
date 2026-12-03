package io.github.otoha.mobile

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val REPOSITORY = "SiIverAsh/Otoha_mobile"
private const val PAGE_SIZE = 100
private const val SECONDS_PER_MINUTE = 60L
private const val VERSION_COMPONENT = "(0|[1-9][0-9]*)"
private val versionPattern = Regex("$VERSION_COMPONENT\\.$VERSION_COMPONENT\\.$VERSION_COMPONENT")
private val sha256Pattern = Regex("sha256:([a-fA-F0-9]{64})")

/** A published APK and the metadata used to verify its download. */
internal data class UpdateRelease(
    val versionName: String,
    val downloadUrl: String,
    val size: Long,
    val sha256: String?,
    val isPrerelease: Boolean,
)

private data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) :
    Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    companion object {
        fun parse(name: String): ReleaseVersion? {
            val (major, minor, patch) = versionPattern.matchEntire(name)?.destructured ?: return null
            return ReleaseVersion(
                major.toIntOrNull() ?: return null,
                minor.toIntOrNull() ?: return null,
                patch.toIntOrNull() ?: return null,
            )
        }
    }
}

@Serializable
private data class GithubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<GithubAsset>,
) {
    fun update(): UpdateRelease {
        val name = "Otoha-Mobile-$tag.apk"
        val url = "https://github.com/$REPOSITORY/releases/download/$tag/$name"
        val apk = assets.singleOrNull { it.name == name && it.url == url && it.state == "uploaded" }
        if (apk == null || apk.size <= 0) throw IOException("$tag 缺少可下载的官方 APK，请稍后重试")
        val sha256 = apk.digest?.let { digest ->
            sha256Pattern.matchEntire(digest)?.groupValues?.get(1)?.lowercase()
                ?: throw IOException("$tag 的 APK 校验信息无效")
        }
        return UpdateRelease(tag.removePrefix("v"), url, apk.size, sha256, prerelease)
    }
}

@Serializable
private data class GithubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
)

/** Reads public releases, including the prereleases produced by the release workflow. */
internal class UpdateReleaseClient(
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(),
) {
    /** Returns the newest release above the installed version, or throws [IOException] on failure. */
    suspend fun check(installedVersion: String): UpdateRelease? {
        var highest = ReleaseVersion.parse(installedVersion)
            ?: throw IOException("无法识别已安装的版本 $installedVersion")
        var newest: GithubRelease? = null
        var page = 1
        do {
            val releases = fetchPage(page++)
            for (release in releases) {
                if (release.draft || !release.tag.startsWith('v')) continue
                val version = ReleaseVersion.parse(release.tag.substring(1)) ?: continue
                if (version > highest) {
                    highest = version
                    newest = release
                }
            }
        } while (releases.size == PAGE_SIZE)
        return newest?.update()
    }

    private suspend fun fetchPage(page: Int): List<GithubRelease> = suspendCancellableCoroutine { waiting ->
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPOSITORY/releases?per_page=$PAGE_SIZE&page=$page")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Otoha-Mobile")
            .build()
        val call = http.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val releases = response.use {
                        if (!it.isSuccessful) throw it.releaseError()
                        val body = it.body ?: throw IOException("GitHub 返回了空响应")
                        appJson.decodeFromString<List<GithubRelease>>(body.string())
                    }
                    waiting.resume(releases)
                } catch (e: IOException) {
                    waiting.resumeWithException(e)
                } catch (e: SerializationException) {
                    waiting.resumeWithException(IOException("无法读取 GitHub 的版本信息，请稍后重试", e))
                }
            }
        })
    }
}

private fun Response.releaseError(): IOException {
    val rateLimited = code == 429 || (code == 403 && header("X-RateLimit-Remaining") == "0")
    if (!rateLimited) return IOException("GitHub 返回 HTTP $code，请稍后重试")

    val resetTime = header("X-RateLimit-Reset")?.toLongOrNull()?.takeIf { it >= 0 }
    val retrySeconds = header("Retry-After")?.toLongOrNull()?.takeIf { it >= 0 }
        ?: resetTime?.minus(TimeUnit.MILLISECONDS.toSeconds(receivedResponseAtMillis))
    val retryHint = when {
        retrySeconds == null || retrySeconds <= 0 -> "请稍后重试"
        retrySeconds < SECONDS_PER_MINUTE -> "请在 $retrySeconds 秒后重试"
        else -> "请在 ${1 + (retrySeconds - 1) / SECONDS_PER_MINUTE} 分钟后重试"
    }
    return IOException("GitHub 请求已达限额，$retryHint")
}
