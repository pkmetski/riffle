package com.riffle.feature.reader

import com.riffle.core.models.EmphasisStyle
import com.riffle.feature.reader.decorations.HIGHLIGHT_INLINE_STYLE_SUFFIX
import com.riffle.feature.reader.decorations.HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
import com.riffle.feature.reader.decorations.highlightInlineStyle

/**
 * Flat, primitive-only representation of a single annotation for a continuous-mode chapter.
 *
 * This class is intentionally free of Kotlin generics so it can be constructed directly from
 * Swift via Kotlin/Native without dealing with [KotlinSet] bridging. The [emphasisTokens] field
 * carries the comma-separated [EmphasisStyle.token] values (e.g. `"bold,italic"` or `""`).
 *
 * Swift callers build a list of these and pass it to
 * [ContinuousAnnotationJs.applyAnnotationsFromInputs].
 */
data class ContinuousAnnotationInput(
    val id: String,
    val text: String,
    val cssColor: String,
    val hasNote: Boolean = false,
    val before: String = "",
    val after: String = "",
    val suppressMarkClick: Boolean = false,
    val emphasisTokens: String = "",
)

/** Minimum distance (CSS px) from the left viewport edge for the note-glyph icon. */
const val NOTE_GLYPH_VIEWPORT_INSET_PX = 12

/** SVG path for the NoteAlt icon (Apache 2.0), percent-encoded for embedding in a CSS url(). */
const val NOTE_GLYPH_SVG_DATA_URI =
    "data:image/svg+xml," +
    "%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24'%3E" +
    "%3Cpath d='M22,10l-6,-6H4C2.9,4,2,4.9,2,6v12c0,1.1,0.9,2,2,2h16c1.1,0,2,-0.9,2,-2V10Z" +
    "M16,4l4,4h-4V4ZM13,18H7v-2h6V18ZM17,14H7v-2h10V14ZM17,10H7V8h10V10Z'/%3E" +
    "%3C/svg%3E"

/**
 * JavaScript builders for continuous-mode annotation, search, and readaloud highlights.
 *
 * All functions in this object produce JS strings to be evaluated in a continuous-mode chapter
 * WebView. They are platform-agnostic: Android evaluates them via WebView.evaluateJavascript;
 * iOS evaluates them via WKWebView.evaluateJavaScript. Android is the source of truth — these are
 * the exact builders that previously lived in the Android-only `ContinuousStyleInjector` (epic
 * #1506, slice E4 / #1510); the Android object now delegates to this one and iOS consumes it
 * directly, so the two platforms can no longer drift.
 */
object ContinuousAnnotationJs {

    /** Removes the readaloud/focus highlight mark (id="_riffle_hl"). */
    val CLEAR_HIGHLIGHT_JS = """
        (function() {
            var m = document.getElementById('_riffle_hl');
            if (m) m.outerHTML = m.innerHTML;
        })();
    """.trimIndent()

    /**
     * Inline JS that wraps a range in a mark iff the range stays within a single block element.
     * Defines `window.__riffleSafeWrap` (idempotent). Use as a `try { surroundContents } catch` /
     * `extractContents()+insertNode()` replacement so cross-block ranges can never reparent block
     * elements as inline children of `<mark>`. Returns true when the mark was inserted, false when
     * the range was rejected as cross-block.
     */
    private const val SAFE_WRAP_HELPER_JS = """
        if (!window.__riffleSafeWrap) window.__riffleSafeWrap = function(range, mark) {
            var sc = range.startContainer, ec = range.endContainer;
            function blockOf(n) {
                while (n && n.nodeType === 1) {
                    var d = window.getComputedStyle(n).display;
                    // Treat every block-like display value as a "block" for cross-block detection.
                    // Missing any one of these would let a range that spans e.g. two table rows
                    // (table-row / table-row-group) pass the check, after which extractContents
                    // would reparent the rows as inline children of <mark>. inline-block /
                    // inline-flex are intentionally excluded — they flow inline so wrapping one
                    // inside <mark> is safe.
                    if (d === 'block' || d === 'list-item' || d === 'flex' || d === 'grid' || d === 'flow-root' ||
                        d === 'table' || d === 'table-row' || d === 'table-row-group' ||
                        d === 'table-header-group' || d === 'table-footer-group' || d === 'table-cell' ||
                        d === 'table-caption') return n;
                    n = n.parentNode;
                }
                return n;
            }
            var sb = blockOf(sc.nodeType === 3 ? sc.parentNode : sc);
            var eb = blockOf(ec.nodeType === 3 ? ec.parentNode : ec);
            if (!sb || sb !== eb) return false;
            try {
                range.surroundContents(mark);
            } catch (e) {
                var frag = range.extractContents();
                mark.appendChild(frag);
                range.insertNode(mark);
            }
            return true;
        };
    """

