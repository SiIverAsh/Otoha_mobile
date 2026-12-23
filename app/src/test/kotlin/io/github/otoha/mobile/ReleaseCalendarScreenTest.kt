package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.DlsiteCalendarPage
import io.github.otoha.core.SourceException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    private var root: RootForTest? = null

    @Test
    fun monthAndDayFiltersSurviveOpeningRemindersAndTodayReturnsToTheCurrentDay() {
        val today = LocalDate.now(releaseTimeZone)
        val next = YearMonth.from(today).plusMonths(1)
        val reads = mutableListOf<CalendarWindow>()
        val catalog = CalendarCatalog(
            read = { window, _ ->
                reads += window
                val works = if (window.month == next && window.season == 1) {
                    listOf(preview(next, 2), preview(next, 3))
                } else emptyList()
                DlsiteCalendarPage(works, hasNext = false)
            },
            introduction = { error("Introductions must be loaded on demand") },
            onLoaded = {},
        )
        withCalendar(catalog) {
            click("下个月")
            assertNotNull(node("即将发售 · 2 部"))
            val count = reads.size
            click("${next.monthValue}月3日，1部预告")
            assertNotNull(node("预告 3"))
            assertNull(node("预告 2"))
            click("只看关注")
            assertNotNull(node("${next.monthValue}月3日 · 0 部"))
            click("只看关注")
            click("新作提醒 · 2")
            assertNotNull(node("提醒列表"))
            click("预告收藏")
            assertNotNull(node("暂无收藏，点开日历中的作品即可收藏预告。"))
            click("发售预告")
            assertNotNull(node("${next.monthValue}月3日 · 1 部"))
            assertEquals(count, reads.size)
            click("今天")
            assertNotNull(node("${today.monthValue}月${today.dayOfMonth}日 · 0 部"))
            click("查看整月")
            assertNotNull(node("即将发售 · 0 部"))
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h1200dp")
    fun retryKeepsLoadedWorksAndClearsOnlyTheFailedPageWarning() {
        val next = YearMonth.from(LocalDate.now(releaseTimeZone)).plusMonths(1)
        val reads = mutableListOf<Pair<Int, Int>>()
        val failedPage = 1 to 2
        val retry = CompletableDeferred<DlsiteCalendarPage>()
        var skippedCount = 1
        val catalog = CalendarCatalog(
            read = { window, page ->
                if (window.month == next) reads += window.season to page
                when {
                    window.month != next || window.season != 1 -> DlsiteCalendarPage(emptyList(), hasNext = false)
                    page == 1 -> DlsiteCalendarPage(
                        listOf(preview(next, 2)),
                        hasNext = true,
                        skippedCount = skippedCount,
                    )
                    reads.count { it == failedPage } == 1 -> throw SourceException("Not found", status = 404)
                    else -> retry.await()
                }
            },
            introduction = { error("Introductions must be loaded on demand") },
            onLoaded = {},
        )
        withCalendar(catalog) {
            click("下个月")
            val failure = "上旬第 2 页加载失败 · HTTP 404"
            val skipped = "已跳过 1 条格式异常的预告"
            assertNotNull(node(failure))
            assertNotNull(node(skipped))
            assertNotNull(node("预告 2"))
            val count = reads.size
            click("重试")
            assertEquals(listOf(failedPage), reads.drop(count))
            assertNotNull(node("预告 2"))
            retry.complete(DlsiteCalendarPage(listOf(preview(next, 3)), hasNext = false))
            advance(24)
            assertEquals(listOf(failedPage), reads.drop(count))
            assertNotNull(node("预告 2"))
            assertNotNull(node("预告 3"))
            assertNull(node(failure))
            assertNull(node("重试"))
            assertNotNull(node(skipped))
            skippedCount = 0
            click("刷新")
            assertNull(node(skipped))
        }
    }

    private fun node(label: String): SemanticsNode? = checkNotNull(root).semanticsOwner
        .getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
        .singleOrNull {
            it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true ||
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        }

    private fun ComposeTestFrames.click(label: String) {
        val target = checkNotNull(node(label)) { "Missing $label" }
        assertTrue(checkNotNull(target.config[SemanticsActions.OnClick].action)())
        advance(24)
    }

    private fun withCalendar(catalog: CalendarCatalog, checks: ComposeTestFrames.() -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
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
                frames.advance(24)
                frames.checks()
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
