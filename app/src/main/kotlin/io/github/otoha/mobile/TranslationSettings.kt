package io.github.otoha.mobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.otoha.core.TranslationLanguage

private val languageOptions = TranslationLanguage.entries.map { it to it.label }

/** Selects the target language without starting a translation. */
@Composable
internal fun TranslationSettings(language: TranslationLanguage, onSelect: (TranslationLanguage) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("翻译设置", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            OptionMenu(
                label = language.label,
                description = "翻译目标语言",
                selected = language,
                options = languageOptions,
                onSelect = onSelect,
            )
        }
        Text(
            "使用 Google 网页翻译，仅发送作品名、音轨名等文本。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}
