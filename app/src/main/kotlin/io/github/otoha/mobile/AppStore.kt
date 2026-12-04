package io.github.otoha.mobile

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.WorkSummary
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val appJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private const val TAG_CLICK_INTERVAL_MS = 24 * 60 * 60 * 1_000L
private const val MAX_RECENT_TAG_CLICKS = 100

/** A tag explicitly selected by the listener and its wall-clock timestamp. */
@Serializable
data class TagClick(val tag: FacetValue, val clickedAtMs: Long)

@Serializable
data class PersonalData(
    val version: Int = 1,
    val favorites: List<WorkSummary> = emptyList(),
    val recent: List<WorkSummary> = emptyList(),
    val snapshot: PlaybackSnapshot? = null,
    val showRestricted: Boolean = false,
    val asmrOneApiBaseUrl: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val listeningTimeMs: Long = 0L,
    val recentTagClicks: List<TagClick> = emptyList(),
)

/** A small versioned, atomically replaced private store. Media bytes are never persisted. */
class AppStore(
    context: Context,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
) {
    private val file = AtomicFile(File(context.filesDir, "personal-data.json"))
    private val mutableData = MutableStateFlow(read())
    val data = mutableData.asStateFlow()
    private val mutableIncognito = MutableStateFlow(false)
    val incognito = mutableIncognito.asStateFlow()
    private val mutableSleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    internal val sleepTimer = mutableSleepTimer.asStateFlow()
    private val recording = RecordingPolicy()
    private var listeningSinceMs: Long? = null
    private var unsavedListeningMs = 0L

    private fun read(): PersonalData = runCatching {
        file.openRead().bufferedReader().use { appJson.decodeFromString<PersonalData>(it.readText()) }
    }.getOrDefault(PersonalData())

    @Synchronized
    private fun update(transform: (PersonalData) -> PersonalData) {
        val updated = transform(mutableData.value)
        val stream = file.startWrite()
        try {
            stream.write(appJson.encodeToString(updated).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
            mutableData.value = updated
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun toggleFavorite(work: WorkSummary) = update { data ->
        data.copy(favorites = if (data.favorites.any { it.ref.key == work.ref.key })
            data.favorites.filterNot { it.ref.key == work.ref.key } else listOf(work) + data.favorites)
    }

    /** Keeps at most one recommendation signal per source tag within 24 hours. */
    fun recordTagClick(tag: FacetValue) = recordTagClicks(listOf(tag))

    /** Records tags applied together in one write. */
    @Synchronized
    internal fun recordTagClicks(tags: List<FacetValue>) {
        if (tags.isEmpty() || mutableIncognito.value) return
        val nowMs = currentTimeMillis()
        val recentKeys = mutableData.value.recentTagClicks
            .filter { nowMs - it.clickedAtMs in 0L until TAG_CLICK_INTERVAL_MS }
            .mapTo(mutableSetOf()) { it.tag.key }
        val newClicks = tags.filter { it.kind == FacetKind.TAG && recentKeys.add(it.key) }
            .map { TagClick(it, nowMs) }
        if (newClicks.isEmpty()) return

        try {
            update { data ->
                val clicks = (newClicks.asReversed() + data.recentTagClicks).take(MAX_RECENT_TAG_CLICKS)
                data.copy(recentTagClicks = clicks)
            }
        } catch (error: IOException) {
            Log.w("AppStore", "Could not save a tag click", error)
        }
    }

    fun setRestricted(value: Boolean) = update { it.copy(showRestricted = value) }
    fun setThemeMode(value: ThemeMode) = update { it.copy(themeMode = value) }
    fun setAsmrOneApiBaseUrl(raw: String) {
        val normalized = MirrorSettings.normalize(raw)
        update { it.copy(asmrOneApiBaseUrl = normalized) }
    }
    @Synchronized
    fun setIncognito(value: Boolean) {
        recording.setIncognito(value)
        mutableIncognito.value = value
        if (value) finishListening()
    }
    @Synchronized
    fun beginPlayback(): String {
        finishListening()
        return recording.beginPlayback()
    }
    @Synchronized
    fun continuePlayback(previousToken: String?): String? =
        recording.replacePlayback(previousToken)?.also { finishListening() }
    internal fun setSleepTimer(timer: SleepTimer) {
        mutableSleepTimer.value = timer
    }

    internal fun clearSleepTimer(timer: SleepTimer): Boolean =
        mutableSleepTimer.compareAndSet(timer, SleepTimer.Off)

    /** Records elapsed playback time and the resume position in the same checkpoint. */
    @Synchronized
    fun savePlayback(snapshot: PlaybackSnapshot?, queueToken: String?, isPlaying: Boolean) {
        val canRecord = recording.canRecord(queueToken)
        writeCheckpoint(snapshot.takeIf { canRecord }, isPlaying = isPlaying && canRecord)
    }

    private fun finishListening() = writeCheckpoint(snapshot = null, isPlaying = false)

    private fun writeCheckpoint(snapshot: PlaybackSnapshot?, isPlaying: Boolean) {
        val nowMs = elapsedRealtime()
        listeningSinceMs?.let { unsavedListeningMs += nowMs - it }
        listeningSinceMs = nowMs.takeIf { isPlaying }
        if (unsavedListeningMs == 0L && snapshot == null) return

        try {
            update { data ->
                val totalMs = data.listeningTimeMs + unsavedListeningMs
                if (snapshot == null) data.copy(listeningTimeMs = totalMs)
                else data.copy(
                    listeningTimeMs = totalMs,
                    snapshot = snapshot,
                    recent = (listOf(snapshot.work) + data.recent.filterNot { it.ref.key == snapshot.work.ref.key }).take(100),
                )
            }
            unsavedListeningMs = 0L
        } catch (error: IOException) {
            Log.e("AppStore", "Could not save the playback checkpoint", error)
        }
    }

    @Synchronized
    fun clearHistory() {
        recording.revoke()
        listeningSinceMs = null
        unsavedListeningMs = 0L
        update { it.copy(snapshot = null, recent = emptyList(), listeningTimeMs = 0L, recentTagClicks = emptyList()) }
    }
}
