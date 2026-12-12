const assert = require('assert');
const fs = require('fs');
const vm = require('vm');
let source = fs.readFileSync(process.argv[2], 'utf8');
source = source.replace('globalThis.BanReadBridge = {', 'globalThis.__test = { renderCompanionPins, attachDocListeners, state }; globalThis.BanReadBridge = {');
let mutations = 0;
let removals = 0;
let insertions = 0;
const blocks = ['B01', 'B02'].map(id => {
    const block = {
        nodeType: 1,
        attrs: { 'data-block-id': id },
        classes: new Set(),
        getAttribute(k) { return this.attrs[k] || null; },
        classList: { add(c) { block.classes.add(c); }, remove(c) { block.classes.delete(c); }, contains(c) { return block.classes.has(c); } },
        insertAdjacentElement(pos, el) { mutations++; insertions++; el.parentNode = container; container.children.push(el); }
    };
    return block;
});
const container = {
    children: [],
    removeChild(el) { mutations++; removals++; const i = this.children.indexOf(el); if (i >= 0) this.children.splice(i, 1); el.parentNode = null; }
};
function element(tag) {
    return {
        nodeType: 1, tagName: tag.toUpperCase(), attrs: {}, children: [], parentNode: null, className: '',
        setAttribute(k, v) { this.attrs[k] = String(v); }, getAttribute(k) { return this.attrs[k] || null; },
        appendChild(c) { mutations++; c.parentNode = this; this.children.push(c); }, addEventListener() {},
        set textContent(v) { this._text = v; }, get textContent() { return this._text; }
    };
}
let listenerCalls = 0;
const doc = {
    body: { getAttribute: () => '1' }, addEventListener() { listenerCalls++; },
    createElement: element, createTextNode: text => ({ nodeType: 3, textContent: String(text) }),
    querySelectorAll(sel) {
        if (sel === '[data-block-id]') return blocks;
        if (sel === '.has-companion-pin') return blocks.filter(b => b.classList.contains('has-companion-pin'));
        if (sel.indexOf('.companion-pin-bar') >= 0) return container.children.filter(el => el.attrs['data-companion-pin-for']);
        return [];
    }
};
const sandbox = {
    console, Map, Promise, Set, RegExp, JSON, Math, Number, String, Array, Object, TypeError,
    setTimeout, clearTimeout, fetch: async () => ({ ok: true }),
    document: { getElementById: () => ({ appendChild() {} }), createElement: () => ({}) },
    BanReadNative: { onBridgeReady() {}, onRelocated() {}, onError(e) { throw new Error(e); } },
    Foliate: { Overlayer: {}, EPUB: class {} }
};
sandbox.globalThis = sandbox;
vm.runInNewContext(source, sandbox);
const { renderCompanionPins, attachDocListeners, state } = sandbox.__test;
attachDocListeners(doc, 0);
const listenersAfterFirstRegistration = listenerCalls;
attachDocListeners(doc, 0);
assert.strictEqual(doc.__banreadDocListenersAttached, true);
assert.ok(listenersAfterFirstRegistration > 0, 'first registration should attach listeners');
assert.strictEqual(listenerCalls, listenersAfterFirstRegistration, 'duplicate listener registration must be skipped');
state.companionPins = [
    { blockId: 'B01', chips: [{ toolId: 'explain', label: '解读' }] },
    { blockId: 'B02', chips: [{ toolId: 'check', label: '核对' }] }
];
renderCompanionPins(doc, 0);
assert.strictEqual(container.children.length, 2);
const afterLoad = mutations;
const removalsAfterLoad = removals;
const insertionsAfterLoad = insertions;
renderCompanionPins(doc, 1);
assert.strictEqual(mutations, afterLoad, 'unchanged relocate must not touch DOM');
const firstBar = container.children.find(el => el.attrs['data-companion-pin-for'] === 'B01');
state.companionPins = [
    { blockId: 'B01', chips: [{ toolId: 'explain', label: '解读' }] },
    { blockId: 'B02', chips: [{ toolId: 'check', label: '核对新' }] }
];
renderCompanionPins(doc, 1);
assert.strictEqual(removals - removalsAfterLoad, 1, 'only changed block bar should be removed');
assert.strictEqual(insertions - insertionsAfterLoad, 1, 'only changed block bar should be inserted');
assert.strictEqual(container.children.length, 2);
assert.strictEqual(container.children.find(el => el.attrs['data-companion-pin-for'] === 'B01'), firstBar);

// Empty chips on a block must remove its bar and .has-companion-pin class
state.companionPins = [
    { blockId: 'B01', chips: [{ toolId: 'explain', label: '解读' }] },
    { blockId: 'B02', chips: [] }
];
renderCompanionPins(doc, 1);
assert.strictEqual(container.children.length, 1);
assert.strictEqual(blocks[0].classList.contains('has-companion-pin'), true);
assert.strictEqual(blocks[1].classList.contains('has-companion-pin'), false);

// Clearing DOM externally must invalidate the fast-return guard so pins re-render
container.children.length = 0;
blocks.forEach(b => b.classes.clear());
renderCompanionPins(doc, 1);
assert.strictEqual(container.children.length, 1);
assert.strictEqual(blocks[0].classList.contains('has-companion-pin'), true);

// Clearing all pins removes bars and classes, and subsequent relocates fast-return cleanly
state.companionPins = [];
renderCompanionPins(doc, 2);
assert.strictEqual(container.children.length, 0);
assert.strictEqual(blocks[0].classList.contains('has-companion-pin'), false);
const afterCleared = mutations;
renderCompanionPins(doc, 3);
assert.strictEqual(mutations, afterCleared, 'empty chapter relocate must fast-return without touching DOM');

console.log('W33 bridge pin assertions passed');
