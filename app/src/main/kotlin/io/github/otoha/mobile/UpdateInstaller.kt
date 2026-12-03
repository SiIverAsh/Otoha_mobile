package io.github.otoha.mobile

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.HashingSource
import okio.blackholeSink
import okio.buffer
import okio.source

/** Shares verified application updates with the Android package installer. */
class UpdateApkProvider : FileProvider()

/** Downloads the release into private cache and prepares Android's install flow. */
internal class UpdateInstaller(
    context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(10, TimeUnit.MINUTES)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val app = context.applicationContext

    /** Returns a verified APK, reusing a completed download after leaving settings. */
    suspend fun download(release: UpdateRelease, onProgress: (Int) -> Unit): File =
        withContext(ioDispatcher) {
            val directory = File(app.cacheDir, "updates")
            Files.createDirectories(directory.toPath())
            val apk = File(directory, "${release.versionName}.apk")
            if (isValidCache(apk, release)) {
                onProgress(100)
                return@withContext apk
            }

            val partial = File.createTempFile("download-", ".apk", directory)
            try {
                transfer(partial, release, onProgress)
                if (!matchesDigest(partial, release)) throw IOException("APK 的 SHA-256 校验失败，请重新下载")
                verifyArchive(partial, release.versionName)
                Files.move(partial.toPath(), apk.toPath(), StandardCopyOption.ATOMIC_MOVE)
                apk
            } finally {
                Files.deleteIfExists(partial.toPath())
            }
        }

    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null))

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private suspend fun transfer(file: File, release: UpdateRelease, onProgress: (Int) -> Unit) =
        coroutineScope {
            val call = client.newCall(Request.Builder().url(release.downloadUrl).build())
            val copying = async {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("下载 APK 失败（HTTP ${response.code}）")
                    val body = response.body ?: throw IOException("下载 APK 失败，服务器返回了空响应")
                    copyApk(body.byteStream(), file, release.size, onProgress)
                }
            }
            try {
                copying.await()
            } catch (cancelled: CancellationException) {
                call.cancel()
                throw cancelled
            }
        }

    private fun copyApk(input: InputStream, file: File, expectedSize: Long, onProgress: (Int) -> Unit) {
        file.outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            var lastPercent = -1
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                total += count
                if (total > expectedSize) throw IOException("APK 大小超过发布记录，请重新检查更新")
                output.write(buffer, 0, count)
                val percent = (100 * total / expectedSize).toInt()
                if (percent != lastPercent) {
                    onProgress(percent)
                    lastPercent = percent
                }
            }
            if (total != expectedSize) throw IOException("APK 大小与发布记录不符，请重新下载")
        }
    }

    private fun matchesDigest(apk: File, release: UpdateRelease): Boolean {
        val expected = release.sha256 ?: return true
        return HashingSource.sha256(apk.source()).use { source ->
            source.buffer().use { it.readAll(blackholeSink()) }
            source.hash.hex() == expected
        }
    }

    private fun isValidCache(apk: File, release: UpdateRelease): Boolean {
        if (!apk.isFile || apk.length() != release.size) return false
        return try {
            if (!matchesDigest(apk, release)) return false
            verifyArchive(apk, release.versionName)
            true
        } catch (error: IOException) {
            Log.w("UpdateInstaller", "更新缓存不可用，重新下载", error)
            false
        }
    }

    @Suppress("DEPRECATION") // Android 8 uses the original signing API.
    private fun verifyArchive(apk: File, versionName: String) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val packages = app.packageManager
        val installed = packages.getPackageInfo(app.packageName, flags)
        verifyReleasePackage(installed, packages.getPackageArchiveInfo(apk.path, flags), versionName)
    }
}

internal fun verifyReleasePackage(installed: PackageInfo, archive: PackageInfo?, versionName: String) {
    if (archive == null || archive.packageName != installed.packageName) {
        throw IOException("APK 无法识别或包名不匹配，请重新检查更新")
    }
    if (archive.versionName != versionName ||
        PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)
    ) {
        throw IOException("APK 版本与更新不匹配，请重新检查更新")
    }
    val installedSigners = installed.currentSigners()
    if (installedSigners.isEmpty() || archive.currentSigners() != installedSigners) {
        throw IOException("APK 签名与已安装的 Otoha 不一致，无法覆盖安装")
    }
}

@Suppress("DEPRECATION") // Android 8 exposes signing certificates through signatures.
private fun PackageInfo.currentSigners(): Set<Signature> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners.orEmpty().toSet()
    } else {
        signatures.orEmpty().toSet()
    }
