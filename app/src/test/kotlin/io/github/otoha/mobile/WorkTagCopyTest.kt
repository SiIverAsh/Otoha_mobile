package io.github.otoha.mobile

import android.content.ClipboardManager
import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkTagCopyTest {
    private val tag = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "1", "雨音 · 助眠")
    private val voiceActor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "2", "春野 夕")
    private val circle = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "3", "月灯工房")
    private val work = WorkSummary(
        ref = WorkRef(SourceId.ASMR_ONE, "123456"),
        title = "雨夜",
        tags = listOf(tag.name),
        facets = listOf(tag),
    )
    private val creditedWork = work.copy(actors = listOf(voiceActor.name), circle = circle.name)

    @Test
    fun detailWorkNumberOffersToCopyOnlyOnLongPress() {
        val number = "RJ01234567"
        val detail = WorkDetail(work.copy(workNumber = number), emptyList())
        inspectTag(
            content = { DetailScreen(detail, false, true, {}, {}, {}) },
            shownLabel = number,
        ) { node, clipboard, view, frames ->
            touch(node, view, Duration.ZERO)
            frames.advance(24)
            assertNull(clipboard.primaryClip)
            assertDetailCopyAction(node, clipboard, view, frames, number)
        }
    }

    @Test
    fun detailVoiceActorLongPressOffersToCopyAndShortTapFilters() {
        assertDetailFacetCopiesAndFilters(voiceActor)
    }

    @Test
    fun detailCircleLongPressOffersToCopyAndShortTapFilters() {
        assertDetailFacetCopiesAndFilters(circle)
    }

    @Test
    fun detailSeriesChipCopiesItsNameAndOpensTheSeriesFilter() {
        val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI0000123", "雨宿り", queryValue = "maniax")
        val summary = mutableStateOf(work.copy(facets = listOf(tag, series)))
        var selected: FacetValue? = null
        inspectTag(
            content = {
                DetailScreen(WorkDetail(summary.value, emptyList()), false, true, {}, { selected = it }, {})
            },
            shownLabel = "系列 · ${series.name}",
        ) { node, clipboard, view, frames ->
            val root = checkNotNull(view as? RootForTest)
            val tagNode = root.labelNode(tag.name)
            assertEquals("Series and topic chips share a row",
                tagNode.boundsInRoot.center.y, node.boundsInRoot.center.y, 1f)
            assertDetailCopyAction(node, clipboard, view, frames, series.name)
            assertNull(selected)

            touch(node, view, Duration.ZERO)
            assertEquals(series, selected)
            summary.value = work
            frames.advance(24)
            val remainingNodes = root.semanticsOwner.getAllSemanticsNodes(
                mergingEnabled = false,
                skipDeactivatedNodes = true,
            )
            assertTrue(remainingNodes.none { remaining ->
                remaining.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("系列 · ") }
            })
            touch(root.labelNode(tag.name), view, Duration.ZERO)
            assertEquals(tag, selected)
        }
    }

    @Test
    fun detailVoiceActorWithoutFilterMetadataCanStillBeCopied() {
        assertPlainDetailLabelCopies(voiceActor.name)
    }

    @Test
    fun detailCircleWithoutFilterMetadataCanStillBeCopied() {
        assertPlainDetailLabelCopies(circle.name)
    }

    @Test
    fun detailAlsoCopiesNamesMissingFromPartialFilterMetadata() {
        val plainActor = "夏目 由"
        val plainTag = "環境音"
        val partialWork = creditedWork.copy(
            actors = listOf(voiceActor.name, plainActor),
            tags = listOf(tag.name, plainTag),
            facets = listOf(tag, voiceActor),
        )

        assertPlainDetailLabelCopies(plainActor, partialWork)
        assertPlainDetailLabelCopies(plainTag, partialWork)
    }

    private fun assertDetailFacetCopiesAndFilters(facet: FacetValue) {
        val detail = WorkDetail(creditedWork.copy(facets = listOf(tag, voiceActor, circle)), emptyList())
        var selected: FacetValue? = null
        inspectTag(
            content = { DetailScreen(detail, false, true, {}, { selected = it }, {}) },
            shownLabel = facet.name,
        ) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, facet.name)
            assertNull(selected)

            touch(node, view, Duration.ZERO)
            assertEquals(facet, selected)
        }
    }

    private fun assertPlainDetailLabelCopies(label: String, summary: WorkSummary = creditedWork) {
        val detail = WorkDetail(summary, emptyList())
        inspectTag(
            content = { DetailScreen(detail, false, true, {}, {}, {}) },
            shownLabel = label,
        ) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, label)
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
    }

    @Test
    fun detailTagLongPressOffersToCopyAndShortTapFilters() {
        var selected: FacetValue? = null
        inspectTag({
            DetailScreen(WorkDetail(work, emptyList()), false, true, {}, { selected = it }, {})
        }) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, tag.name)
            assertNull(selected)

            touch(node, view, Duration.ZERO)
            assertEquals(tag, selected)
        }
    }

    @Test
    fun detailTrackLongPressOffersToCopyAndShortTapPlays() {
        val track = AudioTrack("track", "01　雨の音.mp3", "https://media.test/rain.mp3")
        var played: AudioTrack? = null
        inspectTag(
            content = { DetailScreen(WorkDetail(work, listOf(track)), false, true, {}, {}, { played = it }) },
            shownLabel = track.title,
        ) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, track.title)
            assertNull(played)

            touch(node, view, Duration.ZERO)
            assertEquals(track, played)
        }
    }

    @Test
    fun detailTrackButtonOffersToCopyFromItsPlayIconAndDuration() {
        val track = AudioTrack("track", "夜の音", "https://media.test/night.mp3", durationMs = 65_000)
        val played = mutableListOf<AudioTrack>()
        inspectTag(
            content = { DetailScreen(WorkDetail(work, listOf(track)), false, true, {}, {}, { played += it }) },
            shownLabel = track.title,
        ) { _, clipboard, view, frames ->
            val root = checkNotNull(view as? RootForTest)
            for (label in listOf("▷", "1:05")) {
                val target = root.labelNode(label, mergingEnabled = false)
                assertDetailCopyAction(target, clipboard, view, frames, track.title)
                assertTrue(played.isEmpty())
                clipboard.clearPrimaryClip()
            }

            val icon = root.labelNode("▷", mergingEnabled = false)
            touch(icon, view, Duration.ZERO)
            assertEquals(listOf(track), played)
        }
    }

    @Test
    fun wholeStreamCopiesTheOriginalTrackNameWhilePlaybackIsUnavailable() {
        val summary = work.copy(ref = WorkRef(SourceId.ASMR18, "RJ123456"))
        val track = AudioTrack("track", "完整版", "https://media.test/full.m3u8")
        var played: AudioTrack? = null

        inspectTag(
            content = { DetailScreen(WorkDetail(summary, listOf(track)), false, false, {}, {}, { played = it }) },
            shownLabel = "整轨播放",
        ) { node, clipboard, view, frames ->
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
            val root = checkNotNull(view as? RootForTest)
            val icon = root.labelNode("▷", mergingEnabled = false)
            assertDetailCopyAction(icon, clipboard, view, frames, track.title)
            touch(icon, view, Duration.ZERO)
            assertNull(played)
        }
    }

    @Test
    fun playerCurrentTrackTitleOffersToCopy() {
        val track = AudioTrack("playing", "雨の音", "https://media.test/rain.mp3")
        inspectPlayer(listOf(track), track.title) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, track.title)
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
    }

    @Test
    fun playbackQueueTrackLongPressOffersToCopyAndStillHasSelectionAction() {
        val current = AudioTrack("playing", "雨の音", "https://media.test/rain.mp3")
        val queued = AudioTrack("queued", "風の音", "https://media.test/wind.mp3")
        inspectPlayer(listOf(current, queued), "播放队列") { header, clipboard, view, frames ->
            assertTrue(checkNotNull(header.config[SemanticsActions.OnClick].action)())
            frames.advance(24)

            val root = checkNotNull(view as? RootForTest)
            root.scrollPlayerToBottom(frames)
            val queueItem = root.labelNode(queued.title)
            assertDetailCopyAction(queueItem, clipboard, view, frames, queued.title)
            assertTrue(checkNotNull(queueItem.config[SemanticsActions.OnClick].action)())
        }
    }

    @Test
    fun playerTagLongPressOffersToCopyAndShortTapFilters() {
        var selected: FacetValue? = null
        inspectTag({
            AudioInfoCard(work, PlaybackUi(), onFacet = { selected = it })
        }) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, tag.name)
            assertNull(selected)

            touch(node, view, Duration.ZERO)
            assertEquals(tag, selected)
        }
    }

    @Test
    fun detailAndPlayerTagsWithoutFilterMetadataCanStillBeCopied() {
        val plainWork = work.copy(tags = listOf(tag.name, "環境音"), facets = emptyList())
        inspectTag({
            DetailScreen(WorkDetail(plainWork, emptyList()), false, true, {}, {}, {})
        }) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, tag.name)
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
        inspectTag({
            AudioInfoCard(plainWork, PlaybackUi())
        }) { node, clipboard, view, frames ->
            assertDetailCopyAction(node, clipboard, view, frames, tag.name)
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
    }

    private fun assertDetailCopyAction(
        node: SemanticsNode,
        clipboard: ClipboardManager,
        view: View,
        frames: ComposeTestFrames,
        expected: String,
    ) {
        assertNull(findCopyAction())
        longPress(node, view)
        frames.advance(24)
        assertNull("Long press must leave the clipboard alone", clipboard.primaryClip)

        val copy = checkNotNull(findCopyAction()) { "Long press must show the 复制 action" }
        assertTrue(checkNotNull(copy.config[SemanticsActions.OnClick].action)())
        frames.advance(2)
        assertNotNull("The copy menu stays mounted while fading out", findCopyAction())
        frames.advance(24)

        assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        assertNull("The copy action should dismiss after use", findCopyAction())
    }

    private fun findCopyAction(): SemanticsNode? =
        WindowInspector.getGlobalWindowViews()
            .filterIsInstance<AbstractComposeView>()
            .mapNotNull { it.getChildAt(0) as? RootForTest }
            .flatMap { root ->
                root.measureAndLayoutForTest()
                root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
            }
            .singleOrNull {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "复制" } == true
            }

    private fun inspectPlayer(
        tracks: List<AudioTrack>,
        shownLabel: String,
        inspect: (SemanticsNode, ClipboardManager, View, ComposeTestFrames) -> Unit,
    ) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).declareComponentUnbindable(ComponentName(application, PlaybackService::class.java))
        inspectTag(
            content = {
                val context = LocalContext.current
                val player = remember(context) { PlayerConnection(context, AppStore(context)) }
                DisposableEffect(player) { onDispose(player::close) }
                PlayerScreen(
                    state = PlaybackUi(work = work, tracks = tracks),
                    work = work,
                    player = player,
                    incognito = false,
                    sleepTimer = SleepTimer.Off,
                    onSleep = {},
                    retrying = false,
                    onRetry = {},
                    favorite = false,
                    onFavorite = {},
                    onOpenDetail = {},
                    onFacet = {},
                )
            },
            shownLabel = shownLabel,
            inspect = inspect,
        )
    }

    private fun longPress(node: SemanticsNode, view: View) {
        val holdTimeMs = ViewConfiguration.getLongPressTimeout().toLong() + 50
        touch(node, view, Duration.ofMillis(holdTimeMs))
    }

    private fun touch(node: SemanticsNode, view: View, holdTime: Duration) {
        val point = node.boundsInRoot.center
        val downTime = SystemClock.uptimeMillis()
        fun sendEvent(action: Int) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }

        sendEvent(MotionEvent.ACTION_DOWN)
        shadowOf(Looper.getMainLooper()).idleFor(holdTime)
        sendEvent(MotionEvent.ACTION_UP)
    }

    private fun inspectTag(
        content: @Composable () -> Unit,
        shownLabel: String = tag.name,
        inspect: (SemanticsNode, ClipboardManager, View, ComposeTestFrames) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null
        try {
            val activity = controller.get()
            val clipboard = checkNotNull(activity.getSystemService(ClipboardManager::class.java))
            clipboard.clearPrimaryClip()
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme(content = content)
            }.use { frames ->
                frames.advance(24)
                val root = checkNotNull(composeRoot)
                inspect(root.labelNode(shownLabel), clipboard, checkNotNull(root as? View), frames)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.scrollPlayerToBottom(frames: ComposeTestFrames) {
        val scroller = semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).single {
            it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        }
        val scrollBy = checkNotNull(scroller.config[SemanticsActions.ScrollBy].action)
        val scrollRange = scroller.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(scrollBy(0f, scrollRange.maxValue()))
        frames.advance(24)
    }

    private fun RootForTest.labelNode(label: String, mergingEnabled: Boolean = true): SemanticsNode {
        val matches = semanticsOwner.getAllSemanticsNodes(mergingEnabled = mergingEnabled, skipDeactivatedNodes = true)
            .filter { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true }
        return matches.singleOrNull() ?: matches.single { it.config.contains(SemanticsActions.OnClick) }
    }
}
