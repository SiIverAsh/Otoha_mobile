package io.github.otoha.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary

internal enum class LibrarySection { FAVORITES, PLAYLISTS, FOLLOWS }

/** The three lists have separate compositions and scroll positions. */
@Composable
internal fun rememberLibraryHighlights(selected: LibrarySection): Map<LibrarySection, State<Float>> =
    LibrarySection.entries.associateWith { rememberChipSelection(selected == it) }

/** Switches between the collections in the library tab. */
@Composable
internal fun LibrarySectionHeader(
    selected: LibrarySection,
    playlistCount: Int,
    onSelect: (LibrarySection) -> Unit,
    modifier: Modifier = Modifier,
    followUpdateCount: Int = 0,
    highlights: Map<LibrarySection, State<Float>> = rememberLibraryHighlights(selected),
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OtohaFilterChip(
            selected = selected == LibrarySection.FAVORITES,
            selection = highlights.getValue(LibrarySection.FAVORITES).value,
            onClick = { onSelect(LibrarySection.FAVORITES) },
            label = "收藏作品",
        )
        val playlistLabel = if (playlistCount > 0) "播放列表 · $playlistCount" else "播放列表"
        OtohaFilterChip(
            selected = selected == LibrarySection.PLAYLISTS,
            selection = highlights.getValue(LibrarySection.PLAYLISTS).value,
            onClick = { onSelect(LibrarySection.PLAYLISTS) },
            label = playlistLabel,
        )
        val followLabel = if (followUpdateCount > 0) "关注 · $followUpdateCount" else "关注"
        OtohaFilterChip(
            selected = selected == LibrarySection.FOLLOWS,
            selection = highlights.getValue(LibrarySection.FOLLOWS).value,
            onClick = { onSelect(LibrarySection.FOLLOWS) },
            label = followLabel,
        )
    }
}

@Composable
internal fun PlaylistsOverviewScreen(
    playlists: List<WorkPlaylist>,
    showRestricted: Boolean,
    visible: (WorkSummary) -> Boolean,
    withKnownSeries: (WorkSummary) -> WorkSummary,
    onSelectPlaylist: (String) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (WorkPlaylist, String) -> Unit,
    onDeletePlaylist: (WorkPlaylist) -> Unit,
    onDisplaySettings: () -> Unit,
    header: @Composable () -> Unit,
) {
    var createOpen by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<WorkPlaylist?>(null) }
    var deleting by remember { mutableStateOf<WorkPlaylist?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "section-header") { header() }
        item(key = "heading") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "播放列表",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OtohaButton(onClick = { createOpen = true }, label = "+ 新建列表")
            }
        }
        if (playlists.isEmpty()) {
            item(key = "empty") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmptyState("创建多个播放列表或稍后听分组，按主题整理喜欢的作品。")
                }
            }
        } else {
            items(playlists, key = { it.id }) { playlist ->
                val visibleWorks = remember(playlist.works, showRestricted) {
                    playlist.works.filter(visible).map(withKnownSeries)
                }
                val hiddenCount = playlist.works.size - visibleWorks.size
                PlaylistSummaryCard(
                    playlist = playlist,
                    visibleWorks = visibleWorks,
                    hiddenCount = hiddenCount,
                    onClick = { onSelectPlaylist(playlist.id) },
                    onRename = { renaming = playlist },
                    onDelete = { deleting = playlist },
                    onDisplaySettings = onDisplaySettings,
                )
            }
        }
    }

    if (createOpen) {
        PlaylistNameDialog(
            title = "新建播放列表",
            confirmLabel = "创建",
            initialName = "",
            existingNames = playlists.map { it.name },
            onDismiss = { createOpen = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                createOpen = false
            },
        )
    }
    renaming?.let { target ->
        PlaylistNameDialog(
            title = "重命名播放列表",
            confirmLabel = "保存",
            initialName = target.name,
            existingNames = playlists.filterNot { it.id == target.id }.map { it.name },
            onDismiss = { renaming = null },
            onConfirm = { name ->
                onRenamePlaylist(target, name)
                renaming = null
            },
        )
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除播放列表？") },
            text = { Text("将删除“${target.name}”（共 ${target.works.size} 部作品）。收藏夹中的作品不会受影响。") },
            confirmButton = {
                OtohaTextButton(
                    onClick = {
                        onDeletePlaylist(target)
                        deleting = null
                    },
                    label = "删除",
                )
            },
            dismissButton = { OtohaTextButton(onClick = { deleting = null }, label = "取消") },
        )
    }
}

