package com.riffle.core.data

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.Catalog
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CatalogFileStream
import com.riffle.core.catalog.CatalogHealth
import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.CatalogRoot
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.SortKey
import com.riffle.core.common.FileStore
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.comic.ComicPageSource
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the atomic-write contract of [CbzRepositoryImpl]: a partial transfer (a stream that ends
 * short of its declared content length, or no cache/download file at all) must never leave an
 * incomplete archive at the path [isCached]/[isDownloaded] and the promotion guard in [downloadCbz]
 * inspect. Runs on both JVM and iOS (`iosSimulatorArm64Test`) over an okio [FakeFileSystem].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CbzAtomicCacheWriteTest {

    private val fakeFs = FakeFileSystem()
    private val dispatcher = StandardTestDispatcher()
    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = dispatcher
        override val mainImmediate: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
    }

    private inner class FakeFsFileStore : FileStore {
        override fun resolve(namespace: String, relativePath: String): String {
            val base = "/riffle/$namespace"
            fakeFs.createDirectories(base.toPath())
            return if (relativePath.isEmpty()) base else "$base/$relativePath"
        }
        override fun exists(namespace: String, relativePath: String): Boolean =
            fakeFs.exists(resolve(namespace, relativePath).toPath())
    }

    private val noPosition = object : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) {}
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {}
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {}
    }

    private open class FakeCatalog(
        private val payload: ByteArray,
        private val declaredLength: Long,
    ) : Catalog {
        override val sourceType: SourceType = SourceType.KOMGA
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(rootId: String, sort: SortKey, page: Int, pageSize: Int, facet: FacetSelection?): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = error("not used")
        override suspend fun <T> withFileStream(itemId: String, format: BookFormat, handleHint: String?, block: suspend (CatalogFileStream) -> T): T =
            block(object : CatalogFileStream {
                override val contentLength: Long = declaredLength
                override val channel = ByteReadChannel(payload)
            })
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = true)
    }

    private class ExplodingCatalog : Catalog {
        override val sourceType: SourceType = SourceType.KOMGA
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(rootId: String, sort: SortKey, page: Int, pageSize: Int, facet: FacetSelection?): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = error("not used")
        override suspend fun <T> withFileStream(itemId: String, format: BookFormat, handleHint: String?, block: suspend (CatalogFileStream) -> T): T =
            error("must not touch the network when a complete cache exists")
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = true)
    }

    private fun registryFor(catalog: Catalog?) = object : CatalogRegistry {
        override suspend fun forActive(): Catalog? = catalog
        override suspend fun forSource(source: Source): Catalog? = catalog
        override suspend fun forSourceId(sourceId: String): Catalog? = catalog
    }

    private class StubPageSource : ComicPageSource {
        override val pageCount: Int = 1
        override fun imageBytes(pageIndex: Int): ByteArray = byteArrayOf()
        override fun mediaType(pageIndex: Int): String = "image/jpeg"
    }

    // Stands in for a real archive parser: a file is "openable" only when it carries the ZIP magic
    // ("PK"), so a truncated/garbage transfer is rejected exactly as openLocalArchive rejects it.
    private inner class TestCbzRepository(catalog: Catalog?) : CbzRepositoryImpl(
        fileStore = FakeFsFileStore(),
        catalogRegistry = registryFor(catalog),
        positionStore = noPosition,
        fileSystem = fakeFs,
        dispatchers = dispatchers,
    ) {
        override suspend fun openLocalArchive(path: String, lastPosition: String?): CbzOpenResult.Success? {
            val p = path.toPath()
            if (!fakeFs.exists(p)) return null
            val head = fakeFs.read(p) { readByteArray() }
            if (head.size < 2 || head[0] != 0x50.toByte() || head[1] != 0x4B.toByte()) return null
            return CbzOpenResult.Success(StubPageSource(), pageCount = 1, lastPosition = lastPosition)
        }
    }

    private fun zip(extra: Int): ByteArray = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(extra) { it.toByte() }

    private fun item(sourceId: String = "src1") = LibraryItem(
        id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
        coverUrl = null, readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Cbz, sourceId = sourceId,
    )

    private fun cacheBase() = FakeFsFileStore().resolve(NS_CBZ_CACHE, "src1/item1.cbz")
    private fun downloadBase() = FakeFsFileStore().resolve(NS_CBZ_DOWNLOADS, "src1/item1.cbz")

    @Test
    fun downloadCbz_leavesNothing_whenStreamEndsShortOfContentLength() = runTest(dispatcher) {
        val repo = TestCbzRepository(FakeCatalog(payload = ByteArray(50), declaredLength = 100L))

        val result = repo.downloadCbz(item()) { _, _ -> }

        assertTrue(result is CbzDownloadResult.NetworkError, "expected NetworkError but got $result")
        assertFalse(repo.isDownloaded("src1", "item1"), "truncated download must not count as downloaded")
        assertFalse(fakeFs.exists(downloadBase().toPath()), "no archive must remain at the download path")
        assertFalse(fakeFs.exists("${downloadBase()}.part".toPath()), "the .part file must be cleaned up")
    }

    @Test
    fun downloadCbz_storesArchive_whenFullStreamArrives() = runTest(dispatcher) {
        val bytes = zip(extra = 76)
        val repo = TestCbzRepository(FakeCatalog(payload = bytes, declaredLength = bytes.size.toLong()))

        val result = repo.downloadCbz(item()) { _, _ -> }

        assertEquals(CbzDownloadResult.Success, result)
        assertTrue(repo.isDownloaded("src1", "item1"), "a complete download must count as downloaded")
        val stored = fakeFs.read(downloadBase().toPath()) { readByteArray() }
        assertTrue(stored.contentEquals(bytes), "stored bytes must match the full stream")
        assertFalse(fakeFs.exists("${downloadBase()}.part".toPath()), "no .part file must linger after success")
    }

    @Test
    fun downloadCbz_rejectsUnreadableArchive_whenContentLengthUnknown() = runTest(dispatcher) {
        val garbage = ByteArray(40) { it.toByte() }
        val repo = TestCbzRepository(FakeCatalog(payload = garbage, declaredLength = -1L))

        val result = repo.downloadCbz(item()) { _, _ -> }

        assertTrue(result is CbzDownloadResult.NetworkError, "an unreadable archive must not count as a download")
        assertFalse(repo.isDownloaded("src1", "item1"), "nothing must remain downloaded")
        assertFalse(fakeFs.exists(downloadBase().toPath()), "the invalid archive must be deleted")
        assertFalse(fakeFs.exists("${downloadBase()}.part".toPath()), "the .part file must be cleaned up")
    }

    @Test
    fun awaitCachedSource_leavesNoCacheFile_whenStreamEndsShort() = runTest(dispatcher) {
        val repo = TestCbzRepository(FakeCatalog(payload = ByteArray(10), declaredLength = 4096L))

        repo.awaitCachedSource(item())

        assertFalse(repo.isCached("src1", "item1"), "a truncated fetch must not report the item as cached")
        assertFalse(fakeFs.exists(cacheBase().toPath()), "no partial archive may remain at the cache path")
        assertFalse(fakeFs.exists("${cacheBase()}.part".toPath()), "the .part file must be cleaned up")
    }

    @Test
    fun downloadCbz_promotesCompleteCache_withoutTouchingTheNetwork() = runTest(dispatcher) {
        val cachePath = cacheBase().toPath()
        cachePath.parent?.let { fakeFs.createDirectories(it) }
        fakeFs.write(cachePath) { write(ByteArray(64) { it.toByte() }) }
        val repo = TestCbzRepository(ExplodingCatalog())

        val result = repo.downloadCbz(item()) { _, _ -> }

        assertEquals(CbzDownloadResult.Success, result)
        assertTrue(repo.isDownloaded("src1", "item1"), "promoted cache must count as downloaded")
        assertFalse(repo.isCached("src1", "item1"), "promotion moves the file out of the cache")
    }
}
