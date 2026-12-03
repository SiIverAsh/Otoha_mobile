package io.github.otoha.mobile

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateSettingsTest {
    @Test fun settingsChecksOnEntryAndOpensInstallerAfterPermissionReturns() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        // Each Robolectric application has a different private cache directory.
        checkNotNull(activity.contentResolver.acquireContentProviderClient("${activity.packageName}.updates")).close()
        val system = shadowOf(activity)
        val packages = shadowOf(activity.packageManager)
        packages.setCanRequestPackageInstalls(false)
        val release = UpdateRelease("1.2.0", "https://github.com/test.apk", 3, null, true)
        val factory = viewModelFactory {
            initializer {
                AppUpdateViewModel("1.1.0", { release }, { _, _ ->
                    val directory = File(activity.cacheDir, "updates").apply { mkdirs() }
                    File(directory, "1.2.0.apk").apply { writeText("apk") }
                })
            }
        }
        ViewModelProvider.create(activity.viewModelStore, factory)[AppUpdateViewModel::class]
        var composeRoot: RootForTest? = null
        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                AppUpdateSettings()
            }.use { frames ->
                frames.advance(8)
                val nodes = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                fun hasText(label: String) = nodes.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }
                hasText("发现新版本 1.2.0（预发布）")
                assertTrue(checkNotNull(hasText("下载并安装").config[SemanticsActions.OnClick].action).invoke())
                frames.advance(8)
                val permission = system.nextStartedActivityForResult.intent
                assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, permission.action)
                packages.setCanRequestPackageInstalls(true)
                system.receiveResult(permission, Activity.RESULT_OK, null)
                frames.advance(8)
                val install = system.nextStartedActivity
                assertEquals(Intent.ACTION_VIEW, install.action)
                assertEquals("application/vnd.android.package-archive", install.type)
                assertEquals("${activity.packageName}.updates", install.data?.authority)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
