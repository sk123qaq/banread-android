package app.banread.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.model.BcBookManifest
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.ReadProfileId
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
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
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryBlockSearchTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var vault: LibraryVault
    private var workId: WorkId = WorkId("B0100")

    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("search_vault")
        val registry = ProfileRegistry.loadFromClasspath()
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = registry,
            allowInMemory = true,
        )
        val zip = buildBcBookZip(registry, tempFolder.newFile("B0100.bcbook"))
        workId = vault.ingestStudyPack(zip.absolutePath).getOrThrow().workId
    }

    @After
    fun tearDown() {
        (vault as? Closeable)?.close()
    }

    @Test
    fun `searchBlocks matches chinese text case insensitively and reports snippet offsets`() = runTest {
        val hits = vault.searchBlocks(workId, "河水")

        assertEquals(1, hits.size)
        val hit = hits.single()
        assertEquals(ChapterOrdinal(1), hit.ordinal)
        assertEquals("第一章 春汛", hit.chapterTitle)
        assertTrue(hit.snippet.contains("河水"))
        assertEquals("河水", hit.snippet.substring(hit.matchStart, hit.matchEnd))
        assertTrue(hit.blockId != null)
    }

    @Test
    fun `searchBlocks ignores ascii case for english words`() = runTest {
        val hits = vault.searchBlocks(workId, "quality")

        assertTrue(hits.isNotEmpty())
        assertTrue(hits.all { it.snippet.contains("Quality", ignoreCase = true) })
        val first = hits.first()
        assertEquals("Quality", first.snippet.substring(first.matchStart, first.matchEnd))
    }

    @Test
    fun `searchBlocks treats percent and underscore literally instead of sql wildcards`() = runTest {
        val percentHits = vault.searchBlocks(workId, "100%")
        assertEquals(1, percentHits.size)
        assertTrue(percentHits.single().snippet.contains("100%"))

        val underscoreHits = vault.searchBlocks(workId, "a_b")
        assertEquals(1, underscoreHits.size)
        assertTrue(underscoreHits.single().snippet.contains("a_b"))
    }

    @Test
    fun `searchBlocks treats backslash literally`() = runTest {
        val hits = vault.searchBlocks(workId, "C:\\temp")

        assertEquals(1, hits.size)
        val hit = hits.single()
        assertEquals("C:\\temp", hit.snippet.substring(hit.matchStart, hit.matchEnd))
    }

    @Test
    fun `searchBlocks returns empty for blank query and respects limit`() = runTest {
        assertTrue(vault.searchBlocks(workId, "   ").isEmpty())
        assertTrue(vault.searchBlocks(workId, "").isEmpty())
        assertTrue(vault.searchBlocks(workId, "质量", limit = 0).isEmpty())

        val all = vault.searchBlocks(workId, "质量")
        assertTrue(all.isNotEmpty())
        assertTrue(vault.searchBlocks(workId, "质量", limit = 1).size <= 1)
    }

    @Test
    fun `searchBlocks returns empty for a missing work id`() = runTest {
        assertTrue(vault.searchBlocks(WorkId("B9999"), "河水").isEmpty())
    }

    private fun buildBcBookZip(registry: ProfileRegistry, dest: File): File {
        val files = linkedMapOf(
            "01_春汛.md" to "# 第一章 春汛\n\n春天来了，河水上涨。质量检查完成。\n",
            "02_守闸人.md" to "# 第二章 守闸人\n\nGrade A 的 Quality 很好。进度 100% 完成。\n",
            "03_灯盏.md" to "# 第三章 灯盏\n\n文件 a_b.c 与路径 C:\\temp 都记录了。\n",
        )

        val entries = files.entries.mapIndexed { index, (name, text) ->
            LogicalChapterEntry(
                ordinal = ChapterOrdinal(index + 1),
                n = (index + 1).toString().padStart(2, '0'),
                title = text.lineSequence().first().removePrefix("# "),
                chapterRole = ChapterRole.BODY,
                merged = false,
                sourceFiles = listOf(name),
                chapterContentSha256 = ChapterContentHash(sha256Hex(text.toByteArray())),
                chars = text.count { !it.isWhitespace() },
            )
        }

        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId("B0100"),
            title = "搜索之书",
            author = "测试",
            subjects = listOf("文学"),
            readType = ReadProfileId("literature"),
            subKind = "general",
            bookSourceSha256 = BookSourceHash("c".repeat(64)),
            clothColor = registry.clothColor("B0100"),
            logicalChapters = entries,
        )

        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry("md/$name"))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
