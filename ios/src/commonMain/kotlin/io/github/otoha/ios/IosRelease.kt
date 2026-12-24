package io.github.otoha.ios

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val REPOSITORY = "SiIverAsh/Otoha_mobile"
private const val PAGE_SIZE = 100
private const val VERSION_COMPONENT = "(0|[1-9][0-9]*)"
private val versionPattern = Regex("$VERSION_COMPONENT\\.$VERSION_COMPONENT\\.$VERSION_COMPONENT")
private val githubJson = Json { ignoreUnknownKeys = true }

internal data class IosRelease(val version: String, val prerelease: Boolean, val newer: Boolean) {
    val page: String get() = "https://github.com/$REPOSITORY/releases/tag/ios-v$version"
}

private data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version): Int =
        compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
}

private fun parseVersion(name: String): Version? {
    val (major, minor, patch) = versionPattern.matchEntire(name)?.destructured ?: return null
    return Version(major.toIntOrNull() ?: return null, minor.toIntOrNull() ?: return null, patch.toIntOrNull() ?: return null)
}

@Serializable
private data class GithubRelease(
    @SerialName("tag_name") val tag: String,
    val prerelease: Boolean,
    val draft: Boolean,
    val assets: List<GithubAsset>,
)

@Serializable
private data class GithubAsset(val name: String, val state: String, val size: Long)

/** Only offer the release page for an uploaded iOS build, including prereleases. */
internal suspend fun latestIosRelease(installed: String, request: suspend (String) -> String): IosRelease? {
    val current = requireNotNull(parseVersion(installed))
    var latest: IosRelease? = null
    var highest: Version? = null
    var page = 1
    do {
        val json = request("https://api.github.com/repos/$REPOSITORY/releases?per_page=$PAGE_SIZE&page=${page++}")
        val releases = githubJson.decodeFromString<List<GithubRelease>>(json)
        for (release in releases) {
            if (release.draft || !release.tag.startsWith("ios-v")) continue
            val name = release.tag.removePrefix("ios-v")
            val parsed = parseVersion(name) ?: continue
            if (highest != null && parsed <= highest) continue
            val asset = release.assets.singleOrNull { it.name == "Otoha-iOS-unsigned.ipa" } ?: continue
            if (asset.state != "uploaded" || asset.size <= 0) continue
            highest = parsed
            latest = IosRelease(name, release.prerelease, newer = parsed > current)
        }
    } while (releases.size == PAGE_SIZE)
    return latest
}
