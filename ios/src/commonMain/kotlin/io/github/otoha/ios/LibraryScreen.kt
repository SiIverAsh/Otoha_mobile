package io.github.otoha.ios

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 30
private enum class CollectionTab(val label: String) { SAVED("收藏作品"), LISTS("播放列表"), FOLLOWING("关注") }
private enum class Order(val label: String) { DEFAULT("默认排序"), NEW("发售时间 ↓"), OLD("发售时间 ↑") }

@Composable
internal fun FavoritesScreen(session: Listening, catalog: Catalog, open: (Work) -> Unit, onFollow: (Facet) -> Unit) {
    var tab by remember { mutableStateOf(CollectionTab.SAVED) }
    var selected by remember { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf(false) }
    val library = session.library
    val playlist = library.playlists.firstOrNull { it.name == selected }
    Column {
        Heading("收藏") {
            if (tab == CollectionTab.LISTS) {
                if (playlist == null) IconButton(onClick = { create = true }) {
                    Icon(Icons.Default.Add, "新建播放列表")
                } else TextButton(onClick = { selected = null }) { Text("全部列表") }
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CollectionTab.entries) { entry ->
                FilterChip(entry == tab, onClick = { tab = entry; selected = null }, label = { Text(entry.label) })
            }
        }
        key(tab, selected) {
            when (tab) {
                CollectionTab.SAVED -> Shelf(library.favorites.filter(library::visible), open, session, null, catalog)
                CollectionTab.LISTS -> if (playlist == null) {
                    Playlists(session) { selected = it }
                } else {
                    Text(playlist.name, Modifier.padding(horizontal = 18.dp), style = MaterialTheme.typography.titleMedium)
                    Shelf(playlist.works.filter(library::visible), open, session, playlist, catalog)
                }
                CollectionTab.FOLLOWING -> {
                    if (library.follows.isEmpty()) Message("在作品详情关注社团或声优，新作提醒会出现在日历里。")
                    LazyColumn(contentPadding = PaddingValues(16.dp)) {
                        items(library.follows, key = { it.key }) { facet ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { onFollow(facet) }.padding(vertical = 10.dp)) {
                                    Text(facet.name, fontWeight = FontWeight.SemiBold)
                                    Caption("${facet.source.label} · ${facet.kind.title()}")
                                }
                                TextButton(onClick = { session.follow(facet) }) { Text("取消关注") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (create) PlaylistEditor(session) { create = false }
}

@Composable
private fun Playlists(session: Listening, select: (String) -> Unit) {
    var rename by remember { mutableStateOf<String?>(null) }
    var delete by remember { mutableStateOf<String?>(null) }
    if (session.library.playlists.isEmpty()) Message("点右上角的加号，新建播放列表。")
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        items(session.library.playlists, key = { it.name }) { list ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { select(list.name) }.padding(vertical = 10.dp)) {
                    Text(list.name, fontWeight = FontWeight.SemiBold)
                    Caption("${list.works.count(session.library::visible)} 部作品")
                }
                TextButton(onClick = { rename = list.name }) { Text("重命名") }
                IconButton(onClick = { delete = list.name }) { Icon(Icons.Default.Delete, "删除播放列表") }
            }
        }
    }
    rename?.let { PlaylistEditor(session, previous = it) { rename = null } }
    delete?.let { name ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("删除播放列表？") },
            text = { Text("将删除「$name」，其中的收藏和收听记录会保留。") },
            confirmButton = {
                TextButton(onClick = { session.deletePlaylist(name); delete = null }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun PlaylistEditor(
    session: Listening, previous: String? = null, work: Work? = null, close: () -> Unit,
) {
    var name by remember { mutableStateOf(previous.orEmpty()) }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (previous == null) "新建播放列表" else "重命名播放列表") },
        text = {
            OutlinedTextField(
                name, { name = it.take(MAX_PLAYLIST_NAME_LENGTH); invalid = false }, singleLine = true,
                label = { Text(if (invalid) "名称已存在" else "播放列表名称") }, isError = invalid,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                invalid = !session.savePlaylist(previous, name, work)
                if (!invalid) close()
            }, enabled = name.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun PlaylistButton(work: Work, session: Listening) {
    var choose by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    IconButton(onClick = { choose = true }) { Icon(Icons.Default.Add, "加入播放列表") }
    if (choose) AlertDialog(
        onDismissRequest = { choose = false },
        title = { Text("加入播放列表") },
        text = {
            LazyColumn {
                items(session.library.playlists, key = { it.name }) { list ->
                    Row(
                        Modifier.fillMaxWidth().clickable { session.toggleInPlaylist(list.name, work) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(list.works.any { it.key == work.key }, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(list.name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choose = false }) { Text("完成") } },
        dismissButton = { TextButton(onClick = { choose = false; create = true }) { Text("新建播放列表") } },
    )
    if (create) PlaylistEditor(session, work = work) { create = false }
}

@Composable
internal fun RecentScreen(session: Listening, catalog: Catalog, open: (Work) -> Unit, expand: () -> Unit) {
    val library = session.library
    var stats by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val records = library.recent.filter { library.visible(it.work) }
    val latest = records.firstOrNull()
    Column {
        Heading("最近") {
            TextButton(onClick = { stats = !stats }) { Text(if (stats) "最近收听" else "收听统计") }
        }
        if (stats) {
            ActivityScreen(library, open)
            return@Column
        }
        if (latest != null) {
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                enabled = !loading,
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        try {
                            val detail = catalog.detail(latest.work, library.showRestricted)
                            val queue = detail.queueFor(latest.trackId)
                            if (queue == null) {
                                error = "上次的音轨已变化，请打开作品重新选择。"
                            } else {
                                session.resume(queue, latest)
                                expand()
                            }
                        } catch (failure: CatalogException) {
                            error = failure.message
                        } finally {
                            loading = false
                        }
                    }
                },
            ) {
                Text(if (loading) "正在刷新音轨…" else "接着听 · ${clock(latest.positionMs)}")
            }
            error?.let { Caption(it, Modifier.padding(horizontal = 16.dp)) }
        }
        Shelf(records.map { it.work }, open, session, null, catalog)
    }
}

@Composable
private fun ColumnScope.Shelf(
    works: List<Work>, open: (Work) -> Unit, session: Listening, playlist: Playlist?, catalog: Catalog,
) {
    if (works.isEmpty()) {
        Message("这里还没有可显示的作品")
        return
    }
    var order by remember { mutableStateOf(Order.DEFAULT) }
    var selected by remember { mutableIntStateOf(1) }
    val total = (works.size + PAGE_SIZE - 1) / PAGE_SIZE
    val page = minOf(selected, total)
    val list = rememberLazyGridState()
    LaunchedEffect(page, order) { list.scrollToItem(0) }
    val sorted = remember(works, order) {
        if (order == Order.DEFAULT) works else {
            val byDate = if (order == Order.NEW) compareByDescending<Work> { it.releaseDate } else compareBy { it.releaseDate }
            works.sortedWith(compareBy<Work> { it.releaseDate.isBlank() }.then(byDate))
        }
    }
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Caption("${works.size} 部作品", Modifier.weight(1f))
        TextButton(onClick = { order = Order.entries[(order.ordinal + 1) % Order.entries.size]; selected = 1 }) {
            Text(order.label)
        }
    }
    LazyVerticalGrid(
        GridCells.Fixed(2), modifier = Modifier.weight(1f), state = list,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(sorted.drop((page - 1) * PAGE_SIZE).take(PAGE_SIZE), key = { it.key }) { work ->
            Column {
                WorkCard(work, open, showSource = true, catalog = catalog)
                if (playlist != null) {
                    TextButton(onClick = { session.toggleInPlaylist(playlist.name, work) }) { Text("移出播放列表") }
                }
            }
        }
    }
    if (total > 1) PageControls(page, total, page < total) { selected = it }
}
