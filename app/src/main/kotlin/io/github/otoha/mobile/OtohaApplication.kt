package io.github.otoha.mobile

import android.app.Application
import android.content.Context
import io.github.otoha.core.Asmr18Client
import io.github.otoha.core.AsmrOneClient
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceHttp
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkSummary

/** Gets the process owner shared by the playback service and its UI connection. */
internal val Context.otohaApplication: OtohaApplication
    get() = checkNotNull(applicationContext as? OtohaApplication) {
        "Playback requires OtohaApplication as the application context"
    }

class OtohaApplication : Application() {
    val store by lazy { AppStore(this) }
    internal val audioMeter = PlaybackAudioMeter()
    internal val crashReports by lazy { CrashReports(this) }
    private val http by lazy { SourceHttp() }
    private val defaultAsmrOne by lazy { AsmrOneClient(http) }
    private val asmr18 by lazy { Asmr18Client(http) }

    override fun onCreate() {
        super.onCreate()
        crashReports.install()
    }

    /** Uses the shared transport and rate limits for card metadata lookups. */
    internal suspend fun fetchWorkMetadata(work: WorkSummary): WorkMetadata? = http.getWorkMetadata(work)

    /** Each request captures an immutable mirror configuration, while sharing transport/rate limits. */
    fun source(id: SourceId): SourceClient = when (id) {
        SourceId.ASMR_ONE -> store.data.value.asmrOneApiBaseUrl.takeIf(String::isNotBlank)
            ?.let { AsmrOneClient(http, mirrors = listOf(it)) } ?: defaultAsmrOne
        SourceId.ASMR18 -> asmr18
    }
}
