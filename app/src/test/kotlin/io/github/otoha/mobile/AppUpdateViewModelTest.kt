package io.github.otoha.mobile

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateViewModelTest {
    private val release = UpdateRelease("1.10.0", "https://github.com/example.apk", 42L, null, true)
    private val apk = File("update.apk")

    @Test fun checksInstalledVersionAndAllowsRetryAfterFailure() {
        var attempts = 0
        val model = AppUpdateViewModel("1.9.0", { installed ->
            assertEquals("1.9.0", installed)
            if (++attempts == 1) throw IOException("断网")
            null
        }, { _, _ -> error("意外下载") })

        model.check()
        assertTrue(model.state.value is UpdateState.CheckFailed)
        model.check()
        assertEquals(UpdateState.Current, model.state.value)
    }

    @Test fun repeatedTapsShareDownloadAndPermissionReturnOnlyOpensInstallerOnce() {
        val completion = CompletableDeferred<File>()
        var downloads = 0
        val model = AppUpdateViewModel("1.9.0", { release }, { selected, onProgress ->
            assertEquals(release, selected)
            downloads++
            onProgress(45)
            completion.await()
        })

        model.check()
        model.download()
        model.download()
        model.check()
        assertEquals(UpdateState.Downloading(release, 45), model.state.value)
        assertEquals(1, downloads)
        completion.complete(apk)
        assertTrue((model.state.value as UpdateState.Ready).launchRequested)
        model.installPromptOpened()
        assertFalse((model.state.value as UpdateState.Ready).launchRequested)
        model.permissionResult(granted = false)
        assertTrue((model.state.value as UpdateState.Ready).message.orEmpty().contains("允许"))
        model.permissionResult(granted = true)
        assertTrue((model.state.value as UpdateState.Ready).launchRequested)
        model.installPromptOpened()
        model.check()
        assertFalse((model.state.value as UpdateState.Ready).launchRequested)
    }

    @Test fun aFailedDownloadRetainsTheReleaseForAnotherAttempt() {
        var attempts = 0
        val model = AppUpdateViewModel("1.9.0", { release }, { _, _ ->
            if (++attempts == 1) throw IOException("安装包不完整")
            apk
        })

        model.check()
        model.download()
        assertEquals(UpdateState.Available(release, "安装包不完整"), model.state.value)
        model.download()
        assertEquals(UpdateState.Ready(release, apk, launchRequested = true), model.state.value)
    }
}
