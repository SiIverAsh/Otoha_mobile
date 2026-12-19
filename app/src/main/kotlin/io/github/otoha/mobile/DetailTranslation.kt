package io.github.otoha.mobile

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.GoogleTranslateClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.TranslationLanguage
import io.github.otoha.core.WorkDetail
import java.io.IOException
import kotlinx.coroutines.ensureActive

private const val LOADING_SCALE = 0.82f
private const val TRANSLATED_SCALE = 1.1f
private const val LOGO_CONTRAST = 2f
private const val LOGO_BLACK_POINT = 118f
private val TrackNumber = Regex("""^\s*(?:[0-9０-９]+[.．、_\- ]+|[【\[]\d+[】\]]\s*)""")
private val TitleBreaks = Regex("\\R+")
private val ChineseEditions = setOf("CHI_HANS", "CHI_HANT")
private val Kana = Regex("[ぁ-ゖァ-ヺｦ-ﾝ]")
private val Han = Regex("[\u3400-\u9fff]")

private fun WorkDetail.isChineseEdition(): Boolean =
    summary.languageEditions.any { it.ref.key == summary.ref.key && it.lang in ChineseEditions }

/** A single chapter queue has no folder or version heading. */
internal fun WorkDetail.hasSingleChapterQueue(): Boolean =
    tracks.isNotEmpty() && tracks.all { it.clipStartMs != null && it.directory == tracks.first().directory }

/** Returns the version name used in place of a directory heading. */
internal fun AudioTrack.detailSourceTitle(source: SourceId): String? =
    sourceTrackTitle ?: title.takeIf { source == SourceId.ASMR18 && clipStartMs == null }

private fun WorkDetail.displayedTitles(): Set<String> = buildSet {
    add(summary.title)
    for (track in tracks) add(track.title)
    if (hasSingleChapterQueue()) return@buildSet
    for ((directory, versions) in tracks.groupBy { it.directory }) {
        val sourceTitle = versions.first().detailSourceTitle(summary.ref.source)
        if (sourceTitle != null) add(sourceTitle) else addAll(directory)
    }
}

// Keep numbering and audio extensions local even when the service
// normalizes punctuation or the same track appears in several formats.
private data class TitleParts(val prefix: String, val text: String, val suffix: String)

private fun splitTitle(title: String): TitleParts {
    val singleLine = title.replace(TitleBreaks, " ").trim()
    val prefix = TrackNumber.find(singleLine)?.value.orEmpty()
    val name = singleLine.removePrefix(prefix)
    val extension = name.substringAfterLast('.', "")
    val suffix = if (extension.lowercase() in PlayerInfo.audioExtensions) ".$extension" else ""
    return TitleParts(prefix, name.removeSuffix(suffix).trim(), suffix)
}

/** Holds only the current edition's display translations in memory. */
internal class DetailTranslation(private val detail: WorkDetail, val target: TranslationLanguage) {
    private var cachedNames by mutableStateOf<Map<String, String>?>(null)
    var showOriginal by mutableStateOf(false)
    val hasResult: Boolean get() = cachedNames != null
    val displayNames: Map<String, String> get() = if (showOriginal) emptyMap() else cachedNames.orEmpty()

    /** Loads names for display without modifying the playback queue. */
    suspend fun load(translate: suspend (List<String>, TranslationLanguage) -> Map<String, String>) {
        // A Chinese edition can still include Japanese track names.
        val includeKanjiOnly = !detail.isChineseEdition()
        val titles = detail.displayedTitles().associateWith(::splitTitle).filterValues { parts ->
            Kana.containsMatchIn(parts.text) || (includeKanjiOnly && Han.containsMatchIn(parts.text))
        }
        if (titles.isEmpty()) return
        val translated = translate(titles.values.map { it.text }.distinct(), target)
        cachedNames = titles.mapValues { (_, parts) ->
            parts.prefix + translated.getValue(parts.text) + parts.suffix
        }
    }
}

/** Retains the current edition's translation during credit updates. */
@Composable
internal fun rememberDetailTranslation(detail: WorkDetail, target: TranslationLanguage): DetailTranslation =
    remember(detail.summary.ref.key, detail.summary.title, detail.tracks, detail.isChineseEdition(), target) {
        DetailTranslation(detail, target)
    }

// A flat tint would hide the letters on the two overlapping sheets.
private fun monochromeLogo(dark: Boolean): ColorFilter {
    val matrix = ColorMatrix().apply { setToSaturation(0f) }
    val contrast = if (dark) -LOGO_CONTRAST else LOGO_CONTRAST
    val offset = (if (dark) 255f else 0f) - LOGO_BLACK_POINT * contrast
    for (row in 0..2) {
        for (column in 0..2) matrix[row, column] *= contrast
        matrix[row, 4] = offset
    }
    return ColorFilter.colorMatrix(matrix)
}

@Composable
private fun TranslationButton(translation: DetailTranslation, loading: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < colors.onSurface.luminance()
    val translated = translation.hasResult && !translation.showOriginal
    val action = when {
        loading -> "取消翻译"
        translated -> "查看原文"
        translation.hasResult -> "查看译文"
        else -> "翻译"
    }
    val scale = animateFloatAsState(
        targetValue = when {
            loading -> LOADING_SCALE
            translated -> TRANSLATED_SCALE
            else -> 1f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "Translation icon",
    )
    OtohaIconButton(onClick = onClick) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape)
                .selectionTint(translated, colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_google_translate),
                contentDescription = action,
                colorFilter = remember(dark) { monochromeLogo(dark) },
                modifier = Modifier.size(26.dp).graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
            )
            if (loading) CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 2.dp)
        }
    }
}

/** Requests consent per work and cancels on departure. */
@Composable
internal fun DetailTranslationAction(
    translation: DetailTranslation,
    translate: suspend (List<String>, TranslationLanguage) -> Map<String, String>,
    onMessage: (String) -> Unit,
) {
    var confirming by remember(translation) { mutableStateOf(false) }
    var loading by remember(translation) { mutableStateOf(false) }
    TranslationButton(translation, loading) {
        when {
            loading -> loading = false
            translation.hasResult -> translation.showOriginal = !translation.showOriginal
            else -> confirming = true
        }
    }
    if (loading) {
        LaunchedEffect(translation) {
            try {
                translation.load(translate)
                if (!translation.hasResult) onMessage("未找到需要翻译的日文名称")
            } catch (error: IOException) {
                ensureActive()
                val message = if (error is GoogleTranslateClient.RateLimitException) {
                    "Google 翻译请求受限，请稍后再试"
                } else {
                    "Google 翻译暂不可用，请检查网络或稍后重试"
                }
                onMessage(message)
            } finally {
                loading = false
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("翻译作品和音轨名称？") },
            confirmButton = {
                OtohaTextButton(
                    onClick = {
                        confirming = false
                        loading = true
                    },
                    label = "翻译为${translation.target.label}",
                )
            },
            dismissButton = { OtohaTextButton(onClick = { confirming = false }, label = "取消") },
        )
    }
}
