package app.banread.reader

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class ReaderPinNoteBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `renderPinNotes builds safe Markdown DOM, dynamic summary, and preserves open state on in-place update`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_pin_note_markdown.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

            const createdDetails = [];

            function makeEl(tag) {
                const el = {
                    nodeType: 1,
                    tagName: tag.toUpperCase(),
                    className: '',
                    attrs: {},
                    children: [],
                    parentNode: null,
                    open: false,
                    _textContent: '',
                    setAttribute(k, v) { this.attrs[k] = String(v); },
                    getAttribute(k) { return Object.prototype.hasOwnProperty.call(this.attrs, k) ? this.attrs[k] : null; },
                    appendChild(child) {
                        child.parentNode = this;
                        this.children.push(child);
                        return child;
                    },
                    removeChild(child) {
                        const idx = this.children.indexOf(child);
                        if (idx >= 0) {
                            this.children.splice(idx, 1);
                            child.parentNode = null;
                        }
                        return child;
                    },
                    replaceChild(newChild, oldChild) {
                        const idx = this.children.indexOf(oldChild);
                        if (idx >= 0) {
                            oldChild.parentNode = null;
                            newChild.parentNode = this;
                            this.children[idx] = newChild;
                        }
                        return oldChild;
                    }
                };
                Object.defineProperty(el, 'innerHTML', {
                    set() { throw new Error('innerHTML must never be used in renderPinNotes'); },
                    get() { return ''; }
                });
                Object.defineProperty(el, 'textContent', {
                    get() {
                        if (this.children.length === 0) return this._textContent;
                        return this.children.map(c => c.textContent).join('');
                    },
                    set(v) {
                        this.children = [];
                        this._textContent = String(v == null ? '' : v);
                    }
                });
                return el;
            }

            const blockContainer = {
                removeChild(child) {
                    const idx = createdDetails.indexOf(child);
                    if (idx >= 0) createdDetails.splice(idx, 1);
                }
            };

            const fakeBlock = {
                nodeType: 1,
                getAttribute: (k) => (k === 'data-block-id' ? 'B02' : null),
                classList: { add() {}, remove() {}, contains() { return false; } },
                insertAdjacentElement(pos, el) {
                    if (pos === 'afterend') {
                        el.parentNode = blockContainer;
                        createdDetails.push(el);
                    }
                }
            };

            const fakeDoc = {
                body: { getAttribute: () => '2' },
                addEventListener() {},
                createElement(tag) { return makeEl(tag); },
                createTextNode(text) {
                    return { nodeType: 3, textContent: String(text == null ? '' : text), parentNode: null };
                },
                querySelectorAll(sel) {
                    if (sel.indexOf('details.pin-note') >= 0) return createdDetails.slice();
                    if (sel === '[data-block-id]') return [fakeBlock];
                    return [];
                }
            };

            class FakeRenderer {
                constructor() { this.attrs = {}; this.pages = 4; this.page = 1; }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles() {}
                getContents() { return [{ index: 0, doc: fakeDoc }]; }
                async goTo() {}
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = { sections: [{ id: 'OEBPS/ch_02.xhtml' }] };
                }
                addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
                async open() {}
                async init() {}
                async addAnnotation() {}
                async deleteAnnotation() {}
                close() {}
                remove() {}
            }

            const sandbox = {
                console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
                setTimeout, clearTimeout,
                fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
                document: {
                    getElementById: () => ({ appendChild() {} }),
                    createElement: () => new FakeView()
                },
                BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
                Foliate: {
                    Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                    EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_02.xhtml' }] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_PIN_MD/');

                const mdComment = [
                    '# 第一章 导读地图',
                    '',
                    '这是概述 **加粗要点** 与 `inline_code` 说明。',
                    '',
                    '> 导读提示第一行',
                    '> 导读提示第二行',
                    '',
                    '## 一、核心节拍',
                    '',
                    '- **核心** · 第一点 [原文] [B02]',
                    '* 第二点',
                    '',
                    '1. 步骤一',
                    '2. 步骤二',
                    '',
                    '---',
                    '',
                    '```',
                    'const x = 1;',
                    '```'
                ].join('\n');

                await bridge.renderDecorations([
                    { noteId: 'p1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: mdComment }
                ]);

                assert.strictEqual(createdDetails.length, 1);
                const details = createdDetails[0];
                assert.strictEqual(details.className, 'pin-note');
                assert.strictEqual(details.getAttribute('data-banread-overlay-touch'), 'pin-note');
                assert.strictEqual(details.getAttribute('data-pin-for'), 'p1');

                assert.strictEqual(details.children.length, 2);
                const summary = details.children[0];
                const body = details.children[1];
                assert.strictEqual(summary.tagName, 'SUMMARY');
                assert.strictEqual(summary.textContent, '眉批 · 第一章 导读地图');
                assert.strictEqual(body.tagName, 'DIV');
                assert.strictEqual(body.className, 'pin-note-body');

                const tags = body.children.map(c => c.tagName + '.' + c.className);
                assert.deepStrictEqual(tags, [
                    'H4.pin-note-heading',
                    'P.pin-note-p',
                    'BLOCKQUOTE.pin-note-quote',
                    'H5.pin-note-subheading',
                    'UL.pin-note-list',
                    'OL.pin-note-list',
                    'HR.pin-note-rule',
                    'PRE.pin-note-code'
                ]);

                const pEl = body.children[1];
                assert.strictEqual(pEl.children.some(c => c.tagName === 'STRONG' && c.textContent === '加粗要点'), true);
                assert.strictEqual(pEl.children.some(c => c.tagName === 'CODE' && c.textContent === 'inline_code'), true);

                const quoteEl = body.children[2];
                assert.strictEqual(quoteEl.textContent, '导读提示第一行\n导读提示第二行');

                const ulEl = body.children[4];
                assert.strictEqual(ulEl.children.length, 2);
                assert.strictEqual(ulEl.children[0].tagName, 'LI');
                assert.strictEqual(ulEl.children[0].children.some(c => c.tagName === 'STRONG' && c.textContent === '核心'), true);

                const olEl = body.children[5];
                assert.strictEqual(olEl.children.length, 2);
                assert.strictEqual(olEl.children[0].tagName, 'LI');

                const preEl = body.children[7];
                assert.strictEqual(preEl.children[0].tagName, 'CODE');
                assert.strictEqual(preEl.children[0].textContent, 'const x = 1;');

                // User opens details; re-rendering identical comment keeps DOM & open state intact
                details.open = true;
                const prevBody = details.children[1];
                await bridge.renderDecorations([
                    { noteId: 'p1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: mdComment }
                ]);
                assert.strictEqual(createdDetails[0], details);
                assert.strictEqual(details.open, true);
                assert.strictEqual(details.children[1], prevBody);

                // Updating comment updates summary & body in-place while preserving open state
                const updatedComment = '# 这是一个超过二十八个字符的超长标题用来验证截断效果是否正常\n\n更新后的正文';
                await bridge.renderDecorations([
                    { noteId: 'p1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: updatedComment }
                ]);
                assert.strictEqual(createdDetails.length, 1);
                assert.strictEqual(createdDetails[0], details);
                assert.strictEqual(details.open, true);
                assert.strictEqual(summary.textContent, '眉批 · 这是一个超过二十八个字符的超长标题用来验证截断效果是否正…');
                assert.notStrictEqual(details.children[1], prevBody);
                assert.strictEqual(details.children[1].children[1].textContent, '更新后的正文');

                // Plain note without H1 uses plain '眉批' summary
                await bridge.renderDecorations([
                    { noteId: 'p2', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: '纯文本批注' }
                ]);
                assert.strictEqual(createdDetails.length, 1);
                assert.strictEqual(createdDetails[0].children[0].textContent, '眉批');
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath, bridgeFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node pin-note bridge test failed: $output", 0, proc.waitFor())
    }

    @Test
    fun `renderPinNotes degrades gracefully on minimal mock DOM without createTextNode or replaceChild`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_pin_note_minimal_dom.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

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
                    return {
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
                },
                querySelectorAll(sel) {
                    if (sel.indexOf('details.pin-note') >= 0) return createdDetails.slice();
                    if (sel === '[data-block-id]') return [fakeBlock];
                    return [];
                }
            };

            class FakeRenderer {
                constructor() { this.attrs = {}; this.pages = 4; this.page = 1; }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles() {}
                getContents() { return [{ index: 0, doc: fakeDoc }]; }
                async goTo() {}
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = { sections: [{ id: 'OEBPS/ch_02.xhtml' }] };
                }
                addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
                async open() {}
                async init() {}
                async addAnnotation() {}
                async deleteAnnotation() {}
                close() {}
                remove() {}
            }

            const sandbox = {
                console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
                setTimeout, clearTimeout,
                fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
                document: {
                    getElementById: () => ({ appendChild() {} }),
                    createElement: () => new FakeView()
                },
                BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
                Foliate: {
                    Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                    EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_02.xhtml' }] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_PIN_MIN/');
                await bridge.renderDecorations([
                    { noteId: 'm1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: '# 标题\n\n含 **粗体** 和 `代码`' }
                ]);
                assert.strictEqual(createdDetails.length, 1);
                const details = createdDetails[0];
                details.open = true;
                assert.strictEqual(details.children[0].textContent, '眉批 · 标题');
                assert.strictEqual(details.children[1].children[1].children.some(c => c.tagName === 'STRONG' && c.textContent === '粗体'), true);

                await bridge.renderDecorations([
                    { noteId: 'm1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: '# 新标题\n\n更新内容' }
                ]);
                assert.strictEqual(createdDetails.length, 1);
                assert.strictEqual(details.open, true);
                assert.strictEqual(details.children[0].textContent, '眉批 · 新标题');
                assert.strictEqual(details.children[1].children[1].textContent, '更新内容');
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath, bridgeFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node minimal DOM pin-note test failed: $output", 0, proc.waitFor())
    }

    @Test
    fun `renderPinNotes terminates cleanly on empty markers, empty quotes, and unclosed code fences`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_pin_note_edge_markers.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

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
                    return {
                        nodeType: 1,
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
                },
                createTextNode(text) {
                    return { nodeType: 3, textContent: String(text == null ? '' : text) };
                },
                querySelectorAll(sel) {
                    if (sel.indexOf('details.pin-note') >= 0) return createdDetails.slice();
                    if (sel === '[data-block-id]') return [fakeBlock];
                    return [];
                }
            };

            class FakeRenderer {
                constructor() { this.attrs = {}; this.pages = 4; this.page = 1; }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles() {}
                getContents() { return [{ index: 0, doc: fakeDoc }]; }
                async goTo() {}
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = { sections: [{ id: 'OEBPS/ch_02.xhtml' }] };
                }
                addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
                async open() {}
                async init() {}
                async addAnnotation() {}
                async deleteAnnotation() {}
                close() {}
                remove() {}
            }

            const sandbox = {
                console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
                setTimeout, clearTimeout,
                fetch: async () => ({ ok: true, text: async () => '', blob: async () => ({}) }),
                document: {
                    getElementById: () => ({ appendChild() {} }),
                    createElement: () => new FakeView()
                },
                BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
                Foliate: {
                    Overlayer: { highlight: () => {}, underline: () => {}, squiggly: () => {} },
                    EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_02.xhtml' }] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_PIN_EDGE/');

                const edgeComment = [
                    '# ',
                    '## ',
                    '- ',
                    '* ',
                    '1. ',
                    '> ',
                    '- 正常无序项',
                    '1. 正常有序项',
                    '```',
                    'unclosed code line 1',
                    'unclosed code line 2'
                ].join('\n');

                await bridge.renderDecorations([
                    { noteId: 'edge1', anchor: { ordinal: 2, blockId: 'B02' }, colorToken: 'YELLOW', comment: edgeComment }
                ]);

                assert.strictEqual(createdDetails.length, 1);
                const details = createdDetails[0];
                assert.strictEqual(details.children[0].textContent, '眉批');
                const body = details.children[1];
                assert.strictEqual(body.tagName, 'DIV');
                assert.strictEqual(body.className, 'pin-note-body');
                assert.strictEqual(body.children.some(c => c.tagName === 'UL' && c.children.length === 1), true);
                assert.strictEqual(body.children.some(c => c.tagName === 'OL' && c.children.length === 1), true);
                const pre = body.children.find(c => c.tagName === 'PRE');
                assert.ok(pre, 'unclosed code fence should render as PRE');
                assert.strictEqual(pre.children[0].textContent, 'unclosed code line 1\nunclosed code line 2');
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath, bridgeFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val finished = proc.waitFor(5, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            throw AssertionError("Node edge marker test timed out (likely infinite loop in buildPinNoteBody)")
        }
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node edge marker pin-note test failed: $output", 0, proc.exitValue())
    }

    @Test
    fun `renderPinNotes scopes annotations by chapter ordinal across load, relocate, multi-chapter docs, and clear`() {
        val bridgeFile = File("src/main/assets/reader/reader_bridge.js")
        assumeTrue("reader_bridge.js not found from CWD", bridgeFile.isFile)

        val scriptFile = tempFolder.newFile("verify_pin_note_chapter_isolation.js")
        scriptFile.writeText(
            """
            const assert = require('assert');
            const fs = require('fs');
            const vm = require('vm');

            function makeChapterDoc(ordinal) {
                const detailsList = [];
                let pinQueryCount = 0;
                const blockB01 = {
                    nodeType: 1,
                    getAttribute: (k) => (k === 'data-block-id' ? 'B01' : null),
                    classList: { add() {}, remove() {}, contains() { return false; } },
                    insertAdjacentElement(pos, el) {
                        if (pos === 'afterend') detailsList.push(el);
                    }
                };
                const doc = {
                    body: { getAttribute: (k) => (k === 'data-chapter-ordinal' ? String(ordinal) : null) },
                    addEventListener() {},
                    createElement(tag) {
                        return {
                            nodeType: 1,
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
                                    const idx = detailsList.indexOf(child);
                                    if (idx >= 0) detailsList.splice(idx, 1);
                                }
                            }
                        };
                    },
                    createTextNode(text) {
                        return { nodeType: 3, textContent: String(text == null ? '' : text) };
                    },
                    querySelectorAll(sel) {
                        if (sel.indexOf('details.pin-note') >= 0) {
                            pinQueryCount++;
                            return detailsList.slice();
                        }
                        if (sel === '[data-block-id]') return [blockB01];
                        return [];
                    }
                };
                return {
                    doc,
                    getDetails: () => detailsList.slice(),
                    getPinQueryCount: () => pinQueryCount
                };
            }

            const ch1 = makeChapterDoc(1);
            const ch2 = makeChapterDoc(2);
            const ch14 = makeChapterDoc(14);
            let loadedContents = [
                { index: 0, doc: ch1.doc },
                { index: 1, doc: ch2.doc },
                { index: 13, doc: ch14.doc }
            ];
            let currentIdx = 0;

            class FakeRenderer {
                constructor() { this.attrs = {}; this.pages = 4; this.page = 1; }
                setAttribute(k, v) { this.attrs[k] = String(v); }
                removeAttribute(k) { delete this.attrs[k]; }
                setStyles() {}
                getContents() {
                    const current = loadedContents[currentIdx];
                    const others = loadedContents.filter((_, i) => i !== currentIdx);
                    return current ? [current, ...others] : loadedContents.slice();
                }
                async goTo() {}
            }

            class FakeView {
                constructor() {
                    this.listeners = {};
                    this.renderer = new FakeRenderer();
                    this.book = {
                        sections: Array.from({ length: 14 }, (_, idx) => ({
                            id: 'OEBPS/ch_' + String(idx + 1).padStart(2, '0') + '.xhtml'
                        }))
                    };
                }
                addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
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
                    EPUB: class { init() { return Promise.resolve({ sections: [] }); } }
                }
            };
            sandbox.globalThis = sandbox;
            vm.runInNewContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);

            (async () => {
                const bridge = sandbox.BanReadBridge;
                await bridge.openBook('https://appassets.androidplatform.net/books/B_MULTI_CH/');

                // 1. Save a Ch.14 B01 guide note while Ch.1, Ch.2, Ch.14 are loaded
                await bridge.renderDecorations([
                    {
                        noteId: 'n14',
                        anchor: { ordinal: 14, href: 'OEBPS/ch_14.xhtml', blockId: 'B01' },
                        colorToken: 'YELLOW',
                        comment: '# 竞争行动导读\n\n第14章B01导读正文'
                    }
                ]);

                assert.strictEqual(ch14.getDetails().length, 1, 'Ch.14 must render its B01 pin-note');
                assert.strictEqual(ch14.getDetails()[0].children[0].textContent, '眉批 · 竞争行动导读');
                assert.strictEqual(ch1.getDetails().length, 0, 'Ch.1 must NOT render Ch.14 B01 pin-note');
                assert.strictEqual(ch2.getDetails().length, 0, 'Ch.2 must NOT render Ch.14 B01 pin-note');

                // 2. Relocate to Ch.1 and Ch.2: neither renders pin-notes AND neither triggers pin-note DOM scan
                const ch1QueriesBeforeRelocate = ch1.getPinQueryCount();
                const ch2QueriesBeforeRelocate = ch2.getPinQueryCount();
                currentIdx = 0;
                view.emit('relocate', { fraction: 0.05, section: { current: 0 } });
                currentIdx = 1;
                view.emit('relocate', { fraction: 0.12, section: { current: 1 } });
                assert.strictEqual(ch1.getDetails().length, 0);
                assert.strictEqual(ch2.getDetails().length, 0);
                assert.strictEqual(ch1.getPinQueryCount(), ch1QueriesBeforeRelocate, 'Ch.1 relocate must O(1) skip pin-note query');
                assert.strictEqual(ch2.getPinQueryCount(), ch2QueriesBeforeRelocate, 'Ch.2 relocate must O(1) skip pin-note query');

                // 3. Load a newly scrolled Ch.3 (no note) and a newly scrolled Ch.14b (with href fallback ordinal parsing)
                const ch3 = makeChapterDoc(3);
                loadedContents.push({ index: 2, doc: ch3.doc });
                view.emit('load', { doc: ch3.doc, index: 2 });
                assert.strictEqual(ch3.getDetails().length, 0, 'Newly loaded Ch.3 must NOT render Ch.14 note');
                assert.strictEqual(ch3.getPinQueryCount(), 0, 'Newly loaded Ch.3 without notes must O(1) skip');

                const ch15 = makeChapterDoc(15);
                await bridge.renderDecorations([
                    {
                        noteId: 'n14',
                        anchor: { ordinal: 14, href: 'OEBPS/ch_14.xhtml', blockId: 'B01' },
                        colorToken: 'YELLOW',
                        comment: '# 竞争行动导读\n\n第14章B01导读正文'
                    },
                    {
                        noteId: 'n15',
                        anchor: { href: 'OEBPS/ch_15.xhtml', blockId: 'B01' },
                        colorToken: 'YELLOW',
                        comment: '# 第十五章导读'
                    }
                ]);
                loadedContents.push({ index: 14, doc: ch15.doc });
                view.emit('load', { doc: ch15.doc, index: 14 });
                assert.strictEqual(ch15.getDetails().length, 1, 'Newly loaded Ch.15 must render its own note via href fallback');
                assert.strictEqual(ch15.getDetails()[0].children[0].textContent, '眉批 · 第十五章导读');
                assert.strictEqual(ch1.getDetails().length, 0);
                assert.strictEqual(ch2.getDetails().length, 0);
                assert.strictEqual(ch3.getDetails().length, 0);

                // 4. Clear all annotations -> Ch.14 and Ch.15 notes are cleanly removed and future relocates stay O(1)
                await bridge.renderDecorations([]);
                assert.strictEqual(ch14.getDetails().length, 0);
                assert.strictEqual(ch15.getDetails().length, 0);
                assert.strictEqual(ch1.getDetails().length, 0);

                const ch14QueriesAfterClear = ch14.getPinQueryCount();
                currentIdx = 2;
                view.emit('relocate', { fraction: 0.9, section: { current: 13 } });
                assert.strictEqual(ch14.getPinQueryCount(), ch14QueriesAfterClear, 'Ch.14 relocate after clear must O(1) skip');
            })().catch(err => { console.error(err); process.exit(1); });
            """.trimIndent(),
        )
        val proc = ProcessBuilder("node", scriptFile.absolutePath, bridgeFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val finished = proc.waitFor(5, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            throw AssertionError("Node chapter isolation test timed out")
        }
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("Node chapter isolation pin-note test failed: $output", 0, proc.exitValue())
    }
}
