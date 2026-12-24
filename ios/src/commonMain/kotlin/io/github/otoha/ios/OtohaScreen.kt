package io.github.otoha.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Tab(val label: String, val icon: ImageVector) {
    DISCOVER("发现", Icons.Default.Home),
    CALENDAR("日历", Icons.Default.DateRange),
    SAVED("收藏", Icons.Default.Favorite),
    RECENT("最近", Icons.AutoMirrored.Filled.List),
    SETTINGS("设置", Icons.Default.Settings),
}

private val light = lightColorScheme(
    primary = Color(0xFF006D63),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7F1E9),
    background = Color(0xFFF7F8F6),
    surface = Color.White,
    surfaceVariant = Color(0xFFEBEFEC),
    onSurfaceVariant = Color(0xFF5F6966),
)
private val dark = darkColorScheme(
    primary = Color(0xFF8DDFCB),
    onPrimary = Color(0xFF082C27),
    primaryContainer = Color(0xFF173F39),
    background = Color(0xFF101413),
    surface = Color(0xFF1C2220),
    surfaceVariant = Color(0xFF282F2C),
    onSurfaceVariant = Color(0xFFB5C1BC),
)

@Composable
internal fun OtohaScreen(catalog: Catalog, session: Listening, readError: Boolean, calendar: CalendarState?) {
    var tab by remember { mutableStateOf(Tab.DISCOVER) }
    var work by remember { mutableStateOf<Work?>(null) }
    var player by remember { mutableStateOf(false) }
    val discovery = remember { Discovery() }
    if (calendar != null) MonitorReleases(calendar, session)
    val unread = session.library.previews.count { it.unread }
    val open: (Work) -> Unit = { work = it }
    val expand = { player = true }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light) {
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
                    val selectedWork = work
                    when {
                        selectedWork != null -> WorkScreen(selectedWork, catalog, session, { work = null }, expand)
                        tab == Tab.DISCOVER -> DiscoverScreen(discovery, catalog, session, open)
                        tab == Tab.CALENDAR -> if (calendar != null) {
                            ReleaseCalendarScreen(calendar, session, unread)
                        } else {
                            Message("离线预览不连接 DLsite，请正常启动应用查看发售日历。")
                        }
                        tab == Tab.SETTINGS -> Settings(session)
                        else -> Shelf(tab, session.library, open)
                    }
                }
                if (session.queue != null) MiniPlayer(session, expand)
                if (work == null) TabBar(tab, unread) { tab = it }
            }
            if (player && session.queue != null) {
                Surface(Modifier.safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
                    PlayerScreen(catalog, session) { player = false }
                }
            }
        }
    }
}

@Composable
private fun TabBar(current: Tab, unread: Int, onSelect: (Tab) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(34.dp),
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(5.dp)) {
            Tab.entries.forEach { tab ->
                val active = tab == current
                val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                val fill = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                Column(
                    Modifier.weight(1f).clip(CircleShape).background(fill)
                        .semantics { selected = active }
                        .clickable(role = Role.Tab) { onSelect(tab) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (tab == Tab.CALENDAR && unread > 0) {
                        BadgedBox(badge = { Badge { Text(unread.toString()) } }) {
                            Icon(tab.icon, null, Modifier.size(22.dp), tint)
                        }
                    } else {
                        Icon(tab.icon, null, Modifier.size(22.dp), tint)
                    }
                    Text(tab.label, color = tint, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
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
        Text(title, fontWeight = FontWeight.Bold, fontSize = 32.sp)
        actions()
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun FavoriteButton(work: Work, session: Listening) {
    val saved = session.library.favorites.any { it.id == work.id }
    IconButton(onClick = { session.favorite(work) }) {
        Icon(
            if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            if (saved) "取消收藏" else "收藏",
            tint = if (saved) Color(0xFFE55971) else MaterialTheme.colorScheme.onSurface,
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

@Composable
private fun Shelf(tab: Tab, library: Library, onOpen: (Work) -> Unit) {
    val favorites = tab == Tab.SAVED
    val works = if (favorites) library.favorites else library.recent.map { it.work }
    Column {
        Heading(tab.label)
        if (works.isEmpty()) Message(if (favorites) "把喜欢的作品留在这里" else "播放后可以在这里接着听")
        key(tab) {
            LazyColumn {
                items(works, key = { it.id }) { work ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(work) }.padding(horizontal = 20.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Cover(work, Modifier.size(70.dp))
                        Column(Modifier.weight(1f)) {
                            Text(work.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Caption(work.circle)
                        }
                        if (!favorites) {
                            val mark = library.recent.first { it.work.id == work.id }
                            Caption(clock(mark.positionMs))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Settings(session: Listening) {
    var confirm by remember { mutableStateOf(false) }
    HeadingSection("设置") {
        Text("ASMR.one", fontWeight = FontWeight.Bold)
        Caption("仅显示明确标为全年龄的作品。搜索词会发送给音源。")
        Text("DLsite 发售日历", fontWeight = FontWeight.Bold)
        Caption("按日本时间查看全年龄音声预告。应用在前台时会向 DLsite 查询到期收藏的开售状态。")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Text("无痕聆听")
                Caption("暂停记录最近收听和进度。关闭后选取新曲目才会恢复记录。")
            }
            Switch(checked = session.library.privateMode, onCheckedChange = session::privacy)
        }
        TextButton(onClick = { confirm = true }, enabled = session.library.recent.isNotEmpty()) {
            Text("清除收听记录")
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("清除收听记录？") },
        text = { Text("最近收听和续播进度会被删除，收藏会保留。") },
        confirmButton = {
            TextButton(onClick = { session.clearHistory(); confirm = false }) { Text("清除") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}

@Composable
private fun HeadingSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Heading(title)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            content()
        }
    }
}
