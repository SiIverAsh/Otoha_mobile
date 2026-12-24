package io.github.otoha.ios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PersonalDataSettings(
    session: Listening,
    files: AppFiles,
    readError: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val library = session.library
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Library?>(null) }
    val enabled = !readError && !busy

    fun finish(result: String?) {
        busy = false
        message = result
    }

    fun export(backup: Boolean) {
        session.checkpoint()
        val snapshot = session.library
        busy = true
        message = null
        scope.launch {
            try {
                val json = withContext(dispatcher) {
                    if (backup) snapshot.exportBackup() else snapshot.exportPersonalData()
                }
                files.save(json, backup, ::finish)
            } catch (_: IllegalArgumentException) {
                finish("无法导出，请检查数据是否完整。备份大小上限为 16 MB。")
            }
        }
    }

    fun importBackup() {
        busy = true
        message = null
        files.readBackup(MAX_BACKUP_BYTES) { json, error ->
            if (json == null) {
                finish(error)
            } else {
                scope.launch {
                    try {
                        pending = withContext(dispatcher) { decodeBackup(json) }
                        finish(null)
                    } catch (_: IllegalArgumentException) {
                        finish("备份格式或内容无效，请选择 Otoha iOS「导出备份」生成的 JSON 文件。")
                    }
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("个人数据", style = MaterialTheme.typography.titleMedium)
        Text(
            "收藏 ${library.favorites.size} 部 · 最近收听 ${library.recent.size} 部 · 活动 ${library.activity.byDay.size} 天",
            style = MaterialTheme.typography.bodyMedium,
        )
        SettingDescription(
            "JSON 文件还会保存续播进度、每日收听明细、播放列表、关注和预告收藏。" +
                "文件未加密，含被分级设置隐藏的记录，请妥善保管。",
        )
        val press = rememberButtonPress()
        Button(
            onClick = { export(backup = false) },
            enabled = enabled,
            contentPadding = actionPadding,
            modifier = press.modifier,
            interactionSource = press.interactionSource,
        ) {
            Text("导出个人数据")
        }
        SettingDescription("如需在 iOS 应用内恢复数据和设置，请使用「导出备份」。")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingAction("导出备份", enabled) { export(backup = true) }
            SettingAction("导入备份", enabled = !busy, onClick = ::importBackup)
            SettingAction("清除收听记录", enabled) { clearing = true }
        }
        if (readError) SettingDescription("本机记录无法读取。可导入有效备份以恢复保存。")
        if (busy) SettingDescription("正在处理文件…")
        message?.let { SettingDescription(it) }
    }
    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("清除收听记录？") },
            text = {
                Text(
                    "最近收听、续播位置、每日作品明细、收听周榜、搜索记录和点过的标签会被清除，" +
                        "每日和累计时长也会归零。收藏与播放列表会保留。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    session.clearHistory()
                    clearing = false
                    message = "收听记录已清除"
                }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("取消") } },
        )
    }
    pending?.let { imported ->
        val recovery = if (readError) {
            "本机记录无法读取。导入前会先在本机保留原始文件，成功后恢复保存。\n"
        } else ""
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("导入个人数据？") },
            text = {
                Text(
                    recovery + "将覆盖当前本机数据和设置。备份包含收藏 ${imported.favorites.size} 部 · " +
                        "列表 ${imported.playlists.size} 个 · 关注 ${imported.follows.size} 位 · " +
                        "收听 ${imported.activity.byDay.size} 天。\n" +
                        "显示受限和未分级作品：${if (imported.showRestricted) "开" else "关"}\n" +
                        "ASMR.one 镜像：${imported.mirror.ifBlank { "自动切换" }}",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    busy = true
                    files.restore(imported, session::restore, ::finish)
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
        )
    }
}
