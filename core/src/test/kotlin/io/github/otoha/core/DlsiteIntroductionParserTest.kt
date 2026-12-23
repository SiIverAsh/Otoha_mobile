package io.github.otoha.core

import io.github.otoha.core.IntroductionBlock.Heading
import io.github.otoha.core.IntroductionBlock.Image
import io.github.otoha.core.IntroductionBlock.Paragraph
import kotlin.test.assertEquals
import org.jsoup.Jsoup
import org.junit.Test

class DlsiteIntroductionParserTest {
    @Test fun preservesTheOrderOfHeadingsTextPicturesAndGalleryCaptions() {
        val blocks = parse(
            """
            <div id="work_visual"><img src="//img.dlsite.jp/cover.jpg"></div>
            <section class="c-productContent">
              <div class="headline"><h3 class="headline__title"><span>物語</span></h3></div>
              <div class="c-productContent__image">
                <div class="c-productContent__file"><picture>
                  <source srcset="//img.dlsite.jp/a.webp">
                  <img src="//img.dlsite.jp/parts/RJ123457/a.jpg" alt="森">
                </picture></div>
                <div class="c-productContent__text">森の<strong>奥</strong>へ。<br>
                月が昇る。<br><br>雨の音。</div>
              </div>
            </section>
            <section class="c-productContent">
              <ul class="c-productContent__imageList">
                <li><img src="https://img.dlsite.jp/b.jpg"><div class="c-productContent__text">朝</div></li>
                <li><img src="//img.dlsite.jp/c.jpg"><div class="c-productContent__text">夜</div></li>
              </ul>
            </section>
            <aside>関連作品</aside>
            """,
        )

        assertEquals(
            listOf(
                Heading("物語"),
                Image("https://img.dlsite.jp/a.webp", "森", "https://img.dlsite.jp/parts/RJ123457/a.jpg"),
                Paragraph("森の奥へ。\n月が昇る。\n\n雨の音。"),
                Image("https://img.dlsite.jp/b.jpg"),
                Paragraph("朝"),
                Image("https://img.dlsite.jp/c.jpg"),
                Paragraph("夜"),
            ),
            blocks,
        )
    }

    @Test fun prefersTrustedWebpCandidatesAndKeepsOnlyADistinctOriginal() {
        val blocks = parse(
            """
            <section class="c-productContent">
              <picture>
                <source type="image/avif" srcset="//img.dlsite.jp/a.avif">
                <source type="image/webp" srcset="//example.org/a.webp 1x, //img.dlsite.jp/a.webp?v=2 2x">
                <img data-src="//img.dlsite.jp/a.jpg" src="data:image/gif;base64,AAAA" alt=" 朝 ">
              </picture>
              <img srcset="//img.dlsite.jp/b.WEBP?x=1 480w" src="//img.dlsite.jp/b.png">
              <picture>
                <source data-srcset="//img.dlsite.jp/c.webp" type="image/webp">
                <img src="//img.dlsite.jp/c.webp">
              </picture>
              <picture><source srcset="//img.dlsite.jp/d.webp"><img alt="夜"></picture>
            </section>
            """,
        )

        assertEquals(
            listOf(
                Image("https://img.dlsite.jp/a.webp?v=2", "朝", "https://img.dlsite.jp/a.jpg"),
                Image("https://img.dlsite.jp/b.WEBP?x=1", fallbackUrl = "https://img.dlsite.jp/b.png"),
                Image("https://img.dlsite.jp/c.webp"),
                Image("https://img.dlsite.jp/d.webp", "夜"),
            ),
            blocks,
        )
    }

    @Test fun rejectsUnsafeSourcesAndFallbacksWithoutMixingAdjacentPictures() {
        val blocks = parse(
            """
            <section class="c-productContent">
              <picture>
                <source type="image/webp" srcset="//img.dlsite.jp/a.webp">
                <img src="//example.org/a.jpg">
              </picture>
              <picture>
                <source srcset="http://img.dlsite.jp/b.webp, //img.dlsite.jp.example.org/b.webp">
                <source srcset="//user@img.dlsite.jp/b.webp, //img.dlsite.jp:9443/b.webp">
                <source srcset="//img.dlsite.jp/b.png">
                <img src="//img.dlsite.jp/b.jpg">
              </picture>
            </section>
            """,
        )

        assertEquals(
            listOf<IntroductionBlock>(Image("https://img.dlsite.jp/a.webp"), Image("https://img.dlsite.jp/b.jpg")),
            blocks,
        )
    }

