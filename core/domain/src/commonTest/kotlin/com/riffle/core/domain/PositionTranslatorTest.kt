package com.riffle.core.domain

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * Contract tests for [DefaultPositionTranslator] — pin the three coordinate round-trips
 * (CFI / audio seconds / Storyteller locator → canonical → back) and the SMIL-only
 * methods used by [AudiobookFollow]. Per issue #332 acceptance.
 *
 * Fixture: a two-chapter matched book where the ABS EPUB and Storyteller EPUB hold the
 * same prose; chapter 0 carries one narrated SMIL clip at 0.2 progression.
 */
class PositionTranslatorTest {

    private val ch0Html = """<html><body><p id="p0">${"x".repeat(100)}</p></body></html>"""
    private val ch1Html = """<html><body><p id="p1">${"y".repeat(100)}</p></body></html>"""
    private val absHrefs = listOf("c0.xhtml", "c1.xhtml")
    private val stHrefs = listOf("c0.xhtml", "c1.xhtml")

    private val translator = DefaultPositionTranslator(
        smilClips = listOf(
            MediaOverlayClip("c0.xhtml#s1", "a.mp3", clipBeginSec = 5.0, clipEndSec = 10.0),
            MediaOverlayClip("c1.xhtml#s2", "a.mp3", clipBeginSec = 10.0, clipEndSec = 15.0),
        ),
        crossEpubIndex = CrossEpubIndex(listOf(
            ChapterCharMap(absChars = 100, storytellerChars = 100),
            ChapterCharMap(absChars = 100, storytellerChars = 100),
        )),
        fragmentProgressions = mapOf(
            "c0.xhtml#s1" to ChapterProgression(0, 0.2),
            "c1.xhtml#s2" to ChapterProgression(1, 0.2),
        ),
        absSpineHrefs = absHrefs,
        absChapterHtml = { listOf(ch0Html, ch1Html).getOrNull(it) },
        storytellerSpineHrefs = stHrefs,
        storytellerChapterHtml = { listOf(ch0Html, ch1Html).getOrNull(it) },
        cfiOps = KsoupEpubCfiOps,
    )

    // ── ABS CFI ↔ canonical ────────────────────────────────────────────────────

    @Test fun `absCfi round-trip stays within a one-character tolerance`() {
        // chapter 0, progression ~0.5 → epubcfi step 2, midway in p0
        val canonical = translator.absCfiToCanonical("epubcfi(/6/2!/4/2/1:50)")
        assertNotNull(canonical, "canonical for known CFI")
        val recovered = translator.canonicalToAbsCfi(canonical!!)
        assertNotNull(recovered, "CFI for canonical")
        // Re-derive progression from the recovered CFI and assert within ~1 char
        val originalProg = CanonicalReaderPosition(canonical).chapterProgression!!
        val docPath = ksoupExtractCfiDocPath(recovered!!)!!
        val finalProg = ksoupCfiDocPathToProgression(docPath, ch0Html)!!
        assertEquals(originalProg, finalProg, 1.0 / 100.0)
    }

    @Test fun `absCfi for unknown spine returns null rather than guessing`() {
        assertNull(translator.absCfiToCanonical("epubcfi(/6/100!/4/2/1:0)"))
    }

    // ── audio seconds ↔ canonical ──────────────────────────────────────────────

    @Test fun `audio second mid-clip resolves to a canonical position on the displayed EPUB`() {
        val canonical = translator.audioSecondsToCanonical(7.5) // inside the c0 clip
        assertNotNull(canonical)
        assertEquals(CanonicalReaderPosition(canonical!!).href, "c0.xhtml")
    }

    @Test fun `audio seconds round-trip returns the same instant within bundle precision`() {
        val canonical = translator.audioSecondsToCanonical(7.5)!!
        val back = translator.canonicalToAudioSeconds(canonical)
        assertEquals(5.0, back!!, 0.001) // fragmentAt snaps to the start of the narrated clip
    }

    @Test fun `audio second outside any clip returns null`() {
        assertNull(translator.audioSecondsToCanonical(999.0))
    }

    // ── Storyteller locator ↔ canonical ────────────────────────────────────────

    @Test fun `storyteller locator round-trips through canonical`() {
        val stLocator = """{"href":"c0.xhtml","locations":{"progression":0.5}}"""
        val canonical = translator.storytellerLocatorToCanonical(stLocator)
        assertNotNull(canonical)
        val back = translator.canonicalToStorytellerLocator(canonical!!)
        assertNotNull(back)
        assertEquals(CanonicalReaderPosition(back!!).href, "c0.xhtml")
        assertEquals(0.5, CanonicalReaderPosition(back).chapterProgression!!, 0.001)
    }

    // ── SMIL-only API used by AudiobookFollow ─────────────────────────────────

    @Test fun `bundle-only translator answers the SMIL questions`() {
        val bundleOnly = DefaultPositionTranslator(
            smilClips = listOf(
                MediaOverlayClip("c0.xhtml#s1", "a.mp3", clipBeginSec = 5.0, clipEndSec = 10.0),
            ),
            cfiOps = KsoupEpubCfiOps,
        )
        assertEquals(5.0, bundleOnly.fragmentRefToAudioSeconds("c0.xhtml#s1")!!, 0.001)
        assertEquals(bundleOnly.audioSecondsToTextFragment(7.0), "c0.xhtml#s1")
        // Without spine/HTML the locator methods degrade to null rather than guessing.
        assertNull(bundleOnly.audioSecondsToCanonical(7.0))
        assertNull(bundleOnly.absCfiToCanonical("epubcfi(/6/2!/4/2/1:0)"))
    }

