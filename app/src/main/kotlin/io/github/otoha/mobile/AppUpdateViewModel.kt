package io.github.otoha.mobile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class CheckFailed(val message: String) : UpdateState
    data class Available(val release: UpdateRelease, val message: String? = null) : UpdateState
    data class Downloading(val release: UpdateRelease, val percent: Int) : UpdateState
    data class Ready(
        val release: UpdateRelease,
        val apk: File,
        val launchRequested: Boolean,
        val message: String? = null,
    ) : UpdateState
}

/** Keeps an active update across settings navigation and activity recreation. */
internal class AppUpdateViewModel(
    val installedVersion: String,
    private val checkRelease: suspend (String) -> UpdateRelease?,
    private val downloadApk: suspend (UpdateRelease, (Int) -> Unit) -> File,
) : ViewModel() {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutableState.asStateFlow()

    fun check() {
        when (mutableState.value) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Ready -> return
            else -> Unit
        }
        mutableState.value = UpdateState.Checking
        viewModelScope.launch {
            try {
                val release = checkRelease(installedVersion)
                mutableState.value = release?.let { UpdateState.Available(it) } ?: UpdateState.Current
            } catch (error: IOException) {
                mutableState.value = UpdateState.CheckFailed(error.userMessage("无法检查更新"))
            }
        }
    }

    fun download() {
        val release = when (val current = mutableState.value) {
            is UpdateState.Available -> current.release
            is UpdateState.Ready -> current.release
            else -> return
        }
        mutableState.value = UpdateState.Downloading(release, 0)
        viewModelScope.launch {
            try {
                val apk = downloadApk(release) { percent ->
                    mutableState.value = UpdateState.Downloading(release, percent)
                }
                mutableState.value = UpdateState.Ready(release, apk, launchRequested = true)
            } catch (error: IOException) {
                mutableState.value = UpdateState.Available(release, error.userMessage("下载失败"))
            }
        }
    }

    fun installPromptOpened() {
        val ready = mutableState.value as? UpdateState.Ready ?: return
        mutableState.value = ready.copy(launchRequested = false, message = null)
    }

    fun permissionResult(granted: Boolean) {
        val ready = mutableState.value as? UpdateState.Ready ?: return
        mutableState.value = ready.copy(
            launchRequested = granted,
            message = if (granted) null else "请在系统设置中允许 Otoha 安装应用，再点「继续安装」。",
        )
    }

    fun installFailed(message: String) {
        val ready = mutableState.value as? UpdateState.Ready ?: return
        mutableState.value = ready.copy(launchRequested = false, message = message)
    }

    private fun IOException.userMessage(fallback: String): String = when (this) {
        is UnknownHostException -> "无法连接 GitHub，请检查网络后重试。"
        is SocketTimeoutException -> "连接超时，请稍后重试。"
        else -> localizedMessage ?: fallback
    }
}