    /** Removes all search inactive ([data-riffle-si]) and active ([data-riffle-sa]) marks. */
    val CLEAR_SEARCH_HIGHLIGHTS_JS = """
        (function() {
            document.querySelectorAll('[data-riffle-si],[data-riffle-sa]').forEach(function(m) {
                m.outerHTML = m.innerHTML;
            });
        })();
    """.trimIndent()

    /**
     * JS that marks all occurrences of each text in [inactiveTexts] with `data-riffle-si` and
     * [inactiveCssColor], then promotes the occurrence of [activeText] closest to [activeProgression]
     * (a 0–1 document fraction) to `data-riffle-sa` with [activeCssColor].
     *
     * Call this ONLY after clearing existing marks via [CLEAR_SEARCH_HIGHLIGHTS_JS] (via an
     * evaluate-javascript callback), because Chrome won't reliably find text in a DOM that was just
     * mutated synchronously in the same JS block.
     *
     * Pass [activeText] as null (and [activeProgression] < 0) when this chapter has no active result.
     */
    fun applySearchHighlightsJs(
        inactiveTexts: List<String>,
        inactiveCssColor: String,
        activeText: String?,
        activeProgression: Float,
        activeCssColor: String,
    ): String {
        val textsJson = buildString {
            append('[')
            inactiveTexts.forEachIndexed { i, text ->
                if (i > 0) append(',')
                val safe = text
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r")
                append("'$safe'")
            }
            append(']')
        }
        val safeActive = activeText
            ?.replace("\\", "\\\\")?.replace("'", "\\'")?.replace("\n", "\\n")?.replace("\r", "\\r")
        val activeTextJs = if (safeActive != null) "'$safeActive'" else "null"
        // Colors are machine-generated CSS rgba() strings — no quote escaping needed.
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function(texts,inactiveCss,activeT,activeProg,activeCss) {
                var sel = window.getSelection();
                var seen = {};
                texts.forEach(function(text) {
                    if (!text || seen[text]) return;
                    seen[text] = true;
                    try {
                        var r0 = document.createRange();
                        r0.setStart(document.body || document.documentElement, 0);
                        r0.collapse(true);
                        if (sel) { sel.removeAllRanges(); sel.addRange(r0); }
                    } catch(e) { return; }
                    // window.find scrolls each hit into view. The chapter WebView is a
                    // viewport-sized window that ContinuousWindowController keeps in sync with
                    // the outer scroll (its internal scroll is NOT 0), so restore the offset
                    // after the sweep or the reader would jump to the last match.
                    var savedScrollY = window.pageYOffset || 0;
                    var limit = 500;
                    // Track the previous match's flat-text position. window.find resumes from the
                    // current selection, but if the skip-advance somehow leaves the selection on the
                    // same hit (an extremely defensive guard for browser quirks), break out of the
                    // loop rather than burning the iteration budget on the same match.
                    var prevKey = null;
                    while (limit-- > 0) {
                        if (!window.find(text, false, false, false, false, false, false)) break;
                        sel = window.getSelection();
                        if (!sel || sel.rangeCount === 0) break;
                        var range = sel.getRangeAt(0);
                        var matchKey = (range.startContainer === document ? '' : range.startContainer.textContent && range.startContainer.textContent.length) + ':' + range.startOffset;
                        if (matchKey === prevKey) break;
                        prevKey = matchKey;
                        var cont = range.commonAncestorContainer;
                        if (cont.nodeType !== 1) cont = cont.parentNode;
                        if (cont && cont.hasAttribute &&
                            (cont.hasAttribute('data-riffle-si') || cont.hasAttribute('data-riffle-sa'))) {
                            var skip = document.createRange();
                            skip.setStartAfter(cont); skip.collapse(true);
                            sel.removeAllRanges(); sel.addRange(skip);
                            continue;
                        }
                        var mark = document.createElement('mark');
                        mark.setAttribute('data-riffle-si', '');
                        mark.style.cssText = 'background:' + inactiveCss + '$HIGHLIGHT_INLINE_STYLE_SUFFIX';
                        if (!window.__riffleSafeWrap(range, mark)) {
                            // Cross-block match — skip past the END of this hit (a collapsed
                            // selection at range.end* makes window.find resume strictly after the
                            // current hit). Combined with the matchKey guard above, this guarantees
                            // forward progress even if window.find's resume semantics misbehave.
                            var skipR = document.createRange();
                            skipR.setStart(range.endContainer, range.endOffset); skipR.collapse(true);
                            sel.removeAllRanges(); sel.addRange(skipR);
                            continue;
                        }
                        window.__riffleFillInlineHighlightLeading(mark);
                        var advance = document.createRange();
                        advance.setStartAfter(mark); advance.collapse(true);
                        sel.removeAllRanges(); sel.addRange(advance);
                    }
                    window.scrollTo(0, savedScrollY);
                });
                if (activeT && activeProg >= 0) {
                    var docH = Math.max(
                        document.documentElement.scrollHeight,
                        document.body ? document.body.scrollHeight : 0, 1
                    );
                    var targetY = activeProg * docH;
                    var best = null, bestDist = Infinity;
                    document.querySelectorAll('[data-riffle-si]').forEach(function(m) {
                        if (m.textContent.toLowerCase().indexOf(activeT.toLowerCase()) < 0) return;
                        var rect = m.getBoundingClientRect();
                        var absY = rect.top + (window.pageYOffset || document.documentElement.scrollTop || 0);
                        var dist = Math.abs(absY - targetY);
                        if (dist < bestDist) { bestDist = dist; best = m; }
                    });
                    if (best) {
                        best.setAttribute('data-riffle-sa', '');
                        best.removeAttribute('data-riffle-si');
                        best.style.cssText = 'background:' + activeCss + '$HIGHLIGHT_INLINE_STYLE_SUFFIX';
                        window.__riffleFillInlineHighlightLeading(best);
                    }
                }
                if (sel) sel.removeAllRanges();
            })($textsJson,'$inactiveCssColor',$activeTextJs,${activeProgression},'$activeCssColor');
        """.trimIndent()
    }

    /** Removes all annotation marks ([data-riffle-ann]) and note glyphs ([data-riffle-note-glyph]). */
    val CLEAR_ANNOTATION_HIGHLIGHTS_JS = """
        (function() {
            document.querySelectorAll('[data-riffle-note-glyph]').forEach(function(s) { s.remove(); });
            document.querySelectorAll('[data-riffle-ann]').forEach(function(m) { m.outerHTML = m.innerHTML; });
        })();
    """.trimIndent()

    /**
     * JS that applies [annotations] as `<mark>` elements (keyed by `data-riffle-ann`) and optional
     * note-glyph `<span>` elements (keyed by `data-riffle-note-glyph`), with smart DOM diffing:
     * existing marks are updated in-place (colour only), marks for deleted annotations are removed,
     * and only newly-added annotations go through occurrence-locating. Occurrence resolution walks
     * text nodes and disambiguates repeated text by the stored before/after context.
     */
    fun applyAnnotationHighlightsJs(annotations: List<AnnotationHighlight>): String {
        val json = buildString {
            append('[')
            annotations.forEachIndexed { i, ann ->
                if (i > 0) append(',')
                val safeId = ann.id.replace("\\", "\\\\").replace("'", "\\'")
                val safeText = ann.text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                val safeBefore = ann.before.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                val safeAfter = ann.after.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                // cssColor is machine-generated (e.g. "rgba(56,189,248,0.50)") — no quote escaping needed.
                // s: suppressMarkClick — the emitted `<mark>` gets NO click listener when 1.
                // e: ADR 0056 emphasis tokens, comma-separated (empty string when no emphasis).
                val emphasisTokens = EmphasisStyle.encode(ann.emphasisStyles).orEmpty()
                append(
                    "{id:'$safeId',t:'$safeText',b:'$safeBefore',a:'$safeAfter'," +
                        "c:'${ann.cssColor}',n:${if (ann.hasNote) 1 else 0}," +
                        "s:${if (ann.suppressMarkClick) 1 else 0}," +
                        "e:'$emphasisTokens'}"
                )
            }
            append(']')
        }
        // Single quotes inside the SVG percent-encoded URI must be escaped for JS string embedding.
        val safeSvgUri = NOTE_GLYPH_SVG_DATA_URI.replace("'", "\\'")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function(anns) {
                var SVG_URI = '$safeSvgUri';
                // ADR 0056: build the extra inline CSS the emphasis set contributes to a mark's
                // style attribute. Kept as a suffix so the base 'background:... !important;
                // color:inherit;' declaration (pinned by regression tests) stays intact — a mark
                // with no emphasis produces the empty string. All declarations use `!important`
                // so publisher `<em>`/`<strong>` styles inside the range don't undo the toggle
                // (mirrors the paginated DOM-injector rule).
                //
                // Token literals ('bold' / 'italic' / 'underline' / 'strike') are interpolated
                // from `EmphasisStyle.<X>.token` so the JS matchers can't drift from the wire
                // form `EmphasisStyle.encode` produces — a rename on the enum flows through both
                // sides at compile time (AGENTS.md: "Always reference constants, never the literal").
                var emphasisStyle = function(e) {
                    if (!e) return '';
                    var s = '';
                    if (e.indexOf('${EmphasisStyle.BOLD.token}') !== -1) s += 'font-weight:bold !important;';
                    if (e.indexOf('${EmphasisStyle.ITALIC.token}') !== -1) s += 'font-style:italic !important;';
                    var deco = '';
                    if (e.indexOf('${EmphasisStyle.UNDERLINE.token}') !== -1) deco += ' underline';
                    if (e.indexOf('${EmphasisStyle.STRIKE.token}') !== -1) deco += ' line-through';
                    if (deco.length > 0) {
                        s += 'text-decoration:' + deco.substring(1) + ' !important;';
                    }
                    return s;
                };
                // makeGlyph: positions the NoteAlt icon 28px to the left of anchorEl's first line,
                // matching the paged-mode NoteGlyphStyle margin position.
                var makeGlyph = function(id, anchorEl) {
                    // Walk up to the nearest block ancestor so we can position within its coordinate space.
                    var blockEl = document.body || document.documentElement;
                    var p = anchorEl.parentNode;
                    while (p && p.nodeType === 1 && p !== document.documentElement) {
                        var d = window.getComputedStyle(p).display;
                        if (d === 'block' || d === 'list-item') { blockEl = p; break; }
                        p = p.parentNode;
                    }
                    if (window.getComputedStyle(blockEl).position === 'static') {
                        blockEl.style.position = 'relative';
                    }
                    var markRect = anchorEl.getBoundingClientRect();
                    var blockRect = blockEl.getBoundingClientRect();
                    var relTop = Math.max(0, markRect.top - blockRect.top + 2);
                    // Mirror paged-mode NoteGlyphStyle: position 28px to the LEFT of the mark's
                    // first-line left edge (not the block's left edge, which is the page margin).
                    var relLeft = Math.max(
                        markRect.left - blockRect.left - 28,
                        $NOTE_GLYPH_VIEWPORT_INSET_PX - blockRect.left
                    );
                    var s = document.createElement('span');
                    s.setAttribute('data-riffle-note-glyph', id);
                    s.style.cssText = 'position:absolute;left:' + relLeft + 'px;top:' + relTop + 'px;' +
                        'width:28px;height:28px;cursor:pointer;opacity:0.40;' +
                        '-webkit-mask-image:url("' + SVG_URI + '");' +
                        '-webkit-mask-size:contain;-webkit-mask-repeat:no-repeat;' +
                        'background-color:currentColor;' +
                        '-webkit-user-select:none;user-select:none;';
                    s.addEventListener('click', function(e) {
                        e.stopPropagation();
                        var r = s.getBoundingClientRect();
                        window.RiffleChapter.onAnnotationNoteTap(id, r.left, r.top, r.right, r.bottom);
                    });
                    blockEl.appendChild(s);
                    // Correct for reflow: if blockEl shifted after we measured it, the glyph's
                    // viewport-left drifts below NOTE_GLYPH_VIEWPORT_INSET_PX. Re-clamp after one
                    // layout frame so the settled position is always >= the inset.
                    requestAnimationFrame(function() {
                        var br2 = blockEl.getBoundingClientRect();
                        var sr = s.getBoundingClientRect();
                        if (sr.left < $NOTE_GLYPH_VIEWPORT_INSET_PX) {
                            s.style.left = Math.max(0, $NOTE_GLYPH_VIEWPORT_INSET_PX - br2.left) + 'px';
                        }
                    });
                };
                // Build a flat text index of the document (text nodes outside existing marks),
                // used to resolve the right occurrence when an annotation's text repeats. Built
                // lazily (only when we actually need to locate a new annotation).
                var flatIdx = null;
                var buildFlat = function() {
                    var fullText = '';
                    var nodes = [];
                    // #428 guard: chapter injections can fire before document.body is populated
                    // (e.g. right after a sandboxed WebView restart); createTreeWalker throws
                    // "parameter 1 is not of type 'Node'" and silently wedges highlight
                    // rendering for the rest of the session.
                    if (!document.body) return { fullText: '', nodes: [] };
                    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
                    var n;
                    while (n = w.nextNode()) {
                        // Skip text inside COMMITTED annotation marks so the b/a context matches.
                        // The draft mark ("${AnnotationSession.DRAFT_ANNOTATION_ID}")
                        // is intentionally NOT skipped: when the committed ann is emitted by Room before
                        // consumeDraft() removes the draft mark, findIdx must still locate the word inside
                        // the draft mark so __riffleSafeWrap can nest the committed mark inside it.
                        // consumeDraft's cleanup (outerHTML = innerHTML) then promotes the committed mark.
                        if (n.parentNode && n.parentNode.closest && n.parentNode.closest('[data-riffle-ann]:not([data-riffle-ann="${AnnotationSession.DRAFT_ANNOTATION_ID}"])')) continue;
                        nodes.push({ node: n, start: fullText.length, len: n.nodeValue.length });
                        fullText += n.nodeValue;
                    }
                    return { fullText: fullText, nodes: nodes };
                };
                // Find `snippet` in flatIdx.fullText at or after `searchFrom`. If `before`/`after`
                // are non-empty, prefer the occurrence whose neighbouring text matches them; fall
                // through to the first occurrence at/after searchFrom otherwise.
                var findIdx = function(snippet, before, after, searchFrom) {
                    var text = flatIdx.fullText;
                    var firstIdx = -1, idx = searchFrom - 1;
                    while ((idx = text.indexOf(snippet, idx + 1)) !== -1) {
                        if (firstIdx < 0) firstIdx = idx;
                        if (!before && !after) return idx;
                        var beforeWin = before ? text.substring(Math.max(0, idx - before.length), idx) : '';
                        var afterWin = after ? text.substring(idx + snippet.length, idx + snippet.length + after.length) : '';
                        if ((!before || beforeWin === before) && (!after || afterWin === after)) return idx;
                    }
                    return firstIdx;
                };
                // Build a Range from a flat-text offset/length using flatIdx.nodes.
                var idxToRange = function(startIdx, length) {
                    var endIdx = startIdx + length;
                    var n0 = null, off0 = 0, n1 = null, off1 = 0;
                    for (var k = 0; k < flatIdx.nodes.length; k++) {
                        var nd = flatIdx.nodes[k];
                        if (n0 === null && startIdx < nd.start + nd.len) { n0 = nd.node; off0 = startIdx - nd.start; }
                        if (n1 === null && endIdx <= nd.start + nd.len) { n1 = nd.node; off1 = endIdx - nd.start; }
                        if (n0 && n1) break;
                    }
                    if (!n0 || !n1) return null;
                    var range = document.createRange();
                    try { range.setStart(n0, off0); range.setEnd(n1, off1); }
                    catch (e) { return null; }
                    return range;
                };
                // Resolve one annotation to a list of ranges — one range per block the snippet
                // crosses. A `Selection.toString()` snippet glues block content with "\n" / "\n\n";
                // the flat-text index has NO separators between blocks, so a multi-paragraph
                // snippet would never match as a single string. Split on `\n+` and locate each
                // chunk sequentially (anchored to after the previous chunk so we don't capture an
                // earlier duplicate). The first chunk uses ann.b for disambiguation, the last uses
                // ann.a; middle chunks rely on the sequential anchor.
                var locateRanges = function(ann) {
                    if (!flatIdx) flatIdx = buildFlat();
                    if (!ann.t) return [];
                    var chunks = ann.t.split(/\n+/).map(function(s) { return s.trim(); }).filter(function(s) { return s.length > 0; });
                    if (chunks.length === 0) return [];
                    var ranges = [];
                    var searchFrom = 0;
                    for (var i = 0; i < chunks.length; i++) {
                        var before = (i === 0) ? ann.b : '';
                        var after = (i === chunks.length - 1) ? ann.a : '';
                        var hit = findIdx(chunks[i], before, after, searchFrom);
                        if (hit < 0) continue;
                        var r = idxToRange(hit, chunks[i].length);
                        if (r) ranges.push(r);
                        searchFrom = hit + chunks[i].length;
                    }
                    return ranges;
                };
                // Remove marks/glyphs for annotations no longer in the list.
                var validIds = {};
                anns.forEach(function(a) { validIds[a.id] = true; });
                document.querySelectorAll('[data-riffle-ann]').forEach(function(m) {
                    if (!validIds[m.getAttribute('data-riffle-ann')]) {
                        var g = document.querySelector('[data-riffle-note-glyph="' + m.getAttribute('data-riffle-ann') + '"]');
                        if (g) g.remove();
                        m.outerHTML = m.innerHTML;
                    }
                });
                var sel = window.getSelection();
                // #1537: a freshly-materialized continuous slice can leave an injected <mark> un-rastered until scroll; collect this pass's marks and force-raster them below.
                var insertedMarks = [];
                anns.forEach(function(ann) {
                    // Multi-paragraph annotations can have several marks sharing the same id — one
                    // per block. Update colour in-place across all of them and skip relocation.
                    var existingAll = document.querySelectorAll('[data-riffle-ann="' + ann.id + '"]');
                    if (existingAll.length > 0) {
                        existingAll.forEach(function(m) {
                            m.style.cssText = 'background:' + ann.c + '$HIGHLIGHT_INLINE_STYLE_SUFFIX' + emphasisStyle(ann.e);
                            window.__riffleFillInlineHighlightLeading(m);
                        });
                        var eg = document.querySelector('[data-riffle-note-glyph="' + ann.id + '"]');
                        // Highlights mode (ann.s === 1) suppresses the note glyph: the glyph would
                        // overlap the accent-bar tap span in the left gutter and swallow taps that
                        // should open the highlight-actions popup. The note is already visible as
                        // an <aside> beneath the highlight in the synthesised HTML.
                        if (ann.n && !eg && !ann.s) {
                            makeGlyph(ann.id, existingAll[0]);
                        } else if ((!ann.n || ann.s) && eg) {
                            eg.remove();
                        }
                        return;
                    }
                    // New annotation — locate the correct occurrence(s). One range per block the
                    // snippet crosses. __riffleSafeWrap rejects any cross-block range (the data
                    // model produces single-block ranges by construction, but the guard prevents
                    // the historical extractContents+insertNode catastrophe if anything slips).
                    var ranges = locateRanges(ann);
                    if (ranges.length === 0) return;
                    if (sel) sel.removeAllRanges();
                    var firstMark = null;
                    ranges.forEach(function(range) {
                        var mark = document.createElement('mark');
                        mark.setAttribute('data-riffle-ann', ann.id);
                        mark.style.cssText = 'background:' + ann.c + '$HIGHLIGHT_INLINE_STYLE_SUFFIX' + emphasisStyle(ann.e);
                        if (!window.__riffleSafeWrap(range, mark)) return;
                        window.__riffleFillInlineHighlightLeading(mark);
                        insertedMarks.push(mark);
                        // The mark just split a text node — invalidate the flat index so the NEXT
                        // annotation's locateRanges() rebuilds against the updated DOM. The other
                        // ranges in THIS annotation already hold their own text-node refs (captured
                        // pre-wrap by idxToRange), and they live in different blocks, so the wrap
                        // here doesn't disturb their boundaries.
                        flatIdx = null;
                        if (!ann.s) {
                            (function(markEl, annId) {
                                markEl.addEventListener('click', function(e) {
                                    e.stopPropagation();
                                    var r = markEl.getBoundingClientRect();
                                    window.RiffleChapter.onAnnotationTap(annId, r.left, r.top, r.right, r.bottom);
                                });
                            })(mark, ann.id);
                        }
                        if (!firstMark) firstMark = mark;
                    });
                    // Highlights mode suppresses the glyph (see the in-place branch above).
                    if (firstMark && ann.n && !ann.s) makeGlyph(ann.id, firstMark);
                });
                if (sel) sel.removeAllRanges();
                // #1537 raster nudge — see the insertedMarks declaration above.
                if (insertedMarks.length > 0 && typeof requestAnimationFrame === 'function') {
                    var clearNudge = function() {
                        for (var j = 0; j < insertedMarks.length; j++) {
                            insertedMarks[j].style.willChange = '';
                        }
                    };
                    requestAnimationFrame(function() {
                        for (var i = 0; i < insertedMarks.length; i++) {
                            insertedMarks[i].style.willChange = 'transform';
                        }
                        void document.documentElement.offsetHeight;
                        requestAnimationFrame(clearNudge);
                        // Guaranteed release even if a throttled offscreen slice never fires the inner rAF, so a mark can't keep a composited layer pinned (continuous tile-exhaustion guard).
                        setTimeout(clearNudge, 200);
                    });
                }
            })($json);
        """.trimIndent()
    }

    /**
     * Highlight the DOM element with [fragmentId] directly, no text search. Preferred for Cadence
     * (whose `cd-N` ids are chapter-unique and known at paint time). Replaces any existing
     * `_riffle_hl` mark. Silently no-ops if the id isn't in the DOM.
     */
    fun highlightIdJs(fragmentId: String, cssColor: String): String {
        if (fragmentId.isBlank()) return CLEAR_HIGHLIGHT_JS
        val safe = fragmentId.replace("\\", "\\\\").replace("'", "\\'")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function() {
                var existing = document.getElementById('_riffle_hl');
                if (existing && existing.parentNode) existing.outerHTML = existing.innerHTML;
                var el = document.getElementById('$safe');
                if (!el) return;
                var range = document.createRange();
                try { range.selectNodeContents(el); } catch (e) { return; }
                var mark = document.createElement('mark');
                mark.id = '_riffle_hl';
                mark.style.cssText = '${highlightInlineStyle(cssColor)}';
                if (!window.__riffleSafeWrap(range, mark)) return;
                window.__riffleFillInlineHighlightLeading(mark);
                var sel = window.getSelection ? window.getSelection() : null;
                if (sel) sel.removeAllRanges();
            })();
        """.trimIndent()
    }

    /**
     * Highlight [text] via `window.find` + DOM `<mark>` injection, replacing any existing mark with
     * id `_riffle_hl`. Uses a sentinel trick to resume find from the previous sentence's end rather
     * than document start.
     */
    fun highlightTextJs(text: String, cssColor: String): String {
        if (text.isBlank()) return CLEAR_HIGHLIGHT_JS
        val safe = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function() {
                var existing = document.getElementById('_riffle_hl');
                var sentinel = null;
                if (existing && existing.parentNode) {
                    sentinel = document.createElement('span');
                    existing.parentNode.insertBefore(sentinel, existing.nextSibling);
                    existing.outerHTML = existing.innerHTML;
                }
                var sel = window.getSelection ? window.getSelection() : null;
                if (sel) sel.removeAllRanges();
                if (sentinel && sentinel.parentNode) {
                    try {
                        var r = document.createRange();
                        r.setStartAfter(sentinel);
                        r.collapse(true);
                        if (sel) sel.addRange(r);
                    } catch(e) {}
                    sentinel.parentNode.removeChild(sentinel);
                }
                // window.find scrolls the hit into view; the continuous chapter WebView keeps a
                // managed internal scroll offset, so put it back once the range is captured.
                var savedScrollY = window.pageYOffset || 0;
                var found = window.find('$safe', false, false, false, false, false, false);
                window.scrollTo(0, savedScrollY);
                if (!found) return;
                sel = window.getSelection();
                if (!sel || sel.rangeCount === 0) return;
                var range = sel.getRangeAt(0);
                var mark = document.createElement('mark');
                mark.id = '_riffle_hl';
                mark.style.cssText = '${highlightInlineStyle(cssColor)}';
                // Skip cross-block matches — extractContents would reparent block elements as
                // inline children of <mark>, breaking the surrounding paragraphs.
                if (!window.__riffleSafeWrap(range, mark)) { sel.removeAllRanges(); return; }
                window.__riffleFillInlineHighlightLeading(mark);
                sel.removeAllRanges();
            })();
        """.trimIndent()
    }

    /**
     * Builds annotation-highlight JS from [ContinuousAnnotationInput] objects — the Swift-friendly
     * alternative to [applyAnnotationHighlightsJs]. Converts each input to an [AnnotationHighlight]
     * (decoding [ContinuousAnnotationInput.emphasisTokens] back to [EmphasisStyle] values) and
     * delegates to the main implementation. Empty list produces [CLEAR_ANNOTATION_HIGHLIGHTS_JS].
     */
    fun applyAnnotationsFromInputs(annotations: List<ContinuousAnnotationInput>): String {
        if (annotations.isEmpty()) return CLEAR_ANNOTATION_HIGHLIGHTS_JS
        val highlights = annotations.map { a ->
            AnnotationHighlight(
                id = a.id,
                text = a.text,
                cssColor = a.cssColor,
                hasNote = a.hasNote,
                before = a.before,
                after = a.after,
                suppressMarkClick = a.suppressMarkClick,
                emphasisStyles = EmphasisStyle.decode(a.emphasisTokens) ?: emptySet(),
            )
        }
        return applyAnnotationHighlightsJs(highlights)
    }
}
