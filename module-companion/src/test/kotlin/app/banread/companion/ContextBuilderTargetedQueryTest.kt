package app.banread.companion.internal

import app.banread.model.BlockId
import app.banread.model.BookBlock
import app.banread.model.BookSlice
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.ChapterSlice
import app.banread.model.LibraryVault
import app.banread.model.ReadingAnchor
import app.banread.model.ToolScope
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class ContextBuilderTargetedQueryTest {
    private val workId = WorkId("targeted-work")
    private val ordinal = ChapterOrdinal(4)
    private val blockId = BlockId("B01")

    @Test
    fun `chapter and selection scopes load only targeted chapters and preserve context`() = runBlocking {
        val chapter = ChapterSlice(
            ordinal = ordinal,
            title = "Chapter four",
            role = ChapterRole.BODY,
            contentHash = ChapterContentHash("a".repeat(64)),
            blocks = listOf(BookBlock(blockId, "Alpha text with **markup**."), BookBlock(BlockId("B02"), "Beta context.")),
        )
        val slice = BookSlice(workId, listOf(chapter), emptyList())
        val loaded = mutableListOf<ChapterOrdinal>()
        val vault = Proxy.newProxyInstance(
            LibraryVault::class.java.classLoader,
            arrayOf(LibraryVault::class.java),
        ) { _, method, args ->
            when {
                method.name.startsWith("loadBookInputs") || method.name.startsWith("loadChapterInputsForBlock") -> error("Full-book query is forbidden")
                method.name.startsWith("loadChapterInputs") -> {
                    loaded += ChapterOrdinal(args!![1] as Int)
                    slice
                }
                method.name.startsWith("getWorkOutline") -> WorkOutline(workId, "Targeted", emptyList(), emptyList(), emptyList())
                method.name == "toString" -> "TargetedVault"
                else -> error("Unexpected vault call: ${method.name}")
            }
        } as LibraryVault
        val builder = ContextBuilder(vault)
        val chapterResult = builder.build(workId, ToolScope.Chapter(ordinal)) as ContextBuildOutcome.Ready
        val selectionResult = builder.build(
            workId,
            ToolScope.Selection(ReadingAnchor.BlockOffset(ordinal, blockId, 0, 5, "Alpha"), "Alpha"),
        ) as ContextBuildOutcome.Ready

        assertEquals(listOf(ordinal, ordinal), loaded)
        assertTrue(chapterResult.context.contextText, "Alpha text with **markup**." in chapterResult.context.contextText)
        assertTrue("Beta context." in chapterResult.context.contextText)
        assertEquals("Alpha", selectionResult.context.selectedText)
        assertEquals(setOf(blockId, BlockId("B02")), selectionResult.context.validBlockIds)
        assertTrue("Beta context." in selectionResult.context.contextText)
    }
}
