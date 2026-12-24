package io.github.otoha.mobile

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** Lets the user choose a destination without requesting storage access. */
@Composable
internal fun PersonalDataExportSettings(
    personal: PersonalData,
    onMessage: (String) -> Unit,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var writing by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        writing = true
        scope.launch {
            try {
                onMessage(withContext(ioDispatcher) { writePersonalDocument(resolver, uri, personal) })
            } finally {
                writing = false
            }
        }
    }

    Text(
        "收藏 ${personal.favorites.size} 部 · 最近收听 ${personal.recent.size} 部 · 活动 ${personal.dailyListeningMs.size} 天",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        "JSON 文件还会保存续播进度、每日收听明细、播放列表、关注和预告收藏。" +
            "文件未加密，含被分级设置隐藏的记录，请妥善保管。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
    OtohaButton(
        label = if (writing) "正在导出…" else "导出个人数据",
        enabled = !writing,
        onClick = {
            try {
                launcher.launch("otoha-personal-${LocalDate.now()}.json")
            } catch (_: ActivityNotFoundException) {
                onMessage("无法打开系统文件选择器，请检查文件管理应用")
            } catch (_: SecurityException) {
                onMessage("系统阻止了文件选择，请检查文件访问权限")
            }
        },
    )
}

private fun writePersonalDocument(resolver: ContentResolver, uri: Uri, personal: PersonalData): String =
    try {
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("无法打开目标文件")
        stream.use { personal.writeExport(it) }
        "个人数据已导出"
    } catch (_: IOException) {
        "导出失败，请检查剩余空间或更换保存位置"
    } catch (_: SecurityException) {
        "无法写入该位置，请重新选择保存位置"
    } catch (_: SerializationException) {
        "导出失败，无法将个人数据转换为 JSON"
    }
