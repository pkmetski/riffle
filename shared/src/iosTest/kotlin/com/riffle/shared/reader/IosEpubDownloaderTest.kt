package com.riffle.shared.reader

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.Catalog
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CatalogFileStream
import com.riffle.core.catalog.CatalogHealth
import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.CatalogRoot
import com.riffle.core.common.FileStore
import com.riffle.core.data.EpubRepositoryImpl
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.ContentCacheKey
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import io.ktor.utils.io.ByteReadChannel
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for IosEpubDownloader.
 *
 * All items — ABS (ebookFileIno may be null or non-null) and non-ABS — go through
 * CatalogRegistry → Catalog.withFileStream. AbsCommonCatalog resolves the file inode lazily
 * via /api/items/{id} when the library-list API has not supplied it (which it never does).
 *
 * [IosItemFiles.writeChannel] calls mkdirsForFile() first, so the $sourceId/ subdirectory is
 * always created before the write — the original "Could not download book" bug.
 */
@OptIn(ExperimentalForeignApi::class)
class IosEpubDownloaderTest {

    private val roots = mutableListOf<String>()

    @AfterTest
    fun cleanUp() {
        roots.forEach { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
    }

    private inner class TempFileStore : FileStore {
        val root = NSTemporaryDirectory() + "epub_dl_test_" + NSUUID().UUIDString()

        init {
            roots += root
        }

        override fun resolve(namespace: String, relativePath: String): String {
            val base = "$root/$namespace"
            NSFileManager.defaultManager.createDirectoryAtPath(base, withIntermediateDirectories = true, attributes = null, error = null)
            return if (relativePath.isEmpty()) base else "$base/$relativePath"
        }

        override fun exists(namespace: String, relativePath: String): Boolean =
            NSFileManager.defaultManager.fileExistsAtPath(resolve(namespace, relativePath))
    }

    private class RecordingAccessStore : ContentCacheAccessStore {
        val accessed = mutableListOf<ContentCacheKey>()
        override suspend fun markAccessed(key: ContentCacheKey) {
            accessed += key
        }
        override suspend fun markAccessedAt(key: ContentCacheKey, timestampMs: Long) {
            accessed += key
        }
        override suspend fun lastAccessedAt(key: ContentCacheKey): Long? = null
        override suspend fun lastAccessedAtBulk(keys: Set<ContentCacheKey>): Map<ContentCacheKey, Long?> = emptyMap()
        override suspend fun forget(key: ContentCacheKey) {}
    }

    private val epubBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)

    /** Non-ABS item: ebookFileIno is null. */
    private val catalogItem = LibraryItem(
        id = "item-1",
        sourceId = "src-1",
        libraryId = "lib-1",
        title = "Test EPUB Book",
        author = "Author",
        coverUrl = null,
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
        ebookFileIno = null,
    )

    /** ABS item: ebookFileIno is null (library-list API never includes it). */
    private val absItem = LibraryItem(
        id = "item-2",
        sourceId = "src-abs",
        libraryId = "lib-abs",
        title = "ABS EPUB Book",
        author = "Author",
        coverUrl = null,
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
        ebookFileIno = null,
    )

    /** Minimal Catalog stub — only withFileStream and connectivityCheck are exercised by this test. */
    private abstract class FakeCatalog : Catalog {
        override val sourceType: SourceType = SourceType.ABS
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(
            rootId: String,
            sort: com.riffle.core.catalog.SortKey,
            page: Int,
            pageSize: Int,
            facet: com.riffle.core.catalog.FacetSelection?,
        ): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = error("not used in tests")
    }

