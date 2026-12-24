package io.github.otoha.ios

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val MAX_FOLDER_DEPTH = 64
private val subtitleTypes = setOf("vtt", "srt", "lrc", "ass", "ssa")

/** Preserve order and keep subtitle matching within each folder. */
internal fun parseTracks(workId: String, tree: JsonArray): List<Track> = buildList {
    fun visit(nodes: JsonArray, directory: List<String>) {
        if (directory.size > MAX_FOLDER_DEPTH) throw CatalogException("作品目录嵌套过深")
        val files = nodes.filterIsInstance<JsonObject>()
        val subtitles = siblingSubtitles(files)
        val occurrences = mutableMapOf<String, Int>()
        // Length prefixes disambiguate literal and nested paths.
        val scope = directory.joinToString("") { "${it.length}:$it" }
        for (file in files) {
            val title = file.text("title").ifEmpty { "未命名" }
            when (file.text("type")) {
                "folder" -> {
                    val children = file["children"] as? JsonArray ?: continue
                    visit(children, directory + title)
                }
                "audio" -> {
                    val url = file.mediaUrl("mediaStreamUrl", "mediaDownloadUrl", "streamLowQualityUrl") ?: continue
                    val hash = file.text("hash")
                    val key = if (hash.isEmpty()) "name:$title" else "hash:$hash"
                    val occurrence = occurrences[key] ?: 0
                    occurrences[key] = occurrence + 1
                    val name = title.lowercase()
                    add(
                        Track(
                            id = "$workId/$scope/$key/$occurrence",
                            title = title,
                            url = url,
                            directory = directory,
                            durationMs = file.durationMs(),
                            subtitleUrl = subtitles[name.substringBeforeLast('.')] ?: subtitles[name],
                        ),
                    )
                }
            }
        }
    }
    visit(tree, emptyList())
}

private fun siblingSubtitles(files: List<JsonObject>): Map<String, String> = buildMap {
    for (file in files) {
        if (file.text("type") == "folder") continue
        val title = file.text("title").lowercase()
        if (title.substringAfterLast('.', "") !in subtitleTypes) continue
        val name = title.substringBeforeLast('.')
        if (name in this) continue
        val url = file.mediaUrl("mediaDownloadUrl", "mediaStreamUrl") ?: continue
        put(name, url)
    }
}

private fun JsonObject.durationMs(): Long {
    val seconds = (this["duration"] as? JsonPrimitive)?.doubleOrNull ?: return 0L
    return if (seconds.isFinite() && seconds > 0) (seconds * 1_000).toLong() else 0L
}
