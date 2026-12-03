package app.banread.companion

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeFactory
import app.banread.companion.internal.ChapterDigestEntity
import app.banread.companion.internal.CompanionDatabase
import app.banread.companion.internal.CompanionResultEntity
import app.banread.companion.internal.QaThreadEntity
import app.banread.companion.internal.RoomCompanionEngine
import app.banread.library.LibraryVaultFactory
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
class CompanionEngineDeleteWorkTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var db: CompanionDatabase
    private lateinit var vault: app.banread.model.LibraryVault
    private lateinit var engine: RoomCompanionEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("comp_del")
        val registry = ProfileRegistry.loadFromClasspath()
        vault = LibraryVaultFactory.create(context, filesRoot, registry, allowInMemory = true)
        db = CompanionDatabase.build(context, allowInMemory = true)
        val ai = AiRuntimeFactory.createInMemory(configDir = File(filesRoot, "ai"))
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
        engine.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `deleteWorkData purges results, digests, and qa threads only for deleted workId`() = runTest {
        val dao = db.companionDao()
        val w1 = WorkId("B8001")
        val w2 = WorkId("B8002")

        for (work in listOf(w1, w2)) {
            dao.upsertResult(
                CompanionResultEntity(
                    workId = work.raw,
                    scopeKey = "chapter:01",
                    toolId = "argument_map",
                    promptVersion = 1,
                    chapterContentSha256 = "a".repeat(64),
                    artifactJson = "{}",
                    tokenCost = 100L,
                    byteSize = 2L,
                    isPinned = false,
                    createdAtMs = 1000L,
                    lastAccessedAtMs = 1000L,
                ),
            )
            dao.upsertChapterDigest(
                ChapterDigestEntity(
                    workId = work.raw,
                    ordinal = 1,
                    chapterTitle = "第一章",
                    chapterContentSha256 = "a".repeat(64),
                    digestText = "摘要",
                    anchorBlockIdsJson = "[]",
                    updatedAtMs = 1000L,
                ),
            )
            dao.insertQaTurn(
                QaThreadEntity(
                    threadId = "t1",
                    workId = work.raw,
                    scopeKey = "chapter:01",
                    turnIndex = 0,
                    role = "user",
                    content = "测试提问",
                    createdAtMs = 1000L,
                ),
            )
        }

        engine.deleteWorkData(w1)

        assertTrue(dao.getResultsForWork(w1.raw).isEmpty())
        assertTrue(dao.getChapterDigests(w1.raw).isEmpty())
        assertTrue(dao.getAllQaTurnsForWork(w1.raw).isEmpty())

        assertEquals(1, dao.getResultsForWork(w2.raw).size)
        assertEquals(1, dao.getChapterDigests(w2.raw).size)
        assertEquals(1, dao.getAllQaTurnsForWork(w2.raw).size)
    }
}
