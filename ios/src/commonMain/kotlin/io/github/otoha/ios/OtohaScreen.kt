package io.github.otoha.ios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun OtohaScreen(
    catalog: Catalog, session: Listening, readError: Boolean, calendar: CalendarState?, files: AppFiles,
) {
    var tab by remember { mutableStateOf(0) }
    val library = session.library
    val discovery = remember(library.showRestricted, library.mirror, library.privateMode, session.revision) {
        catalog.mirror = library.mirror
        Discovery(library.showRestricted)
    }
    var path by remember(discovery) { mutableStateOf(emptyList<Work>()) }
    LaunchedEffect(session.sleep) {
        while (session.sleep.minutes > 0) {
            delay(1000)
            session.checkSleep()
        }
    }
    val captions = rememberCaptions(session, catalog)
    var player by remember { mutableStateOf(false) }
    if (calendar != null) MonitorReleases(calendar, session, catalog)
    val unread = library.previews.count { it.unread && library.visible(it.work) } +
        library.followNotices.count { it.unread && library.visible(it.work) }
    val open: (Work) -> Unit = { path = path + it }
    val expand = { player = true }
    val scope = rememberCoroutineScope()
    val toggle: () -> Unit = {
        if (session.error == null) session.toggle() else scope.launch { session.retry(catalog) }
    }
    val onFilter: (Facet) -> Unit = {
        session.visit(it)
        discovery.fromDetail(it, path.lastOrNull())
        path = emptyList()
        tab = 0
    }
    val onFollow: (Facet) -> Unit = {
        discovery.fromFollow(it)
        tab = 0
    }
    OtohaTheme(library.theme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().widthIn(max = 650.dp).fillMaxSize()) {
                if (readError) {
                    Text(
                        "无法读取本机记录，本次更改不会保存。",
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Box(Modifier.weight(1f)) {
                    val work = path.lastOrNull()
                    when {
                        tab == 0 -> DiscoverScreen(discovery, catalog, session, open, onDisplaySettings = { tab = 3 })
                        tab == 1 -> FavoritesScreen(session, catalog, open, onFollow)
                        tab == 2 -> RecentScreen(session, catalog, open, expand)
                        tab == 3 -> SettingsScreen(session, files, readError, catalog)
                        tab == CALENDAR_TAB -> if (calendar != null) {
                            ReleaseCalendarScreen(calendar, session, unread, catalog, open)
                        } else {
                            Message("离线预览不连接 DLsite，请正常启动应用查看发售日历。")
                        }
                    }
                    if (work != null) key(work.key) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            WorkScreen(work, catalog, session, WorkActions(
                                back = { path = path.dropLast(1) },
                                expand = expand, open = open, filter = onFilter,
                            ))
                        }
                    }
                    if (!player && session.library.floatingSubtitles) {
                        FloatingSubtitles(session, captions.currentText(session.positionMs))
                    }
                }
                if (session.queue != null) MiniPlayer(session, toggle, expand)
                if (path.isEmpty()) {
                    OtohaNavigationBar(if (discovery.searching) null else tab, unread) {
                        discovery.closeSearch()
                        tab = it
                    }
                }
            }
            if (player && session.queue != null) {
                Surface(Modifier.safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
                    PlayerScreen(captions, session, toggle) { player = false }
                }
            }
        }
    }
}

@Composable
internal fun Heading(title: String, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.headlineMedium)
        actions()
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun FavoriteButton(work: Work, session: Listening) {
    val saved = session.library.favorites.any { it.key == work.key }
    IconButton(onClick = { session.favorite(work) }) {
        Icon(
            if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            if (saved) "取消收藏" else "收藏",
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun Message(text: String, retry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Caption(text)
        if (retry != null) TextButton(onClick = retry) {
            Icon(Icons.Default.Refresh, null)
            Text("重试")
        }
    }
}
