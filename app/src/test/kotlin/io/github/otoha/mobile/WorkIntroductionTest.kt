package io.github.otoha.mobile

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.drawToBitmap
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.SuccessResult
import io.github.otoha.core.IntroductionBlock
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h900dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkIntroductionTest {
    private var expanded by mutableStateOf(false)
    private var state by mutableStateOf<IntroductionState>(IntroductionState.Loading)
    private var retries = 0
    private val imageRequests = mutableListOf<String>()
    private val failingImages = mutableSetOf<String>()

    @Test
    fun collapsedHeaderHidesStatusAndOnlyFailuresOfferRetry() {
        withIntroduction { root, frames, _ ->
            val header = root.node("作品介绍")
            assertEquals("已折叠", header.config[SemanticsProperties.StateDescription])
            assertTrue(header.hasLabel("DLsite 原文"))
            assertFalse(root.nodes().any { it.hasLabel("正在加载作品介绍…") })

            header.click()
            frames.advance(12)
            assertEquals("已展开", root.node("作品介绍").config[SemanticsProperties.StateDescription])
            root.node("正在加载作品介绍…")

            state = IntroductionState.Failed
            frames.advance(12)
            root.node("作品介绍加载失败")
            root.node("重试").click()
            assertEquals(1, retries)

            state = IntroductionState.Unavailable
            frames.advance(12)
            root.node("DLsite 暂无作品介绍")
            assertFalse(root.nodes().any { it.hasLabel("重试") })
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun originalTextAndIllustrationsKeepTheirOrderUntilCollapsed() {
        withIntroduction { root, frames, activity ->
            state = IntroductionState.Loaded(
                listOf(
                    IntroductionBlock.Heading("あらすじ"),
                    IntroductionBlock.Paragraph("雨の夜に"),
                    IntroductionBlock.Image("https://img.dlsite.jp/night.webp", "夜の街", "https://img.dlsite.jp/night.png"),
                    IntroductionBlock.Paragraph("朝の光"),
                ),
            )
            root.node("作品介绍").click()
            frames.advance(24)
            val heading = root.node("あらすじ")
            val first = root.node("雨の夜に").boundsInRoot
            val image = root.node("夜の街").boundsInRoot
            assertEquals(listOf("https://img.dlsite.jp/night.webp"), imageRequests)
            val last = root.node("朝の光").boundsInRoot
            assertTrue(heading.config.contains(SemanticsProperties.Heading))
            assertTrue(heading.boundsInRoot.bottom <= first.top)
            assertTrue(first.bottom <= image.top)
            assertEquals(image.width * 1.5f, image.height, 1f)
            assertTrue(image.bottom <= last.top)
            val content = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
            val rendered = content.drawToBitmap()
            assertEquals(Color.CYAN, rendered.getPixel(image.center.x.toInt(), image.center.y.toInt()))

            root.node("作品介绍").click()
            frames.advance(12)
            assertFalse(root.nodes().any { it.hasLabel("あらすじ") || it.hasLabel("夜の街") })
        }
    }

    @Test
    fun failedWebpTriesTheOriginalOnceAndResetsWhenTheIllustrationChanges() {
        val webp = "https://img.dlsite.jp/night.webp"
        val original = "https://img.dlsite.jp/night.jpg"
        val next = "https://img.dlsite.jp/day.webp"
        failingImages += webp
        withIntroduction { root, frames, _ ->
            state = IntroductionState.Loaded(listOf(IntroductionBlock.Image(webp, "夜", original)))
            root.node("作品介绍").click()
            frames.advance(24)
            root.node("夜")
            assertEquals(listOf(webp, original), imageRequests)

            failingImages += listOf(next, original)
            state = IntroductionState.Loaded(listOf(IntroductionBlock.Image(next, "朝", original)))
            frames.advance(24)
            root.node("配图加载失败 · 朝")
            assertEquals(listOf(webp, original, next, original), imageRequests)
        }
    }

    private fun withIntroduction(test: (RootForTest, ComposeTestFrames, ComponentActivity) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val previousLoader = Coil.imageLoader(activity)
        val imageLoader = offlineImageLoader(activity)
        var root: RootForTest? = null
        try {
            Coil.setImageLoader(imageLoader)
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    LazyColumn {
                        workIntroduction(
                            workNumber = "RJ000001",
                            expanded = expanded,
                            state = state,
                            onToggle = { expanded = !expanded },
                            onRetry = { retries++ },
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                test(checkNotNull(root), frames, activity)
            }
        } finally {
            Coil.setImageLoader(previousLoader)
            imageLoader.shutdown()
            controller.pause().stop().destroy()
        }
    }

    private fun offlineImageLoader(activity: ComponentActivity): ImageLoader =
        ImageLoader.Builder(activity)
            .interceptorDispatcher(Dispatchers.Main.immediate)
            .components {
                add(Interceptor { chain ->
                    val url = chain.request.data.toString()
                    imageRequests += url
                    if (url in failingImages) {
                        return@Interceptor ErrorResult(null, chain.request, IOException("Unavailable image"))
                    }
                    val image = Bitmap.createBitmap(24, 36, Bitmap.Config.ARGB_8888)
                    image.eraseColor(Color.CYAN)
                    SuccessResult(BitmapDrawable(activity.resources, image), chain.request, DataSource.MEMORY)
                })
            }
            .build()

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun RootForTest.node(label: String): SemanticsNode =
        checkNotNull(nodes().singleOrNull { it.hasLabel(label) }) { "Expected one node for $label" }

    private fun SemanticsNode.hasLabel(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
