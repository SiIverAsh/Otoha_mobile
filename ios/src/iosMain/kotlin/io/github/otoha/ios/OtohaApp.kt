package io.github.otoha.ios

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIViewController

private const val LIBRARY_KEY = "otoha.library.v1"

/** iPhone entry point. Swift forwards the AVPlayer events on the main thread. */
class OtohaApp(audio: AudioOutput, preview: String?) {
    private val preferences = NSUserDefaults.standardUserDefaults
    private val network = if (preview == null) CatalogNetwork() else null
    private val calendar = network?.let { CalendarState(it::fetch, Dispatchers.Default) }
    private val catalog = Catalog { url -> preview ?: checkNotNull(network).fetch(url) }
    private var readError = false
    private val listening = Listening(audio, load()) { json ->
        if (network != null && !readError) preferences.setObject(json, forKey = LIBRARY_KEY)
    }

    private fun load(): Library {
        if (network == null) return Library()
        val json = preferences.stringForKey(LIBRARY_KEY) ?: return Library()
        return try {
            Json.decodeFromString<Library>(json)
        } catch (error: SerializationException) {
            // Preserve the damaged data until the user can recover it.
            readError = true
            Library()
        }
    }

    fun viewController(): UIViewController = ComposeUIViewController {
        OtohaScreen(catalog, listening, readError, calendar)
    }

    fun progress(positionMs: Long, durationMs: Long, playing: Boolean) =
        listening.progress(positionMs, durationMs, playing)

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
