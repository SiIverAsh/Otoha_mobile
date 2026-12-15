package io.github.otoha.mobile

import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private const val WARMUPS = 2
private const val SAMPLES = 16
private const val SETTLE_MS = 350L
private const val TIMEOUT_SECONDS = 5L
private const val NANOS_PER_MS = 1_000_000.0

/** Measures frame submission, not physical display or network latency. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
@LargeTest
class ChipBubbleLatencyDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val work = WorkSummary(
        WorkRef(SourceId.ASMR_ONE, "123456"),
        "雨夜的书店",
        workNumber = "RJ123456",
        coverUrl = "android.resource://${instrumentation.targetContext.packageName}/${R.drawable.ic_otoha}",
        circle = "灯工房",
        actors = listOf("小夏", "铃"),
        tags = listOf("雨声", "环境音", "轻声细语", "睡前故事"),
        releaseDate = "2026-10-15",
    )
    private val chips = listOf("雨声", "环境音")
    private val centers = mutableMapOf<String, Offset>()
    private var pendingChip: CompletableFuture<Long>? = null
    private var pendingPopup: CompletableFuture<Long>? = null
    private var closed = CompletableFuture<Unit>()
    private val load: suspend (WorkSummary) -> WorkMetadataResult = { watchPopup() }

    @Test
    fun measureSelectionAndLongPress() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    OtohaTheme(ThemeMode.LIGHT) {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.padding(horizontal = 20.dp, vertical = 72.dp)) {
                                Filters()
                                CompositionLocalProvider(
                                    LocalWorkMetadataLoader provides load,
                                    LocalWorkMetadataClosed provides { closed.complete(Unit) },
                                ) {
                                    WorkCard(work, Modifier.width(164.dp).target(work.title)) {
                                        error("A hold opened the work instead of its bubble")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(SETTLE_MS)
            val chip = List(WARMUPS + SAMPLES) { measure(scenario, chips[it % chips.size]) }
            val popup = List(WARMUPS + SAMPLES) { measure(scenario, work.title) }
            val timeout = ViewConfiguration.getLongPressTimeout()
            val result = "thresholdMs=$timeout chipMs=${samples(chip)} popupMs=${samples(popup)}"
            instrumentation.sendStatus(2, Bundle().apply { putString("latency", result) })
        }
    }

    @Composable
    private fun Filters() {
        var selected by remember { mutableIntStateOf(chips.lastIndex) }
        val selectedIndex = selected
        val view = LocalView.current
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chips.forEachIndexed { index, name ->
                OtohaFilterChip(
                    selected = selectedIndex == index,
                    onClick = { selected = index },
                    label = name,
                    modifier = Modifier.target(name),
                )
            }
        }
        SideEffect {
            pendingChip?.let { view.watchCommit(it) }
            pendingChip = null
        }
    }

    private fun Modifier.target(name: String): Modifier =
        onGloballyPositioned { centers[name] = it.boundsInWindow().center }

    private fun View.watchCommit(commit: CompletableFuture<Long>) {
        check(isHardwareAccelerated)
        viewTreeObserver.registerFrameCommitCallback { commit.complete(System.nanoTime()) }
    }

    private fun popup(): AbstractComposeView? =
        WindowInspector.getGlobalWindowViews().filterIsInstance<AbstractComposeView>().singleOrNull()

    // The dropdown has its own window. The activity cannot report its frames.
    private suspend fun watchPopup(): WorkMetadataResult {
        val commit = checkNotNull(pendingPopup)
        pendingPopup = null
        var window = popup()
        while (window == null || !window.isAttachedToWindow) {
            withFrameNanos { }
            window = popup()
        }
        window.watchCommit(commit)
        return WorkMetadataResult.Loaded(WorkMetadata(illustrators = listOf("秋月")))
    }

    private fun measure(scenario: ActivityScenario<MainActivity>, name: String): Double {
        val isHold = name == work.title
        val frame = CompletableFuture<Long>()
        var down = 0L
        var start = 0L
        scenario.onActivity { activity ->
            val point = centers.getValue(name)
            if (isHold) {
                pendingPopup = frame
                closed = CompletableFuture()
            } else {
                pendingChip = frame
            }
            down = SystemClock.uptimeMillis()
            start = System.nanoTime()
            activity.touch(point, down, MotionEvent.ACTION_DOWN)
            if (!isHold) activity.touch(point, down, MotionEvent.ACTION_UP)
        }
        val submitted = frame.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (isHold) {
            scenario.onActivity { it.touch(centers.getValue(name), down, MotionEvent.ACTION_UP) }
            SystemClock.sleep(SETTLE_MS)
            scenario.onActivity {
                val root = checkNotNull(popup()?.getChildAt(0) as? RootForTest)
                val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                val close = nodes.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "关闭" } == true
                }
                assertTrue(checkNotNull(close.config[SemanticsActions.OnClick].action)())
            }
            closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        SystemClock.sleep(SETTLE_MS)
        return (submitted - start) / NANOS_PER_MS
    }

    private fun MainActivity.touch(point: Offset, down: Long, action: Int) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
        try {
            dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun samples(times: List<Double>): String = times.drop(WARMUPS).joinToString(",") {
        String.format(Locale.ROOT, "%.2f", it)
    }
}
