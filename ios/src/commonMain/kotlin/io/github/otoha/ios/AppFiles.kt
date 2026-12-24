package io.github.otoha.ios

/** Scene-owned native services. Callbacks run on the main thread. */
interface NativeFiles {
    /** Installed marketing version. */
    val version: String

    /** Apply the selected light, dark or automatic style to system UI. */
    fun setAppearance(mode: String)

    /** Copy a local device and crash summary without library contents. */
    fun copyDiagnostics()

    /** Save a JSON document. A null message indicates cancellation. */
    fun save(json: String, backup: Boolean, completion: (message: String?) -> Unit)

    /** Protect the unreadable original before replacement. Null means success. */
    fun preserveLibrary(json: String, completion: (error: String?) -> Unit)

    /** Return either a UTF-8 document, an error, or two nulls on cancel. */
    fun readBackup(maxBytes: Int, completion: (json: String?, error: String?) -> Unit)
}

/** Keep normal writes suspended until both the archive and confirmed restore succeed. */
internal class AppFiles(
    native: NativeFiles,
    private val unreadable: String?,
    private val onRecovered: (Library) -> Unit,
) : NativeFiles by native {
    fun restore(imported: Library, apply: (Library) -> Unit, completion: (String) -> Unit) {
        if (unreadable == null) {
            apply(imported)
            completion("备份已导入")
            return
        }
        preserveLibrary(unreadable) { error ->
            if (error != null) {
                completion(error)
            } else {
                apply(imported)
                onRecovered(imported)
                completion("备份已导入，原始记录已在本机保留。")
            }
        }
    }
}
