package io.github.otoha.ios

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIViewController

private const val LIBRARY_KEY = "otoha.library.v1"

/** Debug launch metadata. Missing fixtures must never fall through to a live host. */
interface CatalogPreview {
    fun response(url: String): String?
}

/** iPhone entry point. Swift forwards the AVPlayer events on the main thread. */
class OtohaApp(audio: AudioOutput, preview: CatalogPreview?) {
    private val preferences = NSUserDefaults.standardUserDefaults
    private val network = if (preview == null) CatalogNetwork() else null
    private val catalog = Catalog { url ->
        network?.fetch(url) ?: preview?.response(url) ?: throw CatalogException("离线预览不提供这项在线内容。")
    }
    private val calendar = CalendarState(catalog::requestText, Dispatchers.Default)
    private var unreadable by mutableStateOf<String?>(null)
    private val listening = Listening(audio, load()) { json ->
        if (network != null && unreadable == null) preferences.setObject(json, forKey = LIBRARY_KEY)
    }

    private fun load(): Library {
        if (network == null) return Library()
        val json = preferences.stringForKey(LIBRARY_KEY) ?: return Library()
        return try {
            Json.decodeFromString<Library>(json).also(Library::validateSettings)
        } catch (_: IllegalArgumentException) {
            // Preserve the damaged data until the user can recover it.
            unreadable = json
            Library()
        }
    }

    /** Use the presenting scene's document picker for local exports. */
    fun viewController(writer: NativeFiles): UIViewController = ComposeUIViewController {
        val theme = listening.library.theme
        LaunchedEffect(theme) { writer.setAppearance(theme.name) }
        val files = remember(writer, unreadable) {
            AppFiles(writer, unreadable) { restored ->
                // Discard transient checkpoints produced while stopping the old queue.
                preferences.setObject(Json.encodeToString(restored), forKey = LIBRARY_KEY)
                unreadable = null
            }
        }
        OtohaScreen(catalog, listening, unreadable != null, calendar, files)
    }

    /** Buffering keeps the play control active but stops the timer. */
    fun progress(positionMs: Long, durationMs: Long, playing: Boolean, audible: Boolean) =
        listening.progress(positionMs, durationMs, active = playing, audible = audible)

    /** A satisfied path allows stalled online requests to retry. */
    fun setOnline(online: Boolean) {
        listening.online = online
    }

    fun failed(message: String) = listening.fail(message)
    fun ended() = listening.ended()
    fun previous() = listening.skip(-1)
    fun next() = listening.skip(1)
    fun checkpoint() = listening.checkpoint()

    fun close() {
        listening.stop()
        network?.close()
    }
}
