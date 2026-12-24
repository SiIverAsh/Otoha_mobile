package io.github.otoha.mobile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PersonalDataExportSettingsTest {
    @Test
    fun systemPickerCancelsSilentlyReportsFailedWritesAndAllowsRetry() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val system = shadowOf(activity)
        val resolver = shadowOf(activity.contentResolver)
        val target = Uri.parse("content://documents.test/export.json")
        val messages = mutableListOf<String>()
        val personal = PersonalData(listeningTimeMs = 42L)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                Column { PersonalDataExportSettings(personal, messages::add, Dispatchers.Main.immediate) }
            }.use { frames ->
                fun openPicker(): Intent {
                    frames.advance(8)
                    val nodes = checkNotNull(root).semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                    val button = nodes.single { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "导出个人数据" } == true
                    }
                    assertTrue(checkNotNull(button.config[SemanticsActions.OnClick].action)())
                    return system.nextStartedActivityForResult.intent
                }

                frames.advance(8)
                assertNull(system.nextStartedActivity)
                val request = openPicker()
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.action)
                assertEquals("application/json", request.type)
                assertTrue(request.getStringExtra(Intent.EXTRA_TITLE)?.endsWith(".json") == true)
                system.receiveResult(request, Activity.RESULT_CANCELED, null)
                frames.advance(8)
                assertTrue(messages.isEmpty())

                resolver.registerOutputStreamSupplier(target) {
                    object : ByteArrayOutputStream() {
                        override fun close() = throw IOException("Storage full")
                    }
                }
                system.receiveResult(openPicker(), Activity.RESULT_OK, Intent().setData(target))
                frames.advance(8)
                assertTrue(messages.single().startsWith("导出失败"))

                val output = ByteArrayOutputStream()
                resolver.registerOutputStreamSupplier(target) { output }
                system.receiveResult(openPicker(), Activity.RESULT_OK, Intent().setData(target))
                frames.advance(8)
                assertEquals("个人数据已导出", messages.last())
                val report = Json.parseToJsonElement(output.toString(Charsets.UTF_8.name())).jsonObject
                assertEquals(42L, report.getValue("listeningTimeMs").jsonPrimitive.long)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
