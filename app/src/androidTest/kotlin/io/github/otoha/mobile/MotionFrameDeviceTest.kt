package io.github.otoha.mobile

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.ceil

private const val SCENE_SETTLE_MS = 600L
private const val APPLY_BUTTON = 2
private const val WARMUP_TAPS = 8
private const val MEASURED_TAPS = 24
private const val TAP_INTERVAL_MS = 220L
private const val APPLIES_PER_WORK = 3
private const val NS_PER_MS = 1_000_000.0

/** Measures real window frames without enforcing a device-specific limit. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
@LargeTest
class MotionFrameDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targets = mutableMapOf<Int, Offset>()
    private var clickCount = 0

    @Test
    fun compareControlsAndPlayingRecord() {
        val context = instrumentation.targetContext
        val work = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "1"),
            "本地播放测试",
            coverUrl = "android.resource://${context.packageName}/${R.drawable.ic_otoha}",
            tags = listOf("环境音", "雨声", "睡前故事", "轻声细语", "自然", "立体声", "朗读", "放松"),
        )
        val player = PlayerConnection(context, context.otohaApplication.store)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var playing by mutableStateOf(false)
                scenario.onActivity { activity ->
                    activity.setContent {
                        OtohaTheme(ThemeMode.LIGHT) {
                            Surface(Modifier.fillMaxSize()) {
                                Column(Modifier.padding(top = 60.dp)) {
                                    var applied by remember { mutableIntStateOf(0) }
                                    Controls { if (!playing) applied++ }
                                    if (playing) {
                                        PlayerScreen(
                                            state = PlaybackUi(
                                                work = work,
                                                connected = true,
                                                showPause = true,
                                                isPlaying = true,
                                            ),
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
                                            modifier = Modifier.padding(horizontal = 24.dp),
                                        )
                                    } else {
                                        // Recreate the tag group at regular intervals.
                                        key(applied / APPLIES_PER_WORK) {
                                            AudioInfoCard(work, PlaybackUi(work = work))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                measure(scenario, "controls_with_tags")
                scenario.onActivity { playing = true }
                measure(scenario, "controls_with_record")
            }
        } finally {
            instrumentation.runOnMainSync { player.close() }
        }
    }

    @Composable
    private fun Controls(onApply: () -> Unit) {
        var selected by remember { mutableIntStateOf(1) }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("标签", "社团").forEachIndexed { index, title ->
                OtohaFilterChip(
                    selected = selected == index,
                    onClick = {
                        selected = index
                        clickCount++
                    },
                    label = title,
                    modifier = Modifier.target(index),
                )
            }
            OtohaButton(
                onClick = {
                    onApply()
                    clickCount++
                },
                label = "应用",
                modifier = Modifier.target(APPLY_BUTTON),
            )
        }
    }

    private fun Modifier.target(index: Int): Modifier =
        onGloballyPositioned { targets[index] = it.boundsInWindow().center }

    private fun measure(scenario: ActivityScenario<MainActivity>, name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(SCENE_SETTLE_MS)
        repeat(WARMUP_TAPS) { tap(scenario, it) }
        val frames = mutableListOf<Long>()
        var maxBudget = 0L
        var minBudget = Long.MAX_VALUE
        var missed = 0
        var dropped = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
            val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val deadline = metrics.getMetric(FrameMetrics.DEADLINE)
            if (duration > 0 && deadline > 0) {
                maxBudget = maxOf(maxBudget, deadline)
                minBudget = minOf(minBudget, deadline)
                frames.add(duration)
                if (duration >= deadline) missed++
            }
            dropped += lost
        }
        scenario.onActivity {
            clickCount = 0
            it.window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
        }
        try {
            repeat(MEASURED_TAPS) { tap(scenario, it) }
        } finally {
            scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
        }
        instrumentation.waitForIdleSync()
        assertEquals(MEASURED_TAPS, clickCount)
        assertTrue("Expected measured frames", frames.isNotEmpty())
        val sorted = frames.sorted()
        fun percentile(fraction: Double) = sorted[ceil(sorted.size * fraction).toInt() - 1] / NS_PER_MS
        val result = String.format(
            Locale.ROOT,
            "%s frames=%d p50=%.2f p95=%.2f p99=%.2f missed=%d dropped=%d budget=%.2f-%.2f",
            name, sorted.size, percentile(0.50), percentile(0.95), percentile(0.99), missed, dropped,
            minBudget / NS_PER_MS, maxBudget / NS_PER_MS,
        )
        instrumentation.sendStatus(2, Bundle().apply { putString("motion", result) })
    }

    private fun tap(scenario: ActivityScenario<MainActivity>, index: Int) {
        val target = if (index % 2 == 0) index / 2 % 2 else APPLY_BUTTON
        scenario.onActivity { activity ->
            val center = targets.getValue(target)
            val time = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(time, time, action, center.x, center.y, 0)
                try {
                    activity.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        SystemClock.sleep(TAP_INTERVAL_MS)
    }
}