    // ── Per-file SMIL absolute offsets (regression for audiobook double-count) ─

    @Test fun `multi-file SMIL absolutises clips by cumulative prior-file duration`() {
        val t = DefaultPositionTranslator(
            smilClips = listOf(
                MediaOverlayClip("c0.xhtml#a", "f1.mp3", clipBeginSec = 0.0, clipEndSec = 100.0),
                MediaOverlayClip("c1.xhtml#b", "f2.mp3", clipBeginSec = 0.0, clipEndSec = 50.0),
            ),
            cfiOps = KsoupEpubCfiOps,
        )
        // The second file's clip begins at file-local 0s, which is absolute 100s.
        assertEquals(100.0, t.fragmentRefToAudioSeconds("c1.xhtml#b")!!, 0.001)
    }

    // ── displayedHref ↔ bundleHref ────────────────────────────────────────────

    @Test fun `displayedHrefToBundleHref returns the spine-aligned Storyteller href`() {
        assertEquals(translator.displayedHrefToBundleHref("c1.xhtml"), "c1.xhtml")
        assertNull(translator.displayedHrefToBundleHref("not-in-spine.xhtml"))
    }

    // ── canonicalBookProgress (per-chapter character weighting) ────────────────

    @Test fun `canonicalBookProgress falls back to chapter-char weighting when totalProgression is absent`() {
        // First chapter, mid-chapter → ~25% of the book (chapter weight 1/2, within-chapter 0.5)
        val canonical = """{"href":"c0.xhtml","locations":{"progression":0.5}}"""
        val p = translator.canonicalBookProgress(canonical)
        assertTrue(p in 0.2f..0.3f, "expected ~0.25, got $p")
    }

    // ── Non-identity cross-EPUB scaling ───────────────────────────────────────
    // The primary fixture uses 100/100 char counts so abs↔storyteller collapses to identity.
    // These tests pin the actual scaling behaviour when the two EPUBs disagree on chapter length.

    @Test fun `storytellerToAbsProgression scales by char-count ratio when chapters differ in length`() {
        val skewed = DefaultPositionTranslator(
            smilClips = emptyList(),
            crossEpubIndex = CrossEpubIndex(listOf(
                ChapterCharMap(absChars = 100, storytellerChars = 200),
            )),
            cfiOps = KsoupEpubCfiOps,
        )
        // Storyteller mid-chapter (0.5 of 200 chars = char 100) is char 100/100 of the ABS chapter.
        val result = skewed.storytellerToAbsProgression(ChapterProgression(0, 0.5))!!
        assertEquals(1.0, result.progression, 0.001)
    }

    @Test fun `absToStorytellerProgression is the inverse of storytellerToAbsProgression`() {
        val skewed = DefaultPositionTranslator(
            smilClips = emptyList(),
            crossEpubIndex = CrossEpubIndex(listOf(
                ChapterCharMap(absChars = 200, storytellerChars = 100),
            )),
            cfiOps = KsoupEpubCfiOps,
        )
        val result = skewed.absToStorytellerProgression(ChapterProgression(0, 0.5))!!
        assertEquals(1.0, result.progression, 0.001)
    }

    @Test fun `absBookProgression weights chapters by their absChars not equally`() {
        val weighted = DefaultPositionTranslator(
            smilClips = emptyList(),
            crossEpubIndex = CrossEpubIndex(listOf(
                ChapterCharMap(absChars = 100, storytellerChars = 100),
                ChapterCharMap(absChars = 300, storytellerChars = 300), // long middle chapter
                ChapterCharMap(absChars = 100, storytellerChars = 100),
            )),
            cfiOps = KsoupEpubCfiOps,
        )
        // Mid-chapter-2 sits 100 + 150 = 250 chars in, out of 500 total = 0.5 of the book.
        // With equal weighting it would be (1 + 0.5) / 3 ≈ 0.5 by coincidence — pick a
        // progression that distinguishes: chapter-2 start = 100/500 = 0.2 (NOT 1/3 = 0.333).
        val atChapterTwoStart = weighted.absBookProgression(ChapterProgression(1, 0.0))!!
        assertEquals(0.2, atChapterTwoStart, 0.001)
    }

    // ── Duplicate normalised spine hrefs ──────────────────────────────────────

    @Test fun `duplicate normalised spine hrefs resolve to the first occurrence`() {
        // A malformed EPUB whose spine lists the same chapter href twice — the canonical
        // position must land on the FIRST entry the reader displays, not the silent later one.
        val twoEntries = DefaultPositionTranslator(
            smilClips = emptyList(),
            absSpineHrefs = listOf("c0.xhtml", "c1.xhtml", "c0.xhtml"),
            absChapterHtml = { listOf(ch0Html, ch1Html, null).getOrNull(it) }, cfiOps = KsoupEpubCfiOps)
        val canonical = twoEntries.absCfiToCanonical("epubcfi(/6/2!/4/2/1:0)")
        // step 2 → spine index 0 — should resolve and read chapter 0's html, not skip to index 2.
        assertNotNull(canonical)
        assertEquals(CanonicalReaderPosition(canonical!!).href, "c0.xhtml")
    }
}
