package io.github.otoha.mobile

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.otoha.core.Asmr18Client
import io.github.otoha.core.AsmrOneClient
import io.github.otoha.core.GoogleTranslateClient
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceHttp
import io.github.otoha.core.SourceId
import io.github.otoha.core.SubtitleParser
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkSummary
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Gets the process owner shared by the playback service and its UI connection. */
internal val Context.otohaApplication: OtohaApplication
    get() = checkNotNull(applicationContext as? OtohaApplication) {
        "Playback requires OtohaApplication as the application context"
    }

class OtohaApplication : Application(), ImageLoaderFactory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }
    val store by lazy {
        AppStore(
            this,
            personalWriteExecutor = AppStore.personalWriter,
            asyncLifecycleCheckpoints = true,
        )
    }
    internal val autoBackup by lazy { AutoBackupManager(this, store) }
    internal val audioMeter = PlaybackAudioMeter()
    internal val crashReports by lazy { CrashReports(this) }
    internal val http by lazy { SourceHttp(httpClient) }
    internal val translator by lazy { GoogleTranslateClient(httpClient) }
    internal val subtitles = PlaybackSubtitles { subtitle, source ->
        val content = http.getSubtitle(subtitle.url, source)
        withContext(Dispatchers.Default) { SubtitleParser.parse(content, subtitle.format) }
    }
    private val defaultAsmrOne by lazy { AsmrOneClient(http) }
    private val asmr18 by lazy {
        Asmr18Client(
            http = http,
            fallbackAsmrOne = { source(SourceId.ASMR_ONE) as? AsmrOneClient },
        )
    }

    override fun onCreate() {
        super.onCreate()
        crashReports.install()
        // Prewarm persisted preferences and crash state off the main thread before MainActivity.onCreate.
        appScope.launch {
            crashReports.prewarm()
            store.data.value
        }
        autoBackup.start(appScope)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            httpClient.newBuilder()
                .callTimeout(25, TimeUnit.SECONDS)
                .build()
        }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(128L * 1024 * 1024)
                .build()
        }
        .crossfade(120)
        .allowRgb565(true)
        .build()

    /** Uses the shared transport and rate limits for card metadata lookups. */
    internal suspend fun fetchWorkMetadata(work: WorkSummary): WorkMetadata? = http.getWorkMetadata(work)

    internal suspend fun fetchWorkReleaseDate(work: WorkSummary): String? = http.getAsmr18ReleaseDate(work)

    /** Each request captures an immutable mirror configuration, while sharing transport/rate limits. */
    fun source(id: SourceId): SourceClient = when (id) {
        SourceId.ASMR_ONE -> store.data.value.asmrOneApiBaseUrl.takeIf(String::isNotBlank)
            ?.let { AsmrOneClient(http, mirrors = listOf(it)) } ?: defaultAsmrOne
        SourceId.ASMR18 -> asmr18
    }
}
