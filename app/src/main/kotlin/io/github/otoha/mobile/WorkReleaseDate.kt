package io.github.otoha.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary

/** Looks up missing release dates for visible ASMR18 works. */
internal val LocalWorkReleaseDateLoader = staticCompositionLocalOf<(suspend (WorkSummary) -> String?)?> { null }

/** Uses the catalog date immediately and drops a lookup when the work changes. */
@Composable
internal fun rememberWorkReleaseDate(work: WorkSummary): String {
    if (work.releaseDate.isNotBlank() || work.ref.source != SourceId.ASMR18) return work.releaseDate
    val loadDate = LocalWorkReleaseDateLoader.current ?: return ""
    val key = work.ref.key
    var date by remember(key, loadDate) { mutableStateOf<String?>(null) }
    LaunchedEffect(key, loadDate) { date = loadDate(work) }
    return date.orEmpty()
}
