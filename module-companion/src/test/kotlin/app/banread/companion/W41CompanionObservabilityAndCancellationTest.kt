package app.banread.companion

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.companion.internal.CompanionDatabase
import app.banread.companion.internal.CompanionResultEntity
import app.banread.companion.internal.RoomCompanionEngine
import app.banread.library.LibraryVaultFactory
import app.banread.model.ChapterOrdinal
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.DiagnosticLogSink
import app.banread.model.observability.LogLevel
import app.banread.model.registry.ProfileRegistry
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W41CompanionObservabilityAndCancellationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: CompanionDatabase
    private lateinit var vault: app.banread.model.LibraryVault
    private lateinit var engine: RoomCompanionEngine

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("w41_companion")
        val registry = ProfileRegistry.loadFromClasspath()
        vault = LibraryVaultFactory.create(context, filesRoot, registry, allowInMemory = true)
        db = CompanionDatabase.build(context, allowInMemory = true)
        val ai = AiRuntimeTestFactory.createInMemory(configDir = File(filesRoot, "ai"))
        engine = RoomCompanionEngine(
            libraryVault = vault,
            aiRuntime = ai,
            profileRegistry = registry,
            syncCoordinator = null,
            db = db,
            ownsDatabase = true,
        )
    }

    @After
    fun tearDown() {
        BanReadLog.reset()
        engine.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `corrupt cached AuditedArtifact JSON logs warning via BanReadLog`() = runTest {
        val events = mutableListOf<Pair<LogLevel, String>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    events += level to "$tag:$sanitizedMessage"
                }
            },
        )

        val workId = WorkId("W41COMP")
        db.companionDao().upsertResult(
            CompanionResultEntity(
                workId = workId.raw,
                scopeKey = "chapter:01",
                toolId = ToolId("argument_map").raw,
                promptVersion = 1,
                chapterContentSha256 = "0".repeat(64),
                artifactJson = "{corrupt-json",
                isPinned = false,
                tokenCost = 0L,
                byteSize = 13L,
                createdAtMs = 1_000L,
                lastAccessedAtMs = 1_000L,
            ),
        )

        val items = engine.listArchiveItems(workId)
        assertTrue(items.isEmpty())
        assertTrue(
            events.any {
                it.first == LogLevel.WARN &&
                    it.second.contains("RoomCompanionEngine:decode archive AuditedArtifact")
            },
        )
    }
}