    private fun catalog(bytes: ByteArray): Catalog = object : FakeCatalog() {
        override suspend fun <T> withFileStream(
            itemId: String,
            format: BookFormat,
            handleHint: String?,
            block: suspend (CatalogFileStream) -> T,
        ): T = block(object : CatalogFileStream {
            override val contentLength: Long = bytes.size.toLong()
            override val channel: ByteReadChannel = ByteReadChannel(bytes)
        })
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = true)
    }

    private fun failingCatalog(): Catalog = object : FakeCatalog() {
        override suspend fun <T> withFileStream(itemId: String, format: BookFormat, handleHint: String?, block: suspend (CatalogFileStream) -> T): T =
            throw IllegalStateException("simulated network error")
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = false)
    }

    private fun registry(catalog: Catalog?) = object : CatalogRegistry {
        override suspend fun forActive(): Catalog? = catalog
        override suspend fun forSource(source: Source): Catalog? = catalog
        override suspend fun forSourceId(sourceId: String): Catalog? = catalog
    }

    private object NoopPositionStore : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) {}
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {}
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {}
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
    }

    // The remote fetch step delegates to the shared OpenableEpubRepository (#1491); the repo shares
    // the same CatalogRegistry, FileStore and access store as the downloader so caching and
    // markAccessed assertions observe a single code path.
    private fun downloaderFor(
        catalog: Catalog?,
        store: FileStore,
        accessStore: ContentCacheAccessStore,
    ): IosEpubDownloader {
        val reg = registry(catalog)
        val repo = EpubRepositoryImpl(
            fileStore = store,
            catalogRegistry = reg,
            positionStore = NoopPositionStore,
            contentCacheAccessStore = accessStore,
        )
        return IosEpubDownloader(reg, store, accessStore, repo)
    }

    @Test
    fun catalogItemCreatesTheSourceIdSubdirectoryAndReturnsTheCachePath() = runTest {
        val store = TempFileStore()
        val path = downloaderFor(catalog(epubBytes), store, RecordingAccessStore()).localPath(catalogItem)

        assertNotNull(path, "localPath must return a non-null path when the catalog delivers bytes")
        assertTrue(
            NSFileManager.defaultManager.fileExistsAtPath(path),
            "the file must exist at the returned path",
        )
        assertTrue(
            path.endsWith("src-1/item-1.epub"),
            "path must include the sourceId/ subdirectory: was $path",
        )
    }

    @Test
    fun catalogItemReturnsNullWhenTheCatalogThrows() = runTest {
        val path = downloaderFor(failingCatalog(), TempFileStore(), RecordingAccessStore()).localPath(catalogItem)
        assertNull(path, "a catalog error must yield null so the reader shows the error UI")
    }

    @Test
    fun catalogItemReturnsNullWhenNoCatalogIsRegisteredForTheSource() = runTest {
        val path = downloaderFor(null, TempFileStore(), RecordingAccessStore()).localPath(catalogItem)
        assertNull(path, "no catalog for source must yield null")
    }

    @Test
    fun catalogItemReturnsCacheHitWithoutHittingTheCatalogASecondTime() = runTest {
        val store = TempFileStore()
        var calls = 0
        val countingCatalog = object : FakeCatalog() {
            override suspend fun <T> withFileStream(itemId: String, format: BookFormat, handleHint: String?, block: suspend (CatalogFileStream) -> T): T {
                calls++
                return block(object : CatalogFileStream {
                    override val contentLength: Long = epubBytes.size.toLong()
                    override val channel: ByteReadChannel = ByteReadChannel(epubBytes)
                })
            }
            override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = true)
        }
        val downloader = downloaderFor(countingCatalog, store, RecordingAccessStore())

        val first = downloader.localPath(catalogItem)
        assertNotNull(first, "first call must download and cache")

        val second = downloader.localPath(catalogItem)
        assertNotNull(second, "second call must return the cached path")
        assertTrue(calls == 1, "catalog must only be called once; was called $calls times")
    }

    /**
     * ABS items route through the catalog just like any other source — AbsCommonCatalog resolves
     * the inode on demand. The downloader must not short-circuit to null for these items.
     */
    @Test
    fun absItemDownloadsViaCatalogAndCreatesSourceIdSubdirectory() = runTest {
        val store = TempFileStore()
        val path = downloaderFor(catalog(epubBytes), store, RecordingAccessStore()).localPath(absItem)

        assertNotNull(path, "ABS item must return a non-null path when the catalog delivers bytes")
        assertTrue(
            NSFileManager.defaultManager.fileExistsAtPath(path),
            "the file must exist at the returned path",
        )
        assertTrue(
            path.endsWith("src-abs/item-2.epub"),
            "path must include the sourceId/ subdirectory: was $path",
        )
    }

    @Test
    fun absItemReturnsNullWhenCatalogThrows() = runTest {
        val path = downloaderFor(failingCatalog(), TempFileStore(), RecordingAccessStore()).localPath(absItem)
        assertNull(path, "a catalog error on an ABS item must yield null so the reader shows the error UI")
    }

    @Test
    fun openForMetadataFetchesIntoTemporaryFileWhenNotLocal() = runTest {
        val store = TempFileStore()
        val result = downloaderFor(catalog(epubBytes), store, RecordingAccessStore()).openForMetadata(catalogItem)

        assertTrue(result is EpubOpenResult.Success, "metadata open must succeed when the catalog delivers bytes")
        assertTrue(result.temporary, "a freshly fetched metadata file must be marked temporary for deletion")
        assertTrue(
            NSFileManager.defaultManager.fileExistsAtPath(result.epubFile.toString()),
            "the temporary metadata file must exist at the returned path",
        )
    }

    @Test
    fun openForMetadataReturnsAlreadyLocalFileInPlaceWithoutTemporaryFlag() = runTest {
        val store = TempFileStore()
        val downloader = downloaderFor(catalog(epubBytes), store, RecordingAccessStore())
        downloader.localPath(catalogItem)

        val result = downloader.openForMetadata(catalogItem)

        assertTrue(result is EpubOpenResult.Success, "an already-local file must resolve for metadata")
        assertTrue(!result.temporary, "an already-local file must never be marked temporary (never deleted)")
    }

    @Test
    fun cacheHitCallsMarkAccessed_soCleanerUsesLastReadTimeNotCreationTime() = runTest {
        val store = TempFileStore()
        val accessStore = RecordingAccessStore()
        val downloader = downloaderFor(catalog(epubBytes), store, accessStore)

        downloader.localPath(catalogItem)
        accessStore.accessed.clear()

        downloader.localPath(catalogItem)

        assertEquals(1, accessStore.accessed.size, "markAccessed must be called on a cache hit")
        assertEquals(catalogItem.sourceId, accessStore.accessed.first().sourceId)
        assertEquals(catalogItem.id, accessStore.accessed.first().itemId)
    }

    @Test
    fun freshDownloadCallsMarkAccessed_soCleanerDoesNotEvictJustCachedFile() = runTest {
        val store = TempFileStore()
        val accessStore = RecordingAccessStore()
        val downloader = downloaderFor(catalog(epubBytes), store, accessStore)

        val path = downloader.localPath(catalogItem)

        assertNotNull(path, "localPath must return a path after download")
        assertEquals(1, accessStore.accessed.size, "markAccessed must be called after writing the file")
        assertEquals(catalogItem.sourceId, accessStore.accessed.first().sourceId)
        assertEquals(catalogItem.id, accessStore.accessed.first().itemId)
    }
}
