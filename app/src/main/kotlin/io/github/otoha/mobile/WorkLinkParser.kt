package io.github.otoha.mobile

import io.github.otoha.core.AsmrOneClient
import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import java.net.URI

internal sealed interface ParsedWorkLink {
    data class Asmr18(val ref: WorkRef, val isRestrictedCategory: Boolean) : ParsedWorkLink
    data class AsmrOne(val ref: WorkRef) : ParsedWorkLink
    data class Invalid(val message: String) : ParsedWorkLink
}

internal object WorkLinkParser {
    private val asmr18PathRegex = Regex("^/(allages|boys|girls)/rj(?:[0-9]{6}|[0-9]{8})/?$")
    private val asmrOneWorkSegmentRegex = Regex("^/work/([^/]+)/?$")
    private val dlsiteProductRegex = Regex("/product_id/(rj(?:[0-9]{6}|[0-9]{8}))(?:\\.html)?/?$")
    private val defaultAsmrOneHosts = setOf("asmr.one", "www.asmr.one", "asmr-100.com", "asmr-200.com", "asmr-300.com") +
        AsmrOneClient.DEFAULT_MIRRORS.mapNotNull(::hostFromUrl)

    fun parse(raw: String, configuredAsmrOneMirror: String = ""): ParsedWorkLink {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return invalidLink()

        asmrOneIdFromToken(trimmed)?.let { id ->
            return ParsedWorkLink.AsmrOne(WorkRef(SourceId.ASMR_ONE, id))
        }

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return invalidLink()
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host == null || uri.userInfo != null || uri.port != -1) {
            return invalidLink()
        }
        val path = uri.path?.lowercase().orEmpty()

        if (host == "asmr18.fans") {
            if (!asmr18PathRegex.matches(path)) return invalidLink()
            val normalizedPath = "/${path.trim('/')}/"
            return ParsedWorkLink.Asmr18(
                ref = WorkRef(SourceId.ASMR18, normalizedPath.trim('/'), "https://asmr18.fans$normalizedPath"),
                isRestrictedCategory = !normalizedPath.startsWith("/allages/"),
            )
        }

        val asmrOneHosts = buildAsmrOneHosts(configuredAsmrOneMirror)
        if (host in asmrOneHosts) {
            val match = asmrOneWorkSegmentRegex.matchEntire(path) ?: return invalidLink()
            val token = match.groupValues[1]
            val id = asmrOneIdFromToken(token)
                ?: token.toIntOrNull()?.takeIf { it > 0 }?.toString()
                ?: return invalidLink()
            return ParsedWorkLink.AsmrOne(WorkRef(SourceId.ASMR_ONE, id))
        }

        if (host == "www.dlsite.com" || host == "dlsite.com") {
            val match = dlsiteProductRegex.find(path) ?: return invalidLink()
            val id = asmrOneIdFromToken(match.groupValues[1]) ?: return invalidLink()
            return ParsedWorkLink.AsmrOne(WorkRef(SourceId.ASMR_ONE, id))
        }

        return invalidLink()
    }

    private fun buildAsmrOneHosts(configuredMirror: String): Set<String> {
        val customHost = hostFromUrl(configuredMirror) ?: return defaultAsmrOneHosts
        val strippedApi = customHost.removePrefix("api.")
        return defaultAsmrOneHosts + setOf(customHost, strippedApi)
    }

    private fun hostFromUrl(url: String): String? =
        runCatching { URI(url.trim()).host?.lowercase() }.getOrNull()?.takeIf(String::isNotBlank)

    private fun asmrOneIdFromToken(token: String): String? {
        val canonical = AsmrOneParser.canonicalWorkNumber(token)
        if (!canonical.startsWith("RJ")) return null
        val numericId = canonical.drop(2).toIntOrNull()?.takeIf { it > 0 } ?: return null
        return numericId.toString()
    }

    private fun invalidLink(): ParsedWorkLink.Invalid =
        ParsedWorkLink.Invalid("请输入 RJ 号，或 ASMR.one / ASMR18 / DLsite 作品链接")
}
