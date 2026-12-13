package app.banread.app.di

import android.content.Context
import app.banread.ai.AiRuntimeFactory
import app.banread.ai.TinkKeystoreVaultAdapter
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.banread.app.BuildConfig
import app.banread.app.data.AppPreferencesPort
import app.banread.app.data.SharedPrefsAppPreferencesStore
import app.banread.app.diagnostics.FileDiagnosticLogSink
import app.banread.app.reader.FoliateReflowSurfaceController
import app.banread.app.reader.PdfSurfaceController
import app.banread.app.reader.PdfiumSurfaceController
import app.banread.app.reader.ReflowSurfaceController
import app.banread.app.reader.VizHostController
import app.banread.app.reader.WebViewVizHostController
import app.banread.companion.CompanionEngineFactory
import app.banread.library.LibraryVaultFactory
import app.banread.model.AiRuntime
import app.banread.model.CompanionEngine
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.ReaderEngine
import app.banread.model.SecretVaultPort
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.FontManager
import app.banread.reader.PdfiumPageAdapter
import app.banread.reader.ReaderEngineFactory
import app.banread.sync.DefaultSyncCoordinator
import app.banread.sync.ShareCoordinator
import app.banread.sync.SyncCoordinatorFactory
import app.banread.viz.WebViewVizHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import okhttp3.OkHttpClient

