package app.banread.companion.internal

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(
    tableName = "companion_results",
    primaryKeys = ["workId", "scopeKey", "toolId", "promptVersion"],
    indices = [
        Index(value = ["workId", "toolId", "scopeKey"]),
        Index(value = ["isPinned", "lastAccessedAtMs"]),
        Index(value = ["workId", "isPinned", "scopeKey"]),
    ],
)
internal data class CompanionResultEntity(
    val workId: String,
    val scopeKey: String,
    val selectedText: String? = null,
    val toolId: String,
    val promptVersion: Int,
    val chapterContentSha256: String,
    val artifactJson: String,
    val tokenCost: Long,
    val byteSize: Long,
    val isPinned: Boolean,
    val createdAtMs: Long,
    val lastAccessedAtMs: Long,
)

@Entity(
    tableName = "qa_threads",
    indices = [
        Index(value = ["workId", "threadId", "turnIndex"]),
        Index(value = ["workId", "role", "scopeKey"]),
    ],
)
internal data class QaThreadEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val threadId: String,
    val workId: String,
    val scopeKey: String,
    val turnIndex: Int,
    val role: String,
    val content: String,
    val createdAtMs: Long,
)

internal data class PinnedBlockResultRow(
    val scopeKey: String,
    val toolId: String,
    val selectedText: String?,
    val createdAtMs: Long,
)

internal data class CompanionShareSizeRow(
    val mapCount: Int,
    val qaThreadCount: Int,
    val artifactBytes: Long,
    val qaBytes: Long,
)

@Dao
internal interface CompanionDao {
    @Query(
        "SELECT (SELECT COUNT(*) FROM companion_results WHERE workId = :workId) AS mapCount, " +
            "(SELECT COUNT(DISTINCT threadId) FROM qa_threads WHERE workId = :workId) AS qaThreadCount, " +
            "(SELECT COALESCE(SUM(LENGTH(CAST(artifactJson AS BLOB))), 0) FROM companion_results WHERE workId = :workId) AS artifactBytes, " +
            "(SELECT COALESCE(SUM(LENGTH(CAST(content AS BLOB))), 0) FROM qa_threads WHERE workId = :workId) AS qaBytes",
    )
    suspend fun getShareSize(workId: String): CompanionShareSizeRow

    @Query(
        "SELECT * FROM companion_results " +
            "WHERE workId = :workId AND scopeKey = :scopeKey " +
            "AND toolId = :toolId AND promptVersion = :promptVersion LIMIT 1",
    )
    suspend fun getExactResult(
        workId: String,
        scopeKey: String,
        toolId: String,
        promptVersion: Int,
    ): CompanionResultEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertResult(entity: CompanionResultEntity)

    @Query(
        "UPDATE companion_results SET lastAccessedAtMs = :nowMs " +
            "WHERE workId = :workId AND scopeKey = :scopeKey " +
            "AND toolId = :toolId AND promptVersion = :promptVersion",
    )
    suspend fun touchResult(
        workId: String,
        scopeKey: String,
        toolId: String,
        promptVersion: Int,
        nowMs: Long,
    )

    @Query("SELECT COALESCE(SUM(byteSize), 0) FROM companion_results")
    suspend fun totalCacheBytes(): Long

    @Query("SELECT COUNT(*) FROM companion_results WHERE isPinned = 1")
    suspend fun pinnedResultCount(): Int

    @Query("SELECT COALESCE(SUM(byteSize), 0) FROM companion_results WHERE isPinned = 1")
    suspend fun pinnedCacheBytes(): Long

    @Query("SELECT COALESCE(SUM(byteSize), 0) FROM companion_results WHERE isPinned = 0")
    suspend fun unpinnedCacheBytes(): Long

    @Query("DELETE FROM companion_results WHERE isPinned = 0")
    suspend fun deleteAllUnpinnedResults(): Int

    @Query("SELECT * FROM companion_results WHERE isPinned = 0 ORDER BY lastAccessedAtMs ASC LIMIT :limit")
    suspend fun oldestUnpinned(limit: Int): List<CompanionResultEntity>

    @Query(
        "DELETE FROM companion_results " +
            "WHERE workId = :workId AND scopeKey = :scopeKey " +
            "AND toolId = :toolId AND promptVersion = :promptVersion",
    )
    suspend fun deleteResult(
        workId: String,
        scopeKey: String,
        toolId: String,
        promptVersion: Int,
    )

    @Transaction
    suspend fun upsertAndEnforceLru(entity: CompanionResultEntity, maxBytes: Long = MAX_L3_CACHE_BYTES) {
        upsertResult(entity)
        var total = totalCacheBytes()
        while (total > maxBytes) {
            val victims = oldestUnpinned(20)
            if (victims.isEmpty()) break
            for (v in victims) {
                if (total <= maxBytes) break
                deleteResult(v.workId, v.scopeKey, v.toolId, v.promptVersion)
                total -= v.byteSize
            }
        }
    }

