package app.banread.companion

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.companion.internal.CompanionDatabase
import app.banread.companion.internal.CompanionResultEntity
import app.banread.companion.internal.RoomCompanionEngine
import app.banread.library.LibraryVaultFactory
import app.banread.model.AuditedArtifact
import app.banread.model.ChapterOrdinal
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class W25CompanionArchiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: CompanionDatabase
    private lateinit var vault: app.banread.model.LibraryVault
    private lateinit var engine: RoomCompanionEngine
    private val json = Json { encodeDefaults = true }

    private val work = WorkId("B8501")

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("w25_companion")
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
        engine.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `archive items decode artifacts, mark desktop notes and diagrams, and sort pinned first`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(result(scopeKey = "chapter:02", toolId = "argument_map", pinned = false, accessedAt = 9_000L, diagram = true))
        dao.upsertResult(result(scopeKey = "note:03:abc", toolId = "note", pinned = true, accessedAt = 1_000L, diagram = false))
        dao.upsertResult(result(scopeKey = "corrupt:01", toolId = "broken", pinned = false, accessedAt = 2_000L, diagram = false, rawJson = "{not-json"))

        val items = engine.listArchiveItems(work)

        assertEquals(2, items.size)
        assertEquals("note:03:abc", items[0].scopeKey)
        assertTrue(items[0].isPinned)
        assertTrue(items[0].isDesktopNote)
        assertFalse(items[0].isDiagram)
        assertEquals(ChapterOrdinal(3), items[0].ordinal)
        assertEquals("chapter:02", items[1].scopeKey)
        assertTrue(items[1].isDiagram)
        assertEquals(ChapterOrdinal(2), items[1].ordinal)
        assertEquals(9_000L, items[1].updatedAtMs)
    }

    @Test
    fun `pinning by key updates the stored row and is visible in the archive`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(result(scopeKey = "chapter:01", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false))

        val changed = engine.setArtifactPinnedByKey(work, "chapter:01", ToolId("argument_map"), true)

        assertTrue(changed)
        assertTrue(dao.getResultsForWork(work.raw).single().isPinned)
        assertTrue(engine.listArchiveItems(work).single().isPinned)
        assertFalse(engine.setArtifactPinnedByKey(WorkId("B8599"), "chapter:01", ToolId("argument_map"), true))
    }

    @Test
    fun `deleteCachedArtifact removes exactly one row`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(result(scopeKey = "chapter:01", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false))
        dao.upsertResult(result(scopeKey = "chapter:02", toolId = "argument_map", pinned = false, accessedAt = 2_000L, diagram = false))

        val deleted = engine.deleteCachedArtifact(work, "chapter:01", ToolId("argument_map"))

        assertTrue(deleted)
        assertEquals(listOf("chapter:02"), dao.getResultsForWork(work.raw).map { it.scopeKey })
        assertFalse(engine.deleteCachedArtifact(work, "chapter:01", ToolId("argument_map")))
    }

    @Test
    fun `clearUnpinnedWorkCache keeps pinned rows and leaves other works alone`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(result(scopeKey = "chapter:01", toolId = "argument_map", pinned = true, accessedAt = 1_000L, diagram = false))
        dao.upsertResult(result(scopeKey = "chapter:02", toolId = "argument_map", pinned = false, accessedAt = 2_000L, diagram = false))
        dao.upsertResult(result(scopeKey = "note:04:x", toolId = "note", pinned = false, accessedAt = 3_000L, diagram = false))
        val other = WorkId("B8502")
        dao.upsertResult(
            result(scopeKey = "chapter:01", toolId = "argument_map", pinned = false, accessedAt = 4_000L, diagram = false)
                .copy(workId = other.raw),
        )

        val removed = engine.clearUnpinnedWorkCache(work)

        assertEquals(2, removed)
        assertEquals(listOf("chapter:01"), dao.getResultsForWork(work.raw).map { it.scopeKey })
        assertEquals(1, dao.getResultsForWork(other.raw).size)
    }

    @Test
    fun `archive dedupes prompt versions and keeps the newest artifact per scope and tool`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(
            result(scopeKey = "chapter:02", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false)
                .copy(promptVersion = 1),
        )
        dao.upsertResult(
            result(scopeKey = "chapter:02", toolId = "argument_map", pinned = false, accessedAt = 5_000L, diagram = false)
                .copy(promptVersion = 3),
        )
        dao.upsertResult(
            result(scopeKey = "selection:02:abc", toolId = "explain", pinned = true, accessedAt = 2_000L, diagram = false)
                .copy(promptVersion = 2),
        )

        val items = engine.listArchiveItems(work)

        assertEquals(2, items.size)
        val chapter = items.first { it.scopeKey == "chapter:02" }
        assertEquals(3, chapter.promptVersion)
        assertEquals(5_000L, chapter.updatedAtMs)
        val selection = items.first { it.scopeKey.startsWith("selection:") }
        assertFalse(selection.isDesktopNote)
        assertTrue(selection.isPinned)
    }

    @Test
    fun `higher prompt version wins even when an older version was accessed more recently`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(
            result(scopeKey = "chapter:04", toolId = "argument_map", pinned = false, accessedAt = 5_000L, diagram = false)
                .copy(promptVersion = 1),
        )
        dao.upsertResult(
            result(scopeKey = "chapter:04", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false)
                .copy(promptVersion = 3),
        )

        val item = engine.listArchiveItems(work).single()

        assertEquals(3, item.promptVersion)
        assertEquals(1_000L, item.updatedAtMs)
    }

    @Test
    fun `markdown read cards fall back to their first markdown line`() = runTest {
        val dao = db.companionDao()
        val card = AuditedArtifact.MarkdownReadCard(
            caption = "桌面旁批",
            summary = "",
            readingNote = "",
            markdown = "# 桌面笔记\n正文内容",
        )
        dao.upsertResult(
            result(scopeKey = "selection:02:abc", toolId = "explain", pinned = false, accessedAt = 1_000L, diagram = false)
                .copy(artifactJson = json.encodeToString(AuditedArtifact.serializer(), card)),
        )

        val item = engine.listArchiveItems(work).single()

        assertEquals("桌面笔记", item.summary)
        assertFalse(item.isDesktopNote)
    }

    @Test
    fun `fallback list artifacts use the notice as the summary`() = runTest {
        val dao = db.companionDao()
        val list = AuditedArtifact.FallbackList(
            caption = "伴读档案",
            summary = "",
            fallbackNotice = "本次未能生成结构化结果",
            items = emptyList(),
        )
        dao.upsertResult(
            result(scopeKey = "chapter:03", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false)
                .copy(artifactJson = json.encodeToString(AuditedArtifact.serializer(), list)),
        )

        val item = engine.listArchiveItems(work).single()

        assertEquals("本次未能生成结构化结果", item.summary)
    }

    @Test
    fun `clearing unpinned cache keeps qa threads intact`() = runTest {
        val dao = db.companionDao()
        dao.upsertResult(result(scopeKey = "chapter:01", toolId = "argument_map", pinned = false, accessedAt = 1_000L, diagram = false))
        dao.insertQaTurn(
            app.banread.companion.internal.QaThreadEntity(
                threadId = "thread-1",
                workId = work.raw,
                scopeKey = "chapter:01",
                turnIndex = 0,
                role = "user",
                content = "这一章讲了什么？",
                createdAtMs = 1_000L,
            ),
        )

        engine.clearUnpinnedWorkCache(work)

        assertEquals(
            1,
            dao.listQaTurnsForChapter(work.raw, "chapter:01", "chapter:01", "chapter:01\uFFFF").size,
        )
    }

    @Test
    fun `listAllQaThreads returns threads across chapters sorted newest first with parsed ordinals`() = runTest {
        val dao = db.companionDao()
        dao.insertQaTurn(
            app.banread.companion.internal.QaThreadEntity(
                threadId = "t-ch1",
                workId = work.raw,
                scopeKey = "chapter:01",
                turnIndex = 0,
                role = "user",
                content = "第一章的核心矛盾是什么？",
                createdAtMs = 1_000L,
            ),
        )
        dao.insertQaTurn(
            app.banread.companion.internal.QaThreadEntity(
                threadId = "t-ch1",
                workId = work.raw,
                scopeKey = "chapter:01",
                turnIndex = 1,
                role = "assistant",
                content = "是制度与人性的张力。",
                createdAtMs = 1_200L,
            ),
        )
        dao.insertQaTurn(
            app.banread.companion.internal.QaThreadEntity(
                threadId = "t-ch3-sel",
                workId = work.raw,
                scopeKey = "selection:03:B02",
                turnIndex = 0,
                role = "user",
                content = "这段隐喻如何理解？",
                createdAtMs = 5_000L,
            ),
        )
        dao.insertQaTurn(
            app.banread.companion.internal.QaThreadEntity(
                threadId = "t-other-work",
                workId = "OTHER",
                scopeKey = "chapter:02",
                turnIndex = 0,
                role = "user",
                content = "其他书籍的提问",
                createdAtMs = 9_999L,
            ),
        )

        val allThreads = engine.listAllQaThreads(work)

        assertEquals(listOf("t-ch3-sel", "t-ch1"), allThreads.map { it.threadId })
        assertEquals(ChapterOrdinal(3), allThreads[0].ordinal)
        assertEquals(1, allThreads[0].turnCount)
        assertEquals("这段隐喻如何理解？", allThreads[0].previewTitle)
        assertEquals(ChapterOrdinal(1), allThreads[1].ordinal)
        assertEquals(2, allThreads[1].turnCount)
        assertEquals(1_200L, allThreads[1].lastUpdatedAtMs)
    }

    private fun result(
        scopeKey: String,
        toolId: String,
        pinned: Boolean,
        accessedAt: Long,
        diagram: Boolean,
        rawJson: String? = null,
    ): CompanionResultEntity {
        val artifact: AuditedArtifact = if (diagram) {
            AuditedArtifact.StructuredDiagram(
                blueprint = "structure_map",
                caption = "章节图谱",
                summary = "这是图谱摘要",
                data = JsonObject(emptyMap()),
            )
        } else {
            AuditedArtifact.ExtensionDossier(blueprint = "extension_dossier", caption = "伴读档案", summary = "清单摘要")
        }
        val serialized = rawJson ?: json.encodeToString(AuditedArtifact.serializer(), artifact)
        return CompanionResultEntity(
            workId = work.raw,
            scopeKey = scopeKey,
            toolId = toolId,
            promptVersion = 1,
            chapterContentSha256 = "b".repeat(64),
            artifactJson = serialized,
            tokenCost = 120L,
            byteSize = serialized.toByteArray().size.toLong(),
            isPinned = pinned,
            createdAtMs = 500L,
            lastAccessedAtMs = accessedAt,
        )
    }
}
