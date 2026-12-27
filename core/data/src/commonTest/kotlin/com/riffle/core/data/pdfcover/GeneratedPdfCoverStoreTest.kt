package com.riffle.core.data.pdfcover

import com.riffle.core.common.FileStore
import com.riffle.core.data.NS_PDF_COVERS
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.RecordingLogger
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeneratedPdfCoverStoreTest {

    private val testRoots = mutableListOf<okio.Path>()

    @AfterTest
    fun cleanUp() {
        testRoots.forEach { root -> runCatching { FileSystem.SYSTEM.deleteRecursively(root) } }
    }

    private fun tempRoot(): String {
        val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "gen_cover_${Random.nextLong()}"
        FileSystem.SYSTEM.createDirectories(root)
        testRoots += root
        return root.toString()
    }

    private class FakeFileStore(private val root: String) : FileStore {
        override fun resolve(namespace: String, relativePath: String): String =
            if (relativePath.isEmpty()) "$root/$namespace" else "$root/$namespace/$relativePath"

        override fun exists(namespace: String, relativePath: String): Boolean =
            FileSystem.SYSTEM.exists(resolve(namespace, relativePath).toPath())
    }

    private class FakeRenderer(private val succeed: Boolean = true) : PdfFirstPageCoverRenderer {
        var calls = 0
        override suspend fun renderFirstPageCover(pdfPath: String, outputPath: String): Boolean {
            calls++
            if (succeed) {
                val p = outputPath.toPath()
                FileSystem.SYSTEM.createDirectories(p.parent!!)
                FileSystem.SYSTEM.write(p) { writeUtf8("jpeg-bytes") }
            }
            return succeed
        }
    }

    private class FakeProvider(private val path: String?) : LocalPdfBytesProvider {
        override suspend fun localPdfPath(item: LibraryItem): String? = path
    }

    private class TestDispatchers(d: CoroutineDispatcher) : DispatcherProvider {
        override val main = d
        override val mainImmediate = d
        override val io = d
        override val default = d
    }

    private fun pdfItem(sourceId: String = "src", id: String = "id") = LibraryItem(
        id = id,
        sourceId = sourceId,
        libraryId = "lib",
        title = "t",
        author = "a",
        coverUrl = null,
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Pdf,
    )

    @Test
    fun generatesWritesCoverAndMarksPresent() = runTest {
        val root = tempRoot()
        val store = DefaultGeneratedPdfCoverStore(
            fileStore = FakeFileStore(root),
            renderer = FakeRenderer(),
            localPdfBytes = FakeProvider("/x/a.pdf"),
            dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler)),
            logger = RecordingLogger(),
            scope = backgroundScope,
        )
        val item = pdfItem()
        assertTrue(store.generate(item))
        assertEquals("file://$root/$NS_PDF_COVERS/src/id.jpg", store.coverUrlIfPresent(item.sourceId, item.id))
    }

    @Test
    fun secondGenerateDoesNotReRender() = runTest {
        val renderer = FakeRenderer()
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), renderer, FakeProvider("/x/a.pdf"),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), RecordingLogger(), backgroundScope,
        )
        val item = pdfItem()
        store.generate(item)
        store.generate(item)
        assertEquals(1, renderer.calls)
    }

    @Test
    fun noLocalBytesYieldsNoCover() = runTest {
        val renderer = FakeRenderer()
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), renderer, FakeProvider(null),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), RecordingLogger(), backgroundScope,
        )
        val item = pdfItem()
        assertFalse(store.generate(item))
        assertNull(store.coverUrlIfPresent(item.sourceId, item.id))
        assertEquals(0, renderer.calls)
    }

    @Test
    fun nonPdfItemIsNoOp() = runTest {
        val renderer = FakeRenderer()
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), renderer, FakeProvider("/x/a.pdf"),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), RecordingLogger(), backgroundScope,
        )
        val item = pdfItem().copy(ebookFormat = EbookFormat.Epub)
        assertFalse(store.generate(item))
        assertEquals(0, renderer.calls)
    }

    @Test
    fun rendererFailureLeavesNoCoverAndLogs() = runTest {
        val logger = RecordingLogger()
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), FakeRenderer(succeed = false), FakeProvider("/x/a.pdf"),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), logger, backgroundScope,
        )
        val item = pdfItem()
        assertFalse(store.generate(item))
        assertNull(store.coverUrlIfPresent(item.sourceId, item.id))
        assertTrue(logger.records(LogChannel.Covers).isNotEmpty())
    }

    @Test
    fun concurrentRequestsRenderOnce() = runTest {
        val renderer = FakeRenderer()
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), renderer, FakeProvider("/x/a.pdf"),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), RecordingLogger(), backgroundScope,
        )
        val item = pdfItem()
        val jobs = (1..5).map { launch { store.generate(item) } }
        jobs.forEach { it.join() }
        assertEquals(1, renderer.calls)
    }

    @Test
    fun emitsOnChangesAfterGeneration() = runTest {
        val store = DefaultGeneratedPdfCoverStore(
            FakeFileStore(tempRoot()), FakeRenderer(), FakeProvider("/x/a.pdf"),
            TestDispatchers(UnconfinedTestDispatcher(testScheduler)), RecordingLogger(), backgroundScope,
        )
        val seen = mutableListOf<Unit>()
        backgroundScope.launch { store.changes.collect { seen.add(Unit) } }
        runCurrent()
        store.generate(pdfItem())
        runCurrent()
        assertEquals(1, seen.size)
    }
}
