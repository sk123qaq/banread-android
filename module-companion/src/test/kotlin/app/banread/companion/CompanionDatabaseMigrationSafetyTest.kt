package app.banread.companion

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.companion.internal.CompanionDatabase
import app.banread.companion.internal.CompanionResultEntity
import app.banread.companion.internal.QaThreadEntity
import app.banread.companion.internal.RoomCompanionEngine
import app.banread.library.LibraryVaultFactory
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompanionDatabaseMigrationSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private val createdDatabases = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("banread_files")
    }

    @After
    fun tearDown() {
        createdDatabases.forEach { context.deleteDatabase(it) }
        createdDatabases.clear()
    }

    @Test
    fun `migration 3 to 5 preserves rows drops chapter digests and creates both prefix indexes`() = runBlocking {
        val dbName = "test_companion_mig_3_4.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedV3Database(dbName)

        val migrated = CompanionDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migrated.companionDao()
            assertEquals("划词解释", dao.getExactResult("W1", "selection:03:B02:abc123def456", "explain", 1)?.selectedText)
            assertEquals(2, dao.getQaTurns("W1", "t1").size)
            val digestTable = migrated.openHelper.readableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'chapter_digests'",
            ).use { cursor -> cursor.moveToFirst() }
            assertFalse("chapter_digests must be dropped by MIGRATION_4_5", digestTable)

            val indices = migrated.openHelper.readableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name IN (?, ?) ORDER BY name",
                arrayOf(
                    "index_companion_results_workId_isPinned_scopeKey",
                    "index_qa_threads_workId_role_scopeKey",
                ),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
            }
            assertEquals(
                listOf(
                    "index_companion_results_workId_isPinned_scopeKey",
                    "index_qa_threads_workId_role_scopeKey",
                ),
                indices,
            )
        } finally {
            migrated.close()
        }
    }

    @Test
    fun `prefix projection queries use indexed search instead of a full table scan`() = runBlocking {
        val dbName = "test_companion_plan.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedV3Database(dbName)

        val migrated = CompanionDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val raw = migrated.openHelper.readableDatabase
            val resultPlan = queryPlan(
                raw,
                """
                EXPLAIN QUERY PLAN SELECT scopeKey, toolId, selectedText, createdAtMs
                FROM companion_results
                WHERE workId = ? AND scopeKey >= ? AND scopeKey < ?
                ORDER BY createdAtMs DESC
                """.trimIndent(),
                arrayOf("W1", "selection:03:", "selection:03;"),
            )
            assertTrue("Expected an indexed SEARCH, got:\n$resultPlan", resultPlan.contains("SEARCH"))
            assertFalse("Must not scan the whole companion_results table:\n$resultPlan", resultPlan.contains("SCAN "))

            val qaPlan = queryPlan(
                raw,
                """
                EXPLAIN QUERY PLAN SELECT scopeKey
                FROM qa_threads
                WHERE workId = ? AND role = 'user' AND scopeKey >= ? AND scopeKey < ?
                ORDER BY threadId ASC, turnIndex ASC
                """.trimIndent(),
                arrayOf("W1", "selection:03:", "selection:03;"),
            )
            assertTrue(
                "Expected the qa prefix index to drive an indexed SEARCH, got:\n$qaPlan",
                qaPlan.contains("SEARCH") &&
                    qaPlan.contains("INDEX index_qa_threads_workId_role_scopeKey"),
            )
            assertFalse("Must not scan the whole qa_threads table:\n$qaPlan", qaPlan.contains("SCAN "))
        } finally {
            migrated.close()
        }
    }

    @Test
    fun `list pinned blocks keeps unpinned results newest first and ignores other chapters and assistant turns`() = runBlocking {
        val db = CompanionDatabase.build(context, allowInMemory = true)
        val engine = buildEngine(db)
        val dao = db.companionDao()
        val workId = WorkId("W1")
        try {
            dao.upsertResult(result(workId.raw, "selection:02:B02:aaaaaaaaaaaa", "explain", "上一章", 400, isPinned = false))
            dao.upsertResult(result(workId.raw, "selection:03:B02:aaaaaaaaaaaa", "explain", "更旧", 50, isPinned = false))
            dao.upsertResult(
                result(
                    workId.raw,
                    "selection:03:B02:bbbbbbbbbbbb",
                    "explain",
                    "最新",
                    300,
                    isPinned = false,
                    artifactJson = "this is not valid artifact json",
                ),
            )
            dao.upsertResult(result(workId.raw, "selection:03:B02:cccccccccccc", "argument_map", "论点", 250, isPinned = false))
            dao.upsertResult(result(workId.raw, "selection:03:B05:dddddddddddd", "explain", "另一段", 200, isPinned = false))
            dao.upsertResult(
                result(workId.raw, "selection:04:B02:eeeeeeeeeeee", "explain", "下一章", 500, isPinned = true),
            )
            dao.insertQaTurn(QaThreadEntity(threadId = "t1", workId = workId.raw, scopeKey = "selection:03:B02:bbbbbbbbbbbb", turnIndex = 0, role = "user", content = "提问", createdAtMs = 1))
            dao.insertQaTurn(QaThreadEntity(threadId = "t1", workId = workId.raw, scopeKey = "selection:03:B02:bbbbbbbbbbbb", turnIndex = 1, role = "assistant", content = "回答", createdAtMs = 2))
            dao.insertQaTurn(QaThreadEntity(threadId = "t2", workId = workId.raw, scopeKey = "selection:03:B05:dddddddddddd", turnIndex = 0, role = "user", content = "另一问", createdAtMs = 3))
            dao.insertQaTurn(QaThreadEntity(threadId = "t3", workId = workId.raw, scopeKey = "selection:04:B02:eeeeeeeeeeee", turnIndex = 0, role = "user", content = "别章提问", createdAtMs = 4))

            val pins = engine.listPinnedBlocks(workId, ChapterOrdinal(3))
            assertEquals(setOf("B02", "B05"), pins.map { it.blockId.value }.toSet())

            val b02 = pins.single { it.blockId == BlockId("B02") }
            assertEquals("最新", b02.tools.single { it.toolId.raw == "explain" }.selectedText)
            assertEquals("论点", b02.tools.single { it.toolId.raw == "argument_map" }.selectedText)
            assertEquals(1, b02.qaCount)

            val b05 = pins.single { it.blockId == BlockId("B05") }
            assertEquals("另一段", b05.tools.single().selectedText)
            assertEquals(1, b05.qaCount)
        } finally {
            engine.close()
            db.close()
        }
    }

    @Test
    fun `persistent builder rejects unhandled version without dropping existing rows`() {
        val dbName = "test_companion_guard.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedForeignVersionDatabase(dbName, version = 99)

        val guarded = CompanionDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking { guarded.companionDao().getResultsForWork("W1") }
            fail("Opening a database stamped at version 99 must fail instead of dropping data")
        } catch (expected: IllegalStateException) {
            assertTrue(
                "Unexpected message: ${expected.message}",
                expected.message.orEmpty().contains("migration", ignoreCase = true) ||
                    expected.message.orEmpty().contains("version", ignoreCase = true),
            )
        } finally {
            guarded.close()
        }

        val reopened = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(99) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        ).writableDatabase
        try {
            reopened.query("SELECT workId FROM companion_results").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("W1", cursor.getString(0))
            }
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `exported v5 schema exists and records version 5`() {
        val legacy = locateSchema("CompanionDatabase", "4.json")
        assertTrue("Missing exported legacy schema: ${legacy.absolutePath}", legacy.isFile)
        assertTrue("Legacy schema must record version 4", legacy.readText().contains("\"version\": 4"))

        val schema = locateSchema("CompanionDatabase", "5.json")
        assertTrue("Missing exported schema: ${schema.absolutePath}", schema.isFile)
        val text = schema.readText()
        assertTrue("Schema must record version 5: $text", text.contains("\"version\": 5"))
        assertTrue(text.contains("index_companion_results_workId_isPinned_scopeKey"))
        assertTrue(text.contains("index_qa_threads_workId_role_scopeKey"))
        assertFalse("chapter_digests must not be part of v5", text.contains("chapter_digests"))
    }

    private fun buildEngine(db: CompanionDatabase): RoomCompanionEngine {
        val profileRegistry = ProfileRegistry.loadFromClasspath()
        return RoomCompanionEngine(
            libraryVault = LibraryVaultFactory.create(
                context = context,
                filesRoot = filesRoot,
                profileRegistry = profileRegistry,
                allowInMemory = true,
            ),
            aiRuntime = AiRuntimeTestFactory.createInMemory(configDir = tempFolder.newFolder("ai_meta")),
            profileRegistry = profileRegistry,
            syncCoordinator = null,
            db = db,
            ownsDatabase = false,
        )
    }

    private fun result(
        workId: String,
        scopeKey: String,
        toolId: String,
        selectedText: String,
        createdAtMs: Long,
        isPinned: Boolean,
        artifactJson: String = "{}",
    ) = CompanionResultEntity(
        workId = workId,
        scopeKey = scopeKey,
        selectedText = selectedText,
        toolId = toolId,
        promptVersion = 1,
        chapterContentSha256 = "hash",
        artifactJson = artifactJson,
        tokenCost = 1,
        byteSize = 1,
        isPinned = isPinned,
        createdAtMs = createdAtMs,
        lastAccessedAtMs = createdAtMs,
    )

    private fun queryPlan(
        db: SupportSQLiteDatabase,
        sql: String,
        args: Array<Any?>,
    ): String {
        val details = mutableListOf<String>()
        db.query(sql, args).use { cursor ->
            val detailIndex = cursor.getColumnIndexOrThrow("detail")
            while (cursor.moveToNext()) details += cursor.getString(detailIndex)
        }
        return details.joinToString("\n")
    }

    private fun locateSchema(databaseName: String, fileName: String): File {
        val qualified = "app.banread.companion.internal.$databaseName"
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, "schemas/$qualified/$fileName"),
            File(cwd, "module-companion/schemas/$qualified/$fileName"),
            File(cwd.parentFile, "module-companion/schemas/$qualified/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("Schema not found in $candidates")
    }

    private fun seedV3Database(dbName: String) {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `companion_results` (
                            `workId` TEXT NOT NULL, `scopeKey` TEXT NOT NULL, `selectedText` TEXT,
                            `toolId` TEXT NOT NULL, `promptVersion` INTEGER NOT NULL, `chapterContentSha256` TEXT NOT NULL,
                            `artifactJson` TEXT NOT NULL, `tokenCost` INTEGER NOT NULL, `byteSize` INTEGER NOT NULL,
                            `isPinned` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, `lastAccessedAtMs` INTEGER NOT NULL,
                            PRIMARY KEY(`workId`, `scopeKey`, `toolId`, `promptVersion`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_companion_results_workId_toolId_scopeKey` ON `companion_results` (`workId`, `toolId`, `scopeKey`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_companion_results_isPinned_lastAccessedAtMs` ON `companion_results` (`isPinned`, `lastAccessedAtMs`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `chapter_digests` (
                            `workId` TEXT NOT NULL, `ordinal` INTEGER NOT NULL, `chapterTitle` TEXT NOT NULL,
                            `chapterContentSha256` TEXT NOT NULL, `digestText` TEXT NOT NULL,
                            `anchorBlockIdsJson` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL,
                            PRIMARY KEY(`workId`, `ordinal`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `qa_threads` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `threadId` TEXT NOT NULL,
                            `workId` TEXT NOT NULL, `scopeKey` TEXT NOT NULL, `turnIndex` INTEGER NOT NULL,
                            `role` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_qa_threads_workId_threadId_turnIndex` ON `qa_threads` (`workId`, `threadId`, `turnIndex`)")

                    db.execSQL(
                        """
                        INSERT INTO companion_results (
                            `workId`, `scopeKey`, `selectedText`, `toolId`, `promptVersion`, `chapterContentSha256`,
                            `artifactJson`, `tokenCost`, `byteSize`, `isPinned`, `createdAtMs`, `lastAccessedAtMs`
                        ) VALUES ('W1', 'selection:03:B02:abc123def456', '划词解释', 'explain', 1, 'hash', '{"caption":"旧"}', 1, 1, 0, 100, 100)
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT INTO chapter_digests (`workId`, `ordinal`, `chapterTitle`, `chapterContentSha256`, `digestText`, `anchorBlockIdsJson`, `updatedAtMs`)
                        VALUES ('W1', 3, '章三', 'hash', '章节摘要', '[]', 100)
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT INTO qa_threads (`threadId`, `workId`, `scopeKey`, `turnIndex`, `role`, `content`, `createdAtMs`)
                        VALUES ('t1', 'W1', 'selection:03:B02:abc123def456', 0, 'user', '提问', 100)
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT INTO qa_threads (`threadId`, `workId`, `scopeKey`, `turnIndex`, `role`, `content`, `createdAtMs`)
                        VALUES ('t1', 'W1', 'selection:03:B02:abc123def456', 1, 'assistant', '回答', 200)
                        """.trimIndent(),
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }

    private fun seedForeignVersionDatabase(dbName: String, version: Int) {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `companion_results` (`workId` TEXT NOT NULL, `scopeKey` TEXT NOT NULL, PRIMARY KEY(`workId`, `scopeKey`))")
                    db.execSQL("INSERT INTO `companion_results` (`workId`, `scopeKey`) VALUES ('W1', 'full_book')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }
}