class BanReadAppContainer(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    providedDiagnosticLogSink: FileDiagnosticLogSink? = null,
    private val progressFlusher: (suspend () -> Unit)? = null,
) : Closeable {
    private val appContext: Context = context.applicationContext ?: context
    private val warmupScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val flushMutex = Mutex()
    private val lifecycleObserverRegistered = AtomicBoolean(false)
    @Volatile
    private var processLifecycleObserver: DefaultLifecycleObserver? = null

    val sharedHttpClient: OkHttpClient by lazy { OkHttpClient.Builder().build() }

    init {
        registerProcessLifecycleFlush()
    }

    private fun registerProcessLifecycleFlush() {
        if (!lifecycleObserverRegistered.compareAndSet(false, true)) return
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                flushPendingProgressAsync()
            }
        }
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(observer)
            processLifecycleObserver = observer
        } catch (ex: IllegalStateException) {
            BanReadLog.w("BanReadAppContainer", "Failed to register ProcessLifecycleOwner observer", ex)
            lifecycleObserverRegistered.set(false)
        }
    }

    private val profileRegistryInitialized = AtomicBoolean(false)
    private val libraryVaultInitialized = AtomicBoolean(false)
    private val fontManagerInitialized = AtomicBoolean(false)
    private val foliateAdapterInitialized = AtomicBoolean(false)
    private val pdfiumAdapterInitialized = AtomicBoolean(false)
    private val readerEngineInitialized = AtomicBoolean(false)
    private val companionEngineInitialized = AtomicBoolean(false)
    private val shareCoordinatorInitialized = AtomicBoolean(false)
    private val webViewVizHostInitialized = AtomicBoolean(false)
    private val persistedWorkSeq = ConcurrentHashMap<String, AtomicLong>()

    val filesRoot: File by lazy {
        File(appContext.filesDir, "banread").apply { mkdirs() }
    }

    val diagnosticLogSink: FileDiagnosticLogSink by lazy {
        providedDiagnosticLogSink ?: FileDiagnosticLogSink(
            diagnosticsRoot = File(filesRoot, "diagnostics"),
            isDebugBuild = BuildConfig.DEBUG,
        )
    }

    val appPreferences: AppPreferencesPort by lazy {
        SharedPrefsAppPreferencesStore(appContext)
    }

    val deviceId: DeviceId by lazy {
        appPreferences.state.value.deviceId
    }

    val secretVault: SecretVaultPort by lazy {
        TinkKeystoreVaultAdapter(appContext)
    }

    val profileRegistry: ProfileRegistry by lazy {
        val json = appContext.assets.open("profiles.generated.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        ProfileRegistry.fromJson(json).also {
            profileRegistryInitialized.set(true)
        }
    }

    val libraryVault: LibraryVault by lazy {
        LibraryVaultFactory.create(
            context = appContext,
            filesRoot = filesRoot,
            profileRegistry = profileRegistry,
            allowInMemory = false,
        ).also {
            libraryVaultInitialized.set(true)
        }
    }

    val fontManager: FontManager by lazy {
        ReaderEngineFactory.createFontManager(
            context = appContext,
            filesRoot = filesRoot,
            allowInMemory = false,
        ).also {
            fontManagerInitialized.set(true)
        }
    }

    val foliateWebAdapter: FoliateWebAdapter by lazy {
        FoliateWebAdapter(appContext, filesRoot).also {
            it.setPaginationMode(appPreferences.state.value.paginationMode)
            foliateAdapterInitialized.set(true)
        }
    }

    val pdfiumPageAdapter: PdfiumPageAdapter by lazy {
        PdfiumPageAdapter().also {
            pdfiumAdapterInitialized.set(true)
        }
    }

    val reflowSurfaceController: ReflowSurfaceController by lazy {
        FoliateReflowSurfaceController(foliateWebAdapter)
    }

    val pdfSurfaceController: PdfSurfaceController by lazy {
        PdfiumSurfaceController(pdfiumPageAdapter)
    }

    val readerEngine: ReaderEngine by lazy {
        ReaderEngineFactory.create(
            context = appContext,
            filesRoot = filesRoot,
            libraryVault = libraryVault,
            reflowRendererPort = foliateWebAdapter,
            pdfRendererPort = pdfiumPageAdapter,
            deviceId = deviceId,
            allowInMemory = false,
            fontManager = fontManager,
            onLocalWorkStatePersisted = { workId ->
                persistedWorkSeq.computeIfAbsent(workId.raw) { AtomicLong(0L) }.incrementAndGet()
                syncCoordinator.scheduleWorkSync(workId)
            },
        ).also {
            readerEngineInitialized.set(true)
        }
    }

    val aiRuntime: AiRuntime by lazy {
        AiRuntimeFactory.create(
            context = appContext,
            secretVault = secretVault,
            baseHttpClient = sharedHttpClient,
        )
    }

    val syncCoordinator: DefaultSyncCoordinator by lazy {
        SyncCoordinatorFactory.create(
            context = appContext,
            filesRoot = filesRoot,
            libraryVault = libraryVault,
            readerEngine = readerEngine,
            companionEngineProvider = { companionEngine },
            secretVault = secretVault,
            deviceId = deviceId,
            baseHttpClient = sharedHttpClient,
        ).also { coord ->
            appPreferences.state.value.deviceName.takeIf { it.isNotBlank() }?.let {
                warmupScope.launch { coord.updateDeviceName(it) }
            }
        }
    }

    val companionEngine: CompanionEngine by lazy {
        CompanionEngineFactory.create(
            libraryVault = libraryVault,
            aiRuntime = aiRuntime,
            profileRegistry = profileRegistry,
            syncCoordinator = syncCoordinator,
            context = appContext,
            filesRoot = filesRoot,
            allowInMemoryDb = false,
        ).also {
            companionEngineInitialized.set(true)
        }
    }

    val shareCoordinator: ShareCoordinator by lazy {
        SyncCoordinatorFactory.createShareCoordinator(
            context = appContext,
            filesRoot = filesRoot,
            libraryVault = libraryVault,
            readerEngine = readerEngine,
            companionEngine = companionEngine,
            secretVault = secretVault,
            deviceId = deviceId,
            syncCoordinator = syncCoordinator,
            baseHttpClient = sharedHttpClient,
        ).also {
            shareCoordinatorInitialized.set(true)
        }
    }

    val webViewVizHost: WebViewVizHost by lazy {
        WebViewVizHost(appContext).also {
            webViewVizHostInitialized.set(true)
        }
    }

    val vizHostController: VizHostController by lazy {
        WebViewVizHostController(webViewVizHost)
    }

    fun warmupOnBackground() {
        warmupScope.launch {
            appPreferences
            profileRegistry
            libraryVault
            runCatchingCancellable { ShareCoordinator.pruneExpiredShareExports(filesRoot) }
                .logFailure("BanReadAppContainer", "pruneExpiredShareExports")
        }
    }

    suspend fun purgeDeletedWorkState(workId: WorkId) {
        runCatchingCancellable { readerEngine.deleteWorkState(workId) }
            .logFailure("BanReadAppContainer", "purgeDeletedWorkState readerEngine workId=${workId.raw}")
        runCatchingCancellable { companionEngine.deleteWorkData(workId) }
            .logFailure("BanReadAppContainer", "purgeDeletedWorkState companionEngine workId=${workId.raw}")
        runCatchingCancellable { syncCoordinator.purgeWorkSyncState(workId) }
            .logFailure("BanReadAppContainer", "purgeDeletedWorkState syncCoordinator workId=${workId.raw}")
    }

    fun bookshelfDepsIfReady(): Pair<LibraryVault, ProfileRegistry>? {
        if (!libraryVaultInitialized.get() || !profileRegistryInitialized.get()) {
            return null
        }
        return libraryVault to profileRegistry
    }

    suspend fun awaitBookshelfDeps(): Pair<LibraryVault, ProfileRegistry> = withContext(Dispatchers.IO) {
        libraryVault to profileRegistry
    }

    fun flushPendingProgressAsync() {
        warmupScope.launch {
            try {
                flushMutex.withLock {
                    val flush = progressFlusher
                    if (flush != null) {
                        flush()
                    } else if (readerEngineInitialized.get()) {
                        readerEngine.flushPendingProgress()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                BanReadLog.w("BanReadAppContainer", "flushPendingProgressAsync failed", ex)
            }
        }
    }

    fun flushPendingProgressAsyncIfInitialized() {
        if (readerEngineInitialized.get() || progressFlusher != null) flushPendingProgressAsync()
    }

    suspend fun flushPendingProgressIfInitialized() {
        if (readerEngineInitialized.get()) {
            flushMutex.withLock { readerEngine.flushPendingProgress() }
        }
    }

    fun scheduleExitSync(workId: WorkId) {
        warmupScope.launch {
            val counter = persistedWorkSeq.computeIfAbsent(workId.raw) { AtomicLong(0L) }
            val seqBefore = counter.get()
            runCatchingCancellable { readerEngine.flushPendingProgress() }
                .logFailure("BanReadAppContainer", "scheduleExitSync flushPendingProgress workId=${workId.raw}")
            if (counter.get() == seqBefore) {
                runCatchingCancellable { syncCoordinator.scheduleWorkSync(workId) }
                    .logFailure("BanReadAppContainer", "scheduleExitSync scheduleWorkSync workId=${workId.raw}")
            }
        }
    }

    fun releaseActivityViews() {
        if (foliateAdapterInitialized.get()) {
            runCatching { foliateWebAdapter.destroyPooledWebView() }
                .logFailure("BanReadAppContainer", "releaseActivityViews destroyPooledWebView")
        }
        if (webViewVizHostInitialized.get()) {
            runCatching { webViewVizHost.release() }
                .logFailure("BanReadAppContainer", "releaseActivityViews webViewVizHost")
        }
    }

    override fun close() {
        processLifecycleObserver?.let { observer ->
            try {
                ProcessLifecycleOwner.get().lifecycle.removeObserver(observer)
            } catch (ex: IllegalStateException) {
                BanReadLog.w("BanReadAppContainer", "Failed to remove ProcessLifecycleOwner observer", ex)
            }
        }
        processLifecycleObserver = null
        lifecycleObserverRegistered.set(false)
        warmupScope.cancel()
        if (shareCoordinatorInitialized.get()) {
            runCatching { shareCoordinator.close() }.logFailure("BanReadAppContainer", "close shareCoordinator")
        }
        if (webViewVizHostInitialized.get()) {
            runCatching { webViewVizHost.release() }.logFailure("BanReadAppContainer", "close webViewVizHost")
        }
        if (foliateAdapterInitialized.get()) {
            runCatching { foliateWebAdapter.destroyPooledWebView() }.logFailure("BanReadAppContainer", "close foliateWebAdapter")
        }
        if (pdfiumAdapterInitialized.get()) {
            runCatching { pdfiumPageAdapter.close() }.logFailure("BanReadAppContainer", "close pdfiumPageAdapter")
        }
        if (readerEngineInitialized.get()) {
            runCatching { (readerEngine as? Closeable)?.close() }.logFailure("BanReadAppContainer", "close readerEngine")
        }
        if (fontManagerInitialized.get()) {
            runCatching { fontManager.close() }.logFailure("BanReadAppContainer", "close fontManager")
        }
        if (companionEngineInitialized.get()) {
            runCatching { (companionEngine as? Closeable)?.close() }.logFailure("BanReadAppContainer", "close companionEngine")
        }
        if (libraryVaultInitialized.get()) {
            runCatching { (libraryVault as? Closeable)?.close() }.logFailure("BanReadAppContainer", "close libraryVault")
        }
    }
}
