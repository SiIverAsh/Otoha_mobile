package io.github.otoha.mobile

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.ContentRating
import io.github.otoha.core.WorkSummary

private const val DLSITE_ORIGIN = "https://www.dlsite.com"

/** Opens the work's matching DLsite storefront in the Android URI handler. */
@Composable
internal fun DlsiteProductButton(work: WorkSummary) {
    val workNumber = AsmrOneParser.canonicalWorkNumber(work.workNumber)
    if (workNumber.isEmpty()) return

    val isGeneral = work.rating == ContentRating.GENERAL
    val section = when (workNumber.take(2)) {
        "BJ" -> "books"
        "VJ" -> if (isGeneral) "soft" else "pro"
        else -> if (isGeneral) "home" else "maniax"
    }
    val url = "$DLSITE_ORIGIN/$section/work/=/product_id/$workNumber.html"
    val uriHandler = LocalUriHandler.current
    OtohaOutlinedButton(onClick = { uriHandler.openUri(url) }, label = "在 DLsite 查看")
}
