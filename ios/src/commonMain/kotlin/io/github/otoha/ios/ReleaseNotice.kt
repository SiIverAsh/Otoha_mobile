package io.github.otoha.ios

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private const val PRODUCT_API = "https://www.dlsite.com/home/api/=/product.json"
private val productJson = Json { ignoreUnknownKeys = true }

/** Reading a release notice must not make the work eligible for another one. */
@Serializable
internal data class SavedPreview(
    val work: Announcement,
    val released: Boolean = false,
    val unread: Boolean = false,
)

@Serializable
private data class ProductSale(
    val workno: String,
    @SerialName("on_sale") val onSale: Int,
    @SerialName("is_reserve_work") val isReservation: Boolean,
)

/** Checks previews due in Japan and returns the number of failed lookups. */
internal suspend fun checkReleases(
    saved: List<SavedPreview>,
    today: LocalDate,
    fetch: suspend (String) -> String,
    onReleased: (SavedPreview) -> Unit,
): Int {
    var failures = 0
    for (preview in saved) {
        currentCoroutineContext().ensureActive()
        val work = preview.work
        if (preview.released || today < work.earliestRelease()) continue
        val released = try {
            val body = fetch("$PRODUCT_API?workno=${work.number}&locale=ja_JP")
            isReleased(body, work.number)
        } catch (_: CatalogException) {
            currentCoroutineContext().ensureActive()
            failures++
            continue
        }
        currentCoroutineContext().ensureActive()
        if (released) onReleased(preview)
    }
    return failures
}

private fun Announcement.earliestRelease(): LocalDate = date ?: LocalDate(month.year, month.month, season)

private fun isReleased(body: String, number: String): Boolean {
    val products = try {
        productJson.decodeFromString<List<ProductSale>>(body)
    } catch (error: SerializationException) {
        throw CatalogException("无法解析 DLsite 发售状态", error)
    }
    if (products.isEmpty()) return false
    val sale = products.firstOrNull { it.workno.equals(number, ignoreCase = true) }
        ?: throw CatalogException("DLsite 返回的作品编号与 $number 不一致")
    return sale.onSale == 1 && !sale.isReservation
}
