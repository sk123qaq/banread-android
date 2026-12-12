package app.banread.library.internal

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import app.banread.model.ChapterRole
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

internal enum class WorkProfileSource(val storedValue: String) {
    USER_OVERRIDE("USER_OVERRIDE"),
    DESKTOP("DESKTOP"),
    AUTO("AUTO"),
    ;

    companion object {
        fun fromStored(value: String): WorkProfileSource =
            entries.firstOrNull { it.storedValue == value }
                ?: error("Unknown work profile source: $value")
    }
}

internal enum class WorkFormat(val storedValue: String) {
    EPUB("EPUB"),
    MOBI("MOBI"),
    AZW3("AZW3"),
    PDF("PDF"),
    TXT("TXT"),
    MD("MD"),
    BCBOOK("BCBOOK"),
    ;

    companion object {
        fun fromStored(value: String): WorkFormat =
            entries.firstOrNull { it.storedValue == value }
                ?: error("Unknown work format: $value")
    }
}

internal object LibraryConverters {
    @TypeConverter
    fun profileSourceToStored(value: WorkProfileSource): String = value.storedValue

    @TypeConverter
    fun storedToProfileSource(value: String): WorkProfileSource = WorkProfileSource.fromStored(value)

    @TypeConverter
    fun workFormatToStored(value: WorkFormat): String = value.storedValue

    @TypeConverter
    fun storedToWorkFormat(value: String): WorkFormat = WorkFormat.fromStored(value)

    @TypeConverter
    fun chapterRoleToStored(value: ChapterRole): String = value.name

    @TypeConverter
    fun storedToChapterRole(value: String): ChapterRole = ChapterRole.valueOf(value)
}

@Entity(
    tableName = "works",
    indices = [Index(value = ["bookSourceSha256"])],
)
internal data class WorkEntity(
    @androidx.room.PrimaryKey
    val workId: String,
    val bookSourceSha256: String,
    val title: String,
    val author: String,
    val subjectsJson: String,
    val readProfileId: String,
    val literatureSubKind: String?,
    val profileSource: WorkProfileSource,
    val clothColor: String,
    val coverRel: String?,
    val coverWidth: Int? = null,
    val coverHeight: Int? = null,
    val originalFilePath: String,
    val compiledRootPath: String,
    val format: WorkFormat,
    val supportedModesJson: String,
    val isScannedPdf: Boolean,
    val blockVersion: Int,
    val canonicalVersion: Int,
    val addedAtMs: Long,
    val parserVersion: Int = 1,
)

