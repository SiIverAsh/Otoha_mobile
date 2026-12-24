package io.github.otoha.ios

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException

private val themes = listOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "浅色", ThemeMode.DARK to "深色")
internal val translationLanguages = mapOf(
    "zh-CN" to "简体中文", "zh-TW" to "繁體中文", "en" to "英语", "ko" to "韩语",
    "fr" to "法语", "de" to "德语", "es" to "西班牙语", "pt" to "葡萄牙语",
    "ru" to "俄语", "th" to "泰语", "vi" to "越南语", "id" to "印度尼西亚语",
)

internal val actionPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

@Composable
internal fun SettingsScreen(session: Listening, files: AppFiles, readError: Boolean, catalog: Catalog) {
    val library = session.library
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text("聆听偏好", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        AppUpdateSettings(catalog, files.version)
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("外观", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                themes.forEach { (mode, title) ->
                    PreferenceChip(title, library.theme == mode) {
                        session.preferences { it.copy(theme = mode) }
                    }
                }
            }
        }
        HorizontalDivider()
        TranslationSettings(library.translationLanguage) { code ->
            session.preferences { it.copy(translationLanguage = code) }
        }
        HorizontalDivider()
        SettingSwitch("显示受限和未分级作品", "作用于所有页面与推荐内容", library.showRestricted) { display ->
            session.preferences { it.copy(showRestricted = display) }
        }
        HorizontalDivider()
        SettingSwitch(
            "无痕聆听", "暂停记录历史、时长、进度与标签，并隐藏推荐",
            library.privateMode, session::privacy,
        )
        HorizontalDivider()
        MirrorSettings(library.mirror) { mirror -> session.preferences { it.copy(mirror = mirror) } }
        HorizontalDivider()
        PersonalDataSettings(session, files, readError)
        HorizontalDivider()
        CoverCacheSettings()
        HorizontalDivider()
        DiagnosticSettings(files)
    }
}

@Composable
internal fun SettingDescription(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
}

@Composable
internal fun SettingAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val press = rememberButtonPress()
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = actionPadding,
        modifier = press.modifier,
        interactionSource = press.interactionSource,
    ) {
        Text(label)
    }
}

@Composable
private fun PreferenceChip(title: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val press = rememberButtonPress()
    FilterChip(
        modifier = press.modifier,
        interactionSource = press.interactionSource,
        selected = selected,
        onClick = onClick,
        label = { Text(title, maxLines = 1) },
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainer.copy(alpha = 0.94f),
            selectedContainerColor = colors.primaryContainer,
            labelColor = colors.onSurfaceVariant,
            selectedLabelColor = colors.onPrimaryContainer,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = colors.outlineVariant,
            selectedBorderColor = colors.outline,
            selectedBorderWidth = 1.dp,
        ),
    )
}

@Composable
private fun AppUpdateSettings(
    catalog: Catalog,
    installed: String,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<IosRelease?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("版本更新", style = MaterialTheme.typography.titleMedium)
        Text("当前版本 $installed", style = MaterialTheme.typography.bodyMedium)
        message?.let { SettingDescription(it) }
        update?.let { release ->
            SettingAction("打开 GitHub 发布页") {
                try {
                    browser.openUri(release.page)
                } catch (_: IllegalArgumentException) {
                    message = "无法打开 GitHub 发布页，请检查浏览器设置。"
                }
            }
        }
        SettingAction(if (checking) "正在检查 GitHub Release…" else "检查更新", enabled = !checking) {
            checking = true
            message = null
            update = null
            scope.launch {
                try {
                    val latest = withContext(dispatcher) { latestIosRelease(installed, catalog::requestText) }
                    message = when {
                        latest == null -> "GitHub 暂无可下载的 iOS 版本。"
                        !latest.newer -> "已是最新版本"
                        else -> {
                            update = latest
                            val channel = if (latest.prerelease) "（预发布）" else ""
                            "发现新版本 ${latest.version}$channel。IPA 需要自行签名安装。"
                        }
                    }
                } catch (_: CatalogException) {
                    message = "无法连接 GitHub，请检查网络后重试。"
                } catch (_: IllegalArgumentException) {
                    message = "无法读取版本信息，请稍后重试。"
                } finally {
                    checking = false
                }
            }
        }
    }
}

@Composable
private fun TranslationSettings(language: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = translationLanguages.getValue(language)
    val press = rememberButtonPress()
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "menu arrow")
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("翻译设置", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Box {
                TextButton(
                    onClick = { expanded = true },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    interactionSource = press.interactionSource,
                    modifier = press.modifier.heightIn(min = 48.dp).semantics {
                        contentDescription = "翻译目标语言"
                        stateDescription = label
                    },
                ) {
                    Text(label)
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 4.dp).size(16.dp).rotate(arrowRotation),
                    )
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    translationLanguages.forEach { (code, title) ->
                        val itemPress = rememberButtonPress()
                        DropdownMenuItem(
                            interactionSource = itemPress.interactionSource,
                            text = { Text(title) },
                            onClick = {
                                expanded = false
                                onSelect(code)
                            },
                            modifier = itemPress.modifier.semantics { selected = language == code },
                            trailingIcon = { if (language == code) Text("✓") },
                        )
                    }
                }
            }
        }
        SettingDescription("使用 Google 网页翻译，仅发送作品名、音轨名等文本。")
    }
}

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            SettingDescription(description)
        }
        val press = rememberButtonPress()
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            interactionSource = press.interactionSource,
            modifier = press.modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun MirrorSettings(current: String, onApply: (String) -> Unit) {
    var draft by remember(current) { mutableStateOf(current) }
    val normalized = remember(draft) {
        try {
            normalizeMirror(draft)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ASMR.one 网络镜像", style = MaterialTheme.typography.titleMedium)
        SettingDescription("当前：${current.ifBlank { "自动切换镜像" }}")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PreferenceChip("自动", draft.isBlank()) { draft = "" }
            Catalog.DEFAULT_MIRRORS.forEach { mirror ->
                PreferenceChip(mirror.removePrefix("https://"), normalized == mirror) { draft = mirror }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("HTTPS API 地址") },
            placeholder = { Text("留空使用自动切换") },
            isError = normalized == null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            supportingText = if (normalized == null) {
                { Text("请输入有效的 HTTPS API 地址，或留空使用自动切换") }
            } else null,
        )
        SettingAction("应用镜像", enabled = normalized != null && normalized != current) {
            normalized?.let(onApply)
        }
    }
}

@Composable
private fun CoverCacheSettings(io: CoroutineDispatcher = Dispatchers.IO) {
    val context = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("封面缓存", style = MaterialTheme.typography.titleMedium)
        SettingDescription("清理已缓存的封面图，不影响收藏与历史")
        SettingAction(if (clearing) "正在清理…" else "清理封面缓存", enabled = !clearing) {
            clearing = true
            message = null
            val loader = SingletonImageLoader.get(context)
            scope.launch {
                try {
                    withContext(io) {
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                    message = "封面缓存已清理"
                } catch (_: IOException) {
                    message = "无法清理封面缓存，请稍后重试。"
                } finally {
                    clearing = false
                }
            }
        }
        message?.let { SettingDescription(it) }
    }
}

@Composable
private fun DiagnosticSettings(files: AppFiles) {
    var copied by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("本地诊断", style = MaterialTheme.typography.titleMedium)
        SettingDescription("仅保存在本机，不会自动上传")
        SettingAction("复制诊断信息") {
            files.copyDiagnostics()
            copied = true
        }
        if (copied) SettingDescription("诊断信息已复制")
    }
}
