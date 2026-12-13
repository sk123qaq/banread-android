package app.banread.app

import android.app.Application
import app.banread.app.di.BanReadAppContainer
import app.banread.app.diagnostics.FileDiagnosticLogSink
import app.banread.model.observability.BanReadLog
import app.banread.sync.SyncCoordinatorFactory
import java.io.File

class BanReadApplication : Application() {
    @Volatile
    lateinit var diagnosticLogSink: FileDiagnosticLogSink
        private set

    val container: BanReadAppContainer by lazy {
        val sink = if (::diagnosticLogSink.isInitialized) {
            diagnosticLogSink
        } else {
            createDiagnosticSink().also {
                diagnosticLogSink = it
                BanReadLog.install(it)
            }
        }
        BanReadAppContainer(this, providedDiagnosticLogSink = sink)
    }

    override fun onCreate() {
        super.onCreate()
        val sink = createDiagnosticSink()
        diagnosticLogSink = sink
        BanReadLog.install(sink)
        SyncCoordinatorFactory.registerBackgroundSyncProvider { ctx ->
            (ctx.applicationContext as? BanReadApplication)?.container?.syncCoordinator
        }
    }

    override fun onTerminate() {
        container.close()
        super.onTerminate()
    }

    private fun createDiagnosticSink(): FileDiagnosticLogSink = FileDiagnosticLogSink(
        diagnosticsRoot = File(File(filesDir, "banread"), "diagnostics"),
        isDebugBuild = BuildConfig.DEBUG,
    )
}
