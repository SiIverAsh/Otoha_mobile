package io.github.otoha.ios

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction

private val secureWorkLink = Regex("""https://([a-z0-9.-]+)(/[^?#\\\s]*)(?:[?#][^\s]*)?""")
private val oneWorkPath = Regex("""/work/((?:rj)?[0-9]+)/?""")
private val productPath = Regex("""/product_id/(rj[0-9]+)(?:\.html)?/?$""")

private fun oneNumber(token: String): String? = canonicalNumber(token)
    .takeIf { it.startsWith("RJ") }?.drop(2)?.toIntOrNull()?.takeIf { it > 0 }?.toString()

private fun workReference(source: Source, id: String, restricted: Boolean = false) = Work(
    id = id, title = numberForId(id), circle = "", coverUrl = null, voices = emptyList(), tags = emptyList(),
    source = source, restricted = restricted,
)

/** Extract a validated ID only. The catalog constructs the actual request URL. */
internal fun workFromLink(input: String, mirror: String = ""): Work? {
    val link = input.trim().lowercase()
    oneNumber(link)?.let { return workReference(Source.ASMR_ONE, it) }
    val (host, path) = secureWorkLink.matchEntire(link)?.destructured ?: return null
    if (host == "asmr18.fans") {
        val id = path.removePrefix("/").removeSuffix("/")
        if (!validAsmr18Id(id)) return null
        return workReference(Source.ASMR18, id, restricted = !id.startsWith("allages/"))
    }
    if (host == "www.dlsite.com" || host == "dlsite.com") {
        val number = productPath.find(path)?.groupValues?.get(1) ?: return null
        return oneNumber(number)?.let { workReference(Source.ASMR_ONE, it) }
    }
    val known = (Catalog.DEFAULT_MIRRORS + mirror).map { it.removePrefix("https://").substringBefore('/') }
    if (host != "www.asmr.one" && known.none { it == host || it.removePrefix("api.") == host }) return null
    val token = oneWorkPath.matchEntire(path)?.groupValues?.get(1) ?: return null
    val id = oneNumber(token) ?: token.toIntOrNull()?.takeIf { it > 0 }?.toString() ?: return null
    return workReference(Source.ASMR_ONE, id)
}

@Composable
internal fun WorkLinkDialog(library: Library, open: (Work) -> Unit, dismiss: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val submit = {
        val work = workFromLink(input, library.mirror)
        when {
            work == null -> error = "请输入 RJ 号，或 ASMR.one / ASMR18 / DLsite 作品链接"
            !library.visible(work) -> error = "请先在设置中启用分级内容显示"
            else -> {
                dismiss()
                open(work)
            }
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("打开作品链接或 RJ 号") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    error = null
                },
                label = { Text("链接或 RJ 号") },
                placeholder = { Text("RJ123456 或作品链接") },
                singleLine = true,
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
            )
        },
        confirmButton = { TextButton(onClick = submit, enabled = input.isNotBlank()) { Text("打开") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
