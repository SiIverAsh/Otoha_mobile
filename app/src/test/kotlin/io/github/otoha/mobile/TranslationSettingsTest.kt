package io.github.otoha.mobile

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.TranslationLanguage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class TranslationSettingsTest {
    @Test
    fun olderFilesAndBackupsDefaultToSimplifiedChineseAndKeepExistingSettings() {
        val context = RuntimeEnvironment.getApplication()
        val legacy = """{"version":1,"showRestricted":true}"""
        File(context.filesDir, "personal-data.json").writeText(legacy)
        val backup = """{"formatVersion":1,"exportedAtMs":1,"data":$legacy}"""
        val saved = AppStore(context).data.value

        assertEquals(TranslationLanguage.SIMPLIFIED_CHINESE, saved.translationLanguage)
        assertTrue(saved.showRestricted)
        assertEquals(saved, PersonalDataBackupCodec.decode(backup))
    }

    @Test
    fun importingABackupRestoresItsLanguageAcrossRestarts() {
        val context = RuntimeEnvironment.getApplication()
        val store = AppStore(context)
        store.setTranslationLanguage(TranslationLanguage.KOREAN)
        val backup = PersonalDataBackupCodec.encode(store.data.value)
        store.setTranslationLanguage(TranslationLanguage.ENGLISH)
        store.importPersonalData(PersonalDataBackupCodec.decode(backup))

        assertEquals(TranslationLanguage.KOREAN, AppStore(context).data.value.translationLanguage)
    }

    @Test
    fun selectingALanguageUpdatesTheMenuAndPersistsTheChoice() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val store = AppStore(activity)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                val personal by store.data.collectAsState()
                MaterialTheme { TranslationSettings(personal.translationLanguage, store::setTranslationLanguage) }
            }.use { frames ->
                frames.advance(24)
                val content = checkNotNull(root)
                fun menu() = content.nodes().single {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("翻译目标语言") == true
                }

                assertTrue(content.nodes().any { it.hasText("翻译设置") })
                assertTrue(menu().hasText(TranslationLanguage.SIMPLIFIED_CHINESE.label))
                menu().click()
                frames.advance(24)
                val target = TranslationLanguage.ENGLISH
                WindowInspector.getGlobalWindowViews().filterIsInstance<AbstractComposeView>()
                    .mapNotNull { it.getChildAt(0) as? RootForTest }.flatMap { it.nodes() }
                    .single { it.hasText(target.label) }.click()
                frames.advance(24)

                assertTrue(menu().hasText(target.label))
                assertEquals(target, AppStore(activity).data.value.translationLanguage)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> {
        measureAndLayoutForTest()
        return semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun SemanticsNode.hasText(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