    @Test fun readsLegacyParagraphsIncludingInlineImagesWithoutChangingTheDocument() {
        val document = Jsoup.parse(
            """
            <meta property="og:url" content="https://www.dlsite.com/books/work/=/product_id/BJ01234567.html">
            <div class="work_parts_container" itemprop="description">
              <div class="work_parts type_text">
                <h3 class="work_parts_heading">作品紹介</h3>
                <div class="work_parts_area"><p>風 &amp; 波</p><p>海<br>山</p></div>
              </div>
              湖<img src="//img.dlsite.jp/lake.jpg">空
            </div>
            """,
        )
        val before = document.outerHtml()
        val expected = listOf(
            Heading("作品紹介"),
            Paragraph("風 & 波"),
            Paragraph("海\n山"),
            Paragraph("湖"),
            Image("https://img.dlsite.jp/lake.jpg"),
            Paragraph("空"),
        )

        assertEquals(expected, parseDlsiteIntroduction(document, "BJ01234567"))
        assertEquals(before, document.outerHtml())
    }

    @Test fun acceptsAProductSkuWithoutACanonicalLinkAndAnImageOnlySection() {
        val html = """
            <script type="application/ld+json">{"@type":"Product","sku":"VJ123456"}</script>
            <section class="c-productContent"><img src="//img.dlsite.jp/map.jpg"></section>
        """
        val blocks = parseDlsiteIntroduction(Jsoup.parse(html), "VJ123456")

        assertEquals(listOf<IntroductionBlock>(Image("https://img.dlsite.jp/map.jpg")), blocks)
    }

    @Test fun rejectsUnverifiedProductsAndConflictingEditions() {
        val content = """<section class="c-productContent"><div class="c-productContent__text">物語</div></section>"""
        val invalid = listOf(
            "",
            """<link rel="canonical" href="https://www.dlsite.com/maniax/">""",
            """<link rel="canonical" href="https://example.org/maniax/work/=/product_id/RJ123456.html">""",
            """<link rel="canonical" href="https://www.dlsite.com/maniax/work/=/product_id/RJ123457.html">""",
            """<script type="application/ld+json">{"@type":"Product","sku":"RJ123457"}</script>""",
            """<script type="application/ld+json">{</script>""",
            """<script type="application/ld+json">{"@type":"WebSite","sku":"RJ123456"}</script>""",
            CANONICAL + """<script type="application/ld+json">{"@type":"Product","sku":"RJ123457"}</script>""",
            CANONICAL +
                """<meta property="og:url" content="https://www.dlsite.com/home/work/=/product_id/RJ123457.html">""",
        )
        for (identity in invalid) {
            assertEquals(emptyList(), parseDlsiteIntroduction(Jsoup.parse(identity + content), "RJ123456"), identity)
        }
    }

    @Test fun readsLazyIllustrationsAndRejectsUntrustedSources() {
        val blocks = parse(
            """
            <section class="c-productContent">
                <img data-src="//img.dlsite.jp/map.jpg" src="data:image/gif;base64,AAAA" alt="地図">
                <img data-src="https://example.org/fake.jpg">
            </section>
            """,
        )

        assertEquals(listOf<IntroductionBlock>(Image("https://img.dlsite.jp/map.jpg", "地図")), blocks)
    }

    @Test fun ignoresExecutableMarkupAndImagesOutsideTheTrustedOrigin() {
        val blocks = parse(
            """
            <section class="c-productContent">
              <script>script()</script><style>body {}</style>
              <img src="http://img.dlsite.jp/a.jpg">
              <img src="//img.dlsite.jp.example.org/b.jpg">
              <img src="//example.org@img.dlsite.jp/c.jpg">
              <img src="//img.dlsite.jp:9443/d.jpg">
              <img src="data:image/svg+xml,svg">
              <div class="c-productContent__text"><a href="javascript:void(0)">原文</a></div>
            </section>
            """,
        )

        assertEquals(listOf<IntroductionBlock>(Paragraph("原文")), blocks)
    }

    @Test fun omitsTrackOnlySectionsAndPagesWithoutIntroductionContent() {
        val tracks = """
            <section class="c-productContent">
              <h3 class="headline__title">トラックリスト</h3>
              <ul class="c-productContent__trackList"><li>01 Opening</li></ul>
            </section>
        """
        assertEquals(emptyList(), parse(tracks))
        assertEquals(emptyList(), parse("<div id='work_review'>感想</div>"))
        val body = """<section class="c-productContent"><div class="c-productContent__text">雨</div></section>"""
        assertEquals(listOf<IntroductionBlock>(Paragraph("雨")), parse(tracks + body))
    }

    private fun parse(body: String): List<IntroductionBlock> =
        parseDlsiteIntroduction(Jsoup.parse(CANONICAL + body), "RJ123456")

    private companion object {
        const val CANONICAL =
            """<link rel="canonical" href="https://www.dlsite.com/home/work/=/product_id/RJ123456.html">"""
    }
}
