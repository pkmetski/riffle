package com.riffle.shared.reader

/**
 * Swift-implemented seam over `IosContinuousScrollView` for [IosContinuousNavigator] (#1507).
 * Signatures stay primitive so only value types cross the K/N boundary: loaded indices as a
 * comma-separated string, "absent" as `-1`.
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

    fun scrollToY(yPx: Int, smooth: Boolean)

    fun releasePaintGate()

    /** Slot top offset in device px, or `-1` when the chapter is not materialised. */
    fun slotTopPx(chapterIndex: Int): Int

    /** Slot height in device px, or `-1` when the chapter is not materialised. */
    fun slotHeightPx(chapterIndex: Int): Int
}