@Composable
private fun PlaylistSummaryCard(
    playlist: WorkPlaylist,
    visibleWorks: List<WorkSummary>,
    hiddenCount: Int,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDisplaySettings: () -> Unit,
) {
    val press = rememberButtonPress()
    val shape = RoundedCornerShape(18.dp)
    val coverWork = visibleWorks.firstOrNull { it.coverUrl.isNotBlank() } ?: visibleWorks.firstOrNull()
    Card(
        modifier = Modifier.fillMaxWidth().then(press.modifier).clip(shape).clickable(
            interactionSource = press.interactionSource,
            indication = androidx.compose.material3.ripple(),
            role = Role.Button,
            onClickLabel = "打开播放列表",
            onClick = onClick,
        ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistCoverThumbnail(coverWork, Modifier.width(88.dp).aspectRatio(4f / 3f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ScrollingTitle(
                        playlist.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val summaryText = buildString {
                        append("${visibleWorks.size} 部作品")
                        if (hiddenCount > 0) append(" · 已按分级隐藏 $hiddenCount 部")
                    }
                    Text(
                        summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    val previewTitles = visibleWorks.take(2).joinToString(" · ") { it.title }
                    if (previewTitles.isNotBlank()) {
                        Text(
                            previewTitles,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hiddenCount > 0 && visibleWorks.isEmpty()) {
                    OtohaTextButton(onClick = onDisplaySettings, label = "分级设置")
                }
                OtohaTextButton(onClick = onRename, label = "重命名")
                OtohaTextButton(onClick = onDelete, label = "删除")
            }
        }
    }
}

@Composable
private fun PlaylistCoverThumbnail(work: WorkSummary?, modifier: Modifier = Modifier) {
    if (work != null) {
        Cover(work, modifier)
    } else {
        Box(
            modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "☷",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun PlaylistDetailScreen(
    playlist: WorkPlaylist,
    visibleWorks: List<WorkSummary>,
    hiddenCount: Int,
    gridState: LazyGridState,
    order: ReleaseOrder?,
    onReleaseOrder: (ReleaseOrder?) -> Unit,
    onBack: () -> Unit,
    onOpenWork: (WorkSummary) -> Unit,
    onMoveWork: (String, Int) -> Unit,
    onRemoveWork: (String) -> Unit,
    onRenamePlaylist: (String) -> Unit,
    onDeletePlaylist: () -> Unit,
    onDisplaySettings: () -> Unit,
    existingPlaylistNames: List<String>,
) {
    var editing by rememberSaveable(playlist.id) { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    val orderedWorks = remember(visibleWorks, order) { visibleWorks.sortedByReleaseDate(order) }

    if (editing && visibleWorks.isNotEmpty()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "nav") {
                PlaylistDetailHeader(
                    playlistName = playlist.name,
                    totalVisible = visibleWorks.size,
                    hiddenCount = hiddenCount,
                    editing = true,
                    canEdit = true,
                    order = null,
                    onReleaseOrder = null,
                    onBack = onBack,
                    onToggleEdit = { editing = false },
                    onRename = { renameOpen = true },
                    onDelete = { deleteOpen = true },
                    onDisplaySettings = onDisplaySettings,
                )
            }
            item(key = "edit-hint") {
                Text(
                    "调整列表内作品顺序或移除作品",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            items(visibleWorks.size, key = { visibleWorks[it].ref.key }) { index ->
                val work = visibleWorks[index]
                PlaylistEditableWorkRow(
                    work = work,
                    canMoveUp = index > 0,
                    canMoveDown = index < visibleWorks.lastIndex,
                    onMoveUp = { onMoveWork(work.ref.key, -1) },
                    onMoveDown = { onMoveWork(work.ref.key, 1) },
                    onRemove = { onRemoveWork(work.ref.key) },
                    onOpen = { onOpenWork(work) },
                )
            }
        }
    } else {
        if (editing && visibleWorks.isEmpty()) editing = false
        WorkGrid(gridState) {
            fullWidthItem {
                PlaylistDetailHeader(
                    playlistName = playlist.name,
                    totalVisible = visibleWorks.size,
                    hiddenCount = hiddenCount,
                    editing = false,
                    canEdit = visibleWorks.isNotEmpty(),
                    order = order,
                    onReleaseOrder = onReleaseOrder,
                    onBack = onBack,
                    onToggleEdit = { editing = true },
                    onRename = { renameOpen = true },
                    onDelete = { deleteOpen = true },
                    onDisplaySettings = onDisplaySettings,
                )
            }
            individualWorkItems(orderedWorks, onOpenWork)
            if (visibleWorks.isEmpty()) {
                fullWidthItem {
                    if (hiddenCount > 0) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("此列表中的 $hiddenCount 部作品已被分级设置隐藏", style = MaterialTheme.typography.titleMedium)
                            OtohaTextButton(onClick = onDisplaySettings, label = "调整分级显示设置")
                        }
                    } else {
                        EmptyState("列表还是空的。在任意作品详情页或播放器点击“+ 列表”即可加入。")
                    }
                }
            }
        }
    }

    if (renameOpen) {
        PlaylistNameDialog(
            title = "重命名播放列表",
            confirmLabel = "保存",
            initialName = playlist.name,
            existingNames = existingPlaylistNames,
            onDismiss = { renameOpen = false },
            onConfirm = { name ->
                onRenamePlaylist(name)
                renameOpen = false
            },
        )
    }
    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text("删除播放列表？") },
            text = { Text("将删除“${playlist.name}”（共 ${playlist.works.size} 部作品）。收藏夹中的作品不会受影响。") },
            confirmButton = {
                OtohaTextButton(
                    onClick = {
                        deleteOpen = false
                        onDeletePlaylist()
                    },
                    label = "删除",
                )
            },
            dismissButton = { OtohaTextButton(onClick = { deleteOpen = false }, label = "取消") },
        )
    }
}

@Composable
private fun PlaylistDetailHeader(
    playlistName: String,
    totalVisible: Int,
    hiddenCount: Int,
    editing: Boolean,
    canEdit: Boolean,
    order: ReleaseOrder?,
    onReleaseOrder: ((ReleaseOrder?) -> Unit)?,
    onBack: () -> Unit,
    onToggleEdit: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDisplaySettings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OtohaTextButton(onClick = onBack, label = "‹ 所有列表")
            Box(Modifier.weight(1f))
            if (canEdit) {
                OtohaTextButton(onClick = onToggleEdit, label = if (editing) "完成整理" else "整理")
            }
            OtohaTextButton(onClick = onRename, label = "重命名")
            OtohaTextButton(onClick = onDelete, label = "删除")
        }
        WorkListHeading(
            title = playlistName,
            order = order,
            onReleaseOrder = onReleaseOrder,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val subtitle = buildString {
                append("共 $totalVisible 部作品")
                if (hiddenCount > 0) append(" · 按分级隐藏 $hiddenCount 部")
            }
            Text(
                subtitle,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (hiddenCount > 0 && totalVisible > 0) {
                OtohaTextButton(onClick = onDisplaySettings, label = "分级设置")
            }
        }
    }
}

@Composable
private fun PlaylistEditableWorkRow(
    work: WorkSummary,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "打开作品详情", onClick = onOpen),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(work, Modifier.width(72.dp).aspectRatio(4f / 3f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ScrollingTitle(work.title, style = MaterialTheme.typography.titleSmall)
                    if (work.ref.source == SourceId.ASMR18) {
                        Asmr18CardCredits(work, showSource = true)
                    } else {
                        val meta = listOf(work.ref.source.displayName(), work.workNumber, work.circle)
                            .filter(String::isNotBlank)
                            .joinToString(" · ")
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OtohaTextButton(onClick = onMoveUp, label = "上移", enabled = canMoveUp)
                OtohaTextButton(onClick = onMoveDown, label = "下移", enabled = canMoveDown)
                OtohaTextButton(onClick = onRemove, label = "移除")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToPlaylistSheet(
    work: WorkSummary,
    playlists: List<WorkPlaylist>,
    onTogglePlaylist: (String) -> Unit,
    onCreatePlaylistWithWork: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var createOpen by rememberSaveable { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "加入播放列表",
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        work.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OtohaButton(onClick = { createOpen = true }, label = "+ 新建列表")
            }
            HorizontalDivider()
            if (playlists.isEmpty()) {
                Text(
                    "还没有播放列表，点击右上角“+ 新建列表”即可创建并自动收入此作品。",
                    modifier = Modifier.padding(vertical = 18.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(playlists, key = { it.id }) { playlist ->
                        val checked = playlist.works.any { it.ref.key == work.ref.key }
                        val press = rememberButtonPress()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(press.modifier)
                                .clip(RoundedCornerShape(12.dp))
                                .selectionTint(checked, MaterialTheme.colorScheme.frostedSurface)
                                .clickable(
                                    interactionSource = press.interactionSource,
                                    indication = androidx.compose.material3.ripple(),
                                    role = Role.Checkbox,
                                    onClick = { onTogglePlaylist(playlist.id) },
                                )
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    playlist.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${playlist.works.size} 部作品",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OtohaTextButton(onClick = onDismiss, label = "完成")
            }
        }
    }

    if (createOpen) {
        PlaylistNameDialog(
            title = "新建播放列表并加入",
            confirmLabel = "创建并加入",
            initialName = "",
            existingNames = playlists.map { it.name },
            onDismiss = { createOpen = false },
            onConfirm = { name ->
                onCreatePlaylistWithWork(name)
                createOpen = false
            },
        )
    }
}

@Composable
internal fun PlaylistNameDialog(
    title: String,
    confirmLabel: String,
    initialName: String,
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val trimmed = draft.trim()
    val error = when {
        draft.isEmpty() -> null
        trimmed.isEmpty() -> "名称不能为空白字符"
        trimmed.length > MAX_PLAYLIST_NAME_LENGTH -> "最多输入 $MAX_PLAYLIST_NAME_LENGTH 个字符"
        existingNames.any { it.equals(trimmed, ignoreCase = true) } -> "已存在同名播放列表"
        else -> null
    }
    val canSubmit = trimmed.isNotEmpty() && error == null
    val submit: () -> Unit = { if (canSubmit) onConfirm(trimmed) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("列表名称") },
                placeholder = { Text("例如：稍后听、助眠精选") },
                isError = error != null,
                supportingText = {
                    Text(error ?: "${trimmed.length} / $MAX_PLAYLIST_NAME_LENGTH")
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
        },
        confirmButton = {
            OtohaTextButton(onClick = submit, label = confirmLabel, enabled = canSubmit)
        },
        dismissButton = {
            OtohaTextButton(onClick = onDismiss, label = "取消")
        },
    )
}
