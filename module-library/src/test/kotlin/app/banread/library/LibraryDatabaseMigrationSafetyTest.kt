package app.banread.library

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.banread.library.internal.ChapterBlockEntity
import app.banread.library.internal.ChapterEntity
import app.banread.library.internal.FootnoteEntity
import app.banread.library.internal.LibraryDatabase
import app.banread.library.internal.WorkEntity
import app.banread.library.internal.WorkFormat
import app.banread.library.internal.WorkProfileSource
import app.banread.model.ChapterRole
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryDatabaseMigrationSafetyTest {

    private lateinit var context: Context
    private val createdDatabases = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdDatabases.forEach { context.deleteDatabase(it) }
        createdDatabases.clear()
    }

    @Test
    fun `migration 3 to 4 preserves valid rows and prunes orphan child rows`() = runBlocking {
        val dbName = "test_library_mig_3_4.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedV3Database(dbName)

        val migrated = LibraryDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migrated.libraryDao()
            val works = dao.listAllWorks()
            assertEquals(listOf("W1", "W2"), works.map { it.workId }.sorted())

            assertEquals(listOf(1), dao.getChapters("W1").map { it.ordinal })
            assertEquals(2, dao.getChapters("W2").single().chars)
            assertEquals(listOf("B01"), dao.getBlocksForChapter("W1", 1).map { it.blockId })
            assertEquals("脚注", dao.getFootnotesForWork("W1").single().noteText)

            assertTrue("Orphan chapters must be pruned", dao.getChapters("W_ORPHAN").isEmpty())
            assertTrue("Orphan blocks must be pruned", dao.getBlocksForChapter("W_ORPHAN", 1).isEmpty())
            assertTrue("Orphan footnotes must be pruned", dao.getFootnotesForWork("W_ORPHAN").isEmpty())

            migrated.openHelper.readableDatabase.query(
                "SELECT `table`, `on_delete` FROM pragma_foreign_key_list('chapters')",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("works", cursor.getString(0))
                assertEquals("CASCADE", cursor.getString(1))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun `deleting a work by id cascades to chapters blocks and footnotes`() = runBlocking {
        val db = LibraryDatabase.build(context, allowInMemory = true)
        try {
            val dao = db.libraryDao()
            dao.upsertWork(sampleWork("W1"))
            dao.upsertWork(sampleWork("W2"))
            dao.insertChapters(listOf(sampleChapter("W1"), sampleChapter("W2")))
            dao.insertBlocks(listOf(sampleBlock("W1"), sampleBlock("W2")))
            dao.insertFootnotes(listOf(sampleFootnote("W1"), sampleFootnote("W2")))

            dao.deleteWorkById("W1")

            assertNull(dao.findWorkById("W1"))
            assertTrue(dao.getChapters("W1").isEmpty())
            assertTrue(dao.getBlocksForChapter("W1", 1).isEmpty())
            assertTrue(dao.getFootnotesForWork("W1").isEmpty())

            assertNotNull(dao.findWorkById("W2"))
            assertEquals(1, dao.getChapters("W2").size)
            assertEquals(1, dao.getBlocksForChapter("W2", 1).size)
            assertEquals(1, dao.getFootnotesForWork("W2").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `persistent builder rejects unhandled version without dropping existing rows`() {
        val dbName = "test_library_guard.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedForeignVersionDatabase(dbName, version = 99)

        val guarded = LibraryDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking { guarded.libraryDao().listAllWorks() }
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
            reopened.query("SELECT workId FROM works").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("W_GUARD", cursor.getString(0))
            }
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `exported v4 schema exists and records version 4`() {
        val schema = locateSchema("LibraryDatabase", "4.json")
        assertTrue("Missing exported schema: ${schema.absolutePath}", schema.isFile)
        val text = schema.readText()
        assertTrue("Schema must record version 4: $text", text.contains("\"version\": 4"))
        assertTrue(text.contains("ON DELETE CASCADE"))
    }

    private fun locateSchema(databaseName: String, fileName: String): File {
        val qualified = "app.banread.library.internal.$databaseName"
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, "schemas/$qualified/$fileName"),
            File(cwd, "module-library/schemas/$qualified/$fileName"),
            File(cwd.parentFile, "module-library/schemas/$qualified/$fileName"),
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
                        CREATE TABLE IF NOT EXISTS `works` (
                            `workId` TEXT NOT NULL, `bookSourceSha256` TEXT NOT NULL, `title` TEXT NOT NULL,
                            `author` TEXT NOT NULL, `subjectsJson` TEXT NOT NULL, `readProfileId` TEXT NOT NULL,
                            `literatureSubKind` TEXT, `profileSource` TEXT NOT NULL, `clothColor` TEXT NOT NULL,
                            `coverRel` TEXT, `coverWidth` INTEGER, `coverHeight` INTEGER, `originalFilePath` TEXT NOT NULL,
                            `compiledRootPath` TEXT NOT NULL, `format` TEXT NOT NULL, `supportedModesJson` TEXT NOT NULL,
                            `isScannedPdf` INTEGER NOT NULL, `blockVersion` INTEGER NOT NULL, `canonicalVersion` INTEGER NOT NULL,
                            `addedAtMs` INTEGER NOT NULL, `parserVersion` INTEGER NOT NULL, PRIMARY KEY(`workId`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_works_bookSourceSha256` ON `works` (`bookSourceSha256`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `chapters` (
                            `workId` TEXT NOT NULL, `ordinal` INTEGER NOT NULL, `n` TEXT NOT NULL, `title` TEXT NOT NULL,
                            `chapterRole` TEXT NOT NULL, `merged` INTEGER NOT NULL, `sourceFilesJson` TEXT NOT NULL,
                            `chapterContentSha256` TEXT NOT NULL, `chars` INTEGER NOT NULL, `blockCount` INTEGER NOT NULL,
                            `compiledHref` TEXT NOT NULL, `virtualSplitParentOrdinal` INTEGER,
                            PRIMARY KEY(`workId`, `ordinal`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `chapter_blocks` (
                            `workId` TEXT NOT NULL, `ordinal` INTEGER NOT NULL, `blockId` TEXT NOT NULL,
                            `blockIndex` INTEGER NOT NULL, `kind` TEXT NOT NULL, `headingPath` TEXT NOT NULL,
                            `cleanText` TEXT NOT NULL, `charStart` INTEGER NOT NULL, `charEnd` INTEGER NOT NULL,
                            `locatorJson` TEXT NOT NULL, PRIMARY KEY(`workId`, `ordinal`, `blockId`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_blocks_workId_ordinal_blockIndex` ON `chapter_blocks` (`workId`, `ordinal`, `blockIndex`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `footnotes` (
                            `workId` TEXT NOT NULL, `footnoteId` TEXT NOT NULL, `sourceChapterOrdinal` INTEGER NOT NULL,
                            `sourceBlockId` TEXT NOT NULL, `marker` TEXT NOT NULL, `targetChapterOrdinal` INTEGER NOT NULL,
                            `targetBlockId` TEXT NOT NULL, `noteText` TEXT NOT NULL, `isTranslatorOrBib` INTEGER NOT NULL,
                            PRIMARY KEY(`workId`, `footnoteId`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_footnotes_workId_sourceChapterOrdinal` ON `footnotes` (`workId`, `sourceChapterOrdinal`)")

                    insertWork(db, "W1", "书一", 1000)
                    insertWork(db, "W2", "书二", 2000)
                    db.execSQL("INSERT INTO chapters (`workId`, `ordinal`, `n`, `title`, `chapterRole`, `merged`, `sourceFilesJson`, `chapterContentSha256`, `chars`, `blockCount`, `compiledHref`, `virtualSplitParentOrdinal`) VALUES ('W1', 1, '1', '章一', 'BODY', 0, '[]', 'h1', 10, 1, 'ch1', NULL)")
                    db.execSQL("INSERT INTO chapters (`workId`, `ordinal`, `n`, `title`, `chapterRole`, `merged`, `sourceFilesJson`, `chapterContentSha256`, `chars`, `blockCount`, `compiledHref`, `virtualSplitParentOrdinal`) VALUES ('W2', 1, '1', '章二', 'BODY', 0, '[]', 'h2', 2, 1, 'ch2', NULL)")
                    db.execSQL("INSERT INTO chapters (`workId`, `ordinal`, `n`, `title`, `chapterRole`, `merged`, `sourceFilesJson`, `chapterContentSha256`, `chars`, `blockCount`, `compiledHref`, `virtualSplitParentOrdinal`) VALUES ('W_ORPHAN', 1, '1', '孤儿章', 'BODY', 0, '[]', 'ho', 3, 1, 'cho', NULL)")
                    insertBlock(db, "W1")
                    insertBlock(db, "W_ORPHAN")
                    insertFootnote(db, "W1", "脚注")
                    insertFootnote(db, "W_ORPHAN", "孤儿脚注")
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
                    db.execSQL("CREATE TABLE IF NOT EXISTS `works` (`workId` TEXT NOT NULL, `title` TEXT NOT NULL, PRIMARY KEY(`workId`))")
                    db.execSQL("INSERT INTO `works` (`workId`, `title`) VALUES ('W_GUARD', '未迁移数据')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }

    private fun insertWork(db: SupportSQLiteDatabase, workId: String, title: String, addedAtMs: Long) {
        db.execSQL(
            """
            INSERT INTO works (
                `workId`, `bookSourceSha256`, `title`, `author`, `subjectsJson`, `readProfileId`,
                `literatureSubKind`, `profileSource`, `clothColor`, `coverRel`, `coverWidth`, `coverHeight`,
                `originalFilePath`, `compiledRootPath`, `format`, `supportedModesJson`, `isScannedPdf`,
                `blockVersion`, `canonicalVersion`, `addedAtMs`, `parserVersion`
            ) VALUES ('$workId', '${"a".repeat(64)}', '$title', '作者', '[]', 'social', NULL, 'AUTO',
                '#1E3A36', NULL, NULL, NULL, '/tmp/$workId.epub', '/tmp/$workId', 'EPUB', '["REFLOWABLE"]', 0, 2, 1, $addedAtMs, 1)
            """.trimIndent(),
        )
    }

    private fun insertBlock(db: SupportSQLiteDatabase, workId: String) {
        db.execSQL(
            """
            INSERT INTO chapter_blocks (`workId`, `ordinal`, `blockId`, `blockIndex`, `kind`, `headingPath`, `cleanText`, `charStart`, `charEnd`, `locatorJson`)
            VALUES ('$workId', 1, 'B01', 0, 'paragraph', '', '正文', 0, 2, '{}')
            """.trimIndent(),
        )
    }

    private fun insertFootnote(db: SupportSQLiteDatabase, workId: String, noteText: String) {
        db.execSQL(
            """
            INSERT INTO footnotes (`workId`, `footnoteId`, `sourceChapterOrdinal`, `sourceBlockId`, `marker`, `targetChapterOrdinal`, `targetBlockId`, `noteText`, `isTranslatorOrBib`)
            VALUES ('$workId', 'F1', 1, 'B01', '[1]', 1, 'B01', '$noteText', 0)
            """.trimIndent(),
        )
    }

    private fun sampleWork(workId: String) = WorkEntity(
        workId = workId,
        bookSourceSha256 = "b".repeat(64),
        title = "测试书 $workId",
        author = "作者",
        subjectsJson = "[]",
        readProfileId = "social",
        literatureSubKind = null,
        profileSource = WorkProfileSource.AUTO,
        clothColor = "#1E3A36",
        coverRel = null,
        originalFilePath = "/tmp/$workId.epub",
        compiledRootPath = "/tmp/$workId",
        format = WorkFormat.EPUB,
        supportedModesJson = "[\"REFLOWABLE\"]",
        isScannedPdf = false,
        blockVersion = 2,
        canonicalVersion = 1,
        addedAtMs = 1000L,
    )

    private fun sampleChapter(workId: String) = ChapterEntity(
        workId = workId,
        ordinal = 1,
        n = "1",
        title = "章一",
        chapterRole = ChapterRole.BODY,
        merged = false,
        sourceFilesJson = "[]",
        chapterContentSha256 = "c".repeat(64),
        chars = 2,
        blockCount = 1,
        compiledHref = "ch1",
        virtualSplitParentOrdinal = null,
    )

    private fun sampleBlock(workId: String) = ChapterBlockEntity(
        workId = workId,
        ordinal = 1,
        blockId = "B01",
        blockIndex = 0,
        kind = "paragraph",
        headingPath = "",
        cleanText = "正文",
        charStart = 0,
        charEnd = 2,
        locatorJson = "{}",
    )

    private fun sampleFootnote(workId: String) = FootnoteEntity(
        workId = workId,
        footnoteId = "F1",
        sourceChapterOrdinal = 1,
        sourceBlockId = "B01",
        marker = "[1]",
        targetChapterOrdinal = 1,
        targetBlockId = "B01",
        noteText = "注",
        isTranslatorOrBib = false,
    )
}
