package io.github.otoha.mobile

import io.github.otoha.core.AudioTrack
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.SourceId
import io.github.otoha.core.TranslationLanguage
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTranslationTest {
    private val target = TranslationLanguage.SIMPLIFIED_CHINESE
    private val work = WorkSummary(
        WorkRef(SourceId.ASMR_ONE, "123"), "雨の夜", circle = "雨の会", actors = listOf("さくら"),
    )
    private val track = AudioTrack(
        "track", "01. おやすみ.WAV", "https://media.test/音声", directory = listOf("本編", "WAV"),
    )

    @Test
    fun repeatedNamesKeepTheirOwnNumbersAndExtensionsWithoutSendingOtherMetadata() = runBlocking {
        val alternate = track.copy(id = "alt", title = "【02】おやすみ.mp3", directory = listOf("本編", "MP3"))
        val detail = WorkDetail(work, listOf(track, alternate, track.copy(id = "empty", title = "03.wav")))
        val translation = DetailTranslation(detail, target)
        val expected = mapOf("雨の夜" to "雨夜", "おやすみ" to "晚安", "本編" to "正篇")
        translation.load { texts, language ->
            assertEquals(target, language)
            assertEquals(expected.keys, texts.toSet())
            assertEquals(expected.size, texts.size)
            expected
        }
        assertEquals("01. 晚安.WAV", translation.displayNames[track.title])
        assertEquals("【02】晚安.mp3", translation.displayNames[alternate.title])
        assertEquals("正篇", translation.displayNames["本編"])
        assertEquals("雨夜", translation.displayNames[work.title])
        assertFalse("03.wav" in translation.displayNames)
    }

    @Test
    fun virtualChaptersSendOnlyVisibleHeadingsAndFoldEmbeddedLineBreaks() = runBlocking {
        val summary = work.copy(ref = WorkRef(SourceId.ASMR18, "allages/rj123456"))
        val chapter = track.copy(
            title = "はじめの\r\n挨拶", directory = listOf("非表示"), clipStartMs = 0,
            sourceTrackId = "file1", sourceTrackTitle = "音楽あり",
        )
        val single = DetailTranslation(WorkDetail(summary, listOf(chapter)), target)
        single.load { texts, _ ->
            assertEquals(setOf("雨の夜", "はじめの 挨拶"), texts.toSet())
            mapOf("雨の夜" to "雨夜", "はじめの 挨拶" to "开场问候")
        }
        assertEquals("开场问候", single.displayNames[chapter.title])

        val other = chapter.copy(id = "other", directory = listOf("file2"), sourceTrackTitle = "音楽なし")
        val multiple = DetailTranslation(WorkDetail(summary, listOf(chapter, other)), target)
        multiple.load { texts, _ ->
            assertEquals(setOf("雨の夜", "はじめの 挨拶", "音楽あり", "音楽なし"), texts.toSet())
            texts.associateWith { it }
        }
    }

    @Test
    fun noJapaneseNamesAvoidsNetworkRequests() = runBlocking {
        val translation = DetailTranslation(WorkDetail(work.copy(title = "BGM"), emptyList()), target)
        translation.load { _, _ -> error("Nothing to translate") }
        assertFalse(translation.hasResult)
    }

    @Test
    fun chineseEditionsKeepChineseNamesButTranslateJapaneseTrackNames() = runBlocking {
        val summary = work.copy(
            title = "雨夜・中文标题",
            languageEditions = listOf(
                LanguageEdition(WorkRef(SourceId.ASMR_ONE, "456"), "JPN", "日本語"),
                LanguageEdition(work.ref, "CHI_HANS", "简体中文"),
            ),
        )
        val tracks = listOf(track, track.copy(id = "second", title = "第二首.wav"))
        val translation = DetailTranslation(WorkDetail(summary, tracks), target)
        translation.load { texts, _ ->
            assertEquals(listOf("おやすみ"), texts)
            mapOf("おやすみ" to "晚安")
        }
        assertEquals(mapOf(track.title to "01. 晚安.WAV"), translation.displayNames)
    }

    @Test
    fun failedRequestsKeepOriginalsAndAllowAnExplicitRetry() {
        val translation = DetailTranslation(WorkDetail(work, emptyList()), target)
        assertThrows(IOException::class.java) {
            runBlocking { translation.load { _, _ -> throw IOException("offline") } }
        }
        assertFalse(translation.hasResult)
        assertTrue(translation.displayNames.isEmpty())
        runBlocking { translation.load { _, _ -> mapOf(work.title to "雨夜") } }
        assertEquals("雨夜", translation.displayNames[work.title])
    }
}
