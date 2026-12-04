package app.banread.reader

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.AnnotationTokens
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSearchHit
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.HighlightStyle
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextAlignment
import app.banread.model.TextQuote
import app.banread.model.TypographyProfile
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W22ReaderEngineAndBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: LibraryVault
    private lateinit var fakeRenderer: FakeRendererAdapter
    private lateinit var engine: ReaderEngine
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("w22_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        fakeRenderer = FakeRendererAdapter()
        engine = ReaderEngineFactory.create(
            context = context,
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = fakeRenderer,
            deviceId = DeviceId("w22-device"),
            allowInMemory = true,
        )
    }

    @After
    fun tearDown() {
        (engine as? Closeable)?.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `chapter iframe blob navigation from app assets is allowed in subframes only`() {
        assertFalse(urlDecision("blob:https://appassets.androidplatform.net/chapter-1", mainFrame = false))
        assertTrue(urlDecision("blob:https://appassets.androidplatform.net/chapter-1", mainFrame = true))
        assertFalse(urlDecision("https://appassets.androidplatform.net/assets/reader/reader_host.html", mainFrame = true))
    }

    @Test
    fun `foreign blob data and external navigation stay blocked`() {
        assertTrue(urlDecision("blob:https://evil.example.com/chapter-1", mainFrame = false))
        assertTrue(urlDecision("blob:null/chapter-1", mainFrame = false))
        assertTrue(urlDecision("data:text/html,<script>alert(1)</script>", mainFrame = false))
        assertTrue(urlDecision("https://evil.example.com/chapter-1", mainFrame = false))
    }

    private var readerRootSeq = 0

    private fun urlDecision(url: String, mainFrame: Boolean): Boolean {
        readerRootSeq += 1
        val adapter = FoliateWebAdapter(context, tempFolder.newFolder("w22_reader_root_$readerRootSeq"))
        val webView = WebView(context)
        adapter.attachWebView(webView)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val request = object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(url)
            override fun isForMainFrame(): Boolean = mainFrame
            override fun isRedirect(): Boolean = false
            override fun hasGesture(): Boolean = false
            override fun getMethod(): String = "GET"
            override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
        }
        return requireNotNull(webView.webViewClient).shouldOverrideUrlLoading(webView, request)
    }

    private suspend fun openFixture(): WorkId {
        val zip = buildMultiChapterBcBook(tempFolder.newFile("W22DEMO.bcbook"), chapterCount = 4)
        val workId = vault.ingestStudyPack(zip.absolutePath).getOrThrow().workId
        engine.open(workId, ReadingSurfaceMode.REFLOWABLE)
        return workId
    }

    @Test
    fun `updateAnnotation rewrites color style and comment then repaints non bookmark decorations`() = runTest {
        val workId = openFixture()
        val anchor = ReadingAnchor.BlockOffset(
            ordinal = ChapterOrdinal(2),
            blockId = BlockId("B01"),
            charStart = 0,
            charEnd = 4,
            snippet = "第二段",
        )
        engine.saveAnnotation(workId, anchor, AnnotationTokens.encode(HighlightStyle.BACKGROUND, "YELLOW"), "旧笔记")
        val saved = engine.listNoteLogEntries(workId).single()
        assertEquals(1, fakeRenderer.lastRenderedDecorations.size)

        val updated = engine.updateAnnotation(
            workId = workId,
            noteId = saved.noteId,
            colorToken = AnnotationTokens.encode(HighlightStyle.SOLID, "BLUE"),
            comment = "新笔记",
        )

        assertTrue(updated)
        val reloaded = engine.listNoteLogEntries(workId).single()
        assertEquals("SOLID:BLUE", reloaded.colorToken)
        assertEquals("新笔记", reloaded.comment)
        assertEquals("SOLID:BLUE", fakeRenderer.lastRenderedDecorations.single().colorToken)
        assertFalse(engine.updateAnnotation(workId, "missing-note", "BLUE", ""))
    }

    @Test
    fun `bookmark annotations persist but never reach renderDecorations`() = runTest {
        val workId = openFixture()
        val anchor = ReadingAnchor.BlockOffset(ChapterOrdinal(2), BlockId("B01"), 0, 3, "第二段")

        engine.saveAnnotation(workId, anchor, AnnotationTokens.BOOKMARK, "第 2 章")
        assertTrue(fakeRenderer.lastRenderedDecorations.isEmpty())

        val stored = engine.listNoteLogEntries(workId).single()
        assertTrue(AnnotationTokens.isBookmark(stored.colorToken))
        assertEquals("第 2 章", stored.comment)

        engine.saveAnnotation(workId, anchor, AnnotationTokens.encode(HighlightStyle.BACKGROUND, "GREEN"), "")
        assertEquals(1, fakeRenderer.lastRenderedDecorations.size)
        assertEquals(2, engine.listNoteLogEntries(workId).size)
    }

    @Test
    fun `searchInBook falls back to library block search and skips blank queries`() = runTest {
        val workId = openFixture()

        assertTrue(engine.searchInBook(workId, "  ").isEmpty())

        val hits = engine.searchInBook(workId, "第一段")
        assertTrue(hits.isNotEmpty())
        val first = hits.first() as BookSearchHit
        assertNotNull(first.blockId)
        assertEquals(ChapterOrdinal(1), first.ordinal)
        assertEquals("第一段", first.snippet.substring(first.matchStart, first.matchEnd))
    }

    @Test
    fun `typography textAlignment drives css text-align`() = runTest {
        val workId = openFixture()
        engine.applyTypography(
            TypographyProfile(
                fontFamily = "Noto Serif CJK SC",
                fontSizeSp = 18f,
                lineHeightMultiplier = 1.6f,
                paragraphSpacingDp = 12f,
                horizontalMarginDp = 20f,
                squeezeChinesePunctuation = true,
                textAlignment = TextAlignment.LEFT,
            ),
        )
        assertTrue(fakeRenderer.lastCssPayload.contains("text-align: left"))

        engine.applyTypography(
            TypographyProfile(
                fontFamily = "Noto Serif CJK SC",
                fontSizeSp = 18f,
                lineHeightMultiplier = 1.6f,
                paragraphSpacingDp = 12f,
                horizontalMarginDp = 20f,
                squeezeChinesePunctuation = true,
                textAlignment = TextAlignment.JUSTIFY,
            ),
        )
        assertTrue(fakeRenderer.lastCssPayload.contains("text-align: justify"))
        assertEquals(workId, fakeRenderer.openedWorkId ?: workId)
    }

    @Test
    fun `reader bridge arbitrates taps without delay and handles search plus bookmark skip`() = runTest {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val script = tempFolder.newFile("w22_bridge.js")
        script.writeText(bridgeHarness(bridgeFile.absolutePath))
        val proc = ProcessBuilder("node", script.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node W2-2 bridge harness failed:\n$output", 0, proc.waitFor())
    }

    private fun bridgeHarness(bridgePath: String): String = """
        const assert = require('assert');
        const fs = require('fs');
        const vm = require('vm');

        const nativeCalls = [];
        let createdView = null;

        function makeNode(overlay) {
            return {
                nodeType: 1,
                tagName: overlay ? 'A' : 'P',
                parentNode: null,
                matches: () => Boolean(overlay),
                closest: () => null,
            };
        }

        const docListeners = {};
        const fakeDoc = {
            defaultView: {
                frameElement: { getBoundingClientRect: () => ({ left: 100, top: 50 }) },
                getSelection: () => null,
            },
            addEventListener: (type, fn) => { (docListeners[type] = docListeners[type] || []).push(fn); },
            querySelectorAll: () => [],
            createElement: () => ({
                setAttribute() {},
                appendChild() {},
                addEventListener() {},
                style: {},
                classList: { add() {}, remove() {} },
            }),
            getElementById: () => null,
        };

        const hostListeners = {};

        class FakeOverlayer {
            constructor() { this.hitValue = null; }
            hitTest() { return this.hitValue == null ? [] : [this.hitValue, {}]; }
        }

        class FakeRenderer {
            constructor() { this.attrs = {}; this.scrolled = false; this.contents = null; }
            setAttribute(k, v) { this.attrs[k] = String(v); }
            removeAttribute(k) { delete this.attrs[k]; }
            setStyles() {}
            getContents() { return this.contents || []; }
            getBoundingClientRect() { return { width: 400 }; }
            async goTo() {}
        }

        class FakeView {
            constructor() {
                this.listeners = {};
                this.renderer = new FakeRenderer();
                this.book = { sections: [{ id: 'OEBPS/ch_03.xhtml' }, { id: 'OEBPS/ch_04.xhtml' }] };
                this.added = [];
                this.cleared = 0;
                this.searchImpl = null;
                this.resolvedCfis = [];
                this.resolveCFIResult = null;
                createdView = this;
            }
            addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
            emit(type, detail) { for (const fn of (this.listeners[type] || [])) fn({ detail, preventDefault() {} }); }
            async open() {}
            async init() {}
            async goTo() {}
            async addAnnotation(item) { this.added.push(item); }
            async deleteAnnotation() {}
            search(params) { return this.searchImpl(params); }
            resolveCFI(cfi) { this.resolvedCfis.push(cfi); return this.resolveCFIResult; }
            clearSearch() { this.cleared += 1; }
            close() {}
            remove() {}
        }

        const overlayer = new FakeOverlayer();

        const sandbox = {
            console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
            setTimeout, clearTimeout, Date, parseInt,
            innerWidth: 1000,
            innerHeight: 800,
            fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
            document: {
                getElementById: () => ({ appendChild() {} }),
                createElement: () => new FakeView(),
                addEventListener: (type, fn) => { (hostListeners[type] = hostListeners[type] || []).push(fn); },
                tagName: 'HTML',
            },
            BanReadNative: {
                onBridgeReady: () => {},
                onRelocated: () => {},
                onError: (p) => nativeCalls.push(['onError', p]),
                onTapZone: (p) => nativeCalls.push(['onTapZone', JSON.parse(p)]),
                onAnnotationClicked: (p) => nativeCalls.push(['onAnnotationClicked', JSON.parse(p)]),
                onSearchResults: (p) => nativeCalls.push(['onSearchResults', JSON.parse(p)]),
            },
            Foliate: {
                Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                EPUB: class { constructor() {} async init() { return { sections: [] }; } },
            },
        };
        sandbox.globalThis = sandbox;
        vm.runInNewContext(fs.readFileSync(${org.json.JSONObject.quote(bridgePath)}, 'utf8'), sandbox);

        function tapDoc(startTarget, clientX, clientY, evTarget) {
            for (const fn of (docListeners['touchstart'] || [])) {
                fn({ changedTouches: [{ screenX: clientX, screenY: clientY, clientX, clientY }], target: startTarget });
            }
            for (const fn of (docListeners['touchend'] || [])) {
                fn({ changedTouches: [{ screenX: clientX, screenY: clientY, clientX, clientY }], target: evTarget || startTarget });
            }
        }

        function zones() { return nativeCalls.filter((c) => c[0] === 'onTapZone').map((c) => c[1].zone); }

        (async () => {
            const bridge = sandbox.BanReadBridge;
            await bridge.openBook('https://appassets.androidplatform.net/books/B1/');
            const view = createdView;
            view.renderer.contents = [{ index: 0, doc: fakeDoc, overlayer }];
            view.emit('load', { doc: fakeDoc, index: 0 });

            const body = makeNode(false);
            tapDoc(body, 150, 300);
            assert.deepStrictEqual(zones(), ['PREV'], 'left edge tap must翻页 immediately');
            tapDoc(body, 900, 300);
            assert.deepStrictEqual(zones(), ['PREV', 'NEXT'], 'right edge tap must翻页 immediately');
            tapDoc(body, 600, 300);
            assert.deepStrictEqual(zones(), ['PREV', 'NEXT', 'CENTER'], 'center tap must open HUD immediately');

            for (const fn of (docListeners['touchstart'] || [])) {
                fn({ changedTouches: [{ screenX: 600, screenY: 300, clientX: 600, clientY: 300 }], target: body });
            }
            for (const fn of (docListeners['touchmove'] || [])) {
                fn({ changedTouches: [{ screenX: 640, screenY: 300, clientX: 640, clientY: 300 }], target: body });
            }
            for (const fn of (docListeners['touchend'] || [])) {
                fn({ changedTouches: [{ screenX: 640, screenY: 300, clientX: 640, clientY: 300 }], target: body });
            }
            assert.deepStrictEqual(zones().length, 3, 'drag must not page');

            tapDoc(makeNode(true), 150, 300);
            assert.deepStrictEqual(zones().length, 3, 'link/overlay target must win over tap zones');

            fakeDoc.defaultView.getSelection = () => ({ isCollapsed: false });
            tapDoc(body, 600, 300);
            assert.deepStrictEqual(zones().length, 3, 'text selection must suppress tap zones');
            fakeDoc.defaultView.getSelection = () => null;

            await bridge.renderDecorations([
                { noteId: 'bookmark-1', anchor: { ordinal: 3, blockId: 'B01' }, colorToken: 'BOOKMARK', comment: 'mark' },
                { noteId: 'note-1', anchor: { cfi: 'epubcfi(/6/6!/4/2)' }, colorToken: 'SOLID:BLUE', comment: 'note' }
            ]);
            assert.deepStrictEqual(view.added.map((a) => a.noteId), ['note-1'], 'bookmarks never become highlights');

            overlayer.hitValue = 'epubcfi(/6/6!/4/2)';
            tapDoc(body, 600, 300);
            const clicks = nativeCalls.filter((c) => c[0] === 'onAnnotationClicked');
            assert.strictEqual(clicks.length, 1, 'overlayer hit must raise annotation click');
            assert.strictEqual(clicks[0][1].noteId, 'note-1');
            assert.deepStrictEqual(zones().length, 3, 'annotation hit must not page');

            view.renderer.contents = [{ index: 0, doc: { querySelectorAll: () => [], addEventListener() {} }, overlayer }];
            tapDoc(body, 600, 300);
            assert.strictEqual(nativeCalls.filter((c) => c[0] === 'onAnnotationClicked').length, 1,
                'overlayer of a different doc must be ignored');
            view.renderer.contents = [{ index: 0, doc: fakeDoc, overlayer }];
            assert.deepStrictEqual(zones().length, 4, 'unmatched doc tap falls through to tap zone');
            overlayer.hitValue = null;

            bridge.updateStyles('body {}', 'VERTICAL_SCROLL', 24);
            tapDoc(body, 150, 300);
            tapDoc(body, 900, 300);
            assert.deepStrictEqual(zones().length, 4, 'vertical scroll mode must reject edge paging');
            tapDoc(body, 600, 300);
            assert.deepStrictEqual(zones().length, 5, 'center tap still works in vertical scroll');
            assert.strictEqual(zones()[4], 'CENTER');

            bridge.updateStyles('body {}', 'SLIDE', 24);
            view.resolveCFIResult = { index: 1 };
            view.searchImpl = async function* () {
                yield { progress: 0.5 };
                yield { label: '第四章', subitems: [{ cfi: 'epubcfi(/6/8!/4/6)', excerpt: { pre: '前文', match: '关键词', post: '后文' } }] };
                yield 'done';
            };
            await bridge.searchInBook('关键词', 'req-1', 10);
            const results = nativeCalls.filter((c) => c[0] === 'onSearchResults').map((c) => c[1]);
            assert.strictEqual(results.length, 1);
            assert.strictEqual(results[0].requestId, 'req-1');
            assert.strictEqual(results[0].supported, true);
            assert.strictEqual(results[0].results.length, 1, 'progress and done items are skipped');
            assert.strictEqual(results[0].results[0].match, '关键词');
            assert.strictEqual(results[0].results[0].chapterTitle, '第四章');
            assert.deepStrictEqual(view.resolvedCfis, ['epubcfi(/6/8!/4/6)']);
            assert.strictEqual(results[0].results[0].ordinal, 4, 'cfi fallback resolves real foliate sections');

            let releaseSlow = null;
            view.searchImpl = async function* () {
                yield { progress: 0 };
                await new Promise((resolve) => { releaseSlow = resolve; });
                yield { label: '旧结果', subitems: [{ cfi: 'epubcfi(/6/6!/4/6)', excerpt: { match: '旧' } }] };
            };
            const slow = bridge.searchInBook('旧', 'req-slow', 10);
            await new Promise((resolve) => setTimeout(resolve, 10));
            view.searchImpl = async function* () {
                yield { label: '新结果', subitems: [{ cfi: 'epubcfi(/6/8!/4/6)', excerpt: { match: '新' } }] };
            };
            await bridge.searchInBook('新', 'req-new', 10);
            releaseSlow();
            await slow;
            const latest = nativeCalls.filter((c) => c[0] === 'onSearchResults').map((c) => c[1]);
            assert.deepStrictEqual(latest.map((r) => r.requestId), ['req-1', 'req-new'],
                'superseded search never notifies');

            const blockEl = { nodeType: 1, style: {}, closest: (sel) => (sel === '[data-block-id]' ? blockEl : null) };
            view.resolveCFIResult = { index: 0, anchor: () => ({ startContainer: blockEl }) };
            await bridge.goToAnchor(JSON.stringify({ ordinal: 3, cfi: 'epubcfi(/6/6!/4/2)' }), 1600);
            assert.ok(view.resolvedCfis.indexOf('epubcfi(/6/6!/4/2)') >= 0, 'pulse resolves via resolveCFI');
            await new Promise((resolve) => setTimeout(resolve, 100));
            assert.strictEqual(blockEl.style.outline, '2px solid #F59E0B', 'cfi pulse outlines target block');

            await bridge.searchInBook('  ', 'req-2', 10);
            const unsupported = nativeCalls.filter((c) => c[0] === 'onSearchResults')
                .map((c) => c[1])
                .find((r) => r.requestId === 'req-2');
            assert.ok(unsupported, 'blank query still notifies');
            assert.strictEqual(unsupported.supported, false);

            bridge.clearSearch();
            assert.strictEqual(view.cleared, 1);
        })().catch((err) => { console.error(err); process.exit(1); });
    """.trimIndent()

    private class FakeRendererAdapter : BookRendererPort {
        private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
        override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

        var openedWorkId: WorkId? = null
        var lastCssPayload: String = ""
        var lastRenderedDecorations: List<NoteLogEntry> = emptyList()

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) {
            lastCssPayload = lastCssPayload
        }

        override suspend fun navigate(anchor: ReadingAnchor) = Unit

        override suspend fun updateStyles(cssPayload: String) {
            lastCssPayload = cssPayload
        }

        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) {
            lastRenderedDecorations = annotations
        }
    }

    private fun buildMultiChapterBcBook(dest: File, chapterCount: Int): File {
        val uid = dest.nameWithoutExtension
        val entries = mutableListOf<LogicalChapterEntry>()
        val mdFiles = linkedMapOf<String, String>()

        for (ord in 1..chapterCount) {
            val n = ord.toString().padStart(2, '0')
            val fileName = "${n}_ch.md"
            val role = if (ord == 1) ChapterRole.FRONT_BACK else ChapterRole.BODY
            val title = if (ord == 1) "导言" else "第 $ord 章"
            val body = "# $title\n\n第 $ord 章第一段测试正文内容。\n\n第 $ord 章第二段测试正文内容。\n"
            mdFiles[fileName] = body
            entries += LogicalChapterEntry(
                ordinal = ChapterOrdinal(ord),
                n = n,
                title = title,
                chapterRole = role,
                merged = false,
                sourceFiles = listOf(fileName),
                chapterContentSha256 = ChapterContentHash(sha256Hex(body.toByteArray())),
                chars = body.count { !it.isWhitespace() },
            )
        }

        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "W2-2 引擎测试书 $uid",
            author = "测试作者",
            subjects = listOf("文学"),
            readType = ReadProfileId("literature"),
            subKind = "",
            bookSourceSha256 = BookSourceHash(sha256Hex(uid.toByteArray())),
            clothColor = "#3B5998",
            logicalChapters = entries,
        )

        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            for ((fileName, body) in mdFiles) {
                zos.putNextEntry(ZipEntry("md/$fileName"))
                zos.write(body.toByteArray())
                zos.closeEntry()
            }
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
