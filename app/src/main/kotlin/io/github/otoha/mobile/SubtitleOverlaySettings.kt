package io.github.otoha.mobile

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.Serializable

/** Controls which windows may display the current subtitle. */
@Serializable
enum class SubtitleOverlayMode(val label: String) {
    OFF("关闭"),
    IN_APP("仅应用内"),
    SYSTEM("跨应用"),
}

private val overlayOptions = SubtitleOverlayMode.entries.map { it to it.label }

/** Reconciles the saved system mode when permission changes outside Otoha. */
@Composable
internal fun SubtitleOverlayPermissionObserver(store: AppStore) {
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (store.data.value.subtitleOverlayMode == SubtitleOverlayMode.SYSTEM && !Settings.canDrawOverlays(context)) {
            store.setSubtitleOverlayMode(SubtitleOverlayMode.OFF)
        }
    }
}

/** Lets the listener choose where to display captions and request overlay access. */
@Composable
internal fun SubtitleOverlaySettings(store: AppStore, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val personal by store.data.collectAsStateWithLifecycle()
    val mode = personal.subtitleOverlayMode
    var permissionMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // The settings screen can return RESULT_CANCELED even when access was granted.
        if (Settings.canDrawOverlays(context)) {
            store.setSubtitleOverlayMode(SubtitleOverlayMode.SYSTEM)
            permissionMessage = null
        } else {
            permissionMessage = "跨应用字幕需要允许 Otoha 显示在其他应用上层。"
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("悬浮字幕", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            OptionMenu(
                label = if (mode == SubtitleOverlayMode.OFF) "已关闭" else mode.label,
                description = "悬浮字幕显示范围",
                selected = mode,
                options = overlayOptions,
                onSelect = { selection ->
                    permissionMessage = null
                    if (selection != SubtitleOverlayMode.SYSTEM || Settings.canDrawOverlays(context)) {
                        store.setSubtitleOverlayMode(selection)
                    } else {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        try {
                            permissionLauncher.launch(intent)
                        } catch (_: ActivityNotFoundException) {
                            permissionMessage = "请在系统设置中为 Otoha 开启“显示在其他应用的上层”。"
                        } catch (_: SecurityException) {
                            permissionMessage = "系统阻止了打开悬浮窗授权页面，请检查系统设置。"
                        }
                    }
                },
            )
        }
        permissionMessage?.let {
            Text(it, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}
