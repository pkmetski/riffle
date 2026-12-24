package com.riffle.feature.reader

import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.domain.normalizeEpubHref
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile

/**
 * Owns bookmark observation and page-bookmarked detection, shared by both platform hosts.
 *
 * The current reading position crosses in as [LocatorJson] (the platform-neutral Readium locator
 * string); only its `href` and `locations.progression` are read, so no Readium `Locator` type
 * appears in this class's API. MUST NOT import android.webkit.* or any Readium/host type.
 */
class BookmarksController(
    private val scope: CoroutineScope,
    private val annotationStore: AnnotationStore,
    private val onScheduleSync: () -> Unit,
) {

    fun interface Factory {
        fun create(scope: CoroutineScope, onScheduleSync: () -> Unit): BookmarksController
    }

    /** A persisted bookmark decoded to its chapter position for page-level indicator matching. */
    data class BookmarkPosition(
        val id: String,
        val chapterHref: String,
        val progression: Double,
    )

    private data class CurrentAnchor(val href: String?, val progression: Double?)

    private val _bookmarkPositions = MutableStateFlow<List<BookmarkPosition>>(emptyList())
    val bookmarkPositions: StateFlow<List<BookmarkPosition>> = _bookmarkPositions

    private val _currentAnchor = MutableStateFlow<CurrentAnchor?>(null)

    private val _spinePositionCounts =
        MutableStateFlow<Pair<List<String>, List<Int>>>(emptyList<String>() to emptyList())

    // Live per-chapter `viewportSize / chapterSize` — the geometric bound for a viewport-midpoint
    // locator (see [bookmarkEpsFor]). MUST only emit on measurement/size events, never on scroll.
    private val _viewportFractionByHref = MutableStateFlow<Map<String, Double>>(emptyMap())

    // Read non-reactively inside the combine so it stays 2-arg (matches the Eagerly-shared chain
    // that otherwise flaked the orientation-flip harness); republished via [onOrientationChanged].
    @Volatile
    private var currentOrientation: ReaderOrientation = ReaderOrientation.Horizontal

    /**
     * True when one of this item's bookmarks falls inside the reader's currently visible viewport.
     * The `<= eps` boundary is inclusive so an anchor sitting exactly at the viewport top edge
     * still counts as visible.
     */
    val isCurrentPageBookmarked: StateFlow<Boolean> = combine(
        _bookmarkPositions,
        _currentAnchor,
        _spinePositionCounts,
        _viewportFractionByHref,
    ) { bookmarksForChapter, anchor, spineCounts, fractions ->
        val href = anchor?.href ?: return@combine false
        val prog = anchor.progression
        val hrefNorm = normalizeEpubHref(href)
        val eps = bookmarkEpsFor(currentOrientation, spineCounts, fractions, hrefNorm)
        bookmarksForChapter.any { bm ->
            bm.chapterHref == hrefNorm &&
                (prog == null || kotlin.math.abs(bm.progression - prog) <= eps)
        }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * The progression window the indicator uses, exposed so the toggle call site matches the same
     * band — a mismatch would toggle a nearby bookmark instead of creating one on the current page.
     */
    fun bookmarkEpsFor(chapterHref: String): Double =
        bookmarkEpsFor(
            currentOrientation,
            _spinePositionCounts.value,
            _viewportFractionByHref.value,
            normalizeEpubHref(chapterHref),
        )

    /**
     * The bookmark already stored on the page at [chapterHref]/[progression], or null. Both hosts'
     * toggle paths read this so "is this page bookmarked?" uses the same eps the indicator does.
     */
    fun existingBookmarkOnPage(chapterHref: String, progression: Double): BookmarkPosition? {
        val hrefNorm = normalizeEpubHref(chapterHref)
        val eps = bookmarkEpsFor(hrefNorm)
        return _bookmarkPositions.value.firstOrNull { bm ->
            bm.chapterHref == hrefNorm && kotlin.math.abs(bm.progression - progression) <= eps
        }
    }

    private var observeJob: Job? = null
    private var locatorJob: Job? = null
    private var positionsJob: Job? = null
    private var viewportFractionJob: Job? = null

    /** Bind to a specific book. Cancels any previous observation and starts fresh. */
    fun bind(
        sourceId: String,
        itemId: String,
        currentLocator: StateFlow<LocatorJson?>,
        spinePositionCounts: StateFlow<Pair<List<String>, List<Int>>>,
        viewportFractionByHref: StateFlow<Map<String, Double>>,
    ) {
        observeJob?.cancel()
        locatorJob?.cancel()
        positionsJob?.cancel()
        viewportFractionJob?.cancel()
        _bookmarkPositions.value = emptyList()
        _currentAnchor.value = null
        _spinePositionCounts.value = emptyList<String>() to emptyList()
        _viewportFractionByHref.value = emptyMap()

        observeJob = scope.launch {
            annotationStore.observeBookmarks(sourceId, itemId).collect { annotations ->
                _bookmarkPositions.value = annotations.map { a ->
                    BookmarkPosition(
                        id = a.id,
                        chapterHref = normalizeEpubHref(a.chapterHref),
                        progression = a.progression,
                    )
                }
            }
        }
        locatorJob = scope.launch {
            currentLocator.collect { locatorJson ->
                _currentAnchor.value = locatorJson?.let(::parseAnchor)
            }
        }
        positionsJob = scope.launch {
            spinePositionCounts.collect { counts ->
                _spinePositionCounts.value = counts
            }
        }
        viewportFractionJob = scope.launch {
            viewportFractionByHref.collect { fractions ->
                _viewportFractionByHref.value = fractions
            }
        }
    }

    /** Set the active reader orientation and re-publish the anchor so the indicator re-evaluates. */
    fun onOrientationChanged(orientation: ReaderOrientation) {
        if (currentOrientation == orientation) return
        currentOrientation = orientation
        val anchor = _currentAnchor.value ?: return
        _currentAnchor.value = null
        _currentAnchor.value = anchor
    }

    /** Rename a bookmark; schedules annotation sync. */
    fun renameBookmark(id: String, title: String) {
        scope.launch {
            annotationStore.renameBookmark(id, title)
            onScheduleSync()
        }
    }

    private fun parseAnchor(locatorJson: LocatorJson): CurrentAnchor? = runCatching {
        val obj = Json.parseToJsonElement(locatorJson).jsonObject
        val href = obj["href"]?.jsonPrimitive?.content
        val progression = obj["locations"]?.jsonObject?.get("progression")?.jsonPrimitive?.doubleOrNull
        CurrentAnchor(href, progression)
    }.getOrNull()
}
