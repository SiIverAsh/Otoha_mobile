package io.github.otoha.mobile

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/** Checks releases on user request and presents the system installer while visible. */
@Composable
internal fun AppUpdateSettings() {
    val context = LocalContext.current
    val application = context.applicationContext
    val sharedHttp = (application as? OtohaApplication)?.httpClient
    val installer = remember(application, sharedHttp) {
        if (sharedHttp != null) {
            UpdateInstaller(
                application,
                sharedHttp.newBuilder()
                    .followSslRedirects(false)
                    .callTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
                    .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .build(),
            )
        } else {
            UpdateInstaller(application)
        }
    }
    val model = viewModel {
        val releaseClient = if (sharedHttp != null) {
            UpdateReleaseClient(sharedHttp.newBuilder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build())
        } else {
            UpdateReleaseClient()
        }
        AppUpdateViewModel(BuildConfig.VERSION_NAME, releaseClient::check, installer::download)
    }
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.permissionResult(granted = installer.canInstall())
    }
    LaunchedEffect(state, lifecycleState) {
        val ready = state as? UpdateState.Ready ?: return@LaunchedEffect
        if (!ready.launchRequested || lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        model.installPromptOpened()
        try {
            when {
                !installer.canInstall() -> permissionLauncher.launch(installer.permissionIntent())
                ready.apk.isFile -> context.startActivity(installer.installIntent(ready.apk))
                else -> model.download()
            }
        } catch (_: ActivityNotFoundException) {
            model.installFailed("系统没有可用的安装程序或权限设置页面。")
        } catch (_: SecurityException) {
            model.installFailed("系统阻止了安装，请检查 Otoha 的安装权限。")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("版本更新", style = MaterialTheme.typography.titleMedium)
        Text("当前版本 ${model.installedVersion}", style = MaterialTheme.typography.bodyMedium)
        when (val current = state) {
            UpdateState.Idle -> {
                OtohaOutlinedButton(onClick = model::check, label = "检查更新")
            }
            UpdateState.Checking -> {
                Text("正在检查 GitHub Release…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            UpdateState.Current -> {
                Text("已是最新版本")
                OtohaOutlinedButton(onClick = model::check, label = "检查更新")
            }
            is UpdateState.CheckFailed -> {
                Text(current.message, color = MaterialTheme.colorScheme.error)
                OtohaOutlinedButton(onClick = model::check, label = "重新检查")
            }
            is UpdateState.Available -> {
                val channel = if (current.release.isPrerelease) "（预发布）" else ""
                Text("发现新版本 ${current.release.versionName}$channel")
                current.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val action = if (current.message == null) "下载并安装" else "重新下载"
                OtohaButton(onClick = model::download, label = action)
            }
            is UpdateState.Downloading -> {
                Text("正在下载安装包 ${current.percent}%")
                LinearProgressIndicator(progress = { current.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateState.Ready -> {
                Text("版本 ${current.release.versionName} 已下载")
                current.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OtohaButton(onClick = model::download, label = "继续安装")
            }
        }
    }
}
