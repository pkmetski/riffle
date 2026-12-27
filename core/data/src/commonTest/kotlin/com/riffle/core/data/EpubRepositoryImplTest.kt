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
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.ContentCacheKey
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import io.ktor.utils.io.ByteReadChannel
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

class EpubRepositoryImplTest {

    private val testRoots = mutableListOf<okio.Path>()

    @AfterTest
    fun cleanUp() {
        testRoots.forEach { root ->
            runCatching { FileSystem.SYSTEM.deleteRecursively(root) }
        }
    }

    private fun tempRoot(): String {
        val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "epub_repo_test_${Random.nextLong()}"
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

    private object NoOpPositionStore : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) {}
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {}
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {}
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
    }

    private abstract class FakeCatalog : Catalog {
        override val sourceType: SourceType = SourceType.ABS
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(
            rootId: String,
            sort: SortKey,
            page: Int,
            pageSize: Int,
            facet: FacetSelection?,
        ): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = error("not used")
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = false)
    }

    private inner class SpyCatalog(private val bytes: ByteArray) : FakeCatalog() {
        var callCount = 0
        override suspend fun <T> withFileStream(
            itemId: String,
            format: BookFormat,
            handleHint: String?,
            block: suspend (CatalogFileStream) -> T,
        ): T {
            callCount++
            return block(object : CatalogFileStream {
                override val contentLength: Long = bytes.size.toLong()
                override val channel: ByteReadChannel = ByteReadChannel(bytes)
            })
        }
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = true)
    }

    private fun registry(catalog: Catalog?): CatalogRegistry = object : CatalogRegistry {
        override suspend fun forActive(): Catalog? = catalog
        override suspend fun forSource(source: Source): Catalog? = catalog
        override suspend fun forSourceId(sourceId: String): Catalog? = catalog
    }

    private val epubBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)

    private val item = LibraryItem(
        id = "item-1",
        sourceId = "source-1",
        libraryId = "lib-1",
        title = "Test Book",
        author = "Author",
        coverUrl = null,
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
        ebookFileIno = null,
    )

    private fun repo(catalog: Catalog?, root: String): EpubRepositoryImpl =
        EpubRepositoryImpl(
            fileStore = FakeFileStore(root),
            catalogRegistry = registry(catalog),
            positionStore = NoOpPositionStore,
        )

    @Test
    fun downloadEpubFetchesFromNetworkWhenNeitherDownloadedNorCached() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()

        val result = repo(catalog, root).downloadEpub(item) { _, _ -> }

        assertTrue(result is EpubDownloadResult.Success, "expected Success, got $result")
        assertEquals(1, catalog.callCount, "a network download must be issued on a cache miss")
    }

    @Test
    fun downloadEpubReturnsAlreadyDownloadedWhenFileIsInDownloadsStore() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = repo(catalog, root)

        r.downloadEpub(item) { _, _ -> }
        val result = r.downloadEpub(item) { _, _ -> }

        assertTrue(result is EpubDownloadResult.AlreadyDownloaded, "expected AlreadyDownloaded, got $result")
        assertEquals(1, catalog.callCount, "second downloadEpub must not issue another network request")
    }

    @Test
    fun downloadEpubPromotesCachedFileToDownloadsWithoutNetworkRequest() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = repo(catalog, root)
        val cachePath = "$root/$NS_EPUB_CACHE/source-1/item-1.epub".toPath()
        FileSystem.SYSTEM.createDirectories(cachePath.parent!!)
        FileSystem.SYSTEM.write(cachePath) { write(epubBytes) }

        val result = r.downloadEpub(item) { _, _ -> }

        assertTrue(result is EpubDownloadResult.Success, "expected Success, got $result")
        assertEquals(0, catalog.callCount, "cache promotion must not issue any network request")
        assertTrue(r.isDownloaded(item.sourceId, item.id), "file must be in downloads after promotion")
        assertFalse(FileSystem.SYSTEM.exists(cachePath), "cached file must be moved from cache")
    }

    @Test
    fun isDownloadedReturnsFalseWhenFileAbsent() {
        assertFalse(repo(null, tempRoot()).isDownloaded(item.sourceId, item.id))
    }

    @Test
    fun isCachedReturnsFalseWhenFileAbsent() {
        assertFalse(repo(null, tempRoot()).isCached(item.sourceId, item.id))
    }

    @Test
    fun removeDownloadDeletesDownloadFile() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = repo(catalog, root)
        r.downloadEpub(item) { _, _ -> }
        assertTrue(r.isDownloaded(item.sourceId, item.id))

        r.removeDownload(item.sourceId, item.id)

        assertFalse(r.isDownloaded(item.sourceId, item.id), "download file must be deleted")
    }

    @Test
    fun downloadEpubReturnsNetworkErrorWhenNoCatalogIsRegistered() = runTest {
        val result = repo(null, tempRoot()).downloadEpub(item) { _, _ -> }

        assertTrue(result is EpubDownloadResult.NetworkError, "expected NetworkError when no catalog, got $result")
    }

    // ─── Lifted open path (#1491) — exercised on both jvmTest and iosSimulatorArm64Test ───

    private class FixedPositionStore(private val value: String?) : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) {}
        override suspend fun load(sourceId: String, itemId: String): String? = value
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {}
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {}
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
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

    private fun openableRepo(
        catalog: Catalog?,
        root: String,
        positionStore: ReadingPositionStore = NoOpPositionStore,
        accessStore: ContentCacheAccessStore = RecordingAccessStore(),
    ): EpubRepositoryImpl =
        EpubRepositoryImpl(
            fileStore = FakeFileStore(root),
            catalogRegistry = registry(catalog),
            positionStore = positionStore,
            contentCacheAccessStore = accessStore,
        )

    @Test
    fun openEpubOnCacheMissFetchesCachesAndReturnsSuccess() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = openableRepo(catalog, root)

        val result = r.openEpub(item)

        assertTrue(result is EpubOpenResult.Success, "expected Success, got $result")
        assertEquals(1, catalog.callCount, "a cache miss must issue exactly one fetch")
        assertTrue(r.isCached(item.sourceId, item.id), "the fetched file must be written to cache")
        assertTrue(
            FileSystem.SYSTEM.exists((result as EpubOpenResult.Success).epubFile),
            "the returned path must exist on disk",
        )
    }

    @Test
    fun openEpubOnCacheHitMakesNoFetch() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val cachePath = "$root/$NS_EPUB_CACHE/source-1/item-1.epub".toPath()
        FileSystem.SYSTEM.createDirectories(cachePath.parent!!)
        FileSystem.SYSTEM.write(cachePath) { write(epubBytes) }

        val result = openableRepo(catalog, root).openEpub(item)

        assertTrue(result is EpubOpenResult.Success, "expected Success, got $result")
        assertEquals(0, catalog.callCount, "a cache hit must not fetch")
    }

    @Test
    fun openEpubOnDownloadHitMakesNoFetch() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val downloadPath = "$root/$NS_EPUB_DOWNLOADS/source-1/item-1.epub".toPath()
        FileSystem.SYSTEM.createDirectories(downloadPath.parent!!)
        FileSystem.SYSTEM.write(downloadPath) { write(epubBytes) }

        val result = openableRepo(catalog, root).openEpub(item)

        assertTrue(result is EpubOpenResult.Success, "expected Success, got $result")
        assertEquals(0, catalog.callCount, "a download hit must not fetch")
    }

    @Test
    fun openEpubReturnsLastSavedPosition() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = openableRepo(catalog, root, positionStore = FixedPositionStore("epubcfi(/6/4!/4/1:0)"))

        val result = r.openEpub(item) as EpubOpenResult.Success

        assertEquals("epubcfi(/6/4!/4/1:0)", result.lastPosition)
    }

    @Test
    fun openEpubFreshFetchMarksCacheAccessed() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val accessStore = RecordingAccessStore()
        openableRepo(catalog, root, accessStore = accessStore).openEpub(item)

        assertEquals(1, accessStore.accessed.size, "a fresh fetch must mark the cache entry accessed")
        assertEquals(item.sourceId, accessStore.accessed.first().sourceId)
        assertEquals(item.id, accessStore.accessed.first().itemId)
    }

    @Test
    fun openEpubReturnsNetworkErrorWhenNoCatalog() = runTest {
        val result = openableRepo(null, tempRoot()).openEpub(item)

        assertTrue(result is EpubOpenResult.NetworkError, "expected NetworkError when no catalog, got $result")
    }

    @Test
    fun openEpubForMetadataOnCacheMissWritesTemporaryFileWithoutCaching() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val r = openableRepo(catalog, root)

        val result = r.openEpubForMetadata(item) as EpubOpenResult.Success

        assertTrue(result.temporary, "a metadata open on a miss must be temporary")
        assertTrue(FileSystem.SYSTEM.exists(result.epubFile), "the temp file must exist")
        assertFalse(r.isCached(item.sourceId, item.id), "metadata open must not populate the cache store")
        assertFalse(r.isDownloaded(item.sourceId, item.id), "metadata open must not populate the downloads store")
    }

    @Test
    fun openEpubForMetadataOnCacheHitReusesCachedFile() = runTest {
        val catalog = SpyCatalog(epubBytes)
        val root = tempRoot()
        val cachePath = "$root/$NS_EPUB_CACHE/source-1/item-1.epub".toPath()
        FileSystem.SYSTEM.createDirectories(cachePath.parent!!)
        FileSystem.SYSTEM.write(cachePath) { write(epubBytes) }

        val result = openableRepo(catalog, root).openEpubForMetadata(item) as EpubOpenResult.Success

        assertFalse(result.temporary, "a cache hit must not be temporary")
        assertEquals(cachePath.toString(), result.epubFile.toString())
        assertEquals(0, catalog.callCount, "a cache hit must not fetch")
    }

    @Test
    fun cacheEpubWritesBytesWhenNotAlreadyLocal() = runTest {
        val root = tempRoot()
        val r = openableRepo(null, root)

        r.cacheEpub(item.sourceId, item.id, epubBytes)

        assertTrue(r.isCached(item.sourceId, item.id), "cacheEpub must write to the cache store")
    }

    @Test
    fun cacheEpubIsNoopWhenAlreadyDownloaded() = runTest {
        val root = tempRoot()
        val r = openableRepo(null, root)
        val downloadPath = "$root/$NS_EPUB_DOWNLOADS/source-1/item-1.epub".toPath()
        FileSystem.SYSTEM.createDirectories(downloadPath.parent!!)
        FileSystem.SYSTEM.write(downloadPath) { write(epubBytes) }

        r.cacheEpub(item.sourceId, item.id, byteArrayOf(9, 9, 9))

        assertFalse(r.isCached(item.sourceId, item.id), "cacheEpub must not write a cache copy when already downloaded")
    }

    @Test
    fun loadLastPositionHrefExtractsHrefFromStoredLocator() = runTest {
        val r = openableRepo(null, tempRoot(), positionStore = FixedPositionStore("{\"href\":\"/OEBPS/ch1.xhtml\",\"locations\":{}}"))

        assertEquals("OEBPS/ch1.xhtml", r.loadLastPositionHref(item.sourceId, item.id))
    }

    @Test
    fun loadLastPositionHrefReturnsNullWhenNoPosition() = runTest {
        assertNull(openableRepo(null, tempRoot()).loadLastPositionHref(item.sourceId, item.id))
    }
}
