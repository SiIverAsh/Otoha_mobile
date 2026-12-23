package io.github.otoha.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeFilter.FilterResult

private val productHosts = setOf("www.dlsite.com", "dlsite.com")
private val productPath = Regex(
    """/[^/]+/(?:work|announce)/=/product_id/([RBV]J[0-9]+)(?:\.html)?/?""",
    RegexOption.IGNORE_CASE,
)
private val ignoredTags = setOf("script", "style", "noscript", "template", "iframe", "svg", "button")
private val headingTags = setOf("h2", "h3", "h4", "h5", "h6")

/** Reads the requested edition's introduction from the page DOM. */
internal fun parseDlsiteIntroduction(document: Document, workNumber: String): List<IntroductionBlock> {
    val edition = AsmrOneParser.canonicalWorkNumber(workNumber)
    if (edition.isEmpty() || !matchesProduct(document, edition)) return emptyList()

    val sections = document.select(".c-productContent, .work_parts_container").ifEmpty {
        document.select(".c-productContent__text, .work_parts_area")
    }
    return sections.flatMap { section ->
        val reader = IntroductionReader()
        section.filter(reader)
        reader.content()
    }
}

private fun matchesProduct(document: Document, edition: String): Boolean {
    val links = document.select("link[rel=canonical], meta[property=og:url]")
    for (link in links) {
        val attribute = if (link.normalName() == "link") "href" else "content"
        val url = link.absUrl(attribute).toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host !in productHosts || url.port != 443) return false
        val number = productPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
        if (!edition.equals(number, ignoreCase = true)) return false
    }
    // Artwork may point to the original edition. Compare the product's
    // own identifiers instead, and reject conflicting editions.
    var found = links.isNotEmpty()
    for (script in document.select("script[type=application/ld+json]")) {
        val record = try {
            Json.parseToJsonElement(script.data()) as? JsonObject
        } catch (_: SerializationException) {
            return false
        } ?: continue
        if ((record["@type"] as? JsonPrimitive)?.content != "Product") continue
        val sku = (record["sku"] as? JsonPrimitive)?.content ?: continue
        if (!edition.equals(sku, ignoreCase = true)) return false
        found = true
    }
    return found
}

private fun introductionImage(element: Element): IntroductionBlock.Image? {
    val source = element.attr("data-src").trim().ifBlank { element.attr("src").trim() }
    val absolute = if (source.startsWith("//")) "https:$source" else source
    val url = absolute.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.host != "img.dlsite.jp" || url.port != 443) return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return IntroductionBlock.Image(url.toString(), element.attr("alt").trim())
}

/** Reads inline images in order without modifying the track DOM. */
private class IntroductionReader : NodeFilter {
    private val blocks = mutableListOf<IntroductionBlock>()
    private val paragraph = StringBuilder()

    override fun head(node: Node, depth: Int): FilterResult {
        if (node is TextNode) paragraph.append(node.text())
        if (node !is Element) return FilterResult.CONTINUE
        val tag = node.normalName()
        if (tag in ignoredTags || node.hasClass("c-productContent__trackList")) return FilterResult.SKIP_ENTIRELY
        if (node.isBlock) flushParagraph()
        when {
            tag in headingTags || node.hasClass("work_parts_heading") -> {
                val title = node.text()
                if (title.isNotBlank()) blocks += IntroductionBlock.Heading(title)
                return FilterResult.SKIP_ENTIRELY
            }
            tag == "br" -> paragraph.append('\n')
            tag == "img" -> {
                val image = introductionImage(node) ?: return FilterResult.SKIP_ENTIRELY
                flushParagraph()
                blocks += image
            }
        }
        return FilterResult.CONTINUE
    }

    override fun tail(node: Node, depth: Int): FilterResult {
        if (node is Element && node.isBlock) flushParagraph()
        return FilterResult.CONTINUE
    }

    fun content(): List<IntroductionBlock> {
        flushParagraph()
        return if (blocks.all { it is IntroductionBlock.Heading }) emptyList() else blocks
    }

    private fun flushParagraph() {
        if (paragraph.isBlank()) {
            paragraph.clear()
            return
        }
        val text = paragraph.lineSequence().joinToString("\n") { it.trim() }.trim()
        blocks += IntroductionBlock.Paragraph(text)
        paragraph.clear()
    }
}