    @Query("SELECT * FROM companion_results WHERE workId = :workId ORDER BY createdAtMs ASC")
    suspend fun getResultsForWork(workId: String): List<CompanionResultEntity>

    @Query(
        "UPDATE companion_results SET isPinned = :isPinned, lastAccessedAtMs = :updatedAtMs " +
            "WHERE workId = :workId AND scopeKey = :scopeKey AND toolId = :toolId",
    )
    suspend fun updatePinnedByKey(
        workId: String,
        scopeKey: String,
        toolId: String,
        isPinned: Boolean,
        updatedAtMs: Long,
    ): Int

    @Query(
        "DELETE FROM companion_results WHERE workId = :workId " +
            "AND scopeKey = :scopeKey AND toolId = :toolId",
    )
    suspend fun deleteResultByKey(workId: String, scopeKey: String, toolId: String): Int

    @Query("DELETE FROM companion_results WHERE workId = :workId AND isPinned = 0")
    suspend fun deleteUnpinnedResultsForWork(workId: String): Int

    @Query("SELECT * FROM qa_threads WHERE workId = :workId ORDER BY threadId ASC, turnIndex ASC")
    suspend fun getAllQaTurnsForWork(workId: String): List<QaThreadEntity>

    @Query("SELECT * FROM qa_threads WHERE workId = :workId AND threadId = :threadId ORDER BY turnIndex ASC")
    suspend fun getQaTurns(workId: String, threadId: String): List<QaThreadEntity>

    @Query(
        """
        SELECT scopeKey, toolId, selectedText, createdAtMs
        FROM companion_results
        WHERE workId = :workId AND scopeKey >= :scopePrefix AND scopeKey < :scopePrefixEnd
        ORDER BY createdAtMs DESC
        """,
    )
    suspend fun listSelectionResultHeadersForScopePrefix(
        workId: String,
        scopePrefix: String,
        scopePrefixEnd: String,
    ): List<PinnedBlockResultRow>

    @Query(
        """
        SELECT scopeKey
        FROM qa_threads
        WHERE workId = :workId AND role = 'user' AND scopeKey >= :scopePrefix AND scopeKey < :scopePrefixEnd
        ORDER BY threadId ASC, turnIndex ASC
        """,
    )
    suspend fun listUserQaScopeKeysForPrefix(
        workId: String,
        scopePrefix: String,
        scopePrefixEnd: String,
    ): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQaTurn(turn: QaThreadEntity)

    @Query(
        "SELECT * FROM companion_results " +
            "WHERE workId = :workId AND scopeKey = :scopeKey AND promptVersion = :promptVersion " +
            "ORDER BY createdAtMs ASC",
    )
    suspend fun listResultsForScope(
        workId: String,
        scopeKey: String,
        promptVersion: Int,
    ): List<CompanionResultEntity>

    @Query(
        "UPDATE companion_results SET isPinned = :isPinned " +
            "WHERE workId = :workId AND scopeKey = :scopeKey " +
            "AND toolId = :toolId AND promptVersion = :promptVersion",
    )
    suspend fun updateResultPinned(
        workId: String,
        scopeKey: String,
        toolId: String,
        promptVersion: Int,
        isPinned: Boolean,
    ): Int

    @Query(
        "UPDATE companion_results SET artifactJson = :artifactJson, byteSize = :byteSize, " +
            "lastAccessedAtMs = :lastAccessedAtMs " +
            "WHERE workId = :workId AND scopeKey = :scopeKey " +
            "AND toolId = :toolId AND promptVersion = :promptVersion",
    )
    suspend fun updateResultArtifactJson(
        workId: String,
        scopeKey: String,
        toolId: String,
        promptVersion: Int,
        artifactJson: String,
        byteSize: Long,
        lastAccessedAtMs: Long,
    ): Int

    @Query(
        """
        SELECT * FROM companion_results
        WHERE workId = :workId AND scopeKey >= :scopePrefix AND scopeKey < :scopePrefixEnd
        ORDER BY createdAtMs ASC
        """,
    )
    suspend fun listResultsByScopePrefix(
        workId: String,
        scopePrefix: String,
        scopePrefixEnd: String,
    ): List<CompanionResultEntity>

    @Query(
        """
        SELECT * FROM qa_threads
        WHERE workId = :workId
          AND (scopeKey = :chapterScopeKey OR (scopeKey >= :selectionPrefix AND scopeKey < :selectionPrefixEnd))
        ORDER BY threadId ASC, turnIndex ASC
        """,
    )
    suspend fun listQaTurnsForChapter(
        workId: String,
        chapterScopeKey: String,
        selectionPrefix: String,
        selectionPrefixEnd: String,
    ): List<QaThreadEntity>

