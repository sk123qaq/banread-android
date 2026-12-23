package app.banread.companion

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.companion.internal.CompanionGuideAuditor
import app.banread.companion.internal.CompanionGuidePrompts
import app.banread.companion.internal.ContextBuilder
import app.banread.companion.internal.ContextBuildOutcome
import app.banread.library.LibraryVaultFactory
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.BookBlock
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionEvent
import app.banread.model.CompanionRequest
import app.banread.model.LibraryVault
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmProviderPort
import app.banread.model.LlmStreamEvent
import app.banread.model.ProviderCapabilities
import app.banread.model.ProviderConfig
import app.banread.model.ProviderKind
import app.banread.model.ReadProfileId
import app.banread.model.TokenUsage
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompanionGuideTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var registry: ProfileRegistry
    private lateinit var vault: LibraryVault
    private val closeables = mutableListOf<Closeable>()

    private val sampleBlocks = listOf(
        BookBlock(BlockId("B01"), "现代社会依赖清晰的规则来降低日常交易中的不确定性。"),
        BookBlock(BlockId("B02"), "诺斯强调，制度本质上是一套博弈规则，它决定了合作与竞争的边界。"),
        BookBlock(BlockId("B03"), "当执行成本过高时，原本有效的契约也会在实践中慢慢失灵。"),
        BookBlock(BlockId("B04"), "历史比较显示，路径锁定会让低效秩序维持很长时间。"),
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("files")
        registry = ProfileRegistry.loadFromClasspath()
        vault = LibraryVaultFactory.create(context, filesRoot, registry, allowInMemory = true)
    }

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
        runCatching { (vault as? Closeable)?.close() }
    }

    @Test
    fun `auditor reanchors shifted quotes, strips surrounding quotes, drops fake quotes, and dedups`() {
        val rawJson = """
            {
              "genre_label": "制度分析",
              "read_minutes": "15 分钟",
              "concept_terms": ["交易成本", "路径锁定"],
              "people": [
                {"name": "诺斯", "stance": "制度学派", "role": "提出制度是博弈规则", "block_id": "B99"},
                {"name": "诺 斯", "stance": "重复", "role": "应被去重", "block_id": "B02"}
              ],
              "pre": {
                "opening": "讨论规则如何塑造长期协作。",
                "stops": [{"title": "规则起点", "pct_label": "0–50%", "pct_span": 50, "desc": "引入问题", "block_id": "B88"}],
                "questions": [{"q": "契约何以失灵？", "hint": "关注执行代价", "block_id": "B03"}],
                "glossary": [{"term": "制度", "def": "约束互动的规则"}]
              },
              "during": {
                "notes": [
                  {
                    "block_ids": ["B01", "B99", "B02"],
                    "title": "规则与博弈",
                    "action": "界定问题",
                    "action_kind": "primary",
                    "move": "立论。",
                    "terms": [
                      {"key": "交易成本", "group": "background", "inline": true, "def": "应归为核心概念"},
                      {"key": "交易成本", "group": "background", "inline": true, "def": "重复项"},
                      {"key": "博弈规则", "group": "background", "inline": true, "def": "互动边界"}
                    ],
                    "quotes": [
                      {"block_id": "B01", "text": "“制度本质上是一套博弈规则”", "note": "跨块+去引号"},
                      {"block_id": "B02", "text": "完全捏造的假引文绝不存在于正文", "note": "应剔除"}
                    ]
                  }
                ]
              },
              "post": {
                "core_thesis": "规则降低不确定性。",
                "hooks": [
                  {"kind_label": "核心观点", "kind": "primary", "headline": "执行成本决定契约", "quote": "路径锁定会让低效秩序维持很长时间", "block_id": "B01"}
                ]
              }
            }
        """.trimIndent()

        val outcome = CompanionGuideAuditor.auditRawResponse(rawJson, sampleBlocks, "第一章", "social")
        assertNotNull(outcome)
        val guide = outcome!!.guide
        assertTrue(outcome.missingSections.isEmpty())
        assertEquals(1, guide.people.size)
        assertEquals("B02", guide.people.single().blockId)
        assertEquals("B01", guide.pre.stops.single().blockId)

        val note = guide.during.notes.single()
        assertEquals(listOf("B01", "B02"), note.blockIds)
        assertEquals(2, note.terms.size)
        assertEquals("concept", note.terms[0].group)
        assertFalse(note.terms[0].inline)
        assertEquals("background", note.terms[1].group)
        assertTrue(note.terms[1].inline)

        assertEquals(1, note.quotes.size)
        assertEquals("B02", note.quotes.single().blockId)
        assertEquals("制度本质上是一套博弈规则", note.quotes.single().text)

        assertEquals("B04", guide.post.hooks.single().blockId)
        assertEquals("路径锁定会让低效秩序维持很长时间", guide.post.hooks.single().quote)
        assertTrue(guide.auditLog.any { it.contains("重新锚定") })
        assertTrue(guide.auditLog.any { it.contains("剔除") })
    }

    @Test
    fun `prompts follow per-type gates for social, practical, and visual`() = runTest {
        val epub = createSampleEpub("sample.epub")
        val imported = vault.importLocalBook(epub.absolutePath).getOrThrow()
        val ctx = (ContextBuilder(vault).build(imported.workId, ToolScope.Chapter(ChapterOrdinal(1))) as ContextBuildOutcome.Ready).context

        val socialPrompt = CompanionGuidePrompts.build(ReadProfileId("social"), null, ctx)
        assertTrue(socialPrompt.userPrompt.contains("\"core_thesis\""))
        assertTrue(socialPrompt.userPrompt.contains("\"evidence\""))
        assertTrue(socialPrompt.userPrompt.contains("\"tensions\""))

        val practicalPrompt = CompanionGuidePrompts.build(ReadProfileId("practical"), null, ctx)
        assertFalse(practicalPrompt.userPrompt.contains("\"core_thesis\""))
        assertFalse(practicalPrompt.userPrompt.contains("\"evidence\""))
        assertFalse(practicalPrompt.userPrompt.contains("\"tensions\""))
        assertTrue(practicalPrompt.userPrompt.contains("不要输出 post.tensions"))

        val visualPrompt = CompanionGuidePrompts.build(ReadProfileId("visual"), null, ctx)
        assertTrue(visualPrompt.systemPrompt.contains("未输入图片像素"))
    }

    @Test
    fun `RoomCompanionEngine retries once when core section missing, caches hit, and supports forceRefresh`() = runTest {
        val epub = createSampleEpub("retry.epub")
        val imported = vault.importLocalBook(epub.absolutePath).getOrThrow()
        val fakePort = QueueLlmPort().apply {
            enqueue(
                """{"genre_label":"制度分析","pre":{"opening":"开卷","stops":[{"title":"站1","block_id":"B01"}]},"during":{"notes":[]},"post":{"hooks":[{"headline":"锚点","block_id":"B01"}]}}""",
            )
            enqueue(completeGuideJson("制度分析 V1"))
            enqueue(completeGuideJson("制度分析 V2"))
        }
        val ai = AiRuntimeTestFactory.createInMemory(
            configDir = tempFolder.newFolder("ai_retry"),
            providerAdapters = mapOf(
                ProviderKind.OPENAI_COMPAT to fakePort,
                ProviderKind.GEMINI to fakePort,
                ProviderKind.ANTHROPIC to fakePort,
                ProviderKind.OLLAMA to fakePort,
            ),
        )
        ai.saveProviderConfig(
            ProviderConfig(
                id = "main",
                displayName = "Fake",
                kind = ProviderKind.OPENAI_COMPAT,
                endpoint = "https://fake.local",
                modelId = "fake-v1",
                capabilities = ProviderCapabilities(supportsJsonSchema = true, supportsVision = false, contextWindow = 128_000),
            ),
            rawApiKey = "sk-test",
        )
        val engine = CompanionEngineFactory.create(
            libraryVault = vault,
            aiRuntime = ai,
            profileRegistry = registry,
            context = context,
            filesRoot = filesRoot,
            allowInMemoryDb = true,
        )
        (engine as? Closeable)?.let { closeables += it }

        val firstEvents = engine.runTool(
            CompanionRequest(imported.workId, ToolId("companion_guide"), ToolScope.Chapter(ChapterOrdinal(1))),
        ).toList()
        val firstDone = firstEvents.last() as CompanionEvent.Done
        assertEquals(2, fakePort.requests.size)
        assertTrue(fakePort.requests[1].userPrompt.contains("during.notes"))
        assertEquals("制度分析 V1", (firstDone.artifact as AuditedArtifact.CompanionGuide).genreLabel)

        val cachedEvents = engine.runTool(
            CompanionRequest(imported.workId, ToolId("companion_guide"), ToolScope.Chapter(ChapterOrdinal(1))),
        ).toList()
        val cachedHit = cachedEvents.single() as CompanionEvent.CachedHit
        assertFalse(cachedHit.isStale)
        assertEquals(2, fakePort.requests.size)
        assertEquals("制度分析 V1", (cachedHit.artifact as AuditedArtifact.CompanionGuide).genreLabel)

        val refreshed = engine.runTool(
            CompanionRequest(imported.workId, ToolId("companion_guide"), ToolScope.Chapter(ChapterOrdinal(1)), forceRefresh = true),
        ).toList().last() as CompanionEvent.Done
        assertEquals(3, fakePort.requests.size)
        assertEquals("制度分析 V2", (refreshed.artifact as AuditedArtifact.CompanionGuide).genreLabel)
    }

    @Test
    fun `DesktopCacheImporter loads precompiled companion json without LLM call`() = runTest {
        val epub = createSampleEpub("desktop.epub")
        val imported = vault.importLocalBook(epub.absolutePath).getOrThrow()
        val cacheDir = tempFolder.newFolder("desktop_cache")
        val ch1 = File(cacheDir, "ch_01").apply { mkdirs() }
        File(ch1, "companion.json").writeText(completeGuideJson("桌面预编译"))

        val fakePort = QueueLlmPort()
        val ai = AiRuntimeTestFactory.createInMemory(
            configDir = tempFolder.newFolder("ai_desk"),
            providerAdapters = mapOf(ProviderKind.OPENAI_COMPAT to fakePort),
        )
        val engine = CompanionEngineFactory.create(
            libraryVault = vault,
            aiRuntime = ai,
            profileRegistry = registry,
            context = context,
            filesRoot = filesRoot,
            allowInMemoryDb = true,
        )
        (engine as? Closeable)?.let { closeables += it }

        engine.importDesktopPrecomputedCache(imported.workId, cacheDir.absolutePath)
        val hit = engine.runTool(
            CompanionRequest(imported.workId, ToolId("companion_guide"), ToolScope.Chapter(ChapterOrdinal(1))),
        ).toList().single() as CompanionEvent.CachedHit
        assertEquals(0, fakePort.requests.size)
        assertEquals("桌面预编译", (hit.artifact as AuditedArtifact.CompanionGuide).genreLabel)
    }

    private fun completeGuideJson(genreLabel: String): String = """
        {
          "genre_label": "$genreLabel",
          "read_minutes": "10 分钟",
          "pre": {
            "opening": "讨论制度如何降低交易成本。",
            "stops": [{"title": "起势", "pct_label": "0–100%", "pct_span": 100, "desc": "先看主线", "block_id": "B01"}],
            "questions": [{"q": "为什么需要规则？", "hint": "看交易成本", "block_id": "B02"}],
            "glossary": [{"term": "规则", "def": "约束行为的约定"}]
          },
          "during": {
            "notes": [{"block_ids": ["B01", "B02"], "title": "主干", "action": "界定问题", "action_kind": "primary", "move": "立论。", "terms": [], "quotes": []}]
          },
          "post": {
            "core_thesis": "规则降低不确定性。",
            "hooks": [{"kind_label": "核心观点", "kind": "primary", "headline": "规则减少摩擦", "quote": "", "block_id": "B01"}]
          }
        }
    """.trimIndent()

    private fun createSampleEpub(name: String): File {
        val outFile = File(tempFolder.root, name)
        val ch1 = """
            <?xml version="1.0" encoding="utf-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章</title></head><body>
            <h1>第一章</h1>
            <p>现代社会依赖清晰的规则来降低日常交易中的不确定性。</p>
            <p>诺斯强调，制度本质上是一套博弈规则，它决定了合作与竞争的边界。</p>
            <p>当执行成本过高时，原本有效的契约也会在实践中慢慢失灵。</p>
            <p>历史比较显示，路径锁定会让低效秩序维持很长时间。</p>
            </body></html>
        """.trimIndent()
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            fun put(entryName: String, body: String) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(body.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>测试书</dc:title><dc:creator>作者</dc:creator><dc:language>zh</dc:language></metadata><manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="ch1"/></spine></package>""",
            )
            put("OEBPS/ch1.xhtml", ch1)
        }
        return outFile
    }

    private class QueueLlmPort : LlmProviderPort {
        override val capabilities = ProviderCapabilities(supportsJsonSchema = true, supportsVision = false, contextWindow = 128_000)
        private val queue = ArrayDeque<String>()
        val requests = CopyOnWriteArrayList<LlmPromptRequest>()

        fun enqueue(text: String) {
            queue.addLast(text)
        }

        override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> = flow {
            requests += payload
            val text = queue.pollFirst() ?: error("No queued response for request #${requests.size}")
            emit(LlmStreamEvent.Completed(fullText = text, usage = TokenUsage(inputTokens = 100L, outputTokens = 200L, totalTokens = 300L)))
        }
    }
}
