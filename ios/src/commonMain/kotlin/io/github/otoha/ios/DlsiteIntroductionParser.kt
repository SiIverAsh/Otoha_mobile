package io.github.otoha.ios

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.select.NodeFilter
import com.fleeksoft.ksoup.select.NodeFilter.FilterResult

internal sealed interface IntroductionBlock {
    /** Section title as published by the creator. */
    data class Heading(val text: String) : IntroductionBlock

    /** Plain text with the original line breaks. */
    data class Paragraph(val text: String) : IntroductionBlock

    /** Inline illustration with the original img URL as a fallback for WebP. */
    data class Image(val url: String, val alt: String = "", val fallbackUrl: String? = null) : IntroductionBlock
}
private val productPath = Regex(
    """/[^/]+/(?:work|announce)/=/product_id/([RBV]J[0-9]+)(?:\.html)?/?""",
    RegexOption.IGNORE_CASE,
)
private val ignoredTags = setOf("script", "style", "noscript", "template", "iframe", "svg", "button")
private val headingTags = setOf("h2", "h3", "h4", "h5", "h6")

/** Reads the requested edition's introduction from the page DOM. */
internal fun parseDlsiteIntroduction(document: Document, workNumber: String): List<IntroductionBlock> {
    val edition = canonicalNumber(workNumber)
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
        val url = httpsUrl(link.absUrl(attribute)) ?: return false
        if (url.substringAfter("https://").substringBefore('/') !in setOf("www.dlsite.com", "dlsite.com")) return false
        val path = "/" + url.substringAfter("https://").substringAfter('/').substringBefore('?').substringBefore('#')
        val number = productPath.matchEntire(path)?.groupValues?.get(1)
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
    val original = imageUrl(element.attr("data-src")) ?: imageUrl(element.attr("src"))
    val pictureWebp = if (element.parent()?.normalName() == "picture") {
        element.previousElementSiblings().firstNotNullOfOrNull { sibling ->
            if (sibling.normalName() == "source") webpCandidate(sibling) else null
        }
    } else null
    val preferred = pictureWebp ?: webpCandidate(element) ?: original ?: return null
    return IntroductionBlock.Image(
        url = preferred,
        alt = element.attr("alt").trim(),
        fallbackUrl = original?.takeUnless { it == preferred },
    )
}

private fun webpCandidate(element: Element): String? {
    val type = element.attr("type").trim()
    if (type.isNotEmpty() && !type.equals("image/webp", ignoreCase = true)) return null
    for (attribute in listOf("data-srcset", "srcset")) {
        for (candidate in element.attr(attribute).splitToSequence(',')) {
            // A srcset URL can be followed by a width or pixel density descriptor.
            val url = imageUrl(candidate.trim().takeWhile { !it.isWhitespace() }) ?: continue
            if (type.isNotEmpty() || url.substringBefore('?').endsWith(".webp", ignoreCase = true)) return url
        }
    }
    return null
}

private fun imageUrl(value: String): String? {
    return httpsUrl(value.trim())?.takeIf { it.startsWith("https://img.dlsite.jp/") }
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
        if (node.isBlock()) flushParagraph()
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

    override fun tail(node: Node?, depth: Int): FilterResult {
        if (node is Element && node.isBlock()) flushParagraph()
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