    @Query("DELETE FROM qa_threads WHERE workId = :workId AND threadId = :threadId")
    suspend fun deleteQaThread(workId: String, threadId: String)

    @Query("DELETE FROM companion_results WHERE workId = :workId")
    suspend fun deleteResultsForWork(workId: String)

    @Query("DELETE FROM qa_threads WHERE workId = :workId")
    suspend fun deleteQaTurnsForWork(workId: String)

    @Transaction
    suspend fun deleteAllForWork(workId: String) {
        deleteResultsForWork(workId)
        deleteQaTurnsForWork(workId)
    }

    companion object {
        const val MAX_L3_CACHE_BYTES = 200L * 1024L * 1024L
    }
}

@Database(
    entities = [
        CompanionResultEntity::class,
        QaThreadEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
internal abstract class CompanionDatabase : RoomDatabase() {
    abstract fun companionDao(): CompanionDao

    companion object {
        const val DB_NAME = "banread_companion_v1.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `companion_results_new` (
                        `workId` TEXT NOT NULL,
                        `scopeKey` TEXT NOT NULL,
                        `toolId` TEXT NOT NULL,
                        `promptVersion` INTEGER NOT NULL,
                        `chapterContentSha256` TEXT NOT NULL,
                        `artifactJson` TEXT NOT NULL,
                        `tokenCost` INTEGER NOT NULL,
                        `byteSize` INTEGER NOT NULL,
                        `isPinned` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `lastAccessedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`workId`, `scopeKey`, `toolId`, `promptVersion`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `companion_results_new` (
                        `workId`, `scopeKey`, `toolId`, `promptVersion`, `chapterContentSha256`,
                        `artifactJson`, `tokenCost`, `byteSize`, `isPinned`, `createdAtMs`, `lastAccessedAtMs`
                    )
                    SELECT `workId`, `scopeKey`, `toolId`, `promptVersion`, `chapterContentSha256`,
                           `artifactJson`, `tokenCost`, `byteSize`, `isPinned`, `createdAtMs`, `lastAccessedAtMs`
                    FROM `companion_results`
                    ORDER BY `lastAccessedAtMs` ASC
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `companion_results`")
                db.execSQL("ALTER TABLE `companion_results_new` RENAME TO `companion_results`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companion_results_workId_toolId_scopeKey` ON `companion_results` (`workId`, `toolId`, `scopeKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companion_results_isPinned_lastAccessedAtMs` ON `companion_results` (`isPinned`, `lastAccessedAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `qa_threads_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `threadId` TEXT NOT NULL,
                        `workId` TEXT NOT NULL,
                        `scopeKey` TEXT NOT NULL,
                        `turnIndex` INTEGER NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `qa_threads_new` (`id`, `threadId`, `workId`, `scopeKey`, `turnIndex`, `role`, `content`, `createdAtMs`)
                    SELECT `id`, `threadId`, `workId`, `scopeKey`, `turnIndex`, `role`, `content`, `createdAtMs`
                    FROM `qa_threads`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `qa_threads`")
                db.execSQL("ALTER TABLE `qa_threads_new` RENAME TO `qa_threads`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_qa_threads_workId_threadId_turnIndex` ON `qa_threads` (`workId`, `threadId`, `turnIndex`)")
            }
        }

        // Keeps the passage each companion result answered so a pinned chip can replay it
        // instead of paying for a second generation.
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `companion_results` ADD COLUMN `selectedText` TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companion_results_workId_isPinned_scopeKey` ON `companion_results` (`workId`, `isPinned`, `scopeKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_qa_threads_workId_role_scopeKey` ON `qa_threads` (`workId`, `role`, `scopeKey`)")
            }
        }

        // Chapter digests died with the full-book scope: the companion now reads chapter
        // context straight from the library, so the L2 digest table is dropped without
        // touching cached results or QA turns (share-package imports still carry them).
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `chapter_digests`")
            }
        }

        val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

        internal fun createPersistentBuilder(
            context: Context,
            dbName: String = DB_NAME,
        ): RoomDatabase.Builder<CompanionDatabase> =
            Room.databaseBuilder(
                context.applicationContext ?: context,
                CompanionDatabase::class.java,
                dbName,
            )
                .addMigrations(*ALL_MIGRATIONS)

        @Volatile
        private var persistentInstance: CompanionDatabase? = null

        fun build(context: Context, allowInMemory: Boolean): CompanionDatabase {
            if (allowInMemory) {
                return Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
            return persistentInstance ?: synchronized(this) {
                persistentInstance ?: createPersistentBuilder(context)
                    .build()
                    .also { persistentInstance = it }
            }
        }
    }
}
