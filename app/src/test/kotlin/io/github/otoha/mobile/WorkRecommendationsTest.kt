package io.github.otoha.mobile

import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkRecommendationsTest {
    @Test
    fun interestsCombineCanonicalTagsAndDecayOlderClicks() {
        val originalTag = asmrOneTag(name = "掏耳", original = "耳かき")
        val archiveTag = FacetValue(
            SourceId.ASMR18, FacetKind.TAG, "ear", "耳かき", "https://asmr18.fans/genre/ear/",
        )
        val favorite = work("one").copy(facets = listOf(originalTag, originalTag))
        val duplicateFavorite = work("two", SourceId.ASMR18, "rj000001").copy(tags = listOf("掏耳"))
        val clock = 14 * 24 * 60 * 60 * 1_000L
        val signals = WorkRecommendations.interests(
            favorites = listOf(favorite.copy(workNumber = "RJ000001"), duplicateFavorite),
            recentTagClicks = listOf(
                TagClick(archiveTag, clickedAtMs = 0),
                TagClick(asmrOneTag(name = "ＡＳＭＲ"), clickedAtMs = clock),
                TagClick(archiveTag.copy(kind = FacetKind.ACTOR), clickedAtMs = clock),
            ),
            nowMs = clock,
        )

        assertEquals(archiveTag.name, WorkRecommendations.tagKey(originalTag))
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

        val ranked = WorkRecommendations.rank(
            interests = mapOf("耳かき" to 3.0, "ささやき" to 3.0),
            candidates = listOf(RecommendationCandidate(frequent), RecommendationCandidate(rare)),
            excludedWorks = emptyList(),
            referenceWorks = corpus,
        )

        assertEquals(listOf(rare, frequent), ranked)
    }

    @Test
    fun cosineNormalizesUnrelatedTagsAndCombinesArchiveMatches() {
        val diffuse = work("diffuse", tags = listOf("耳かき", "ささやき", "無関係"))
        val focused = work("focused", SourceId.ASMR18)
        val unrelated = work("other", tags = listOf("無関係"))

        val ranked = WorkRecommendations.rank(
            interests = mapOf("耳かき" to 3.0, "ささやき" to 3.0),
            candidates = listOf(
                RecommendationCandidate(diffuse),
                RecommendationCandidate(focused, archiveTags = setOf("耳かき")),
                RecommendationCandidate(unrelated),
                RecommendationCandidate(focused, archiveTags = setOf("耳かき", "ささやき")),
            ),
            excludedWorks = emptyList(),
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

        val ranked = WorkRecommendations.rank(
            interests = mapOf("耳かき" to 3.0),
            candidates = listOf(original, copy, unrelatedIdentity, sameInvalidNumber, heardCopy)
                .map { RecommendationCandidate(it) },
            excludedWorks = listOf(heard, savedWithoutNumber),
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

        val ranked = WorkRecommendations.rank(
            interests = mapOf("耳かき" to 3.0),
            candidates = listOf(unseenJapanese, candidateA, candidateAChinese).map { RecommendationCandidate(it) },
            excludedWorks = listOf(heardChinese),
        )

        assertEquals(listOf(candidateA), ranked)
    }

    @Test
    fun emptyOrUnmatchedProfilesReturnNoRecommendations() {
        val candidates = listOf(RecommendationCandidate(work("no-metadata")))

        assertTrue(WorkRecommendations.rank(emptyMap(), candidates, emptyList()).isEmpty())
        assertTrue(WorkRecommendations.rank(mapOf("耳かき" to 1.0), candidates, emptyList()).isEmpty())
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
