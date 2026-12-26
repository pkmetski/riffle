package com.riffle.shared.reader

/**
 * Swift-implemented seam over `IosContinuousScrollView`'s per-chapter view operations, consumed by
 * [IosContinuousNavigator] (#1507). Mirrors the [IosEpubNavigatorBridge] pattern: the Swift side
 * (`IosContinuousNavigatorBridgeImpl`) delegates to the scroll view's existing `loadedWebViews`,
 * offset/height maps and scroll ops.
 *
 * Signatures stay primitive (`Int`, `String`) so nothing but value types crosses the Kotlin/Native
 * boundary: loaded indices come back as a comma-separated string, and "absent" is encoded as `-1`
 * rather than null, matching the slim-wire convention the EPUB bridge uses.
 */
interface IosContinuousNavigatorBridge {

    /** Comma-separated spine indices with a materialised WebView slot (empty string when none). */
    fun loadedSlotIndicesCsv(): String

    fun viewportHeightPx(): Int

    fun currentScrollY(): Int

    fun appendSlot(chapterIndex: Int)

    fun evictSlot(chapterIndex: Int)

    /** Evaluate [script] in chapter [chapterIndex]'s live WebView; no-op when the slot is absent. */
    fun evaluateChapterJs(chapterIndex: Int, script: String)

    /** Measured content height in device px, or `-1` before the chapter has measured. */
    fun measuredHeightPx(chapterIndex: Int): Int

    fun scrollToY(y: Int, smooth: Boolean)

    fun releasePaintGate()

    /** Slot top offset in device px, or `-1` when the chapter is not materialised. */
    fun slotTopPx(chapterIndex: Int): Int

    /** Slot height in device px, or `-1` when the chapter is not materialised. */
    fun slotHeightPx(chapterIndex: Int): Int
}