@Entity(
    tableName = "chapters",
    primaryKeys = ["workId", "ordinal"],
    foreignKeys = [
        ForeignKey(
            entity = WorkEntity::class,
            parentColumns = ["workId"],
            childColumns = ["workId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class ChapterEntity(
    val workId: String,
    val ordinal: Int,
    val n: String,
    val title: String,
    val chapterRole: ChapterRole,
    val merged: Boolean,
    val sourceFilesJson: String,
    val chapterContentSha256: String,
    val chars: Int,
    val blockCount: Int,
    val compiledHref: String,
    val virtualSplitParentOrdinal: Int?,
)

@Entity(
    tableName = "chapter_blocks",
    primaryKeys = ["workId", "ordinal", "blockId"],
    indices = [Index(value = ["workId", "ordinal", "blockIndex"])],
    foreignKeys = [
        ForeignKey(
            entity = WorkEntity::class,
            parentColumns = ["workId"],
            childColumns = ["workId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class ChapterBlockEntity(
    val workId: String,
    val ordinal: Int,
    val blockId: String,
    val blockIndex: Int,
    val kind: String,
    val headingPath: String,
    val cleanText: String,
    val charStart: Int,
    val charEnd: Int,
    val locatorJson: String,
)

@Entity(
    tableName = "footnotes",
    primaryKeys = ["workId", "footnoteId"],
    indices = [Index(value = ["workId", "sourceChapterOrdinal"])],
    foreignKeys = [
        ForeignKey(
            entity = WorkEntity::class,
            parentColumns = ["workId"],
            childColumns = ["workId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class FootnoteEntity(
    val workId: String,
    val footnoteId: String,
    val sourceChapterOrdinal: Int,
    val sourceBlockId: String,
    val marker: String,
    val targetChapterOrdinal: Int,
    val targetBlockId: String,
    val noteText: String,
    val isTranslatorOrBib: Boolean,
)

@Dao
internal interface LibraryDao {
    @Query("SELECT * FROM works ORDER BY addedAtMs DESC")
    suspend fun listAllWorks(): List<WorkEntity>

    @Query("SELECT * FROM works ORDER BY addedAtMs DESC")
    fun observeAllWorks(): Flow<List<WorkEntity>>

    @Query("SELECT * FROM works WHERE workId = :workId LIMIT 1")
    suspend fun findWorkById(workId: String): WorkEntity?

    @Query("SELECT * FROM works WHERE bookSourceSha256 = :sha256 LIMIT 1")
    suspend fun findWorkBySourceHash(sha256: String): WorkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWork(work: WorkEntity)

    @Query(
        "UPDATE works SET title = :title, author = :author, clothColor = :clothColor, " +
            "coverRel = :coverRel, coverWidth = :coverWidth, coverHeight = :coverHeight " +
            "WHERE workId = :workId",
    )
    suspend fun updateWorkMetadata(
        workId: String,
        title: String,
        author: String,
        clothColor: String,
        coverRel: String?,
        coverWidth: Int?,
        coverHeight: Int?,
    ): Int

    @Query(
        "UPDATE works SET readProfileId = :readProfileId, literatureSubKind = :literatureSubKind, " +
            "profileSource = :profileSource WHERE workId = :workId",
    )
    suspend fun updateProfileOverride(
        workId: String,
        readProfileId: String,
        literatureSubKind: String?,
        profileSource: WorkProfileSource,
    )

    @Query("SELECT * FROM chapters WHERE workId = :workId ORDER BY ordinal ASC")
    suspend fun getChapters(workId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE workId = :workId AND ordinal = :ordinal LIMIT 1")
    suspend fun getChapter(workId: String, ordinal: Int): ChapterEntity?

    @Query("SELECT * FROM chapter_blocks WHERE workId = :workId AND ordinal = :ordinal AND blockId = :blockId LIMIT 1")
    suspend fun getBlock(workId: String, ordinal: Int, blockId: String): ChapterBlockEntity?

    @Query("SELECT * FROM chapter_blocks WHERE workId = :workId AND blockId = :blockId ORDER BY ordinal ASC LIMIT 1")
    suspend fun findBlock(workId: String, blockId: String): ChapterBlockEntity?

    @Query("SELECT * FROM chapter_blocks WHERE workId = :workId AND ordinal = :ordinal ORDER BY blockIndex ASC")
    suspend fun getBlocksForChapter(workId: String, ordinal: Int): List<ChapterBlockEntity>

    @Query("SELECT * FROM chapter_blocks WHERE workId = :workId ORDER BY ordinal ASC, blockIndex ASC")
    suspend fun getAllBlocksForWork(workId: String): List<ChapterBlockEntity>

    @Query(
        "SELECT * FROM chapter_blocks WHERE workId = :workId " +
            "AND cleanText LIKE :pattern ESCAPE '\\' " +
            "ORDER BY ordinal ASC, blockIndex ASC LIMIT :limit",
    )
    suspend fun searchBlocks(workId: String, pattern: String, limit: Int): List<ChapterBlockEntity>

    @Query("SELECT * FROM footnotes WHERE workId = :workId ORDER BY sourceChapterOrdinal ASC, footnoteId ASC")
    suspend fun getFootnotesForWork(workId: String): List<FootnoteEntity>

    @Query(
        "SELECT * FROM footnotes WHERE workId = :workId AND isTranslatorOrBib = 0 " +
            "ORDER BY sourceChapterOrdinal ASC, footnoteId ASC",
    )
    suspend fun getFootnotesNonBoilerplate(workId: String): List<FootnoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlocks(blocks: List<ChapterBlockEntity>)

    @Query(
        "SELECT * FROM footnotes WHERE workId = :workId AND sourceChapterOrdinal = :ordinal AND isTranslatorOrBib = 0 " +
            "ORDER BY sourceChapterOrdinal ASC, footnoteId ASC",
    )
    suspend fun getFootnotesForChapter(workId: String, ordinal: Int): List<FootnoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFootnotes(footnotes: List<FootnoteEntity>)

    @Query("DELETE FROM chapters WHERE workId = :workId")
    suspend fun deleteChaptersForWork(workId: String)

    @Query("DELETE FROM chapter_blocks WHERE workId = :workId")
    suspend fun deleteBlocksForWork(workId: String)

    @Query("DELETE FROM footnotes WHERE workId = :workId")
    suspend fun deleteFootnotesForWork(workId: String)

    @Query("DELETE FROM works WHERE workId = :workId")
    suspend fun deleteWorkById(workId: String)

    @Transaction
    suspend fun deleteWorkTree(workId: String) {
        deleteFootnotesForWork(workId)
        deleteBlocksForWork(workId)
        deleteChaptersForWork(workId)
        deleteWorkById(workId)
    }

    @Transaction
    suspend fun replaceWorkTree(
        work: WorkEntity,
        chapters: List<ChapterEntity>,
        blocks: List<ChapterBlockEntity>,
        footnotes: List<FootnoteEntity>,
        supersededWorkId: String? = null,
    ) {
        if (supersededWorkId != null && supersededWorkId != work.workId) {
            deleteWorkTree(supersededWorkId)
        }
        upsertWork(work)
        deleteFootnotesForWork(work.workId)
        deleteBlocksForWork(work.workId)
        deleteChaptersForWork(work.workId)
        if (chapters.isNotEmpty()) insertChapters(chapters)
        if (blocks.isNotEmpty()) insertBlocks(blocks)
        if (footnotes.isNotEmpty()) insertFootnotes(footnotes)
    }
}

@Database(
    entities = [
        WorkEntity::class,
        ChapterEntity::class,
        ChapterBlockEntity::class,
        FootnoteEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
@TypeConverters(LibraryConverters::class)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        const val DB_NAME = "banread_library_v1.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE works ADD COLUMN coverWidth INTEGER")
                db.execSQL("ALTER TABLE works ADD COLUMN coverHeight INTEGER")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE works ADD COLUMN parserVersion INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chapters_new` (
                        `workId` TEXT NOT NULL,
                        `ordinal` INTEGER NOT NULL,
                        `n` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `chapterRole` TEXT NOT NULL,
                        `merged` INTEGER NOT NULL,
                        `sourceFilesJson` TEXT NOT NULL,
                        `chapterContentSha256` TEXT NOT NULL,
                        `chars` INTEGER NOT NULL,
                        `blockCount` INTEGER NOT NULL,
                        `compiledHref` TEXT NOT NULL,
                        `virtualSplitParentOrdinal` INTEGER,
                        PRIMARY KEY(`workId`, `ordinal`),
                        FOREIGN KEY(`workId`) REFERENCES `works`(`workId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `chapters_new` (
                        `workId`, `ordinal`, `n`, `title`, `chapterRole`, `merged`, `sourceFilesJson`,
                        `chapterContentSha256`, `chars`, `blockCount`, `compiledHref`, `virtualSplitParentOrdinal`
                    )
                    SELECT `workId`, `ordinal`, `n`, `title`, `chapterRole`, `merged`, `sourceFilesJson`,
                           `chapterContentSha256`, `chars`, `blockCount`, `compiledHref`, `virtualSplitParentOrdinal`
                    FROM `chapters`
                    WHERE `workId` IN (SELECT `workId` FROM `works`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `chapters`")
                db.execSQL("ALTER TABLE `chapters_new` RENAME TO `chapters`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chapter_blocks_new` (
                        `workId` TEXT NOT NULL,
                        `ordinal` INTEGER NOT NULL,
                        `blockId` TEXT NOT NULL,
                        `blockIndex` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `headingPath` TEXT NOT NULL,
                        `cleanText` TEXT NOT NULL,
                        `charStart` INTEGER NOT NULL,
                        `charEnd` INTEGER NOT NULL,
                        `locatorJson` TEXT NOT NULL,
                        PRIMARY KEY(`workId`, `ordinal`, `blockId`),
                        FOREIGN KEY(`workId`) REFERENCES `works`(`workId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `chapter_blocks_new` (
                        `workId`, `ordinal`, `blockId`, `blockIndex`, `kind`, `headingPath`,
                        `cleanText`, `charStart`, `charEnd`, `locatorJson`
                    )
                    SELECT `workId`, `ordinal`, `blockId`, `blockIndex`, `kind`, `headingPath`,
                           `cleanText`, `charStart`, `charEnd`, `locatorJson`
                    FROM `chapter_blocks`
                    WHERE `workId` IN (SELECT `workId` FROM `works`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `chapter_blocks`")
                db.execSQL("ALTER TABLE `chapter_blocks_new` RENAME TO `chapter_blocks`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_blocks_workId_ordinal_blockIndex` ON `chapter_blocks` (`workId`, `ordinal`, `blockIndex`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `footnotes_new` (
                        `workId` TEXT NOT NULL,
                        `footnoteId` TEXT NOT NULL,
                        `sourceChapterOrdinal` INTEGER NOT NULL,
                        `sourceBlockId` TEXT NOT NULL,
                        `marker` TEXT NOT NULL,
                        `targetChapterOrdinal` INTEGER NOT NULL,
                        `targetBlockId` TEXT NOT NULL,
                        `noteText` TEXT NOT NULL,
                        `isTranslatorOrBib` INTEGER NOT NULL,
                        PRIMARY KEY(`workId`, `footnoteId`),
                        FOREIGN KEY(`workId`) REFERENCES `works`(`workId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `footnotes_new` (
                        `workId`, `footnoteId`, `sourceChapterOrdinal`, `sourceBlockId`, `marker`,
                        `targetChapterOrdinal`, `targetBlockId`, `noteText`, `isTranslatorOrBib`
                    )
                    SELECT `workId`, `footnoteId`, `sourceChapterOrdinal`, `sourceBlockId`, `marker`,
                           `targetChapterOrdinal`, `targetBlockId`, `noteText`, `isTranslatorOrBib`
                    FROM `footnotes`
                    WHERE `workId` IN (SELECT `workId` FROM `works`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `footnotes`")
                db.execSQL("ALTER TABLE `footnotes_new` RENAME TO `footnotes`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_footnotes_workId_sourceChapterOrdinal` ON `footnotes` (`workId`, `sourceChapterOrdinal`)")
            }
        }

        val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

        internal fun createPersistentBuilder(
            context: Context,
            dbName: String = DB_NAME,
        ): RoomDatabase.Builder<LibraryDatabase> =
            Room.databaseBuilder(
                context.applicationContext ?: context,
                LibraryDatabase::class.java,
                dbName,
            )
                .addMigrations(*ALL_MIGRATIONS)

        fun build(context: Context, allowInMemory: Boolean): LibraryDatabase {
            val builder = if (allowInMemory) {
                Room.inMemoryDatabaseBuilder(context, LibraryDatabase::class.java)
                    .allowMainThreadQueries()
            } else {
                createPersistentBuilder(context)
            }
            return builder.build()
        }
    }
}
