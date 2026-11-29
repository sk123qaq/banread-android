package app.banread.reader

import android.content.Context
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TypographyProfile
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderPerformanceContractsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private val json = Json { encodeDefaults = true; prettyPrint = false }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("banread_perf_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
    }

    @After
    fun tearDown() {
        db.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `applyAppearance and FoliateWebAdapter deduplicate identical style payloads`() = runTest {
        val bcBook = buildBcBook(tempFolder.newFile("P001.bcbook"), chapterCount = 3)
        val imported = vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        val countingPort = CountingRendererPort()
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = countingPort,
            db = db,
            deviceId = DeviceId("perf-test"),
            ioDispatcher = testDispatcher,
            collectorDispatcher = testDispatcher,
            ownsDatabase = false,
            progressDebounceMs = 350L,
        )
        try {
            engine.open(imported.workId, ReadingSurfaceMode.REFLOWABLE)
            assertEquals(1, countingPort.styleUpdateCount)

            countingPort.styleUpdateCount = 0
            val typo = TypographyProfile(
                fontFamily = "LXGW WenKai",
                fontSizeSp = 20f,
                lineHeightMultiplier = 1.8f,
                paragraphSpacingDp = 12f,
                horizontalMarginDp = 24f,
                squeezeChinesePunctuation = true,
            )
            repeat(6) {
                engine.applyAppearance(ReaderTheme.SEPIA_WARM, typo, PaginationMode.COVER)
            }
            assertEquals(
                "Identical repeated applyAppearance calls must emit only 1 updateStyles",
                1,
                countingPort.styleUpdateCount,
            )
        } finally {
            engine.close()
        }

        val recordedScripts = mutableListOf<String>()
        val recordingWebView = object : WebView(context) {
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                recordedScripts += script
                super.evaluateJavascript(script, resultCallback)
            }
        }
        val adapter = FoliateWebAdapter(context, filesRoot)
        adapter.attachWebView(recordingWebView)
        val bridge = Shadows.shadowOf(recordingWebView).getJavascriptInterface("BanReadNative")
        bridge.javaClass.getDeclaredMethod("onBridgeReady", String::class.java).invoke(bridge, "{}")
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        adapter.setHorizontalMarginDp(22f)
        adapter.setPaginationMode(PaginationMode.SLIDE)
        adapter.updateStyles("body { color: #111; }")
        adapter.updateStyles("body { color: #111; }")
        adapter.setPaginationMode(PaginationMode.SLIDE)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "FoliateWebAdapter must skip duplicate updateStyles/setPaginationMode JS calls",
            1,
            recordedScripts.count { it.contains("BanReadBridge.updateStyles") },
        )
    }

    @Test
    fun `FoliateWebAdapter pools and reuses WebView across releases without leaking or dropping queued openBook scripts`() = runTest {
        val adapter = FoliateWebAdapter(context, filesRoot)
        val firstWebView = adapter.acquireWebView(context)
        val bridge = Shadows.shadowOf(firstWebView).getJavascriptInterface("BanReadNative")
        bridge.javaClass.getDeclaredMethod("onBridgeReady", String::class.java).invoke(bridge, "{}")
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Releasing to pool detaches from parent without destroying the warm WebView.
        adapter.releaseToPool(firstWebView)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Opening another book while detached queues openBook; re-acquiring returns the same WebView.
        adapter.load("https://appassets.androidplatform.net/books/NEXT_BOOK/", null)
        val reusedWebView = adapter.acquireWebView(context)
        assertSame("Expected pooled WebView reuse across reader re-entry", firstWebView, reusedWebView)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Destroying pooled WebView clears pool so subsequent acquire creates a new WebView.
        adapter.destroyPooledWebView()
        val recreatedWebView = adapter.acquireWebView(context)
        assertFalse("Expected new WebView after destroyPooledWebView()", reusedWebView === recreatedWebView)
        adapter.destroyPooledWebView()
    }

    @Test
    fun `debounced relocate updates activeState immediately, coalesces SQLite writes, and flushes on open or flushPendingProgress`() = runTest {
        val w1 = vault.ingestStudyPack(buildBcBook(tempFolder.newFile("P101.bcbook"), 6).absolutePath).getOrThrow().workId
        val w2 = vault.ingestStudyPack(buildBcBook(tempFolder.newFile("P102.bcbook"), 6).absolutePath).getOrThrow().workId

        val countingPort = CountingRendererPort()
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = countingPort,
            db = db,
            deviceId = DeviceId("perf-debounce"),
            ioDispatcher = testDispatcher,
            collectorDispatcher = testDispatcher,
            ownsDatabase = false,
            progressDebounceMs = 350L,
        )
        try {
            engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
            val initialSaved = db.readerDao().findProgress(w1.raw)
            assertNotNull(initialSaved)
            assertTrue(initialSaved!!.cursorJson.contains("\"ordinal\":2"))

            val anchors = (3..6).associateWith { ord ->
                vault.resolveAnchor(w1, ChapterOrdinal(ord), BlockId("B01"))
            }
            val w2Ch4 = vault.resolveAnchor(w2, ChapterOrdinal(4), BlockId("B01"))

            // Rapidly turn pages 3, 4, 5 within the 350ms debounce window.
            for (ord in 3..5) {
                countingPort.emitLocation(anchors.getValue(ord))
                advanceTimeBy(50L)
            }

            // _activeState must update immediately even before SQLite flush.
            assertEquals(ChapterOrdinal(5), engine.activeState.value.currentCursor?.ordinal)
            val stillUnflushed = db.readerDao().findProgress(w1.raw)
            assertTrue(
                "Expected SQLite write to remain debounced before 350ms (virtualTime=${testScheduler.currentTime}), got ${stillUnflushed?.cursorJson}",
                stillUnflushed!!.cursorJson.contains("\"ordinal\":2"),
            )

            // Advancing past the 350ms debounce flushes the final position (ordinal 5).
            advanceTimeBy(360L)
            advanceUntilIdle()
            val flushedAfterDebounce = db.readerDao().findProgress(w1.raw)
            assertTrue(
                "Expected ordinal 5 persisted after debounce, got ${flushedAfterDebounce?.cursorJson}",
                flushedAfterDebounce!!.cursorJson.contains("\"ordinal\":5"),
            )

            // Turn to chapter 6 and switch to w2 before debounce fires: open(w2) must flush w1 first.
            countingPort.emitLocation(anchors.getValue(6))
            advanceTimeBy(20L)
            assertEquals(ChapterOrdinal(6), engine.activeState.value.currentCursor?.ordinal)

            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
            val w1PersistedBeforeSwitch = db.readerDao().findProgress(w1.raw)
            assertTrue(
                "Expected open(w2) to flush w1 ordinal 6 before switching, got ${w1PersistedBeforeSwitch?.cursorJson}",
                w1PersistedBeforeSwitch!!.cursorJson.contains("\"ordinal\":6"),
            )

            // Turn page in w2 and explicitly flushPendingProgress().
            countingPort.emitLocation(w2Ch4)
            advanceTimeBy(10L)
            engine.flushPendingProgress()
            val w2Flushed = db.readerDao().findProgress(w2.raw)
            assertTrue(
                "Expected flushPendingProgress() to write ordinal 4 immediately, got ${w2Flushed?.cursorJson}",
                w2Flushed!!.cursorJson.contains("\"ordinal\":4"),
            )
        } finally {
            engine.close()
        }
    }

    @Test
    fun `reader_bridge JS skips pin-note DOM queries when no pin-notes exist, renders and cleans up when toggled, and dedupes updateStyles`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_perf_bridge.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

            let pinQueryCount = 0;
            let setStylesCount = 0;
            const createdDetails = [];

            const fakeBlock = {
                nodeType: 1,
                getAttribute: (k) => (k === 'data-block-id' ? 'B02' : null),
                classList: { add() {}, remove() {}, contains() { return false; } },
                insertAdjacentElement(pos, el) {
                    if (pos === 'afterend') createdDetails.push(el);
                }
            };

            const fakeDoc = {
                body: { getAttribute: () => '2' },
                addEventListener() {},
                createElement(tag) {
                    const el = {
                        tagName: tag.toUpperCase(),
                        className: '',
                        attrs: {},
                        children: [],
                        textContent: '',
                        setAttribute(k, v) { this.attrs[k] = String(v); },
                        getAttribute(k) { return this.attrs[k] || null; },
                        appendChild(c) { this.children.push(c); },
                        parentNode: {
                            removeChild(child) {
                                const idx = createdDetails.indexOf(child);
                                if (idx >= 0) createdDetails.splice(idx, 1);
                            }
                        }
                    };
                    return el;
                },
                querySelectorAll(sel) {
                    if (sel.indexOf('details.pin-note') >= 0) {
                        pinQueryCount++;
                        return createdDetails.slice();
                    }
                    if (sel === '[data-block-id]') return [fakeBlock];
                    return [];
                }
            };

            class FakeRenderer {
                constructor() {
                    this.attrs = {};
                    this.pages = 5;
                    this.page = 2;
                    this.styles = '';
                }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles(s) { setStylesCount++; this.styles = s; }
                getContents() { return [{ index: 0, doc: fakeDoc }]; }
                async goTo() {}
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = { sections: [{ id: 'OEBPS/ch_02.xhtml' }] };
                }
                addEventListener(type, fn) {
                    (this.listeners[type] = this.listeners[type] || []).push(fn);
                }
                emit(type, detail) {
                    for (const fn of (this.listeners[type] || [])) fn({ detail, preventDefault() {} });
                }
                async open() {}
                async init() {}
                async addAnnotation() {}
                async deleteAnnotation() {}
                close() {}
                remove() {}
            }

            let view = null;
            const sandbox = {
                console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
                setTimeout, clearTimeout,
                fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
                document: {
                    getElementById: () => ({ appendChild() {} }),
                    createElement: () => { view = new FakeView(); return view; }
                },
                BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
                Foliate: {
                    Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                    EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_02.xhtml' }] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(${org.json.JSONObject.quote(bridgeFile.absolutePath)}, 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_PERF/');

                // 1. No pin-notes: 5 relocates must NOT scan details.pin-note
                for (let i = 0; i < 5; i++) {
                    view.emit('relocate', { fraction: 0.2 * i, section: { current: 0 } });
                }
                assert.strictEqual(pinQueryCount, 0, 'relocate without pin-notes must O(1) skip pin-note querySelectorAll');

                // 2. Add a pin-note annotation -> renders details.pin-note
                await bridge.renderDecorations([
                    { noteId: 'pin1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: '重要伏笔' }
                ]);
                assert.strictEqual(createdDetails.length, 1);

                // 3. Delete all annotations -> removes rendered details.pin-note, then future relocates O(1) early-exit again
                await bridge.renderDecorations([]);
                assert.strictEqual(createdDetails.length, 0);
                const queriesAfterClear = pinQueryCount;
                view.emit('relocate', { fraction: 0.5, section: { current: 0 } });
                view.emit('relocate', { fraction: 0.6, section: { current: 0 } });
                assert.strictEqual(pinQueryCount, queriesAfterClear, 'after clearing pin-notes, relocate must O(1) skip again');

                // 4. updateStyles deduplicates identical payloads
                setStylesCount = 0;
                bridge.updateStyles('body { font-size: 18px; }', 'SLIDE', 20);
                bridge.updateStyles('body { font-size: 18px; }', 'SLIDE', 20);
                assert.strictEqual(setStylesCount, 1, 'identical updateStyles must call renderer.setStyles once');

                // 5. resetTransientState exists and executes cleanly
                assert.strictEqual(typeof bridge.resetTransientState, 'function');
                bridge.resetTransientState();
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node perf bridge test failed: $output", 0, proc.waitFor())
    }

    @Test
    fun `reader_bridge JS suppresses tap-induced snap while preserving swipe snap`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_tap_snap_guard.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

            let snapCalls = [];
            let nextCalls = 0;
            let prevCalls = 0;

            class FakeRenderer {
                constructor() {
                    this.listeners = {};
                    this.attrs = {};
                    this.pages = 6;
                    this.page = 2;
                }
                addEventListener(type, fn) {
                    (this.listeners[type] = this.listeners[type] || []).push(fn);
                }
                emit(type, ev) {
                    for (const fn of (this.listeners[type] || [])) fn(ev);
                }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles() {}
                snap(vx, vy) { snapCalls.push({ vx, vy }); }
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = { sections: [{ id: 'OEBPS/ch_02.xhtml' }] };
                }
                addEventListener(type, fn) {
                    (this.listeners[type] = this.listeners[type] || []).push(fn);
                }
                async open() {}
                async init() {}
                async next() { nextCalls++; }
                async prev() { prevCalls++; }
                close() {}
                remove() {}
            }

            let view = null;
            const sandbox = {
                console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError, Date,
                setTimeout, clearTimeout,
                fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
                document: {
                    getElementById: () => ({ appendChild() {} }),
                    createElement: () => { view = new FakeView(); return view; }
                },
                BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
                Foliate: {
                    Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                    EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_02.xhtml' }] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(${org.json.JSONObject.quote(bridgeFile.absolutePath)}, 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_TAP/');

                // 1. Tap with 1px micro-jitter + nextPage(): snap must be suppressed
                view.renderer.emit('touchstart', { changedTouches: [{ screenX: 900, screenY: 1200 }] });
                view.renderer.emit('touchmove', { changedTouches: [{ screenX: 901, screenY: 1201 }] });
                bridge.nextPage();
                view.renderer.snap(0, 0);
                assert.strictEqual(nextCalls, 1);
                assert.strictEqual(snapCalls.length, 0, 'tap + nextPage must suppress foliate touchend snap');

                // 2. Pure tap without nextPage() must also suppress snap
                view.renderer.emit('touchstart', { changedTouches: [{ screenX: 540, screenY: 1200 }] });
                view.renderer.snap(0, 0);
                assert.strictEqual(snapCalls.length, 0, 'pure tap must not trigger snap');

                // 3. Real swipe (> 6px drag) after suppress window expires MUST still invoke snap
                const origNow = sandbox.Date.now;
                let nowOffset = 1000;
                sandbox.Date.now = () => origNow() + nowOffset;
                view.renderer.emit('touchstart', { changedTouches: [{ screenX: 850, screenY: 1200 }] });
                view.renderer.emit('touchmove', { changedTouches: [{ screenX: 200, screenY: 1200 }] });
                view.renderer.snap(-1.5, 0);
                assert.strictEqual(snapCalls.length, 1, 'real swipe must still call underlying renderer.snap');
                assert.strictEqual(snapCalls[0].vx, -1.5);

                // 4. prevPage suppresses snap as well
                bridge.prevPage();
                view.renderer.snap(-1.0, 0);
                assert.strictEqual(prevCalls, 1);
                assert.strictEqual(snapCalls.length, 1, 'prevPage must suppress snap during turn window');
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node tap snap guard test failed: $output", 0, proc.waitFor())
    }

    private class CountingRendererPort : BookRendererPort {
        private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
        override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()
        var styleUpdateCount = 0

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) {
            styleUpdateCount++
        }
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit

        fun emitLocation(anchor: ReadingAnchor) {
            check(_locationEvents.tryEmit(anchor))
        }
    }

    private fun buildBcBook(dest: File, chapterCount: Int): File {
        val uid = dest.nameWithoutExtension
        val entries = mutableListOf<LogicalChapterEntry>()
        val mdFiles = linkedMapOf<String, String>()
        for (ord in 1..chapterCount) {
            val n = ord.toString().padStart(2, '0')
            val fileName = "${n}_ch.md"
            val role = if (ord == 1) ChapterRole.FRONT_BACK else ChapterRole.BODY
            val title = if (ord == 1) "导言" else "第 $ord 章"
            val body = "# $title\n\n第 $ord 章测试正文。\n"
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
            title = "性能测试书 $uid",
            author = "作者",
            subjects = listOf("文学"),
            readType = ReadProfileId("literature"),
            subKind = "",
            bookSourceSha256 = BookSourceHash(sha256Hex(uid.toByteArray())),
            clothColor = "#1E3A36",
            logicalChapters = entries,
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            for ((name, content) in mdFiles) {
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
