(function () {
    'use strict';

    // ES2020 compatibility polyfills for Android 10-13 WebViews (Chromium 83-95)
    if (!Array.prototype.at) {
        Object.defineProperty(Array.prototype, 'at', {
            value: function (n) {
                var i = Math.trunc(n) || 0;
                if (i < 0) i += this.length;
                if (i < 0 || i >= this.length) return undefined;
                return this[i];
            },
            writable: true,
            configurable: true
        });
    }
    if (!String.prototype.at) {
        Object.defineProperty(String.prototype, 'at', {
            value: function (n) {
                var i = Math.trunc(n) || 0;
                if (i < 0) i += this.length;
                if (i < 0 || i >= this.length) return undefined;
                return this.charAt(i);
            },
            writable: true,
            configurable: true
        });
    }
    if (!Array.prototype.findLastIndex) {
        Object.defineProperty(Array.prototype, 'findLastIndex', {
            value: function (predicate, thisArg) {
                for (var i = this.length - 1; i >= 0; i--) {
                    if (predicate.call(thisArg, this[i], i, this)) return i;
                }
                return -1;
            },
            writable: true,
            configurable: true
        });
    }
    if (!Array.prototype.findLast) {
        Object.defineProperty(Array.prototype, 'findLast', {
            value: function (predicate, thisArg) {
                var idx = this.findLastIndex(predicate, thisArg);
                return idx >= 0 ? this[idx] : undefined;
            },
            writable: true,
            configurable: true
        });
    }
    if (!String.prototype.replaceAll) {
        Object.defineProperty(String.prototype, 'replaceAll', {
            value: function (search, replacement) {
                if (search instanceof RegExp) {
                    if (!search.global) {
                        throw new TypeError('replaceAll requires a global RegExp');
                    }
                    return this.replace(search, replacement);
                }
                return this.split(String(search)).join(String(replacement));
            },
            writable: true,
            configurable: true
        });
    }
    if (!Object.hasOwn) {
        Object.hasOwn = function (obj, prop) {
            return Object.prototype.hasOwnProperty.call(obj, prop);
        };
    }

    var COLOR_MAP = {
        YELLOW: '#FDE047',
        GREEN: '#86EFAC',
        BLUE: '#93C5FD',
        PINK: '#F9A8D4',
        PURPLE: '#D8B4FE'
    };

    // 首次 open 时 renderer 可能尚未完成布局（getBoundingClientRect 与 innerWidth 都取不到），
    // 此时先用 384 估算 gap 百分比，等 load/relocate 拿到真实渲染宽度后再重算。
    var FALLBACK_VIEWPORT_INLINE_SIZE = 384;

    var state = {
        view: null,
        viewReady: false,
        openPromise: null,
        pendingAnchor: null,
        navChain: Promise.resolve(),
        currentBookUrl: null,
        currentCss: '',
        paginationMode: 'SLIDE',
        horizontalMarginPx: 20,
        gapViewportWidth: 0,
        gapRenderer: null,
        appliedMarginAttr: null,
        appliedGapAttr: null,
        appliedPaginationRenderer: null,
        appliedPaginationMode: null,
        stylesAppliedToView: null,
        annotations: [],
        annotationsById: new Map(),
        hasRenderedPinNotes: false,
        companionPins: [],
        hasRenderedCompanionPins: false,
        openSeq: 0,
        activeBlockId: null,
        activePulseTimer: null,
        selectionTimer: null,
        suppressSnapUntil: 0,
        restoringInitialAnchor: false,
        touchTrackingActive: false,
        touchDragged: false,
        touchStartX: 0,
        touchStartY: 0,
        touchLastX: 0,
        touchLastY: 0,
        coverAnimTimer: null,
        lastTouchTapAt: 0,
        lastAnnotationClickValue: null,
        lastAnnotationClickAt: 0,
        searchSeq: 0
    };

    function finiteUnit(v) {
        if (typeof v !== 'number' || !Number.isFinite(v)) return 0;
        if (v < 0) return 0;
        if (v > 1) return 1;
        return v;
    }

    function notifyNative(method, payload) {
        try {
            var bridge = globalThis.BanReadNative;
            if (bridge && typeof bridge[method] === 'function') {
                bridge[method](typeof payload === 'string' ? payload : JSON.stringify(payload));
            }
        } catch (err) {
            console.error('BanReadNative.' + method + ' error:', err);
        }
    }

    function makeAssetDirectoryLoader(baseUrl) {
        var normalizedBase = baseUrl.endsWith('/') ? baseUrl : baseUrl + '/';
        function fetchAsset(name) {
            var clean = String(name || '').replace(/^\/+/, '');
            return fetch(normalizedBase + clean).then(function (res) {
                return res.ok ? res : null;
            }).catch(function () {
                return null;
            });
        }
        return {
            loadText: function (name) {
                return fetchAsset(name).then(function (res) {
                    return res ? res.text() : null;
                });
            },
            loadBlob: function (name) {
                return fetchAsset(name).then(function (res) {
                    return res ? res.blob() : null;
                });
            },
            getSize: function () {
                return 1024;
            }
        };
    }

    function resolveCurrentDoc() {
        if (!state.view || !state.view.renderer || !state.view.renderer.getContents) return null;
        var contents = state.view.renderer.getContents();
        return contents && contents.length ? contents[0] : null;
    }

    function forEachLoadedDoc(fn) {
        if (!state.view || !state.view.renderer || !state.view.renderer.getContents) return;
        var contents = state.view.renderer.getContents() || [];
        for (var i = 0; i < contents.length; i++) {
            if (contents[i] && contents[i].doc) {
                fn(contents[i].doc, contents[i]);
            }
        }
    }

    function findBlockIdForNode(node) {
        var cur = node;
        while (cur) {
            if (cur.nodeType === 1 && cur.getAttribute && cur.getAttribute('data-block-id')) {
                return cur.getAttribute('data-block-id');
            }
            cur = cur.parentNode;
        }
        return null;
    }

    function extractTextQuoteFromRange(range) {
        if (!range) return { prefix: '', exact: '', suffix: '' };
        try {
            var exact = (range.toString() || '').trim().slice(0, 160);
            var container = range.startContainer;
            var blockEl = container;
            while (blockEl && blockEl.nodeType !== 1) blockEl = blockEl.parentNode;
            var fullText = blockEl && blockEl.textContent ? blockEl.textContent : '';
            if (!exact && fullText) {
                exact = fullText.trim().slice(0, 120);
            }
            var idx = exact && fullText ? fullText.indexOf(exact) : -1;
            var prefix = idx > 0 ? fullText.slice(Math.max(0, idx - 32), idx) : '';
            var suffix = idx >= 0 ? fullText.slice(idx + exact.length, idx + exact.length + 32) : '';
            return { prefix: prefix, exact: exact, suffix: suffix };
        } catch (e) {
            return { prefix: '', exact: '', suffix: '' };
        }
    }

    function getOrdinalFromDoc(doc, sectionIndex) {
        if (doc && doc.body) {
            var attr = doc.body.getAttribute('data-chapter-ordinal');
            var parsed = attr ? parseInt(attr, 10) : NaN;
            if (!isNaN(parsed) && parsed >= 1) return parsed;
        }
        return (typeof sectionIndex === 'number' && sectionIndex >= 0) ? (sectionIndex + 1) : 1;
    }

    function isFootnoteElement(anchorEl, href) {
        if (!anchorEl) return false;
        var epubType = anchorEl.getAttributeNS ? anchorEl.getAttributeNS('http://www.idpf.org/2007/ops', 'type') : '';
        if (!epubType) epubType = anchorEl.getAttribute('epub:type') || '';
        var role = anchorEl.getAttribute('role') || '';
        if (epubType.split(/\s+/).indexOf('noteref') >= 0) return true;
        if (role.split(/\s+/).indexOf('doc-noteref') >= 0) return true;
        if (anchorEl.hasAttribute('data-fn-marker')) return true;
        if (href && /#(fn|noteref|note-)/i.test(href)) return true;
        return false;
    }

    function parseDecorationStyle(colorToken) {
        var raw = String(colorToken || 'YELLOW').trim();
        var underlineStyle = null;
        var colorKey = raw;
        if (raw.indexOf(':') > 0) {
            var parts = raw.split(':');
            var stylePrefix = parts[0].toUpperCase();
            colorKey = parts[1] || 'YELLOW';
            if (stylePrefix === 'SOLID' || stylePrefix === 'SOLID_UNDERLINE') underlineStyle = 'SOLID';
            else if (stylePrefix === 'WAVY' || stylePrefix === 'WAVY_UNDERLINE') underlineStyle = 'WAVY';
        }
        var upper = colorKey.toUpperCase();
        var resolvedColor = COLOR_MAP[upper] || (colorKey.charAt(0) === '#' ? colorKey : COLOR_MAP.YELLOW);
        return { color: resolvedColor, underlineStyle: underlineStyle };
    }

    function measureViewportInlineSize(renderer) {
        var rect = null;
        try {
            rect = renderer && typeof renderer.getBoundingClientRect === 'function'
                ? renderer.getBoundingClientRect()
                : null;
        } catch (_) {
            rect = null;
        }
        var width = rect ? rect.width : 0;
        if (!(typeof width === 'number' && Number.isFinite(width) && width > 0)
            && typeof window !== 'undefined'
            && typeof window.innerWidth === 'number'
            && Number.isFinite(window.innerWidth)
            && window.innerWidth > 0) {
            width = window.innerWidth;
        }
        return typeof width === 'number' && Number.isFinite(width) && width > 0 ? width : 0;
    }

    function resolveViewportInlineSize(renderer) {
        var measured = measureViewportInlineSize(renderer);
        if (measured > 0) return measured;
        if (state.gapViewportWidth > 0) return state.gapViewportWidth;
        return FALLBACK_VIEWPORT_INLINE_SIZE;
    }

    // 首次 open 时若命中 384 兜底，gap 百分比会按估算宽度烤死；load/relocate 拿到真实渲染宽度后
    // 只要宽度变了就重涂一次 gap（触发的 ResizeObserver 重渲染会重排，宽度不再变化即停止，不会循环）。
    function syncGapWithRenderedWidth() {
        var renderer = state.view && state.view.renderer;
        if (!renderer) return false;
        var measured = measureViewportInlineSize(renderer);
        if (!(measured > 0)) return false;
        if (Math.abs(measured - state.gapViewportWidth) < 0.5) return false;
        applyGapMargin();
        return true;
    }

    function applyGapMargin() {
        var renderer = state.view && state.view.renderer;
        if (!renderer) return;
        var marginPx = (typeof state.horizontalMarginPx === 'number'
            && Number.isFinite(state.horizontalMarginPx)
            && state.horizontalMarginPx >= 0)
            ? state.horizontalMarginPx
            : 20;
        // foliate paginator 的 gap 属性按视口百分比解释：滚动模式 padding = g = f/(1-f)*视口宽度；
        // 分页模式每页在网格里再被 half-gap 包一层，页内 padding 也是 half-gap，可见页边距仍是 g = f*视口宽度。
        // 两种模式反解出 g = marginPx，保证滑动条数值就是实际页边距。
        var viewportWidth = resolveViewportInlineSize(renderer);
        var gapPercent = state.paginationMode === 'VERTICAL_SCROLL'
            ? marginPx / (viewportWidth + marginPx) * 100
            : marginPx / viewportWidth * 100;
        var marginAttr = marginPx + 'px';
        var gapAttr = gapPercent.toFixed(3) + '%';
        state.gapViewportWidth = viewportWidth;
        if (state.gapRenderer === renderer
            && state.appliedMarginAttr === marginAttr
            && state.appliedGapAttr === gapAttr) {
            return;
        }
        state.gapRenderer = renderer;
        state.appliedMarginAttr = marginAttr;
        state.appliedGapAttr = gapAttr;
        renderer.setAttribute('margin', marginAttr);
        renderer.setAttribute('gap', gapAttr);
    }

    function ensureCoverStyleInjected() {
        if (typeof document === 'undefined' || !document.head || typeof document.getElementById !== 'function') return;
        if (document.getElementById('banread-cover-style')) return;
        var style = document.createElement('style');
        style.id = 'banread-cover-style';
        style.textContent = [
            '@keyframes banreadCoverInNext {',
            '  0% { transform: translateX(26%); box-shadow: -14px 0 28px rgba(0, 0, 0, 0.22); }',
            '  100% { transform: translateX(0); box-shadow: 0 0 0 rgba(0, 0, 0, 0); }',
            '}',
            '@keyframes banreadCoverInPrev {',
            '  0% { transform: translateX(-26%); box-shadow: 14px 0 28px rgba(0, 0, 0, 0.22); }',
            '  100% { transform: translateX(0); box-shadow: 0 0 0 rgba(0, 0, 0, 0); }',
            '}',
            '.banread-cover-next { animation: banreadCoverInNext 220ms cubic-bezier(0.22, 1, 0.36, 1); will-change: transform; }',
            '.banread-cover-prev { animation: banreadCoverInPrev 220ms cubic-bezier(0.22, 1, 0.36, 1); will-change: transform; }'
        ].join('\n');
        document.head.appendChild(style);
    }

    function triggerCoverTransition(direction) {
        if (state.paginationMode !== 'COVER') return;
        var target = state.view;
        if (!target || !target.classList) return;
        ensureCoverStyleInjected();
        target.classList.remove('banread-cover-next');
        target.classList.remove('banread-cover-prev');
        if (state.coverAnimTimer) {
            clearTimeout(state.coverAnimTimer);
            state.coverAnimTimer = null;
        }
        // Force reflow when running in a real browser DOM so repeated turns replay cleanly
        try { void target.offsetWidth; } catch (_) {}
        var cls = direction === 'prev' ? 'banread-cover-prev' : 'banread-cover-next';
        target.classList.add(cls);
        state.coverAnimTimer = setTimeout(function () {
            if (target && target.classList) {
                target.classList.remove('banread-cover-next');
                target.classList.remove('banread-cover-prev');
            }
            state.coverAnimTimer = null;
        }, 240);
    }

    function applyPaginationMode(mode) {
        state.paginationMode = mode || 'SLIDE';
        var renderer = state.view && state.view.renderer;
        if (!renderer) return;
        applyGapMargin();
        var desiredFlow = state.paginationMode === 'VERTICAL_SCROLL' ? 'scrolled' : 'paginated';
        // SLIDE uses Foliate's native horizontal slide animation; COVER uses crisp cover-in overlay transition
        var desiredAnimated = state.paginationMode === 'SLIDE';
        var currentFlow = typeof renderer.getAttribute === 'function' ? renderer.getAttribute('flow') : desiredFlow;
        var currentAnimated = typeof renderer.hasAttribute === 'function' ? renderer.hasAttribute('animated') : desiredAnimated;
        var currentModeAttr = typeof renderer.getAttribute === 'function' ? renderer.getAttribute('data-pagination-mode') : state.paginationMode;
        if (state.appliedPaginationRenderer === renderer
            && state.appliedPaginationMode === state.paginationMode
            && currentFlow === desiredFlow
            && currentAnimated === desiredAnimated
            && currentModeAttr === state.paginationMode) {
            return;
        }
        state.appliedPaginationRenderer = renderer;
        state.appliedPaginationMode = state.paginationMode;
        renderer.setAttribute('flow', desiredFlow);
        renderer.setAttribute('data-pagination-mode', state.paginationMode);
        if (desiredAnimated) {
            renderer.setAttribute('animated', '');
        } else {
            renderer.removeAttribute('animated');
        }
        if (state.paginationMode === 'COVER') {
            ensureCoverStyleInjected();
        }
    }

    function trackTouchListeners(target) {
        if (!target || target.__banreadTouchTracked || typeof target.addEventListener !== 'function') return;
        target.__banreadTouchTracked = true;
        target.addEventListener('touchstart', function (e) {
            var touch = e && e.changedTouches && e.changedTouches[0];
            if (!touch) return;
            state.touchTrackingActive = true;
            state.touchDragged = false;
            state.touchStartX = touch.screenX;
            state.touchStartY = touch.screenY;
            state.touchLastX = touch.screenX;
            state.touchLastY = touch.screenY;
        }, { passive: true });
        target.addEventListener('touchmove', function (e) {
            if (!state.touchTrackingActive) return;
            var touch = e && e.changedTouches && e.changedTouches[0];
            if (!touch) return;
            state.touchLastX = touch.screenX;
            state.touchLastY = touch.screenY;
            var dx = touch.screenX - state.touchStartX;
            var dy = touch.screenY - state.touchStartY;
            if (dx * dx + dy * dy > 36) {
                state.touchDragged = true;
            }
        }, { passive: true });
        target.addEventListener('touchcancel', function () {
            state.touchTrackingActive = false;
            state.touchDragged = false;
        }, { passive: true });
    }

    function installSnapGuard(view) {
        var renderer = view && view.renderer;
        if (!renderer || renderer.__banreadSnapGuarded || typeof renderer.snap !== 'function') return;
        renderer.__banreadSnapGuarded = true;
        var origSnap = renderer.snap.bind(renderer);
        renderer.snap = function (vx, vy) {
            if (Date.now() < state.suppressSnapUntil) {
                state.touchTrackingActive = false;
                state.touchDragged = false;
                return;
            }
            if (state.touchTrackingActive && !state.touchDragged) {
                state.touchTrackingActive = false;
                return;
            }
            var effectiveVx = vx;
            var swipeDirection = null;
            if (state.touchTrackingActive && state.touchDragged && state.paginationMode !== 'VERTICAL_SCROLL') {
                var dx = state.touchLastX - state.touchStartX;
                var dy = state.touchLastY - state.touchStartY;
                var viewportWidth = resolveViewportInlineSize(renderer);
                var swipeThresholdPx = Math.max(36, Math.min(72, viewportWidth * 0.14));
                if (Math.abs(dx) >= swipeThresholdPx && Math.abs(dx) > Math.abs(dy) * 1.2) {
                    swipeDirection = dx < 0 ? 'next' : 'prev';
                    var numericVx = (typeof vx === 'number' && Number.isFinite(vx)) ? vx : 0;
                    if (Math.abs(numericVx) < 0.6) {
                        effectiveVx = dx < 0 ? 0.65 : -0.65;
                    }
                }
            }
            state.touchTrackingActive = false;
            state.touchDragged = false;
            if (swipeDirection && state.paginationMode === 'COVER') {
                triggerCoverTransition(swipeDirection);
            }
            return origSnap(effectiveVx, vy);
        };
    }

    function findAnnotationByValue(value) {
        if (value == null) return null;
        var needle = String(value);
        if (!needle) return null;
        for (var i = 0; i < state.annotations.length; i++) {
            var item = state.annotations[i];
            if (!item) continue;
            if (item.value === needle || item.noteId === needle) return item;
        }
        return null;
    }

    function emitAnnotationClick(item) {
        if (!item) return;
        var now = Date.now();
        if (item.value && state.lastAnnotationClickValue === item.value &&
            now - state.lastAnnotationClickAt < 400) {
            return;
        }
        state.lastAnnotationClickValue = item.value || null;
        state.lastAnnotationClickAt = now;
        notifyNative('onAnnotationClicked', {
            noteId: item.noteId || '',
            colorToken: item.colorToken || '',
            comment: item.comment || ''
        });
    }

    function hitTestAnnotationAt(clientX, clientY, targetDoc) {
        if (!state.view || !state.view.renderer || !state.view.renderer.getContents) return null;
        var contents = state.view.renderer.getContents() || [];
        for (var i = 0; i < contents.length; i++) {
            var content = contents[i];
            if (targetDoc && content && content.doc && content.doc !== targetDoc) continue;
            var overlayer = content && content.overlayer;
            if (!overlayer || typeof overlayer.hitTest !== 'function') continue;
            var hit = null;
            try {
                hit = overlayer.hitTest({ x: clientX, y: clientY });
            } catch (_) {
                continue;
            }
            if (!hit) continue;
            // foliate Overlayer.hitTest 返回 [value, range]，未命中返回 []。
            var hitValue = Array.isArray(hit)
                ? hit[0]
                : (hit.value || (hit.annotation && hit.annotation.value));
            var item = findAnnotationByValue(hitValue);
            if (item) return item;
        }
        return null;
    }

    function isOverlayTarget(node) {
        var cur = node;
        while (cur) {
            if (cur.nodeType === 1 && typeof cur.matches === 'function') {
                if (cur.matches('a, button, summary, details.pin-note, input, select, textarea, ' +
                    '[data-banread-overlay-touch], .companion-pin-chip, .companion-pin-bar')) {
                    return true;
                }
            }
            cur = cur.parentNode;
        }
        return false;
    }

    function resolveTapZone(clientX, clientY, iframeEl) {
        var vw = globalThis.innerWidth || 1;
        var vh = globalThis.innerHeight || 1;
        var vx = clientX;
        var vy = clientY;
        if (iframeEl) {
            var rect = iframeEl.getBoundingClientRect ? iframeEl.getBoundingClientRect() : { left: 0, top: 0 };
            vx = clientX + (rect.left || 0);
            vy = clientY + (rect.top || 0);
        }
        var nx = Math.min(1, Math.max(0, vx / vw));
        var ny = Math.min(1, Math.max(0, vy / vh));
        if (nx < 0.30 || (ny > 0.66 && nx < 0.42)) return 'PREV';
        if (nx > 0.70 || (ny > 0.66 && nx > 0.58)) return 'NEXT';
        return 'CENTER';
    }

    function handleArbiterTap(startTarget, evTarget, clientX, clientY, targetDoc, arbiterTarget) {
        if (!targetDoc && evTarget && evTarget.tagName === 'IFRAME') return;
        if (isOverlayTarget(startTarget) || isOverlayTarget(evTarget)) return;
        if (targetDoc) {
            var hitAnnotation = hitTestAnnotationAt(clientX, clientY, targetDoc);
            if (hitAnnotation) {
                emitAnnotationClick(hitAnnotation);
                return;
            }
        }
        var iframeEl = null;
        if (targetDoc && targetDoc.defaultView) {
            iframeEl = targetDoc.defaultView.frameElement || null;
        }
        var zone = resolveTapZone(clientX, clientY, iframeEl);
        if (state.paginationMode === 'VERTICAL_SCROLL' && zone !== 'CENTER') return;
        notifyNative('onTapZone', { zone: zone });
    }

    // 统一的零延迟点击仲裁：浮层/高亮/链接优先，其余按热区翻页。
    function attachUnifiedTapArbiter(target, isIframeDoc) {
        if (!target || target.__banreadTapArbiterAttached || typeof target.addEventListener !== 'function') return;
        target.__banreadTapArbiterAttached = true;
        var gesture = null;
        target.addEventListener('touchstart', function (ev) {
            var touch = ev && ev.changedTouches && ev.changedTouches[0];
            if (!touch) return;
            gesture = {
                screenX: touch.screenX,
                screenY: touch.screenY,
                clientX: touch.clientX,
                clientY: touch.clientY,
                at: Date.now(),
                moved: false,
                startTarget: ev.target
            };
        }, { capture: true, passive: true });
        target.addEventListener('touchmove', function (ev) {
            if (!gesture) return;
            var touch = ev && ev.changedTouches && ev.changedTouches[0];
            if (!touch) return;
            var dx = touch.screenX - gesture.screenX;
            var dy = touch.screenY - gesture.screenY;
            if (dx * dx + dy * dy > 144) gesture.moved = true;
        }, { capture: true, passive: true });
        target.addEventListener('touchend', function (ev) {
            if (!gesture) return;
            var touch = ev && ev.changedTouches && ev.changedTouches[0];
            var started = gesture;
            gesture = null;
            if (!started) return;
            var elapsed = Date.now() - started.at;
            if (started.moved || elapsed > 350) return;
            var sel = null;
            try {
                var win = isIframeDoc && target.defaultView ? target.defaultView : globalThis;
                sel = win.getSelection ? win.getSelection() : null;
            } catch (_) {
                sel = null;
            }
            if (sel && !sel.isCollapsed) return;
            state.lastTouchTapAt = Date.now();
            handleArbiterTap(
                started.startTarget,
                ev.target,
                touch ? touch.clientX : started.clientX,
                touch ? touch.clientY : started.clientY,
                isIframeDoc ? target : null,
                target
            );
        }, { capture: true, passive: true });
        target.addEventListener('click', function (ev) {
            if (Date.now() - state.lastTouchTapAt < 400) return;
            handleArbiterTap(ev.target, ev.target, ev.clientX, ev.clientY, isIframeDoc ? target : null, target);
        }, { capture: true });
    }

    function attachDocListeners(doc, index) {
        if (!doc) return;
        if (doc.__banreadDocListenersAttached) return;
        doc.__banreadDocListenersAttached = true;
        trackTouchListeners(doc);
        attachUnifiedTapArbiter(doc, true);
        var scheduleSelectionEmit = function () {
            if (state.selectionTimer) clearTimeout(state.selectionTimer);
            state.selectionTimer = setTimeout(function () {
                var sel = doc.defaultView && doc.defaultView.getSelection ? doc.defaultView.getSelection() : null;
                if (!sel || sel.rangeCount === 0 || sel.isCollapsed) return;
                var range = sel.getRangeAt(0);
                var text = (sel.toString() || '').trim();
                if (!text) return;
                var rect = range.getBoundingClientRect();
                var iframeRect = { left: 0, top: 0 };
                if (doc.defaultView && doc.defaultView.frameElement) {
                    iframeRect = doc.defaultView.frameElement.getBoundingClientRect();
                }
                var ordinal = getOrdinalFromDoc(doc, index);
                var section = state.view && state.view.book && state.view.book.sections
                    ? state.view.book.sections[index] : null;
                var cfi = state.view ? state.view.getCFI(index, range) : '';
                var blockIds = [];
                try {
                    var allBlocks = doc.querySelectorAll ? doc.querySelectorAll('[data-block-id]') : [];
                    for (var b = 0; b < allBlocks.length; b++) {
                        if (typeof range.intersectsNode === 'function' && range.intersectsNode(allBlocks[b])) {
                            var bid = allBlocks[b].getAttribute('data-block-id');
                            if (bid && blockIds.indexOf(bid) < 0) blockIds.push(bid);
                        }
                    }
                } catch (_) {}
                var startBlockId = findBlockIdForNode(range.startContainer);
                if (blockIds.length === 0 && startBlockId) blockIds.push(startBlockId);
                var blockId = blockIds.length ? blockIds[0] : startBlockId;
                notifyNative('onSelectionChanged', {
                    ordinal: ordinal,
                    href: section ? section.id : ('OEBPS/ch_' + String(ordinal).padStart(2, '0') + '.xhtml'),
                    cfi: cfi,
                    blockId: blockId,
                    blockIds: blockIds,
                    selectedText: text,
                    textQuote: extractTextQuoteFromRange(range),
                    rect: {
                        left: rect.left + iframeRect.left,
                        top: rect.top + iframeRect.top,
                        right: rect.right + iframeRect.left,
                        bottom: rect.bottom + iframeRect.top
                    }
                });
            }, 150);
        };
        doc.addEventListener('pointerup', scheduleSelectionEmit);
        doc.addEventListener('contextmenu', scheduleSelectionEmit);
        doc.addEventListener('selectionchange', scheduleSelectionEmit);
    }

    function applyActiveBlock(doc, blockId) {
        if (!doc || typeof doc.querySelectorAll !== 'function') return;
        var marked = doc.querySelectorAll('.is-active');
        for (var i = 0; i < marked.length; i++) marked[i].classList.remove('is-active');
        if (!blockId) return;
        var blocks = doc.querySelectorAll('[data-block-id]');
        for (var j = 0; j < blocks.length; j++) {
            if (blocks[j].getAttribute('data-block-id') === blockId) {
                blocks[j].classList.add('is-active');
                return;
            }
        }
    }

    function setActiveBlock(blockId) {
        var normalized = (blockId != null && String(blockId).trim()) ? String(blockId).trim() : '';
        state.activeBlockId = normalized || null;
        var current = resolveCurrentDoc();
        var currentDoc = current ? current.doc : null;
        forEachLoadedDoc(function (doc) {
            applyActiveBlock(doc, doc === currentDoc ? state.activeBlockId : null);
        });
    }

    function clearActiveBlock() {
        setActiveBlock(null);
    }

    function resetTransientState() {
        state.suppressSnapUntil = 0;
        state.touchTrackingActive = false;
        state.touchDragged = false;
        if (state.selectionTimer) {
            clearTimeout(state.selectionTimer);
            state.selectionTimer = null;
        }
        if (state.activePulseTimer) {
            clearTimeout(state.activePulseTimer);
            state.activePulseTimer = null;
        }
        forEachLoadedDoc(function (doc) {
            try {
                var sel = doc.defaultView && doc.defaultView.getSelection ? doc.defaultView.getSelection() : null;
                if (sel && typeof sel.removeAllRanges === 'function') sel.removeAllRanges();
            } catch (_) {}
        });
        clearActiveBlock();
    }

    function companionPinsSignature(pins) {
        return JSON.stringify((pins || []).map(function (entry) {
            var chips = Array.isArray(entry && entry.chips) ? entry.chips.map(function (chip) {
                return [String(chip.toolId || ''), String(chip.label || '伴读')];
            }).sort(function (a, b) {
                return (a[0] + '\u0000' + a[1]).localeCompare(b[0] + '\u0000' + b[1]);
            }) : [];
            return [String(entry && entry.blockId || ''), chips];
        }).sort(function (a, b) { return a[0].localeCompare(b[0]); }));
    }

    function renderCompanionPins(doc, sectionIndex) {
        if (!doc || typeof doc.querySelectorAll !== 'function') return;
        var pins = state.companionPins || [];
        var oldBars = doc.querySelectorAll('.companion-pin-bar[data-companion-pin-for]');
        var hasDomBars = oldBars.length > 0;
        var hasPinClass = doc.querySelectorAll('.has-companion-pin').length > 0;
        var signature = companionPinsSignature(pins);
        if (pins.length === 0) {
            if (!state.hasRenderedCompanionPins && !doc.__banreadHasCompanionPins && !hasDomBars && !hasPinClass) {
                return;
            }
            if (doc.__banreadCompanionPinsSignature === signature && !doc.__banreadHasCompanionPins && !hasDomBars && !hasPinClass) {
                return;
            }
        } else if (doc.__banreadCompanionPinsSignature === signature && doc.__banreadHasCompanionPins && hasDomBars) {
            return;
        }
        doc.__banreadCompanionPinsSignature = signature;
        var barsById = {};
        for (var i = 0; i < oldBars.length; i++) barsById[oldBars[i].getAttribute('data-companion-pin-for')] = oldBars[i];
        var desired = {};
        for (var p = 0; p < pins.length; p++) {
            if (pins[p] && pins[p].blockId) desired[String(pins[p].blockId)] = pins[p];
        }
        var blocks = doc.querySelectorAll('[data-block-id]');
        var byId = {};
        for (var k = 0; k < blocks.length; k++) {
            var id = blocks[k].getAttribute('data-block-id');
            if (id) byId[id] = blocks[k];
        }
        var ord = getOrdinalFromDoc(doc, sectionIndex);
        var activePinnedIds = {};
        var renderedAny = false;
        for (var blockId in desired) {
            if (!desired.hasOwnProperty(blockId) || !byId[blockId]) continue;
            var entry = desired[blockId];
            var target = byId[blockId];
            var chips = Array.isArray(entry.chips) ? entry.chips : [];
            var bar = barsById[blockId];
            if (chips.length === 0) {
                if (bar && bar.parentNode) bar.parentNode.removeChild(bar);
                target.classList.remove('has-companion-pin');
                continue;
            }
            activePinnedIds[blockId] = true;
            var blockSignature = companionPinsSignature([entry]);
            if (bar && bar.getAttribute('data-companion-pin-signature') === blockSignature) {
                target.classList.add('has-companion-pin');
                renderedAny = true;
                continue;
            }
            if (bar && bar.parentNode) bar.parentNode.removeChild(bar);
            target.classList.add('has-companion-pin');
            bar = doc.createElement('div');
            bar.className = 'companion-pin-bar';
            bar.setAttribute('data-companion-pin-for', blockId);
            bar.setAttribute('data-companion-pin-signature', blockSignature);
            for (var c = 0; c < chips.length; c++) {
                (function (blkId, chip) {
                    var btn = doc.createElement('button');
                    btn.type = 'button';
                    btn.className = 'companion-pin-chip';
                    btn.setAttribute('data-banread-overlay-touch', 'pin');
                    btn.textContent = '✦ ' + String(chip.label || '伴读');
                    btn.addEventListener('click', function (ev) {
                        ev.preventDefault();
                        ev.stopPropagation();
                        notifyNative('onCompanionPinClicked', {
                            ordinal: ord,
                            blockId: blkId,
                            toolId: chip.toolId || ''
                        });
                    });
                    bar.appendChild(btn);
                })(blockId, chips[c]);
            }
            if (typeof target.insertAdjacentElement === 'function') {
                target.insertAdjacentElement('afterend', bar);
            }
            renderedAny = true;
        }
        for (var oldId in barsById) {
            if (!barsById.hasOwnProperty(oldId)) continue;
            var targetBlock = byId[oldId];
            if (!activePinnedIds[oldId] && targetBlock) targetBlock.classList.remove('has-companion-pin');
            if (!activePinnedIds[oldId] && barsById[oldId].parentNode) barsById[oldId].parentNode.removeChild(barsById[oldId]);
        }
        var markedBlocks = doc.querySelectorAll('.has-companion-pin');
        for (var m = 0; m < markedBlocks.length; m++) {
            var markedId = markedBlocks[m].getAttribute('data-block-id');
            if (!markedId || !activePinnedIds[markedId]) {
                markedBlocks[m].classList.remove('has-companion-pin');
            }
        }
        doc.__banreadHasCompanionPins = renderedAny;
        state.hasRenderedCompanionPins = renderedAny;
    }

    function setCompanionPins(pinsJson) {
        try {
            var list = typeof pinsJson === 'string' ? JSON.parse(pinsJson) : (pinsJson || []);
            state.companionPins = Array.isArray(list) ? list : [];
        } catch (_) {
            state.companionPins = [];
        }
        var current = resolveCurrentDoc();
        if (current && current.doc) {
            renderCompanionPins(current.doc, current.index);
        }
    }

    function resolvePinNoteSummary(comment) {
        var lines = String(comment == null ? '' : comment).replace(/\r\n?/g, '\n').split('\n');
        for (var i = 0; i < lines.length; i++) {
            var trimmed = lines[i].trim();
            if (!trimmed) continue;
            var match = /^#\s+(.+)$/.exec(trimmed);
            if (match) {
                var title = match[1].trim();
                if (title.length > 28) {
                    title = title.slice(0, 28) + '…';
                }
                if (title) return '眉批 · ' + title;
            }
            break;
        }
        return '眉批';
    }

    function appendPinTextNode(doc, parent, text) {
        if (!text) return;
        if (typeof doc.createTextNode === 'function') {
            parent.appendChild(doc.createTextNode(text));
        } else {
            var span = doc.createElement('span');
            span.textContent = text;
            parent.appendChild(span);
        }
    }

    function appendPinInlineNodes(doc, parent, text) {
        var str = String(text == null ? '' : text);
        var pattern = /(\*\*[^*\n]+?\*\*|`[^`\n]+?`)/g;
        var firstMatch = pattern.exec(str);
        if (!firstMatch) {
            parent.textContent = str;
            return;
        }
        var lastIndex = 0;
        var match = firstMatch;
        while (match) {
            if (match.index > lastIndex) {
                appendPinTextNode(doc, parent, str.slice(lastIndex, match.index));
            }
            var token = match[0];
            if (token.indexOf('**') === 0) {
                var strong = doc.createElement('strong');
                strong.textContent = token.slice(2, -2);
                parent.appendChild(strong);
            } else {
                var code = doc.createElement('code');
                code.textContent = token.slice(1, -1);
                parent.appendChild(code);
            }
            lastIndex = match.index + token.length;
            match = pattern.exec(str);
        }
        if (lastIndex < str.length) {
            appendPinTextNode(doc, parent, str.slice(lastIndex));
        }
    }

    var PIN_HR_RE = /^(?:-{3,}|\*{3,})\s*$/;
    var PIN_H1_RE = /^\s*#\s+(\S.*)$/;
    var PIN_SUB_RE = /^\s*#{2,6}\s+(\S.*)$/;
    var PIN_QUOTE_RE = /^\s*>\s?(.*)$/;
    var PIN_UL_RE = /^\s*[-*]\s+(\S.*)$/;
    var PIN_OL_RE = /^\s*\d+\.\s+(\S.*)$/;

    function isPinBlockStart(line) {
        var trimmed = line.trim();
        if (!trimmed) return true;
        if (trimmed.indexOf('```') === 0) return true;
        if (PIN_HR_RE.test(trimmed)) return true;
        if (PIN_H1_RE.test(line)) return true;
        if (PIN_SUB_RE.test(line)) return true;
        if (PIN_QUOTE_RE.test(line)) return true;
        if (PIN_UL_RE.test(line)) return true;
        if (PIN_OL_RE.test(line)) return true;
        return false;
    }

    function buildPinNoteBody(doc, comment) {
        var body = doc.createElement('div');
        body.className = 'pin-note-body';
        var lines = String(comment == null ? '' : comment).replace(/\r\n?/g, '\n').split('\n');
        var i = 0;
        while (i < lines.length) {
            var loopStart = i;
            var line = lines[i];
            var trimmed = line.trim();
            if (!trimmed) {
                i++;
                continue;
            }
            if (trimmed.indexOf('```') === 0) {
                i++;
                var codeLines = [];
                while (i < lines.length && lines[i].trim().indexOf('```') !== 0) {
                    codeLines.push(lines[i]);
                    i++;
                }
                if (i < lines.length && lines[i].trim().indexOf('```') === 0) i++;
                var pre = doc.createElement('pre');
                pre.className = 'pin-note-code';
                var codeEl = doc.createElement('code');
                codeEl.textContent = codeLines.join('\n');
                pre.appendChild(codeEl);
                body.appendChild(pre);
                continue;
            }
            if (PIN_HR_RE.test(trimmed)) {
                var hr = doc.createElement('hr');
                hr.className = 'pin-note-rule';
                body.appendChild(hr);
                i++;
                continue;
            }
            var h1Match = PIN_H1_RE.exec(line);
            if (h1Match) {
                var h4 = doc.createElement('h4');
                h4.className = 'pin-note-heading';
                appendPinInlineNodes(doc, h4, h1Match[1].trim());
                body.appendChild(h4);
                i++;
                continue;
            }
            var subMatch = PIN_SUB_RE.exec(line);
            if (subMatch) {
                var h5 = doc.createElement('h5');
                h5.className = 'pin-note-subheading';
                appendPinInlineNodes(doc, h5, subMatch[1].trim());
                body.appendChild(h5);
                i++;
                continue;
            }
            if (PIN_QUOTE_RE.test(line)) {
                var quoteLines = [];
                while (i < lines.length) {
                    var qMatch = PIN_QUOTE_RE.exec(lines[i]);
                    if (!qMatch) break;
                    quoteLines.push(qMatch[1]);
                    i++;
                }
                var bq = doc.createElement('blockquote');
                bq.className = 'pin-note-quote';
                appendPinInlineNodes(doc, bq, quoteLines.join('\n'));
                body.appendChild(bq);
                continue;
            }
            if (PIN_UL_RE.test(line)) {
                var ul = doc.createElement('ul');
                ul.className = 'pin-note-list';
                while (i < lines.length) {
                    var ulMatch = PIN_UL_RE.exec(lines[i]);
                    if (!ulMatch) break;
                    var uLi = doc.createElement('li');
                    appendPinInlineNodes(doc, uLi, ulMatch[1].trim());
                    ul.appendChild(uLi);
                    i++;
                }
                body.appendChild(ul);
                continue;
            }
            if (PIN_OL_RE.test(line)) {
                var ol = doc.createElement('ol');
                ol.className = 'pin-note-list';
                while (i < lines.length) {
                    var olMatch = PIN_OL_RE.exec(lines[i]);
                    if (!olMatch) break;
                    var oLi = doc.createElement('li');
                    appendPinInlineNodes(doc, oLi, olMatch[1].trim());
                    ol.appendChild(oLi);
                    i++;
                }
                body.appendChild(ol);
                continue;
            }
            var paraLines = [];
            while (i < lines.length && !isPinBlockStart(lines[i])) {
                paraLines.push(lines[i]);
                i++;
            }
            if (paraLines.length > 0) {
                var p = doc.createElement('p');
                p.className = 'pin-note-p';
                appendPinInlineNodes(doc, p, paraLines.join('\n'));
                body.appendChild(p);
            }
            if (i <= loopStart) {
                i = loopStart + 1;
            }
        }
        return body;
    }

    function updatePinNoteElement(doc, details, note) {
        var summary = details.__banreadPinSummary || null;
        if (!summary && Array.isArray(details.children)) {
            for (var c = 0; c < details.children.length; c++) {
                if (details.children[c] && details.children[c].tagName === 'SUMMARY') {
                    summary = details.children[c];
                    break;
                }
            }
        }
        if (!summary && typeof details.querySelector === 'function') {
            summary = details.querySelector('summary');
        }
        if (summary) {
            summary.textContent = resolvePinNoteSummary(note.comment);
            details.__banreadPinSummary = summary;
        }
        var oldBody = details.__banreadPinBody || null;
        if (!oldBody && Array.isArray(details.children)) {
            for (var b = 0; b < details.children.length; b++) {
                if (details.children[b] && details.children[b] !== summary) {
                    oldBody = details.children[b];
                    break;
                }
            }
        }
        var newBody = buildPinNoteBody(doc, note.comment);
        if (oldBody && typeof details.replaceChild === 'function' && oldBody.parentNode === details) {
            details.replaceChild(newBody, oldBody);
        } else if (oldBody && typeof details.removeChild === 'function' && oldBody.parentNode === details) {
            details.removeChild(oldBody);
            details.appendChild(newBody);
        } else if (oldBody && Array.isArray(details.children)) {
            var idx = details.children.indexOf(oldBody);
            if (idx >= 0) {
                details.children[idx] = newBody;
            } else {
                details.appendChild(newBody);
            }
        } else {
            details.appendChild(newBody);
        }
        details.__banreadPinBody = newBody;
        details.__banreadPinComment = note.comment;
    }

    function renderPinNotes(doc, sectionIndex) {
        if (!doc || typeof doc.querySelectorAll !== 'function') return;
        var docOrdinal = getOrdinalFromDoc(doc, sectionIndex);
        var wanted = {};
        var hasWanted = false;
        for (var i = 0; i < state.annotations.length; i++) {
            var item = state.annotations[i];
            if (!item || !item.comment || !item.blockId) continue;
            if (typeof item.ordinal === 'number' && item.ordinal >= 1 && item.ordinal !== docOrdinal) {
                continue;
            }
            wanted[item.noteId || item.blockId] = item;
            hasWanted = true;
        }
        if (!hasWanted && !doc.__banreadHasPinNotes) {
            return;
        }
        var rendered = doc.querySelectorAll('details.pin-note[data-pin-for]');
        var present = {};
        var remainingCount = 0;
        for (var r = 0; r < rendered.length; r++) {
            var renderedKey = rendered[r].getAttribute('data-pin-for');
            var wantedNote = Object.prototype.hasOwnProperty.call(wanted, renderedKey) ? wanted[renderedKey] : null;
            if (!wantedNote && rendered[r].parentNode) {
                rendered[r].parentNode.removeChild(rendered[r]);
            } else if (wantedNote) {
                if (rendered[r].__banreadPinComment !== wantedNote.comment) {
                    updatePinNoteElement(doc, rendered[r], wantedNote);
                }
                present[renderedKey] = true;
                remainingCount++;
            }
        }
        if (!hasWanted) {
            doc.__banreadHasPinNotes = false;
            return;
        }
        var blocks = null;
        for (var n = 0; n < state.annotations.length; n++) {
            var note = state.annotations[n];
            if (!note || !note.comment || !note.blockId) continue;
            if (typeof note.ordinal === 'number' && note.ordinal >= 1 && note.ordinal !== docOrdinal) {
                continue;
            }
            var key = note.noteId || note.blockId;
            if (present[key]) continue;
            if (!blocks) blocks = doc.querySelectorAll('[data-block-id]');
            var target = null;
            for (var k = 0; k < blocks.length; k++) {
                if (blocks[k].getAttribute('data-block-id') === note.blockId) {
                    target = blocks[k];
                    break;
                }
            }
            if (!target) continue;
            var details = doc.createElement('details');
            details.className = 'pin-note';
            details.setAttribute('data-banread-overlay-touch', 'pin-note');
            details.setAttribute('data-pin-for', key);
            var summary = doc.createElement('summary');
            summary.textContent = resolvePinNoteSummary(note.comment);
            var body = buildPinNoteBody(doc, note.comment);
            details.__banreadPinSummary = summary;
            details.__banreadPinBody = body;
            details.__banreadPinComment = note.comment;
            details.appendChild(summary);
            details.appendChild(body);
            target.insertAdjacentElement('afterend', details);
            present[key] = true;
            remainingCount++;
        }
        var anyRendered = remainingCount > 0;
        doc.__banreadHasPinNotes = anyRendered;
        if (anyRendered) {
            state.hasRenderedPinNotes = true;
        }
    }

    function applyAllAnnotationsToCurrentOverlay(index) {
        if (!state.view) return;
        for (var i = 0; i < state.annotations.length; i++) {
            var item = state.annotations[i];
            if (item && item.value) {
                state.view.addAnnotation(item).catch(function () {});
            }
        }
    }

    function pulseBlockElement(doc, targetEl, durationMs) {
        if (!doc || !targetEl || !durationMs || durationMs <= 0) return;
        if (state.activePulseTimer) {
            clearTimeout(state.activePulseTimer);
            state.activePulseTimer = null;
        }
        var prevOutline = targetEl.style.outline;
        var prevBg = targetEl.style.backgroundColor;
        var prevTransition = targetEl.style.transition;
        targetEl.style.transition = 'background-color 220ms ease';
        targetEl.style.outline = '2px solid #F59E0B';
        targetEl.style.backgroundColor = 'rgba(253, 224, 71, 0.35)';
        state.activePulseTimer = setTimeout(function () {
            targetEl.style.outline = prevOutline;
            targetEl.style.backgroundColor = prevBg;
            targetEl.style.transition = prevTransition;
            state.activePulseTimer = null;
        }, durationMs);
    }

    function enqueueNav(seq, fn) {
        var run = state.navChain.then(function () {
            if (seq !== state.openSeq || !state.view || !state.viewReady) return;
            return fn();
        });
        state.navChain = run.catch(function () {});
        return run;
    }

    function resolveTargetSection(view, anchor) {
        if (!view || !view.book) return null;
        var candidates = [];
        if (anchor.href) {
            var rawHref = String(anchor.href).split('#')[0];
            candidates.push(anchor.href);
            if (rawHref && rawHref !== anchor.href) candidates.push(rawHref);
            if (rawHref && rawHref.indexOf('OEBPS/') !== 0) {
                candidates.push('OEBPS/' + rawHref.replace(/^\/+/, ''));
            }
        }
        for (var i = 0; i < candidates.length; i++) {
            var res = view.resolveNavigation ? view.resolveNavigation(candidates[i]) : null;
            if (res && typeof res.index === 'number' && res.index >= 0) {
                return res;
            }
        }
        if (typeof anchor.ordinal === 'number' && anchor.ordinal >= 1) {
            var chName = 'ch_' + String(anchor.ordinal).padStart(2, '0') + '.xhtml';
            var sections = view.book.sections || [];
            for (var j = 0; j < sections.length; j++) {
                if (sections[j] && sections[j].id && sections[j].id.indexOf(chName) >= 0) {
                    return { index: j, anchor: function () { return 0; } };
                }
            }
            var fallbackIdx = anchor.ordinal - 1;
            if (fallbackIdx >= 0 && fallbackIdx < sections.length) {
                return { index: fallbackIdx, anchor: function () { return 0; } };
            }
        }
        if (anchor.cfi && view.resolveNavigation) {
            var cfiRes = view.resolveNavigation(anchor.cfi);
            if (cfiRes && typeof cfiRes.index === 'number' && cfiRes.index >= 0) {
                return cfiRes;
            }
        }
        return null;
    }

    async function openBook(bookUrl, initialAnchorJson) {
        var seq = ++state.openSeq;
        state.viewReady = false;
        state.restoringInitialAnchor = Boolean(initialAnchorJson);
        state.pendingAnchor = null;
        state.activeBlockId = null;
        state.navChain = Promise.resolve();
        state.gapRenderer = null;
        state.appliedMarginAttr = null;
        state.appliedGapAttr = null;
        state.appliedPaginationRenderer = null;
        state.appliedPaginationMode = null;
        state.stylesAppliedToView = null;
        state.annotations = [];
        state.annotationsById.clear();
        state.hasRenderedPinNotes = false;
        var view = null;

        var openTask = (async function () {
            try {
                var root = document.getElementById('reader-root');
                if (state.view) {
                    try { state.view.close(); } catch (_) {}
                    state.view.remove();
                    state.view = null;
                }
                state.currentBookUrl = bookUrl;

                view = document.createElement('foliate-view');
                root.appendChild(view);
                state.view = view;
                attachUnifiedTapArbiter(document, false);

                view.addEventListener('load', function (e) {
                    if (seq !== state.openSeq) return;
                    var detail = e.detail || {};
                    // 章节文档已加载、renderer 已有真实尺寸：先按实际宽度重涂 gap，再设 flow 触发 render()。
                    syncGapWithRenderedWidth();
                    applyPaginationMode(state.paginationMode);
                    installSnapGuard(view);
                    trackTouchListeners(view.renderer);
                    if (state.currentCss && view.renderer && view.renderer.setStyles) {
                        view.renderer.setStyles(state.currentCss);
                        state.stylesAppliedToView = view;
                    }
                    attachDocListeners(detail.doc, detail.index);
                    renderPinNotes(detail.doc, detail.index);
                });

                view.addEventListener('relocate', function (e) {
                    if (seq !== state.openSeq) return;
                    if (state.restoringInitialAnchor) return;
                    // 首次渲染完成 / 转屏后视口宽度变化时，按真实宽度重算 gap（宽度未变不会重涂）。
                    syncGapWithRenderedWidth();
                    var detail = e.detail || {};
                    var current = resolveCurrentDoc();
                    var doc = current ? current.doc : null;
                    var sectionIdx = detail.section ? detail.section.current : (current ? current.index : 0);
                    var ordinal = getOrdinalFromDoc(doc, sectionIdx);
                    var section = view.book && view.book.sections ? view.book.sections[sectionIdx] : null;
                    var href = section ? section.id : ('OEBPS/ch_' + String(ordinal).padStart(2, '0') + '.xhtml');
                    var blockId = detail.range ? findBlockIdForNode(detail.range.startContainer) : null;
                    state.activeBlockId = null;
                    forEachLoadedDoc(function (loadedDoc) {
                        applyActiveBlock(loadedDoc, null);
                    });
                    renderPinNotes(doc, sectionIdx);
                    renderCompanionPins(doc, sectionIdx);
                    var textQuote = extractTextQuoteFromRange(detail.range);
                    var totalProgression = finiteUnit(detail.fraction);
                    var renderer = view.renderer;
                    var progression = 0;
                    if (renderer) {
                        if (renderer.scrolled) {
                            var viewSize = renderer.viewSize;
                            progression = (typeof viewSize === 'number' && Number.isFinite(viewSize) && viewSize > 0)
                                ? finiteUnit(renderer.start / viewSize)
                                : 0;
                        } else if (typeof renderer.pages === 'number' && renderer.pages > 2) {
                            progression = finiteUnit((renderer.page - 1) / Math.max(1, renderer.pages - 2));
                        }
                    }
                    notifyNative('onRelocated', {
                        ordinal: ordinal,
                        href: href,
                        progression: progression,
                        totalProgression: totalProgression,
                        cfi: detail.cfi || '',
                        blockId: blockId,
                        textQuote: textQuote
                    });
                });

                view.addEventListener('link', function (e) {
                    if (seq !== state.openSeq) return;
                    var detail = e.detail || {};
                    if (isFootnoteElement(detail.a, detail.href)) {
                        e.preventDefault();
                        var current = resolveCurrentDoc();
                        var ordinal = getOrdinalFromDoc(current ? current.doc : null, current ? current.index : 0);
                        var marker = detail.a.getAttribute('data-fn-marker') || detail.a.textContent || '';
                        notifyNative('onFootnoteClicked', {
                            ordinal: ordinal,
                            href: detail.href || '',
                            marker: marker.trim()
                        });
                    }
                });

                view.addEventListener('show-annotation', function (e) {
                    if (seq !== state.openSeq) return;
                    var detail = e.detail || {};
                    var item = findAnnotationByValue(detail.value);
                    if (item) emitAnnotationClick(item);
                });

                view.addEventListener('create-overlay', function (e) {
                    var detail = e.detail || {};
                    Promise.resolve().then(function () {
                        if (seq !== state.openSeq) return;
                        applyAllAnnotationsToCurrentOverlay(detail.index);
                    });
                });

                view.addEventListener('draw-annotation', function (e) {
                    var detail = e.detail || {};
                    var draw = detail.draw;
                    var annotation = detail.annotation || {};
                    var parsed = parseDecorationStyle(annotation.colorToken);
                    var Overlayer = globalThis.Foliate && globalThis.Foliate.Overlayer;
                    if (!Overlayer || typeof draw !== 'function') return;
                    if (parsed.underlineStyle === 'SOLID') {
                        draw(Overlayer.underline, { color: parsed.color });
                    } else if (parsed.underlineStyle === 'WAVY') {
                        draw(Overlayer.squiggly, { color: parsed.color });
                    } else {
                        draw(Overlayer.highlight, { color: parsed.color });
                    }
                });

                var bookOrUrl = bookUrl;
                if (typeof bookUrl === 'string' && bookUrl.endsWith('/')) {
                    var loader = makeAssetDirectoryLoader(bookUrl);
                    bookOrUrl = await new globalThis.Foliate.EPUB(loader).init();
                    if (seq !== state.openSeq) {
                        if (view && state.view !== view) {
                            try { view.close(); } catch (_) {}
                            try { view.remove(); } catch (_) {}
                        }
                        return;
                    }
                }

                await view.open(bookOrUrl);
                if (seq !== state.openSeq) {
                    if (view && state.view !== view) {
                        try { view.close(); } catch (_) {}
                        try { view.remove(); } catch (_) {}
                    }
                    return;
                }
                if (view.book && view.book.transformTarget) {
                    view.book.transformTarget.addEventListener('data', function (ev) {
                        ev.detail.data = Promise.resolve(ev.detail.data).catch(function () { return ''; });
                    });
                }

                state.viewReady = true;
                applyPaginationMode(state.paginationMode);
                installSnapGuard(view);
                trackTouchListeners(view.renderer);
                if (state.currentCss && state.stylesAppliedToView !== view && view.renderer && view.renderer.setStyles) {
                    view.renderer.setStyles(state.currentCss);
                    state.stylesAppliedToView = view;
                }

                // 若在 openBook 异步加载期间已有 TOC/锚点跳转入队，直接跳到目标章节，跳过旧的 initialAnchorJson。
                var queued = state.pendingAnchor;
                state.pendingAnchor = null;
                state.restoringInitialAnchor = Boolean(queued || initialAnchorJson);
                try {
                    if (queued) {
                        await enqueueNav(seq, function () {
                            return performGoToAnchor(queued.anchorJson, queued.pulseMs);
                        });
                    } else if (initialAnchorJson) {
                        await enqueueNav(seq, function () {
                            return performGoToAnchor(initialAnchorJson, 0);
                        });
                    } else {
                        await enqueueNav(seq, function () {
                            return view.init({ showTextStart: false });
                        });
                    }
                } finally {
                    if (seq === state.openSeq) {
                        state.restoringInitialAnchor = false;
                    }
                }
                if (seq !== state.openSeq) return;
                syncGapWithRenderedWidth();
            } catch (err) {
                if (seq === state.openSeq) {
                    notifyNative('onError', String(err && err.message ? err.message : err));
                }
            } finally {
                if (state.openPromise === openTask) {
                    state.openPromise = null;
                }
            }
        })();

        state.openPromise = openTask;
        return openTask;
    }

    function escapeCssValue(raw) {
        var str = String(raw);
        if (typeof CSS !== 'undefined' && CSS && typeof CSS.escape === 'function') {
            return CSS.escape(str);
        }
        return str.replace(/([\0-\x1f\x7f"\\\[\]])/g, '\\$1');
    }

    function pulseCfiTarget(cfi, pulseMs) {
        if (!cfi || !pulseMs || pulseMs <= 0) return;
        var current = resolveCurrentDoc();
        var doc = current ? current.doc : null;
        if (!doc) return;
        // foliate-view 没有 getRange；按 CFI 定位用 resolveCFI/resolveNavigation 取 anchor。
        var resolved = null;
        try {
            if (state.view && typeof state.view.resolveCFI === 'function') {
                resolved = state.view.resolveCFI(cfi);
            } else if (state.view && typeof state.view.resolveNavigation === 'function') {
                resolved = state.view.resolveNavigation(cfi);
            }
        } catch (_) {
            resolved = null;
        }
        var target = null;
        try {
            target = resolved && typeof resolved.anchor === 'function' ? resolved.anchor(doc) : null;
        } catch (_) {
            target = null;
        }
        if (!target) return;
        var node = typeof target.startContainer !== 'undefined' ? target.startContainer : target;
        var el = node && node.nodeType === 3 ? node.parentElement : node;
        if (!el) return;
        if (el.nodeType === 1 && typeof el.closest === 'function') {
            var blockEl = el.closest('[data-block-id]');
            if (blockEl) el = blockEl;
        }
        setTimeout(function () { pulseBlockElement(doc, el, pulseMs); }, 60);
    }

    async function performGoToAnchor(anchorJson, highlightPulseMs) {
        if (!state.view || !state.viewReady) return;
        var anchor = typeof anchorJson === 'string' ? JSON.parse(anchorJson) : anchorJson;
        if (!anchor) return;
        var pulseMs = typeof highlightPulseMs === 'number' ? highlightPulseMs : 0;

        try {
            var resolved = resolveTargetSection(state.view, anchor);
            var hasProgression = typeof anchor.progression === 'number'
                && Number.isFinite(anchor.progression)
                && anchor.progression > 0
                && anchor.progression <= 1;
            if (anchor.cfi && !anchor.blockId && typeof state.view.goTo === 'function') {
                try {
                    await state.view.goTo(anchor.cfi);
                    pulseCfiTarget(anchor.cfi, pulseMs);
                    return;
                } catch (_) {
                    // Fall back to resolved section + progression below
                }
            }
            if (anchor.blockId && resolved && state.view.renderer && state.view.renderer.goTo) {
                await state.view.renderer.goTo({
                    index: resolved.index,
                    anchor: function (doc) {
                        var el = doc.querySelector('[data-block-id="' + escapeCssValue(anchor.blockId) + '"]')
                            || doc.getElementById(anchor.blockId);
                        if (el && pulseMs > 0) {
                            setTimeout(function () { pulseBlockElement(doc, el, pulseMs); }, 60);
                        }
                        return el || (hasProgression ? anchor.progression : 0);
                    }
                });
                return;
            }
            if (resolved && state.view.renderer && state.view.renderer.goTo) {
                if (hasProgression) {
                    await state.view.renderer.goTo({
                        index: resolved.index,
                        anchor: anchor.progression
                    });
                } else {
                    await state.view.renderer.goTo(resolved);
                }
                return;
            }
            if (anchor.cfi) {
                await state.view.goTo(anchor.cfi);
                pulseCfiTarget(anchor.cfi, pulseMs);
                return;
            }
            if (anchor.href) {
                await state.view.goTo(anchor.href);
                return;
            }
            if (typeof anchor.ordinal === 'number' && anchor.ordinal >= 1) {
                await state.view.goTo(anchor.ordinal - 1);
            }
        } catch (err) {
            notifyNative('onError', 'goToAnchor failed: ' + String(err && err.message ? err.message : err));
        }
    }

    async function goToAnchor(anchorJson, highlightPulseMs) {
        if (!state.view && !state.openPromise) return;
        if (!state.viewReady) {
            state.pendingAnchor = {
                anchorJson: anchorJson,
                pulseMs: typeof highlightPulseMs === 'number' ? highlightPulseMs : 0
            };
            if (state.openPromise) {
                return state.openPromise;
            }
            return;
        }
        var seq = state.openSeq;
        return enqueueNav(seq, function () {
            return performGoToAnchor(anchorJson, highlightPulseMs);
        });
    }

    function updateStyles(cssPayload, paginationMode, horizontalMarginPx) {
        var nextCss = cssPayload || '';
        var nextMode = paginationMode || state.paginationMode || 'SLIDE';
        var nextMargin = (typeof horizontalMarginPx === 'number'
            && Number.isFinite(horizontalMarginPx)
            && horizontalMarginPx >= 0)
            ? horizontalMarginPx
            : state.horizontalMarginPx;
        if (state.currentCss === nextCss &&
            state.paginationMode === nextMode &&
            state.horizontalMarginPx === nextMargin &&
            state.stylesAppliedToView === state.view &&
            state.view &&
            state.view.renderer) {
            return;
        }
        state.currentCss = nextCss;
        state.horizontalMarginPx = nextMargin;
        if (paginationMode) {
            applyPaginationMode(nextMode);
        } else {
            applyGapMargin();
        }
        if (state.view && state.view.renderer && state.view.renderer.setStyles) {
            state.view.renderer.setStyles(state.currentCss);
            state.stylesAppliedToView = state.view;
        }
    }

    async function renderDecorations(annotationsJson) {
        var list = typeof annotationsJson === 'string' ? JSON.parse(annotationsJson) : (annotationsJson || []);
        if (state.view) {
            for (var i = 0; i < state.annotations.length; i++) {
                try { await state.view.deleteAnnotation(state.annotations[i]); } catch (_) {}
            }
        }
        state.annotations = [];
        state.annotationsById.clear();
        var hasAnyPinNote = false;
        for (var j = 0; j < list.length; j++) {
            var entry = list[j];
            if (!entry || entry.deletedAtEpochMs != null) continue;
            if (String(entry.colorToken || '').trim().toUpperCase() === 'BOOKMARK') continue;
            var anchor = entry.anchor || {};
            var value = anchor.cfi || (anchor.blockId
                ? ((anchor.href || ('OEBPS/ch_' + String(anchor.ordinal || 1).padStart(2, '0') + '.xhtml')) + '#' + anchor.blockId)
                : '');
            if (!value) continue;
            var anchorHref = anchor.href ? String(anchor.href) : '';
            var anchorOrdinal = null;
            if (typeof anchor.ordinal === 'number' && Number.isFinite(anchor.ordinal) && anchor.ordinal >= 1) {
                anchorOrdinal = Math.floor(anchor.ordinal);
            } else {
                var chMatch = /ch_(\d+)/i.exec(anchorHref || value);
                if (chMatch) {
                    var parsedOrdinal = parseInt(chMatch[1], 10);
                    if (!isNaN(parsedOrdinal) && parsedOrdinal >= 1) {
                        anchorOrdinal = parsedOrdinal;
                    }
                }
            }
            var item = {
                value: value,
                noteId: entry.noteId,
                ordinal: anchorOrdinal,
                href: anchorHref,
                blockId: anchor.blockId || '',
                colorToken: entry.colorToken || 'YELLOW',
                comment: entry.comment || ''
            };
            if (item.comment && item.blockId) {
                hasAnyPinNote = true;
            }
            state.annotations.push(item);
            state.annotationsById.set(entry.noteId || (value + '#' + j), item);
            if (state.view) {
                try { await state.view.addAnnotation(item); } catch (_) {}
            }
        }
        if (state.hasRenderedPinNotes || hasAnyPinNote) {
            var anyLoadedHasPins = false;
            forEachLoadedDoc(function (doc, entry) {
                renderPinNotes(doc, entry ? entry.index : undefined);
                if (doc.__banreadHasPinNotes === true) {
                    anyLoadedHasPins = true;
                }
            });
            state.hasRenderedPinNotes = anyLoadedHasPins;
        }
    }

    function resolveSearchIndex(sub, item) {
        if (sub && typeof sub.index === 'number') return sub.index;
        if (item && typeof item.index === 'number') return item.index;
        if (item && item.section && typeof item.section.current === 'number') return item.section.current;
        var cfi = sub && sub.cfi ? sub.cfi : '';
        if (!cfi || !state.view) return -1;
        var resolved = null;
        try {
            if (typeof state.view.resolveCFI === 'function') {
                resolved = state.view.resolveCFI(cfi);
            } else if (typeof state.view.resolveNavigation === 'function') {
                resolved = state.view.resolveNavigation(cfi);
            }
        } catch (_) {
            resolved = null;
        }
        return resolved && typeof resolved.index === 'number' ? resolved.index : -1;
    }

    function searchOrdinal(sub, item) {
        if (sub && typeof sub.ordinal === 'number' && sub.ordinal >= 1) return sub.ordinal;
        var idx = resolveSearchIndex(sub, item);
        var book = state.view && state.view.book;
        if (idx >= 0 && book && book.sections && book.sections[idx]) {
            var match = String(book.sections[idx].id || '').match(/ch_(\d+)/);
            if (match) return parseInt(match[1], 10);
            return idx + 1;
        }
        if (idx >= 0) return idx + 1;
        return 1;
    }

    async function searchInBook(query, requestId, maxResults) {
        var q = query == null ? '' : String(query).trim();
        var rid = requestId == null ? '' : String(requestId);
        var limit = (typeof maxResults === 'number' && maxResults > 0) ? maxResults : 100;
        var seq = ++state.searchSeq;
        if (!q || !state.view || typeof state.view.search !== 'function') {
            notifyNative('onSearchResults', { requestId: rid, query: q, supported: false, results: [] });
            return;
        }
        var results = [];
        try {
            for await (var item of state.view.search({ query: q })) {
                if (seq !== state.searchSeq) return;
                if (!item || typeof item !== 'object') continue;
                if (!Array.isArray(item.subitems) && !item.cfi) continue;
                var subitems = Array.isArray(item.subitems) && item.subitems.length ? item.subitems : [item];
                for (var i = 0; i < subitems.length; i++) {
                    if (seq !== state.searchSeq) return;
                    var sub = subitems[i] || {};
                    var excerpt = sub.excerpt || {};
                    var pre = sub.pre != null ? sub.pre : (excerpt.pre || '');
                    var match = sub.match != null ? sub.match : (excerpt.match || '');
                    var post = sub.post != null ? sub.post : (excerpt.post || '');
                    if (!sub.cfi && !match) continue;
                    results.push({
                        ordinal: searchOrdinal(sub, item),
                        chapterTitle: sub.chapterTitle || item.label || '',
                        cfi: sub.cfi || '',
                        pre: pre,
                        match: match,
                        post: post
                    });
                    if (results.length >= limit) {
                        notifyNative('onSearchResults', { requestId: rid, query: q, supported: true, results: results });
                        return;
                    }
                }
            }
        } catch (err) {
            if (seq === state.searchSeq) {
                notifyNative('onSearchResults', { requestId: rid, query: q, supported: false, results: [] });
            }
            return;
        }
        if (seq !== state.searchSeq) return;
        notifyNative('onSearchResults', { requestId: rid, query: q, supported: true, results: results });
    }

    function clearSearch() {
        state.searchSeq += 1;
        if (state.view && typeof state.view.clearSearch === 'function') {
            try { state.view.clearSearch(); } catch (_) {}
        }
    }

    function prevPage() {
        state.suppressSnapUntil = Date.now() + 450;
        state.touchTrackingActive = false;
        state.touchDragged = false;
        if (state.paginationMode === 'COVER') {
            triggerCoverTransition('prev');
        }
        if (state.view) return state.view.prev();
    }

    function nextPage() {
        state.suppressSnapUntil = Date.now() + 450;
        state.touchTrackingActive = false;
        state.touchDragged = false;
        if (state.paginationMode === 'COVER') {
            triggerCoverTransition('next');
        }
        if (state.view) return state.view.next();
    }

    globalThis.BanReadBridge = {
        openBook: openBook,
        goToAnchor: goToAnchor,
        updateStyles: updateStyles,
        renderDecorations: renderDecorations,
        setActiveBlock: setActiveBlock,
        clearActiveBlock: clearActiveBlock,
        setCompanionPins: setCompanionPins,
        resetTransientState: resetTransientState,
        prevPage: prevPage,
        nextPage: nextPage,
        searchInBook: searchInBook,
        clearSearch: clearSearch,
        isReady: function () { return Boolean(globalThis.Foliate); }
    };

    notifyNative('onBridgeReady', { ready: true });
})();
