package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.library.LibraryVaultFactory
import app.banread.model.BookRendererPort
import app.banread.model.CrossBookHit
import app.banread.model.DesktopBookSummary
import app.banread.model.DesktopBridgePort
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.NoteLogEntry
import app.banread.model.OutboxTicket
import app.banread.model.ReadingAnchor
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.DiagnosticLogSink
import app.banread.model.observability.LogLevel
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ReaderEngineFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.Closeable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W41SyncObservabilityAndCancellationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        BanReadLog.reset()
    }

    @Test
    fun `DefaultSyncCoordinator rethrows CancellationException and logs sanitized failure events`() = runTest {
        val events = mutableListOf<Triple<LogLevel, String, String?>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    events += Triple(level, "$tag:$sanitizedMessage", sanitizedError)
                }
            },
        )

        val filesRoot = tempFolder.newFolder("w41_sync_obs")
        val vault = LibraryVaultFactory.create(context, filesRoot, ProfileRegistry.loadFromClasspath(), allowInMemory = true)
        val noopRenderer = object : BookRendererPort {
            private val flow = MutableSharedFlow<ReadingAnchor>()
            override val locationEvents: Flow<ReadingAnchor> = flow.asSharedFlow()
            override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
            override suspend fun navigate(anchor: ReadingAnchor) = Unit
            override suspend fun updateStyles(cssPayload: String) = Unit
            override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
        }
        val reader = ReaderEngineFactory.create(
            context = context,
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = noopRenderer,
            deviceId = DeviceId("sync-w41"),
            allowInMemory = true,
        )
        val cancellingBridge = object : DesktopBridgePort {
            override suspend fun checkHealth(token: String, baseUrl: String): Boolean =
                throw CancellationException("health cancelled")

            override suspend fun fetchCatalog(token: String, baseUrl: String, query: String?): List<DesktopBookSummary> =
                emptyList()

            override suspend fun fetchOutbox(token: String, baseUrl: String): List<OutboxTicket> = emptyList()
            override suspend fun downloadBundleStream(token: String, baseUrl: String, workId: WorkId, destFile: String, resumeOffset: Long): Flow<Long> = emptyFlow()
            override suspend fun ackOutbox(token: String, baseUrl: String, ticketIds: List<String>) = Unit
            override suspend fun searchRelated(token: String, baseUrl: String, excludeWorkId: WorkId, query: String, sourceText: String?): List<CrossBookHit> = emptyList()
            override suspend fun pushProgressShard(token: String, baseUrl: String, shard: DeviceProgressShard) = Unit
        }
        val coord = SyncCoordinatorTestFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = reader,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("sync-w41"),
            desktopBridge = cancellingBridge,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        try {
            val pairToken = "desktopPairSecret998877"
            val pairUri = "bc-pair://v1?base=http://192.168.1.50:8765&token=$pairToken"
            assertTrue(coord.pairDesktopViaQr(pairUri).isSuccess)

            var cancelled = false
            try {
                coord.checkDesktopHealth()
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue("checkDesktopHealth must rethrow CancellationException", cancelled)

            val badRes = coord.pairDesktopViaQr("bc-pair://v1?base=not-a-url&token=$pairToken")
            assertTrue(badRes.isFailure)
            assertTrue(events.any { it.first == LogLevel.WARN && it.second.contains("DefaultSyncCoordinator:pairDesktopViaQr") })
            assertTrue(events.none { it.second.contains(pairToken) || (it.third?.contains(pairToken) == true) })
        } finally {
            (reader as? Closeable)?.close()
            (vault as? Closeable)?.close()
        }
    }
}
