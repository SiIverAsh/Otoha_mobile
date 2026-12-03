package io.github.otoha.mobile

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.provider.Settings
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateInstallerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val release = UpdateRelease("1.2.0", "https://github.com/test.apk", 3,
        "abc".encodeUtf8().sha256().hex(), false)

    @Test fun installSharesOnlyThePrivateApkAndSettingsTargetsThisApp() {
        // Attach this test's provider before AndroidX resolves its cached paths.
        checkNotNull(context.contentResolver.acquireContentProviderClient("${context.packageName}.updates")).close()
        val installer = UpdateInstaller(context)
        val apk = File(context.cacheDir, "updates/1.2.0.apk")
        val intent = installer.installIntent(apk)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("content", intent.data?.scheme)
        assertEquals("${context.packageName}.updates", intent.data?.authority)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        assertThrows(IllegalArgumentException::class.java) {
            installer.installIntent(File(context.filesDir, "personal-data.json"))
        }
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, installer.permissionIntent().action)
        assertEquals("package:${context.packageName}", installer.permissionIntent().dataString)
    }

    @Test fun packageMustMatchTheInstalledSignerAndAdvanceToTheAdvertisedVersion() {
        val installed = packageInfo("1.1.9", 15)
        val upgrade = packageInfo("1.2.0", 16)
        verifyReleasePackage(installed, upgrade, release.versionName)
        val incompatible = listOf(null, packageInfo("1.2.1", 16), packageInfo("1.2.0", 15),
            packageInfo("1.2.0", 14), packageInfo("1.2.0", 16, "other"),
            packageInfo("1.2.0", 16).apply { packageName = "other.package" },
            packageInfo("1.2.0", 16).apply { signingInfo = null })
        incompatible.forEach { archive ->
            assertThrows(IOException::class.java) {
                verifyReleasePackage(installed, archive, release.versionName)
            }
        }
    }

    @Test fun failedTransfersAndInvalidApksLeaveNoInstallableFile() {
        val samples = listOf("ab" to "大小", "abcd" to "大小", "bad" to "SHA-256", "abc" to "APK")
        for ((body, expectedMessage) in samples) {
            val installer = UpdateInstaller(context, OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body.toResponseBody()).build()
            }.build())
            val error = assertThrows(IOException::class.java) {
                runBlocking { installer.download(release) {} }
            }
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains(expectedMessage))
            assertTrue(File(context.cacheDir, "updates").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun verifiedDownloadIsReusedAndDamagedCacheIsDownloadedAgain() = runBlocking {
        val packages = shadowOf(context.packageManager)
        val installed = packages.getInternalMutablePackageInfo(context.packageName)
        installed.signingInfo = packageInfo("1.1.9", 15).signingInfo
        val upgrade = packageInfo(release.versionName, installed.longVersionCode + 1)
        val directory = File(context.cacheDir, "updates")
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            val partial = directory.listFiles().orEmpty().single { it.name.startsWith("download-") }
            packages.setPackageArchiveInfo(partial.path, upgrade)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("abc".toResponseBody()).build()
        }.build()
        val installer = UpdateInstaller(context, http)
        val progress = mutableListOf<Int>()
        val apk = installer.download(release, progress::add)
        packages.setPackageArchiveInfo(apk.path, upgrade)
        assertEquals("abc", apk.readText())
        assertEquals(100, progress.last())
        assertEquals(apk, installer.download(release) {})
        assertEquals(1, requests)
        apk.writeText("bad")
        assertEquals(apk, installer.download(release) {})
        assertEquals("abc", apk.readText())
        assertEquals(2, requests)
        packages.setPackageArchiveInfo(apk.path, packageInfo(release.versionName, 1, "other"))
        assertEquals(apk, installer.download(release.copy(sha256 = null)) {})
        assertEquals(3, requests)
    }

    private fun packageInfo(version: String, code: Long, signer: String = "publisher") =
        PackageInfo().apply {
            packageName = context.packageName
            versionName = version
            longVersionCode = code
            signingInfo = SigningInfo().also {
                shadowOf(it).setSignatures(arrayOf(Signature(signer.toByteArray())))
            }
        }
}
