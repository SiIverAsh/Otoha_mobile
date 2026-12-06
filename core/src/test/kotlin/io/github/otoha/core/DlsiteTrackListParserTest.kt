package io.github.otoha.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DlsiteTrackListParserTest {
    @Test fun readsBracketedTrackTitlesWithEffectTimingAnnotations() {
        val html = """
            <div class="c-productContent__text">
            【トラック1】第一話(SEあり/5:10)<br>
            第一話の紹介文です。<br>
            【トラック2】第二話(SEあり/19:55)<br>
            【トラック3】第三話(SEあり/21:02)<br>
            【トラック4】第四話(SEあり/14:47)<br>
            【トラック5】第五話(SEあり/15:35)<br>
            【トラック6】第六話(SEあり/10:30)<br>
            【トラック7】エピローグ(SEなし/4:47)
            </div>
        """.trimIndent()

        assertEquals(
            listOf(
                DlsiteTrack("第一話", 310_000L),
                DlsiteTrack("第二話", 1_195_000L),
                DlsiteTrack("第三話", 1_262_000L),
                DlsiteTrack("第四話", 887_000L),
                DlsiteTrack("第五話", 935_000L),
                DlsiteTrack("第六話", 630_000L),
                DlsiteTrack("エピローグ", 287_000L),
            ),
            DlsiteTrackListParser.parse(html),
        )
    }

    @Test fun prefersTheStructuredTableAndSkipsItsTrailingTotal() {
        val html = table("冒頭 &amp; ご案内" to "５：０４", "本編" to "1:02:03", "総収録時間：" to "1:07:07") +
            description("1. 初め 1:04", "2. 続き 2:06")

        assertEquals(
            listOf(DlsiteTrack("冒頭 & ご案内", 304_000L), DlsiteTrack("本編", 3_723_000L)),
            DlsiteTrackListParser.parse(html),
        )
    }

    @Test fun readsZeroBasedFullWidthAndMixedTrackHeadings() {
        val html = description(
            "★track00 はじめに 0:08",
            "Track 1 ご案内・・ (1:02)",
            "トラック２　<b>出発</b>（０３：０５）",
            "３エンディング(5:06)",
        )
        assertEquals(
            listOf(
                DlsiteTrack("はじめに", 8_000L),
                DlsiteTrack("ご案内", 62_000L),
                DlsiteTrack("出発", 185_000L),
                DlsiteTrack("エンディング", 306_000L),
            ),
            DlsiteTrackListParser.parse(html),
        )
    }

    @Test fun readsWholeSecondTimesInJapaneseMinutesAndSeconds() {
        val html = description(
            "【トラック1】冒頭…２分９秒",
            "【トラック2】本編（6分47秒）",
            "【トラック3】エンディング 1時間11分 58秒",
        )
        assertEquals(
            listOf(
                DlsiteTrack("冒頭", 129_000L),
                DlsiteTrack("本編", 407_000L),
                DlsiteTrack("エンディング", 4_318_000L),
            ),
            DlsiteTrackListParser.parse(html),
        )
    }

    @Test fun readsParenthesizedTimesInStructuredTables() {
        val html = table(
            "Intro" to " ( 1:04 ) ",
            "Middle" to "（２分８秒）",
            "Main (2:08)" to "",
            "本編合計:5分20秒(特典音声は含んでおりません)" to "",
        ) + description("●収録後キャストトーク(08:30)")
        val page = DlsiteTrackListParser.parseWorkPage(html, "RJ01723613")
        assertEquals(
            listOf(
                DlsiteTrack("Intro", 64_000L),
                DlsiteTrack("Middle", 128_000L),
                DlsiteTrack("Main", 128_000L),
            ),
            page.tracks,
        )
        assertEquals(2, page.candidateTrackLists.size)
        assertEquals(4, page.candidateTrackLists.last().entries.size)
    }

    @Test fun readsSquareBracketsOrnamentsAbbreviatedPrefixesAndBlockParagraphs() {
        val squareHtml = description("01 えっち [41:33]", "02 添い寝 【11:16】")
        assertEquals(
            listOf(DlsiteTrack("えっち", 2_493_000L), DlsiteTrack("添い寝", 676_000L)),
            DlsiteTrackListParser.parse(squareHtml),
        )

        val ornamentedHtml = """
            <div class="c-productContent__text">
                <p>♦tr01_狂ったお願い♦ 07：48</p>
                <p>♦tr02_『偶然』♦　02：19</p>
                <p>♦tr03_♦理性崩壊、♦ 16：19</p>
            </div>
        """.trimIndent()
        assertEquals(
            listOf(
                DlsiteTrack("狂ったお願い", 468_000L),
                DlsiteTrack("『偶然』", 139_000L),
                DlsiteTrack("理性崩壊、", 979_000L),
            ),
            DlsiteTrackListParser.parse(ornamentedHtml),
        )

        val circledHtml = description("① はじめに (1:04)", "② 本編 (BGMあり/12:30)", "③ 余韻 [3:05]")
        assertEquals(
            listOf(
                DlsiteTrack("はじめに", 64_000L),
                DlsiteTrack("本編", 750_000L),
                DlsiteTrack("余韻", 185_000L),
            ),
            DlsiteTrackListParser.parse(circledHtml),
        )
    }

    @Test fun stitchesConsecutiveBlocksAndDeduplicatesSummaryAndCommentaryLists() {
        val splitAcrossBlocks = description(
            "◤1話◢　(06:50)",
            "✨休日のお昼前",
            "◤2話◢　(29:10)",
        ) + description(
            "◤3話◢　(12:45)",
            "◤4話◢　(22:40)",
            "◤EX◢(特典)",
        )
        assertEquals(
            listOf(
                DlsiteTrack("1話", 410_000L),
                DlsiteTrack("2話", 1_750_000L),
                DlsiteTrack("3話", 765_000L),
                DlsiteTrack("4話", 1_360_000L),
            ),
            DlsiteTrackListParser.parse(splitAcrossBlocks),
        )

        val summaryAndDetail = description(
            "01.朝のご挨拶(10:25)",
            "02.一緒にお出かけ(17:09)",
            "総再生時間 27:34",
        ) + description(
            "01.朝のご挨拶(10:25)",
            "3人で楽しくおしゃべりする導入パート。",
            "02.一緒にお出かけ(17:10)",
            "100DL特典あり",
            "1.本作品を購入",
            "2.レビューを投稿",
        )
        assertEquals(
            listOf(
                DlsiteTrack("朝のご挨拶", 625_000L),
                DlsiteTrack("一緒にお出かけ", 1_029_000L),
            ),
            DlsiteTrackListParser.parse(summaryAndDetail),
        )
    }

    @Test fun buildsCandidatesForLeadingTimesSpecialTracksAndDualEffectTimings() {
        val withSpecials = description(
            "■プロローグ(5:00)初めての再会",
            "■Track1(6:00)日常",
            "■Track2(26:00)ビジネスホテル",
            "■エピローグ(2:00)チェックアウト",
            "■EX_Track(11:00)怒ってないよ",
        ) + description(
            "●恋津田蓮也様 収録後キャストトーク(5:58)",
            "・作品の感想",
        )
        val page = DlsiteTrackListParser.parseWorkPage(withSpecials, "RJ01514637")
        assertEquals(
            listOf(DlsiteTrack("日常", 360_000L), DlsiteTrack("ビジネスホテル", 1_560_000L)),
            page.tracks,
        )
        val candidateSizes = page.candidateTrackLists.map { it.entries.size }.toSet()
        assertEquals(setOf(2, 3, 4, 5, 6), candidateSizes)
        val fullEdition = page.candidateTrackLists.first { it.entries.size == 6 }.entries
        assertEquals(
            listOf(
                DlsiteTrack("プロローグ 初めての再会", 300_000L),
                DlsiteTrack("日常", 360_000L),
                DlsiteTrack("ビジネスホテル", 1_560_000L),
                DlsiteTrack("エピローグ チェックアウト", 120_000L),
                DlsiteTrack("EX_Track 怒ってないよ", 660_000L),
                DlsiteTrack("恋津田蓮也様 収録後キャストトーク", 358_000L),
            ),
            fullEdition,
        )

        val dualEffectHtml = description(
            "Track 1 Intro (1:04)",
            "Track 2 Main (SEあり/2:08) / (SEなし/2:30)",
        )
        assertTrue(DlsiteTrackListParser.parse(dualEffectHtml).isEmpty())
        val dualPage = DlsiteTrackListParser.parseWorkPage(dualEffectHtml, "RJ01175528")
        assertEquals(
            listOf(
                CandidateTrackList(
                    listOf(DlsiteTrack("Intro", 64_000L), DlsiteTrack("Main", 128_000L)),
                    TrackVariantHint.WITH_EFFECTS,
                ),
                CandidateTrackList(
                    listOf(DlsiteTrack("Intro", 64_000L), DlsiteTrack("Main", 150_000L)),
                    TrackVariantHint.WITHOUT_EFFECTS,
                ),
            ),
            dualPage.candidateTrackLists,
        )
    }

    @Test fun rejectsCalendarDeadlinesAsTrackDurations() {
        val campaignSchedule = description(
            "1. 応募締切 2026年2月11日 23:59",
            "2. 結果発表 2026/05/06 18:00",
        )
        assertTrue(DlsiteTrackListParser.parse(campaignSchedule).isEmpty())
        assertTrue(DlsiteTrackListParser.parseWorkPage(campaignSchedule, "RJ01175528").candidateTrackLists.isEmpty())
    }

    @Test fun decomposesConcatenatedMultiVersionTableLikeRj01030526AndKeepsTranslationHubTracks() {
        val baseRows = listOf(
            "『いらっしゃいませ!』(プロローグ)" to "02:55",
            "『疲れた身体には温泉が一番です!』(脱衣)" to "08:57",
            "『耳かきしますね!』(左)" to "14:51",
            "『耳かきしますね!』(右)" to "13:46",
            "『またのご利用を……』(エンディング)" to "05:08",
        )
        val seRows = listOf(
            "『いらっしゃいませ!』(プロローグ)(SEver)" to "02:55",
            "『疲れた身体には温泉が一番です!』(脱衣)(SEver)" to "08:57",
            "『耳かきしますね!』(右)(SEver)" to "14:51",
            "『耳かきしますね!』(左)(SEver)" to "13:46",
            "『またのご利用を……』(エンディング)(SEver)" to "05:08",
        )
        val html = """
            <link rel="canonical" href="https://www.dlsite.com/maniax/work/=/product_id/RJ01067394.html">
            <table id="work_outline"><tr><th>販売日</th><td>2023年3月19日</td></tr></table>
        """.trimIndent() + table(*(baseRows + seRows).toTypedArray())

        val childPage = DlsiteTrackListParser.parseWorkPage(html, "RJ01072671")
        assertEquals("", childPage.releaseDate)
        assertEquals(10, childPage.tracks.size)
        val noSeSlice = childPage.candidateTrackLists.first {
            it.entries.size == 5 && it.variantHint == TrackVariantHint.WITHOUT_EFFECTS
        }
        val seSlice = childPage.candidateTrackLists.first {
            it.entries.size == 5 && it.variantHint == TrackVariantHint.WITH_EFFECTS
        }
        assertEquals(baseRows.map { it.first }, noSeSlice.entries.map { it.title })
        assertEquals(seRows.map { it.first }, seSlice.entries.map { it.title })
    }

    @Test fun readsCueAnnotationsTwoLineEntriesSubTracksBonusSplitsAndUnclosedColonTimes() {
        val cueAndSpHtml = description(
            "Track00_タイトルコール(08:19)",
            "Track01_耳舐め(23:54)→フィニッシュ1回目[13:23] 2回目[20:56]",
            "Track02_手コキ【18:05】(♡5:52, 16:06)",
            "TrackSP_思い出(07:35)",
        )
        val cuePage = DlsiteTrackListParser.parseWorkPage(cueAndSpHtml, "RJ01772586")
        assertEquals(3, cuePage.tracks.size)
        assertEquals(
            listOf(499_000L, 1_434_000L, 1_085_000L, 455_000L),
            cuePage.candidateTrackLists.first { it.entries.size == 4 }.entries.map { it.durationMs },
        )

        val twoLineHtml = description(
            "トラック1:出会い",
            "(再生時間 5:25)",
            "トラック2:味見",
            "(再生時間 8:27、射精時間 7:07)",
            "ボーナストラック:お手伝い",
            "(再生時間 9:51)",
        )
        val twoLinePage = DlsiteTrackListParser.parseWorkPage(twoLineHtml, "RJ01750198")
        assertEquals(
            listOf(DlsiteTrack("出会い", 325_000L), DlsiteTrack("味見", 507_000L)),
            twoLinePage.tracks,
        )
        assertEquals(
            3,
            twoLinePage.candidateTrackLists.last().entries.size,
        )

        val subtitleTwoLineHtml = description(
            "◆1.プロローグ～前乗りホテルで～",
            "お小言、優しいブラッシング～(09:38)",
            "◆2.本編～ホテルで～",
            "膝枕、耳かき～(24:22)",
        )
        assertEquals(
            listOf(
                DlsiteTrack("プロローグ～前乗りホテルで～", 578_000L),
                DlsiteTrack("本編～ホテルで～", 1_462_000L),
            ),
            DlsiteTrackListParser.parse(subtitleTwoLineHtml),
        )

        val subTracksHtml = description(
            "プロローグ.東京リテラシー(03:32)",
            "■01_お耳掃除(22:22)",
            "■01H_マッサージ(20:20)",
            "■02_ヘッド(18:03)",
        )
        val subPage = DlsiteTrackListParser.parseWorkPage(subTracksHtml, "RJ01768652")
        assertEquals(3, subPage.tracks.size)
        assertEquals(4, subPage.candidateTrackLists.last().entries.size)

        val epAndUnclosedHtml = description(
            "トラック01:放課後(オープニング)(07:10",
            "トラック02:顧問(19:27",
            "✅28日間限定早期特典トラック",
            "トラック03:特典(05:52",
        )
        assertTrue(DlsiteTrackListParser.parse(epAndUnclosedHtml).isEmpty())
        val unclosedPage = DlsiteTrackListParser.parseWorkPage(epAndUnclosedHtml, "RJ01753809")
        assertEquals(setOf(2, 3), unclosedPage.candidateTrackLists.map { it.entries.size }.toSet())
    }

    @Test fun rejectsMissingAndAmbiguousTrackDurationsOrLists() {
        val validTable = table("Intro" to "1:04", "Main" to "2:08")
        val htmlByCase = mapOf(
            "competing tables" to (validTable + validTable),
            "competing descriptions" to (
                description("1. Intro 1:04", "2. Main 2:08") + description("1. Opening 1:04", "2. Ending 2:08")
            ),
            "missing track" to description("1. Intro 1:04", "3. Main 2:08"),
            "zero duration" to table("Intro" to "1:04", "Main" to "0:00"),
            "invalid duration" to table("Intro" to "1:04", "Main" to "1:70:00"),
            "missing duration" to description("1. Intro 1:04", "2. Main", "3. Closing 2:08"),
            "approximate duration" to description("1. Intro 1:04", "2. Main およそ2:08"),
            "English approximate duration" to description("Track 1 Intro 1:04", "Track 2 Main approx. 2:08"),
            "duration range" to description("1. Intro 1:04", "2. Main 2:08～2:10"),
            "approximate Japanese duration" to description("1. Intro 1分4秒", "2. Main 約2分8秒"),
            "mixed duration range" to description("1. Intro 1分4秒", "2. Main 2分8秒 to 2:10"),
            "invalid Japanese duration" to description("1. Intro 1分4秒", "2. Main 2分68秒"),
            "missing closing parenthesis" to description("1. Intro 1分4秒", "2. Main (2分8秒"),
            "different tracks for each effect" to description(
                "Track 1 Intro (1:04)", "Track 2 Main (SEあり/2:08) / (SEなし/2:10)",
            ),
        )
        for ((scenario, html) in htmlByCase) {
            assertTrue(scenario, DlsiteTrackListParser.parse(html).isEmpty())
        }
    }

    private fun description(vararg lines: String): String =
        lines.joinToString("<br>", prefix = """<div class="c-productContent__text">""", postfix = "</div>")

    private fun table(vararg rows: Pair<String, String>): String = rows.joinToString(
        separator = "",
        prefix = """<ul class="c-productContent__trackList">""",
        postfix = "</ul>",
    ) { (title, duration) ->
        """
        <li class="c-productContent__trackListItem">
          <div class="c-productContent__trackItemTitle">$title</div>
          <div class="c-productContent__trackItemTime">$duration</div>
        </li>
        """.trimIndent()
    }
}
