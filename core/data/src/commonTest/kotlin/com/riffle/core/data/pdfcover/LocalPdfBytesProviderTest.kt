package com.riffle.core.data.pdfcover

import com.riffle.core.common.FileStore
import com.riffle.core.data.NS_PDF_CACHE
import com.riffle.core.data.NS_PDF_DOWNLOADS
import com.riffle.core.database.LocalFilesFileDao
import com.riffle.core.database.LocalFilesFileEntity
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalPdfBytesProviderTest {

    private val testRoots = mutableListOf<okio.Path>()

    @AfterTest
    fun cleanUp() {
        testRoots.forEach { root -> runCatching { FileSystem.SYSTEM.deleteRecursively(root) } }
    }

    private fun tempRoot(): String {
        val root = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "local_pdf_bytes_${Random.nextLong()}"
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

    private class FakeDao(private val rows: Map<Pair<String, String>, LocalFilesFileEntity>) : LocalFilesFileDao {
        override suspend fun upsert(entity: LocalFilesFileEntity) = error("not used")
        override suspend fun findById(sourceId: String, sourceItemId: String): LocalFilesFileEntity? =
            rows[sourceId to sourceItemId]
        override suspend fun forSource(sourceId: String): List<LocalFilesFileEntity> = error("not used")
        override suspend fun getForItems(sourceId: String, sourceItemIds: List<String>): List<LocalFilesFileEntity> = error("not used")
        override suspend fun touchLastSeen(sourceId: String, sourceItemId: String, seenAt: Long) = error("not used")
        override suspend fun updateDisplayName(sourceId: String, sourceItemId: String, displayName: String) = error("not used")
        override suspend fun delete(sourceId: String, sourceItemId: String) = error("not used")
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

    private fun localRow(sourceId: String, id: String, copiedPath: String) = LocalFilesFileEntity(
        sourceId = sourceId,
        sourceItemId = id,
        originalUri = "uri",
        copiedPath = copiedPath,
        coverPath = null,
        format = "pdf",
        sizeBytes = 1L,
        mtimeEpochMs = 0L,
        lastSeenAtEpochMs = 0L,
    )

    private fun writeFile(store: FakeFileStore, namespace: String, relative: String) {
        val path = store.resolve(namespace, relative).toPath()
        FileSystem.SYSTEM.createDirectories(path.parent!!)
        FileSystem.SYSTEM.write(path) { writeUtf8("%PDF-1.4") }
    }

    @Test
    fun returnsCopiedPathForLocalFileRow() = runTest {
        val item = pdfItem()
        val dao = FakeDao(mapOf((item.sourceId to item.id) to localRow(item.sourceId, item.id, "/x/a.pdf")))
        val provider = DefaultLocalPdfBytesProvider(dao, FakeFileStore(tempRoot()))
        assertEquals("/x/a.pdf", provider.localPdfPath(item))
    }

    @Test
    fun returnsDownloadPathWhenRemoteDownloadExists() = runTest {
        val root = tempRoot()
        val store = FakeFileStore(root)
        val item = pdfItem()
        writeFile(store, NS_PDF_DOWNLOADS, "${item.sourceId}/${item.id}.pdf")
        val provider = DefaultLocalPdfBytesProvider(FakeDao(emptyMap()), store)
        assertEquals(store.resolve(NS_PDF_DOWNLOADS, "${item.sourceId}/${item.id}.pdf"), provider.localPdfPath(item))
    }

    @Test
    fun returnsCachePathWhenOnlyCacheExists() = runTest {
        val root = tempRoot()
        val store = FakeFileStore(root)
        val item = pdfItem()
        writeFile(store, NS_PDF_CACHE, "${item.sourceId}/${item.id}.pdf")
        val provider = DefaultLocalPdfBytesProvider(FakeDao(emptyMap()), store)
        assertEquals(store.resolve(NS_PDF_CACHE, "${item.sourceId}/${item.id}.pdf"), provider.localPdfPath(item))
    }

    @Test
    fun returnsNullWhenRemoteNotMaterialised() = runTest {
        val provider = DefaultLocalPdfBytesProvider(FakeDao(emptyMap()), FakeFileStore(tempRoot()))
        assertNull(provider.localPdfPath(pdfItem()))
    }
}
