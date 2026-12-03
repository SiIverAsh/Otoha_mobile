package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TagClickPersistenceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val tag = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "1", "耳かき")
    private var nowMs = 1_800_000_000_000L

    @Test fun `a source tag is counted once per 24 hours and survives reopening`() {
        val startedAt = nowMs
        val dayMs = 24 * 60 * 60 * 1_000L
        val first = openStore()
        first.recordTagClick(tag)

        val reopened = openStore()
        nowMs += dayMs - 1
        reopened.recordTagClick(tag.copy(name = "更新后的名称"))
        val otherSource = tag.copy(source = SourceId.ASMR18)
        reopened.recordTagClick(otherSource)
        assertEquals(
            listOf(TagClick(otherSource, nowMs), TagClick(tag, startedAt)),
            openStore().data.value.recentTagClicks,
        )

        nowMs += 1
        reopened.recordTagClick(tag)
        assertEquals(
            listOf(TagClick(tag, nowMs), TagClick(otherSource, nowMs - 1), TagClick(tag, startedAt)),
            openStore().data.value.recentTagClicks,
        )
    }

    @Test fun `incognito and non tag clicks do not create recommendation history`() {
        val store = openStore()
        store.recordTagClick(tag.copy(kind = FacetKind.ACTOR))
        store.setIncognito(true)
        store.recordTagClick(tag)
        store.setIncognito(false)
        assertFalse(File(temporary.root, "personal-data.json").exists())
        assertTrue(openStore().data.value.recentTagClicks.isEmpty())

        store.recordTagClick(tag)
        assertEquals(listOf(TagClick(tag, nowMs)), openStore().data.value.recentTagClicks)
    }

    @Test fun `older personal data opens without clicks and clearing history retains favorites`() {
        File(temporary.root, "personal-data.json").writeText(
            """{"version":1,"favorites":[{"ref":{"source":"ASMR_ONE","id":"123"},"title":"Album"}]}""",
        )
        val store = openStore()
        assertTrue(store.data.value.recentTagClicks.isEmpty())
        store.recordTagClick(tag)
        store.clearHistory()

        val cleared = openStore().data.value
        assertTrue(cleared.recentTagClicks.isEmpty())
        assertEquals(listOf(WorkSummary(WorkRef(SourceId.ASMR_ONE, "123"), "Album")), cleared.favorites)
    }

    @Test fun `adding a click to a full history discards the oldest event`() {
        val previous = (1..100).map { offset ->
            TagClick(tag.copy(id = "old-$offset"), nowMs - offset)
        }
        File(temporary.root, "personal-data.json").writeText(
            appJson.encodeToString(PersonalData(recentTagClicks = previous)),
        )

        openStore().recordTagClick(tag)

        assertEquals(
            listOf(TagClick(tag, nowMs)) + previous.dropLast(1),
            openStore().data.value.recentTagClicks,
        )
    }

    private fun openStore(): AppStore {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = temporary.root
        }
        return AppStore(context, currentTimeMillis = { nowMs })
    }
}
