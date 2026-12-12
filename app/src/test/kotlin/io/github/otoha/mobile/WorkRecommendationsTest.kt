package io.github.otoha.mobile

import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkRecommendationsTest {
    private val recommendations = WorkRecommendations()

    @Test
    fun localizedTagUsesTheJapaneseLabelForMatchingButKeepsTheSourceQuery() {
        val tag = AsmrOneParser.options(
            FacetKind.TAG,
            """[{"id":496,"name":"环绕音","i18n":{"zh-cn":{"name":"双声道立体声/人头麦"},
                "ja-jp":{"name":"バイノーラル/ダミヘ"}}}]""",
        ).single()
        val favorite = work("saved").copy(facets = listOf(tag))
        val archive = work("archive", SourceId.ASMR18, tags = listOf("バイノーラル/ダミヘ"))

        assertEquals("环绕音", tag.queryValue)
        assertEquals("双声道立体声/人头麦", tag.name)
        assertEquals(recommendations.tagKeys(archive), recommendations.tagKeys(favorite))
    }

    @Test
    fun legacyNamesUseOnlyUnambiguousTranslationsWithinTheSameSource() {
        val current = asmrOneTag("双声道立体声/人头麦", "环绕音").copy(japaneseTagName = "バイノーラル/ダミヘ")
        val ambiguous = listOf("川", "海").map { name ->
            asmrOneTag("水声", name).copy(id = name, japaneseTagName = name)
        }
        val ranking = WorkRecommendations(knownTags = ambiguous + current)
        val saved = work("saved", tags = listOf("环绕音", "双声道立体声/人头麦", "水声"))
        val otherSource = work("other", SourceId.ASMR18, tags = listOf("环绕音"))

        assertEquals(setOf("バイノーラル/ダミヘ", "水声"), ranking.tagKeys(saved))
        assertEquals(setOf("环绕音"), ranking.tagKeys(otherSource))
    }

    @Test
    fun missingDirectoryKeepsTheSavedTagIdUsableForNewCards() {
        val old = asmrOneTag("环绕音").copy(id = "496")
        val current = old.copy(japaneseTagName = "バイノーラル/ダミヘ")
        val ranking = WorkRecommendations(knownTags = listOf(old))
        val interests = ranking.interests(emptyList(), listOf(TagClick(old, 0L)), nowMs = 0L)
        val result = work("card").copy(facets = listOf(current))

        assertEquals(listOf(result), ranking.rank(interests, listOf(RecommendationCandidate(result))))
    }

    @Test
    fun anArchiveWithOnlyTheEditionNumberStillBelongsToItsOriginal() {
        val edition = work("edition", workNumber = "RJ222222", tags = listOf("雨"))
            .copy(originalWorkNumber = "RJ111111")
        val archive = work("archive", SourceId.ASMR18, "RJ222222", listOf("雨"))
        val candidates = listOf(RecommendationCandidate(edition), RecommendationCandidate(archive))
        val interests = mapOf("雨" to 3.0)

        assertEquals(listOf(edition), recommendations.rank(interests, candidates))
        val saved = WorkRecommendations(excludedWorks = listOf(edition))
        assertTrue(saved.rank(interests, listOf(RecommendationCandidate(archive))).isEmpty())
    }

    @Test
    fun savedRefWithoutANumberExcludesItsNewlyLinkedCopies() {
        val saved = work("saved", tags = listOf("雨"))
        val linked = saved.copy(workNumber = "RJ123456")
        val copy = work("archive", SourceId.ASMR18, "RJ123456", listOf("雨"))
        val ranking = WorkRecommendations(excludedWorks = listOf(saved))
        val candidates = listOf(RecommendationCandidate(copy), RecommendationCandidate(linked))

        assertTrue(ranking.rank(mapOf("雨" to 1.0), candidates).isEmpty())
    }

    @Test
    fun oneArchiveHitDoesNotBeatTwoConfirmedMatchesOnADetailedCard() {
        val sparse = work("only-archive", SourceId.ASMR18)
        val detailed = work("detailed", tags = listOf("耳かき", "ささやき", "音楽", "雨", "海"))
        val ranked = recommendations.rank(
            interests = mapOf("耳かき" to 3.0, "ささやき" to 3.0),
            candidates = listOf(
                RecommendationCandidate(sparse, setOf("耳かき")),
                RecommendationCandidate(detailed),
            ),
        )

        assertEquals(listOf(detailed, sparse), ranked)
    }

    @Test
    fun addingASparseCopyCannotBoostTheOriginalOrChangeItsSource() {
        val broad = work("broad", workNumber = "RJ123456", tags = listOf("雨", "音楽", "夜", "海"))
        val sparse = work("archive", SourceId.ASMR18, "RJ123456")
        val focused = work("focused", tags = listOf("雨", "海"))
        val candidates = listOf(RecommendationCandidate(broad), RecommendationCandidate(focused))
        val interests = mapOf("雨" to 3.0)

        assertEquals(listOf(focused, broad), recommendations.rank(interests, candidates))
        val withCopy = candidates + RecommendationCandidate(sparse, setOf("雨"))
        assertEquals(listOf(focused, broad), recommendations.rank(interests, withCopy))
    }

    @Test
    fun targetedSearchResultsCannotMakeARareInterestLookCommon() {
        val common = work("common", tags = listOf("asmr"))
        val rare = work("rare", tags = listOf("雨"))
        val reference = (1..4).map { work("local-$it", tags = listOf("asmr")) }
        val extraHits = (1..10).map { work("remote-$it", tags = listOf("雨")) }
        val ranked = WorkRecommendations(referenceWorks = reference).rank(
            interests = mapOf("asmr" to 3.0, "雨" to 3.0),
            candidates = (listOf(common, rare) + extraHits).map { RecommendationCandidate(it) },
        )

        assertEquals(rare, ranked.first())
    }

    @Test
    fun interestsCombineCanonicalTagsAndDecayOlderClicks() {
        val originalTag = asmrOneTag(name = "掏耳", original = "耳かき")
        val archiveTag = FacetValue(
            SourceId.ASMR18, FacetKind.TAG, "ear", "耳かき", "https://asmr18.fans/genre/ear/",
        )
        val favorite = work("one").copy(facets = listOf(originalTag, originalTag))
        val duplicateFavorite = work("two", SourceId.ASMR18, "rj000001").copy(tags = listOf("掏耳"))
        val clock = 14 * 24 * 60 * 60 * 1_000L
        val signals = recommendations.interests(
            favorites = listOf(favorite.copy(workNumber = "RJ000001"), duplicateFavorite),
            recentTagClicks = listOf(
                TagClick(archiveTag, clickedAtMs = 0),
                TagClick(asmrOneTag(name = "ＡＳＭＲ"), clickedAtMs = clock),
                TagClick(archiveTag.copy(kind = FacetKind.ACTOR), clickedAtMs = clock),
            ),
            nowMs = clock,
        )

        assertEquals(archiveTag.name, recommendations.tagKey(originalTag))
        assertEquals(mapOf("耳かき" to 3.5, "asmr" to 1.0), signals)
    }

    @Test
    fun corpusFrequencyPromotesTheRarerOfTwoEquallyLikedTags() {
        val frequent = work("frequent", tags = listOf("耳かき"))
        val rare = work("rare", tags = listOf("耳语"))
        val corpus = listOf(
            work("history-1", tags = listOf("耳かき")),
            work("history-2", tags = listOf("耳かき")),
        )

        val ranked = WorkRecommendations(referenceWorks = corpus).rank(
            interests = mapOf("耳かき" to 3.0, "ささやき" to 3.0),
            candidates = listOf(RecommendationCandidate(frequent), RecommendationCandidate(rare)),
        )

        assertEquals(listOf(rare, frequent), ranked)
    }

    @Test
    fun cosineNormalizesUnrelatedTagsAndCombinesArchiveMatches() {
        val diffuse = work("diffuse", tags = listOf("耳かき", "ささやき", "無関係"))
        val focused = work("focused", SourceId.ASMR18)
        val unrelated = work("other", tags = listOf("無関係"))

        val ranked = recommendations.rank(
            interests = mapOf("耳かき" to 3.0, "ささやき" to 3.0),
            candidates = listOf(
                RecommendationCandidate(diffuse),
                RecommendationCandidate(focused, archiveTags = setOf("耳かき")),
                RecommendationCandidate(unrelated),
                RecommendationCandidate(focused, archiveTags = setOf("耳かき", "ささやき")),
            ),
        )

        assertEquals(listOf(focused, diffuse), ranked)
    }

    @Test
    fun deduplicatesWorkNumbersAcrossSourcesAndKeepsTiesInInputOrder() {
        val original = work("origin", SourceId.ASMR18, "rj000001", listOf("掏耳"))
        val copy = work("copy", SourceId.ASMR_ONE, "RJ000001", listOf("耳かき"))
        val unrelatedIdentity = work("other", SourceId.ASMR_ONE, "guess", listOf("耳かき"))
        val sameInvalidNumber = work("other", SourceId.ASMR18, "guess", listOf("耳かき"))
        val heard = work("heard", SourceId.ASMR_ONE, "RJ000002", listOf("耳かき"))
        val heardCopy = work("heard-copy", SourceId.ASMR18, "rj000002", listOf("耳かき"))
        val savedWithoutNumber = unrelatedIdentity.copy(workNumber = "")

        val ranked = WorkRecommendations(excludedWorks = listOf(heard, savedWithoutNumber)).rank(
            interests = mapOf("耳かき" to 3.0),
            candidates = listOf(original, copy, unrelatedIdentity, sameInvalidNumber, heardCopy)
                .map { RecommendationCandidate(it) },
        )

        assertEquals(listOf(original, sameInvalidNumber), ranked)
    }

    @Test
    fun deduplicatesLanguageEditionsSharingTheSameOriginalWorkNumber() {
        val heardChinese = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "1683351"),
            title = "简中版",
            workNumber = "RJ01683351",
            tags = listOf("耳かき"),
            originalWorkNumber = "RJ01671143",
        )
        val unseenJapanese = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "1671143"),
            title = "原版",
            workNumber = "RJ01671143",
            tags = listOf("耳かき"),
            originalWorkNumber = "RJ01671143",
        )
        val candidateA = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "305407"),
            title = "作品A 原版",
            workNumber = "RJ305407",
            tags = listOf("耳かき"),
            originalWorkNumber = "RJ305407",
        )
        val candidateAChinese = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "403014"),
            title = "作品A 简中",
            workNumber = "RJ403014",
            tags = listOf("耳かき"),
            originalWorkNumber = "RJ305407",
        )

        val ranked = WorkRecommendations(excludedWorks = listOf(heardChinese)).rank(
            interests = mapOf("耳かき" to 3.0),
            candidates = listOf(unseenJapanese, candidateA, candidateAChinese).map { RecommendationCandidate(it) },
        )

        assertEquals(listOf(candidateA), ranked)
    }

    @Test
    fun emptyOrUnmatchedProfilesReturnNoRecommendations() {
        val candidates = listOf(RecommendationCandidate(work("no-metadata")))

        assertTrue(recommendations.rank(emptyMap(), candidates).isEmpty())
        assertTrue(recommendations.rank(mapOf("耳かき" to 1.0), candidates).isEmpty())
    }

    private fun asmrOneTag(name: String, original: String = name): FacetValue =
        FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, name, name, original)

    private fun work(
        id: String,
        source: SourceId = SourceId.ASMR_ONE,
        workNumber: String = "",
        tags: List<String> = emptyList(),
    ): WorkSummary = WorkSummary(WorkRef(source, id), title = id, workNumber = workNumber, tags = tags)
}
