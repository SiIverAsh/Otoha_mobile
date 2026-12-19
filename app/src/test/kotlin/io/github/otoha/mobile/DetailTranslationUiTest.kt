package io.github.otoha.mobile

import android.graphics.Color
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.core.view.drawToBitmap
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.GoogleTranslateClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.TranslationLanguage
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class DetailTranslationUiTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun logoHasBothDarkAndLightDetailsWithoutColorInEitherTheme() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "雨の夜")
        val detail = WorkDetail(work, emptyList())
        var dark by mutableStateOf(false)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            ComposeTestFrames(activity) {
                MaterialTheme(colorScheme = otohaColors(dark)) {
                    DetailTranslationAction(
                        translation = rememberDetailTranslation(detail, TranslationLanguage.ENGLISH),
                        translate = { _, _ -> error("Unexpected request") },
                        onMessage = { error(it) },
                    )
                }
            }.use { frames ->
                val content = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
                for (night in listOf(false, true)) {
                    dark = night
                    frames.advance(24)
                    val bounds = activity.window.node("翻译").boundsInRoot
                    val bitmap = content.drawToBitmap()
                    val shades = mutableSetOf<Int>()
                    for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
                        for (x in bounds.left.toInt() until bounds.right.toInt()) {
                            val pixel = bitmap.getPixel(x, y)
                            if (Color.alpha(pixel) == 0) continue
                            assertEquals(Color.red(pixel), Color.green(pixel))
                            assertEquals(Color.red(pixel), Color.blue(pixel))
                            shades += Color.red(pixel)
                        }
                    }
                    assertTrue(shades.min() < 64 && shades.max() > 192)
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun confirmedTranslationsAreReusedOnlyForThisWorkAndPlayTheOriginalTrack() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "雨の夜")
        val track = AudioTrack("track", "おやすみ", "https://media.test/night.mp3")
        var detail by mutableStateOf(WorkDetail(work, listOf(track)))
        val names = mapOf(work.title to "雨夜", track.title to "晚安")
        var target by mutableStateOf(TranslationLanguage.SIMPLIFIED_CHINESE)
        val requests = mutableListOf<TranslationLanguage>()
        var played: AudioTrack? = null
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            ComposeTestFrames(activity) {
                val translation = rememberDetailTranslation(detail, target)
                MaterialTheme {
                    Column {
                        DetailTranslationAction(
                            translation = translation,
                            translate = { texts, language ->
                                assertEquals(names.keys, texts.toSet())
                                requests.add(language)
                                if (language == TranslationLanguage.ENGLISH) {
                                    mapOf(work.title to "Rainy night", track.title to "Good night")
                                } else {
                                    names
                                }
                            },
                            onMessage = { error(it) },
                        )
                        DetailScreen(
                            detail = detail,
                            favorite = false,
                            connected = true,
                            onFavorite = {},
                            onFacet = {},
                            onPlay = { played = it },
                            translatedNames = translation.displayNames,
                        )
                    }
                }
            }.use { frames ->
                val window = activity.window
                frames.advance(24)
                window.click("翻译", frames)
                val dialog = checkNotNull(ShadowDialog.getLatestDialog().window)
                val labels = dialog.nodes().flatMap { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                }
                assertEquals(setOf("翻译作品和音轨名称？", "翻译为简体中文", "取消"), labels.toSet())
                dialog.click("取消", frames)
                window.click("翻译", frames)
                assertTrue(requests.isEmpty())
                checkNotNull(ShadowDialog.getLatestDialog().window).click("翻译为简体中文", frames)
                window.node("雨夜")
                window.click("晚安", frames)
                assertSame(track, played)

                window.click("查看原文", frames)
                window.node(work.title)
                window.node(track.title)
                window.click("查看译文", frames)
                window.node("雨夜")
                window.node("晚安")

                target = TranslationLanguage.ENGLISH
                frames.advance(24)
                window.node(work.title)
                window.click("翻译", frames)
                assertEquals(listOf(TranslationLanguage.SIMPLIFIED_CHINESE), requests)
                checkNotNull(ShadowDialog.getLatestDialog().window).click("翻译为英语", frames)
                window.node("Rainy night")
                window.node("Good night")

                detail = detail.copy(summary = work.copy(ref = WorkRef(SourceId.ASMR_ONE, "123457")))
                frames.advance(24)
                window.node("翻译")
                window.node(work.title)
                window.node(track.title)
                assertEquals(listOf(TranslationLanguage.SIMPLIFIED_CHINESE, TranslationLanguage.ENGLISH), requests)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cancelStopsAnActiveRequestAndRateLimitsDoNotTriggerRetries() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "雨の夜")
        val detail = WorkDetail(work, emptyList())
        val messages = mutableListOf<String>()
        var attempts = 0
        var cancelled = false
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            ComposeTestFrames(activity) {
                DetailTranslationAction(
                    translation = rememberDetailTranslation(detail, TranslationLanguage.SIMPLIFIED_CHINESE),
                    translate = { _, _ ->
                        attempts++
                        if (attempts > 1) throw GoogleTranslateClient.RateLimitException()
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled = true
                        }
                    },
                    onMessage = { messages.add(it) },
                )
            }.use { frames ->
                val window = activity.window
                frames.advance(24)
                window.click("翻译", frames)
                checkNotNull(ShadowDialog.getLatestDialog().window).click("翻译为简体中文", frames)
                window.click("取消翻译", frames)
                assertTrue(cancelled)
                assertTrue(messages.isEmpty())

                window.click("翻译", frames)
                checkNotNull(ShadowDialog.getLatestDialog().window).click("翻译为简体中文", frames)
                window.node("翻译")
                assertTrue(messages.single().contains("请求受限"))
                assertEquals(2, attempts)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun Window.click(label: String, frames: ComposeTestFrames) {
        val action = node(label).config[SemanticsActions.OnClick].action
        assertTrue(checkNotNull(action)())
        frames.advance(24)
    }

    private fun Window.nodes(): List<SemanticsNode> {
        val content = checkNotNull(findViewById<ViewGroup>(android.R.id.content))
        val root = content.descendants.filterIsInstance<RootForTest>().single()
        root.measureAndLayoutForTest()
        return root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun Window.node(label: String): SemanticsNode = nodes().single { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    }
}
