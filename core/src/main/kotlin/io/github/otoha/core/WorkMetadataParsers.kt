package io.github.otoha.core

import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

private const val ISO_DATE_LENGTH = 10
private val productJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class NamedCredit(val name: String)

@Serializable
private data class ProductCredits(
    @SerialName("illust_by") val illustrators: List<NamedCredit> = emptyList(),
    @SerialName("scenario_by") val writers: List<NamedCredit> = emptyList(),
    @SerialName("music_by") val musicians: List<NamedCredit> = emptyList(),
    @SerialName("voice_by") val actors: List<NamedCredit> = emptyList(),
)

@Serializable
private data class DlsiteProduct(
    val workno: String,
    val creaters: JsonElement = JsonNull,
    @SerialName("maker_name") val circle: String = "",
    @SerialName("regist_date") val releaseDate: String = "",
    @SerialName("series_id") val seriesId: String? = null,
    @SerialName("series_name") val seriesName: String? = null,
    val genres: List<NamedCredit> = emptyList(),
)

@Serializable
private data class DlsiteReleaseDate(
    val workno: String,
    @SerialName("regist_date") val value: String? = null,
)

@Serializable
private data class DlsiteSale(
    val workno: String,
    @SerialName("on_sale") val onSale: Int,
    @SerialName("is_reserve_work") val isReservation: Boolean,
)

/** A scheduled date alone does not mean the edition is available. */
internal fun parseDlsiteSaleStatus(body: String, workNumber: String): Boolean {
    val products = try {
        productJson.decodeFromString<List<DlsiteSale>>(body)
    } catch (error: SerializationException) {
        throw SourceException("无法解析 DLsite 发售状态").apply { initCause(error) }
    }
    if (products.isEmpty()) return false
    val product = products.firstOrNull { it.workno.equals(workNumber, ignoreCase = true) }
        ?: throw SourceException("DLsite 返回的作品编号与 $workNumber 不一致")
    return product.onSale == 1 && !product.isReservation
}

/** Reads an edition's release date independently of its optional credits. */
internal fun parseDlsiteProductReleaseDate(body: String, workNumber: String): String? {
    val products = try {
        productJson.decodeFromString<List<DlsiteReleaseDate>>(body)
    } catch (error: SerializationException) {
        throw SourceException("无法解析 DLsite 发售日，请稍后重试").apply { initCause(error) }
    }
    if (products.isEmpty()) return null
    val product = products.firstOrNull { it.workno.equals(workNumber, ignoreCase = true) }
        ?: throw SourceException("DLsite 返回的作品编号与 $workNumber 不一致")
    return product.value?.substringBefore(' ')?.let(::parseReleaseDate)?.takeIf(String::isNotEmpty)
}

private fun List<NamedCredit>.names(): List<String> =
    map { it.name.trim() }.filter(String::isNotEmpty).distinct()

/** Reads only the edition requested by number, including sparse and uncredited works. */
internal fun parseDlsiteMetadata(body: String, workNumber: String, storefront: String): WorkMetadata? {
    try {
        val products = productJson.decodeFromString<List<DlsiteProduct>>(body)
        if (products.isEmpty()) return null
        val product = products.firstOrNull { it.workno.equals(workNumber, ignoreCase = true) }
            ?: throw SourceException("DLsite 返回的作品编号与 $workNumber 不一致")
        // PHP encodes an empty creator map as [] on editions without credits.
        val credits = when (val value = product.creaters) {
            is JsonObject -> productJson.decodeFromJsonElement<ProductCredits>(value)
            JsonNull, JsonArray(emptyList()) -> ProductCredits()
            else -> throw SourceException("DLsite 作品署名格式已变化")
        }
        return WorkMetadata(
            illustrators = credits.illustrators.names(),
            scenarioWriters = credits.writers.names(),
            musicians = credits.musicians.names(),
            actors = credits.actors.names(),
            circle = product.circle.trim(),
            releaseDate = parseReleaseDate(product.releaseDate.substringBefore(' ')),
            tags = product.genres.names(),
            series = dlsiteSeriesFacet(product.seriesId, product.seriesName, storefront),
        )
    } catch (error: SerializationException) {
        throw SourceException("无法解析 DLsite 作品资料，请稍后重试").apply { initCause(error) }
    }
}

internal fun parseReleaseDate(raw: String): String {
    val value = raw.trim()
    if (value.length != ISO_DATE_LENGTH) return ""
    return try {
        LocalDate.parse(value).takeIf { it.year > 0 }?.toString().orEmpty()
    } catch (_: DateTimeParseException) {
        ""
    }
}

/** Reads the native work's labeled credits without opening any media or player. */
internal fun parseAsmr18Metadata(html: String, url: String): WorkMetadata? {
    val document = Jsoup.parse(html, url)
    val title = document.selectFirst("h1")?.text()
    val tags = document.selectFirst("#post-tag")
    if (title.isNullOrBlank() || tags == null) {
        throw SourceException("ASMR18 作品资料页结构已变化，请稍后重试")
    }
    val credits = tags.select("a[href]").mapNotNull { anchor ->
        val link = anchor.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull null
        val name = anchor.text().trim()
        if (link.host != "asmr18.fans" || link.pathSegments.size < 2 ||
            link.pathSegments[1].isBlank() || name.isEmpty()) return@mapNotNull null
        link.pathSegments.first() to name
    }.distinct().groupBy({ it.first }, { it.second })
    val metadata = WorkMetadata(
        illustrators = credits["illustrator"].orEmpty(),
        scenarioWriters = credits["scenario"].orEmpty(),
        musicians = credits["music"].orEmpty(),
        actors = credits["cv"].orEmpty(),
        circle = credits["circle"].orEmpty().joinToString(" / "),
        tags = credits["genre"].orEmpty(),
        series = Asmr18Parser.seriesFrom(tags),
    )
    return metadata.takeUnless { it == WorkMetadata() }
}
