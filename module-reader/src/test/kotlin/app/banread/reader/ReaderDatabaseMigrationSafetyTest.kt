package app.banread.reader

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.ChapterOrdinal
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.AnnotationEntity
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class ReaderDatabaseMigrationSafetyTest {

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
    fun `migration 2 to 3 preserves active and soft deleted annotations plus progress and fonts`() = runBlocking {
        val dbName = "test_reader_mig_2_3.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedV2Database(dbName)

        val migrated = ReaderDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migrated.readerDao()
            val workA = dao.getAllAnnotations("WA")
            assertEquals(2, workA.size)
            assertTrue(workA.any { it.noteId == "N1" && it.deletedAtMs == null })
            assertTrue(workA.any { it.noteId == "N2" && it.deletedAtMs != null })
            assertEquals(1, dao.getActiveAnnotations("WA").size)
            assertEquals("N3", dao.getAllAnnotations("WB").single().noteId)

            assertNotNull(dao.findProgress("WA"))
            assertEquals("NIGHT", dao.findProgress("WA")!!.surfaceMode)
            assertNotNull(dao.findProgress("WB"))
            assertEquals("Font A", dao.listFonts().single().displayName)

            migrated.openHelper.readableDatabase.query(
                "SELECT `name` FROM pragma_table_info('annotations') WHERE `pk` > 0 ORDER BY `pk`",
            ).use { cursor ->
                val pkColumns = mutableListOf<String>()
                while (cursor.moveToNext()) pkColumns += cursor.getString(0)
                assertEquals(listOf("workId", "noteId"), pkColumns)
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun `composite primary key isolates equal note ids across works during remote merge`() = runBlocking {
        val db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        val engine = buildEngine(db)
        try {
            val noteId = "SAME_NOTE_ID"
            engine.mergeRemoteAnnotations(
                WorkId("WA"),
                listOf(noteLogEntry(noteId, workId = "WA", comment = "书 A 的批注", updatedAtMs = 100)),
            )
            engine.mergeRemoteAnnotations(
                WorkId("WB"),
                listOf(noteLogEntry(noteId, workId = "WB", comment = "书 B 的批注", updatedAtMs = 200)),
            )

            val dao = db.readerDao()
            assertEquals("书 A 的批注", dao.findAnnotation("WA", noteId)?.comment)
            assertEquals("书 B 的批注", dao.findAnnotation("WB", noteId)?.comment)
            assertEquals(1, dao.getAllAnnotations("WA").size)
            assertEquals(1, dao.getAllAnnotations("WB").size)
        } finally {
            engine.close()
            db.close()
        }
    }

    @Test
    fun `migrate work state merges colliding note ids deterministically without constraint errors`() = runBlocking {
        val db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        val engine = buildEngine(db)
        val dao = db.readerDao()
        try {
            dao.upsertAnnotation(annotation("N1", "WA", updatedAtMs = 200))
            dao.upsertAnnotation(annotation("N1", "WT", updatedAtMs = 100))
            dao.upsertAnnotation(annotation("N2", "WA", updatedAtMs = 100))
            dao.upsertAnnotation(annotation("N2", "WT", updatedAtMs = 100, deletedAtMs = 50))
            dao.upsertAnnotation(annotation("N3", "WA", updatedAtMs = 100, deviceId = "device-a"))
            dao.upsertAnnotation(annotation("N3", "WT", updatedAtMs = 100, deviceId = "device-z"))
            dao.upsertAnnotation(annotation("N4", "WA", updatedAtMs = 300))
            dao.upsertAnnotation(annotation("N4", "WT", updatedAtMs = 100))

            engine.migrateWorkState(WorkId("WA"), WorkId("WT"))

            assertTrue("All source rows must be removed", dao.getAllAnnotations("WA").isEmpty())
            val merged = dao.getAllAnnotations("WT").associateBy { it.noteId }
            assertEquals(setOf("N1", "N2", "N3", "N4"), merged.keys)
            assertEquals(200, merged["N1"]!!.updatedAtMs)
            assertNotNull("Tombstone must win on equal timestamps", merged["N2"]!!.deletedAtMs)
            assertEquals("Higher device id must win on equal timestamps", "device-z", merged["N3"]!!.deviceId)
            assertEquals(300, merged["N4"]!!.updatedAtMs)
        } finally {
            engine.close()
            db.close()
        }
    }

    @Test
    fun `persistent builder rejects unhandled version without dropping existing rows`() {
        val dbName = "test_reader_guard.db".also { createdDatabases += it }
        context.deleteDatabase(dbName)
        seedForeignVersionDatabase(dbName, version = 99)

        val guarded = ReaderDatabase.createPersistentBuilder(context, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking { guarded.readerDao().findProgress("WA") }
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
            reopened.query("SELECT workId, surfaceMode FROM reading_progress").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("WA", cursor.getString(0))
                assertEquals("REFLOWABLE", cursor.getString(1))
            }
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `exported v3 schema exists and records version 3`() {
        val schema = locateSchema("ReaderDatabase", "3.json")
        assertTrue("Missing exported schema: ${schema.absolutePath}", schema.isFile)
        val text = schema.readText()
        assertTrue("Schema must record version 3: $text", text.contains("\"version\": 3"))
        assertTrue(text.contains("PRIMARY KEY(`workId`, `noteId`)"))
    }

    private fun buildEngine(db: ReaderDatabase): DefaultReaderEngine {
        val vault: LibraryVault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        return DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = NoOpRendererPort(),
            db = db,
            deviceId = DeviceId("test-device"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = Dispatchers.Unconfined,
            ownsDatabase = false,
        )
    }

    private fun noteLogEntry(
        noteId: String,
        workId: String,
        comment: String,
        updatedAtMs: Long,
    ) = NoteLogEntry(
        noteId = noteId,
        workId = WorkId(workId),
        deviceId = DeviceId("device-a"),
        anchor = anchor(),
        colorToken = "amber",
        comment = comment,
        updatedAtEpochMs = updatedAtMs,
    )

    private fun annotation(
        noteId: String,
        workId: String,
        updatedAtMs: Long,
        deviceId: String = "device-a",
        deletedAtMs: Long? = null,
    ) = AnnotationEntity(
        noteId = noteId,
        workId = workId,
        deviceId = deviceId,
        anchorJson = """{"type":"block_offset","ordinal":1,"blockId":"B01","charStart":0,"charEnd":2,"snippet":"文"}""",
        colorToken = "amber",
        comment = "$noteId-$workId",
        updatedAtMs = updatedAtMs,
        deletedAtMs = deletedAtMs,
    )

    private fun anchor() = ReadingAnchor.BlockOffset(
        ordinal = ChapterOrdinal(1),
        blockId = BlockId("B01"),
        charStart = 0,
        charEnd = 2,
        snippet = "文",
    )

    private fun locateSchema(databaseName: String, fileName: String): File {
        val qualified = "app.banread.reader.internal.$databaseName"
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, "schemas/$qualified/$fileName"),
            File(cwd, "module-reader/schemas/$qualified/$fileName"),
            File(cwd.parentFile, "module-reader/schemas/$qualified/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("Schema not found in $candidates")
    }

    private fun seedV2Database(dbName: String) {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `reading_progress` (
                            `workId` TEXT NOT NULL, `surfaceMode` TEXT NOT NULL,
                            `cursorJson` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL,
                            PRIMARY KEY(`workId`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `annotations` (
                            `noteId` TEXT NOT NULL, `workId` TEXT NOT NULL, `deviceId` TEXT NOT NULL,
                            `anchorJson` TEXT NOT NULL, `colorToken` TEXT NOT NULL, `comment` TEXT NOT NULL,
                            `updatedAtMs` INTEGER NOT NULL, `deletedAtMs` INTEGER,
                            PRIMARY KEY(`noteId`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_annotations_workId_updatedAtMs` ON `annotations` (`workId`, `updatedAtMs`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `fonts` (
                            `fontId` TEXT NOT NULL, `displayName` TEXT NOT NULL,
                            `filePath` TEXT NOT NULL, `addedAtMs` INTEGER NOT NULL,
                            PRIMARY KEY(`fontId`)
                        )
                        """.trimIndent(),
                    )
                    insertAnnotation(db, "N1", "WA", null)
                    insertAnnotation(db, "N2", "WA", 500)
                    insertAnnotation(db, "N3", "WB", null)
                    db.execSQL("INSERT INTO reading_progress VALUES ('WA', 'NIGHT', '{\"ordinal\":1}', 1000)")
                    db.execSQL("INSERT INTO reading_progress VALUES ('WB', 'REFLOWABLE', '{\"ordinal\":2}', 2000)")
                    db.execSQL("INSERT INTO fonts VALUES ('F1', 'Font A', '/tmp/font-a.ttf', 10)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }

    private fun insertAnnotation(db: SupportSQLiteDatabase, noteId: String, workId: String, deletedAtMs: Long?) {
        val deleted = deletedAtMs?.toString() ?: "NULL"
        db.execSQL(
            """
            INSERT INTO annotations (`noteId`, `workId`, `deviceId`, `anchorJson`, `colorToken`, `comment`, `updatedAtMs`, `deletedAtMs`)
            VALUES ('$noteId', '$workId', 'device-a', '{}', 'amber', '批注 $noteId', 100, $deleted)
            """.trimIndent(),
        )
    }

    private fun seedForeignVersionDatabase(dbName: String, version: Int) {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `reading_progress` (`workId` TEXT NOT NULL, `surfaceMode` TEXT NOT NULL, PRIMARY KEY(`workId`))")
                    db.execSQL("INSERT INTO `reading_progress` VALUES ('WA', 'REFLOWABLE')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }

    private class NoOpRendererPort : BookRendererPort {
        override val locationEvents: Flow<ReadingAnchor> = emptyFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
