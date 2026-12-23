package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class ReleaseCalendarScreenTest {
    @Test
    fun monthAndDayFiltersSurviveOpeningRemindersAndTodayReturnsToTheCurrentDay() {
        val today = LocalDate.now(releaseTimeZone)
        val next = YearMonth.from(today).plusMonths(1)
        val reads = mutableListOf<CalendarWindow>()
        val catalog = CalendarCatalog(
            read = { window, emit ->
                reads += window
                val page = if (window.month == next && window.season == 1) {
                    listOf(preview(next, 2), preview(next, 3))
                } else emptyList()
                page.also(emit)
            },
            introduction = { error("Introductions must be loaded on demand") },
            onLoaded = {},
        )
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    ReleaseCalendarScreen(
                        catalog = catalog,
                        personal = PersonalData(),
                        unreadCount = 2,
                        onBookmark = { _, _ -> error("Unexpected bookmark") },
                        onMessage = { error(it) },
                    ) { Text("提醒列表") }
                }
            }.use { frames ->
                fun node(label: String) = checkNotNull(root).semanticsOwner
                    .getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                    .singleOrNull {
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true ||
                            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                    }

                fun click(label: String) {
                    val target = checkNotNull(node(label)) { "Missing $label" }
                    assertTrue(checkNotNull(target.config[SemanticsActions.OnClick].action)())
                    frames.advance(24)
                }

                frames.advance(24)
                click("下个月")
                assertTrue(node("即将发售 · 2 部") != null)
                val count = reads.size
                click("${next.monthValue}月3日，1部预告")
                assertTrue(node("预告 3") != null && node("预告 2") == null)
                click("只看关注")
                assertTrue(node("${next.monthValue}月3日 · 0 部") != null)
                click("只看关注")
                click("新作提醒 · 2")
                assertTrue(node("提醒列表") != null)
                click("预告收藏")
                assertTrue(node("暂无收藏，点开日历中的作品即可收藏预告。") != null)
                click("发售预告")
                assertTrue(node("${next.monthValue}月3日 · 1 部") != null)
                assertEquals(count, reads.size)
                click("今天")
                assertTrue(node("${today.monthValue}月${today.dayOfMonth}日 · 0 部") != null)
                click("查看整月")
                assertTrue(node("即将发售 · 0 部") != null)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun preview(month: YearMonth, day: Int) = DlsiteAnnouncement(
        workNumber = "RJ12345$day",
        title = "预告 $day",
        url = "https://www.dlsite.com/home/announce/=/product_id/RJ12345$day.html",
        circle = "社团",
        actors = emptyList(),
        description = "",
        coverUrl = "",
        releaseDate = month.atDay(day).toString(),
        rating = ContentRating.GENERAL,
        month = month.toString(),
        season = 1,
    )
}
