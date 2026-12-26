package io.github.otoha.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class AutoBackupState(
    val enabled: Boolean = false,
    val folderUri: String? = null,
    val folderName: String? = null,
    val lastBackupMs: Long = 0L,
    val lastError: String? = null,
)

/** Pure naming/retention rules, kept separate from SAF so they stay testable. */
internal object AutoBackupPolicy {
    const val LATEST_NAME = "otoha-auto-backup.json"
    const val KEEP_SNAPSHOTS = 7
    private val snapshotPattern = Regex("""otoha-backup-(\d{4}-\d{2}-\d{2})\.json""")

    fun snapshotName(date: LocalDate): String = "otoha-backup-$date.json"

    /** Dated snapshots beyond the newest [keep], oldest first. Other files are never touched. */
    fun snapshotsToPrune(names: Collection<String>, keep: Int = KEEP_SNAPSHOTS): List<String> =
        names.filter { snapshotPattern.matches(it) }
            .sortedDescending()
            .drop(keep)
            .reversed()

    fun contentHash(encoded: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(encoded.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/**
 * Writes the same restorable backup as manual export into a user-chosen
 * folder (SAF tree), so it survives uninstall. Personal data itself stays
 * out of cloud backup; the folder is the user's explicit choice.
 */
internal class AutoBackupManager(
    private val context: Context,
    private val store: AppStore,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(readState())
    val state = mutableState.asStateFlow()
    private val backupMutex = Mutex()
    private var scheduleJob: Job? = null
    private var pendingSinceMs: Long? = null

    private fun readState(): AutoBackupState = AutoBackupState(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        folderUri = prefs.getString(KEY_FOLDER_URI, null),
        folderName = prefs.getString(KEY_FOLDER_NAME, null),
        lastBackupMs = prefs.getLong(KEY_LAST_BACKUP_MS, 0L),
        lastError = prefs.getString(KEY_LAST_ERROR, null),
    )

    private fun publish(transform: (AutoBackupState) -> AutoBackupState) {
        val updated = transform(mutableState.value)
        prefs.edit()
            .putBoolean(KEY_ENABLED, updated.enabled)
            .putString(KEY_FOLDER_URI, updated.folderUri)
            .putString(KEY_FOLDER_NAME, updated.folderName)
            .putLong(KEY_LAST_BACKUP_MS, updated.lastBackupMs)
            .putString(KEY_LAST_ERROR, updated.lastError)
            .apply()
        mutableState.value = updated
    }

    fun setEnabled(enabled: Boolean) = publish { it.copy(enabled = enabled) }

    /** Takes a persistable grant so backups keep working across restarts. */
    fun setFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure { Log.w(TAG, "Could not persist backup folder permission", it) }
        publish {
            it.copy(
                folderUri = uri.toString(),
                folderName = folderDisplayName(uri),
                lastError = null,
            )
        }
    }

    /**
     * Backs up shortly after personal data changes: 30s after the last
     * change, but at most 5 minutes after the first pending one, so
     * continuous playback progress cannot postpone it forever.
     */
    fun start(scope: CoroutineScope) {
        scope.launch {
            store.data.collect {
                if (!mutableState.value.enabled || mutableState.value.folderUri == null) return@collect
                val now = nowMs()
                val since = pendingSinceMs ?: now.also { pendingSinceMs = it }
                val waitMs = minOf(DEBOUNCE_MS, (since + MAX_DELAY_MS - now).coerceAtLeast(0L))
                scheduleJob?.cancel()
                scheduleJob = launch {
                    delay(waitMs)
                    pendingSinceMs = null
                    backupNow()
                }
            }
        }
    }

    /** Writes latest + today's snapshot unless nothing changed since the last backup. */
    suspend fun backupNow(force: Boolean = false): Boolean = backupMutex.withLock {
        val current = mutableState.value
        val treeUri = current.folderUri?.let(Uri::parse) ?: return false
        withContext(Dispatchers.IO) {
            try {
                val data = store.data.value
                // Hash without the export timestamp so unchanged data is skipped.
                val hash = AutoBackupPolicy.contentHash(
                    PersonalDataBackupCodec.encode(data, nowMs = 0L))
                val children = listChildren(treeUri)
                val snapshotName = AutoBackupPolicy.snapshotName(today())
                val hashChanged = hash != prefs.getString(KEY_LAST_HASH, null)
                val snapshotMissing = children.none { it.name == snapshotName }
                if (!force && !hashChanged && !snapshotMissing) return@withContext false
                val encoded = PersonalDataBackupCodec.encode(data, nowMs = nowMs())
                if (force || hashChanged) {
                    writeChild(treeUri, children, AutoBackupPolicy.LATEST_NAME, encoded)
                }
                if (snapshotMissing) {
                    writeChild(treeUri, children, snapshotName, encoded)
                }
                pruneSnapshots(treeUri, children.map { it.name } + snapshotName)
                prefs.edit().putString(KEY_LAST_HASH, hash).apply()
                publish { it.copy(lastBackupMs = nowMs(), lastError = null) }
                true
            } catch (error: Exception) {
                Log.w(TAG, "Auto backup failed", error)
                publish { it.copy(lastError = error.message ?: error.javaClass.simpleName) }
                false
            }
        }
    }

    private data class Child(val documentId: String, val name: String)

    private fun listChildren(treeUri: Uri): List<Child> {
        val treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        val children = mutableListOf<Child>()
        context.contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                children += Child(id, name)
            }
        } ?: throw IOException("无法读取备份文件夹")
        return children
    }

    private fun writeChild(treeUri: Uri, children: List<Child>, name: String, content: String) {
        val existing = children.firstOrNull { it.name == name }
        val documentUri = if (existing != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.documentId)
        } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            DocumentsContract.createDocument(
                context.contentResolver, parentUri, "application/json", name)
                ?: throw IOException("无法在备份文件夹创建 $name")
        }
        context.contentResolver.openOutputStream(documentUri, "wt")?.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        } ?: throw IOException("无法写入 $name")
    }

    private fun pruneSnapshots(treeUri: Uri, names: List<String>) {
        val stale = AutoBackupPolicy.snapshotsToPrune(names)
        if (stale.isEmpty()) return
        val children = listChildren(treeUri)
        for (name in stale) {
            val child = children.firstOrNull { it.name == name } ?: continue
            runCatching {
                DocumentsContract.deleteDocument(
                    context.contentResolver,
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId),
                )
            }.onFailure { Log.w(TAG, "Could not prune old backup $name", it) }
        }
    }

    private fun folderDisplayName(treeUri: Uri): String? = runCatching {
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        context.contentResolver.query(
            documentUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: treeUri.lastPathSegment

    private companion object {
        const val TAG = "AutoBackup"
        const val PREFS_NAME = "auto-backup"
        const val KEY_ENABLED = "enabled"
        const val KEY_FOLDER_URI = "folder_uri"
        const val KEY_FOLDER_NAME = "folder_name"
        const val KEY_LAST_BACKUP_MS = "last_backup_ms"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_LAST_HASH = "last_hash"
        const val DEBOUNCE_MS = 30_000L
        const val MAX_DELAY_MS = 5 * 60_000L
    }
}
