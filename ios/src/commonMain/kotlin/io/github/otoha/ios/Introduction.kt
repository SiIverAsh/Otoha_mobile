package io.github.otoha.ios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.fleeksoft.ksoup.Ksoup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Introduction(number: String, address: String, catalog: Catalog, existing: String? = null) {
    var expanded by remember(number) { mutableStateOf(false) }
    var blocks by remember(number) { mutableStateOf<List<IntroductionBlock>?>(null) }
    var error by remember(number) { mutableStateOf<String?>(null) }
    var attempt by remember(number) { mutableStateOf(0) }
    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起作品介绍" else "展开作品介绍") }
    if (!expanded) return
    LaunchedEffect(address, attempt) {
        if (blocks != null) return@LaunchedEffect
        error = null
        try {
            val html = existing ?: catalog.requestText(address)
            blocks = withContext(Dispatchers.Default) {
                parseDlsiteIntroduction(Ksoup.parse(html, address), number)
            }
        } catch (failure: CatalogException) {
            error = failure.message
        }
    }
    val parts = blocks
    when {
        error != null -> error?.let { Message(it) { attempt++ } }
        parts == null -> Loading()
        parts.isEmpty() -> Caption("此版本暂无可读取的作品介绍")
        else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            parts.forEach { part ->
                when (part) {
                    is IntroductionBlock.Heading -> Text(
                        part.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    )
                    is IntroductionBlock.Paragraph -> Text(part.text, style = MaterialTheme.typography.bodyMedium)
                    is IntroductionBlock.Image -> {
                        var url by remember(part) { mutableStateOf<String?>(part.url) }
                        if (url == null) Caption(part.alt.ifEmpty { "配图不可用" }) else AsyncImage(
                            model = url, contentDescription = part.alt, modifier = Modifier.fillMaxWidth(),
                            onError = { url = part.fallbackUrl?.takeUnless { it == url } },
                        )
                    }
                }
            }
        }
    }
}
