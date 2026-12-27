package com.riffle.shared.reader

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.common.FileStore
import com.riffle.core.data.EpubLocalPathResolver
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.models.LibraryItem
import okio.Path.Companion.toPath

/**
 * Returns a local path for the given EPUB, used by the reader to open the file.
 * Priority: permanent download (epub-downloads) → cached copy (epub-cache) → LocalFiles path → fetch.
 *
 * The remote fetch-and-cache step delegates to the shared [OpenableEpubRepository.openEpub] (lifted
 * to commonMain in #1491), so iOS book-open and Android book-open resolve an EPUB through the same
 * okio-backed single-flight code. LocalFiles sources ([CatalogFileHandle.Local]) are still served
 * in place without copying (the file is already on disk, managed by IosCopyInService).
 */
class IosEpubDownloader(
    private val catalogRegistry: CatalogRegistry,
    private val fileStore: FileStore,
    private val contentCacheAccessStore: ContentCacheAccessStore,
    private val epubRepository: OpenableEpubRepository,
) {
    private val localPathResolver = EpubLocalPathResolver(fileStore, contentCacheAccessStore)

    suspend fun localPath(item: LibraryItem): String? {
        val localPath = localPathResolver.resolve(item.sourceId, item.id)
        if (localPath != null) return localPath

        val catalog = catalogRegistry.forSourceId(item.sourceId) ?: return null
        val handle = try { catalog.fetchFile(item.id, BookFormat.Epub) } catch (_: Exception) { null }
        if (handle is CatalogFileHandle.Local) return handle.path
        return when (val result = epubRepository.openEpub(item)) {
            is EpubOpenResult.Success -> result.epubFile.toString()
            else -> null
        }
    }

    /**
     * Resolve the EPUB for metadata reads without growing the permanent cache: an already-local
     * file is returned in place ([EpubOpenResult.Success.temporary] false); otherwise the shared
     * [OpenableEpubRepository.openEpubForMetadata] fetches into a temp file ([temporary] true) the
     * caller must delete. Mirrors Android's ExtractEpubTocUseCase metadata-open path.
     */
    suspend fun openForMetadata(item: LibraryItem): EpubOpenResult {
        val localPath = localPathResolver.resolve(item.sourceId, item.id)
        if (localPath != null) {
            return EpubOpenResult.Success(localPath.toPath(), lastPosition = null, temporary = false)
        }
        val catalog = catalogRegistry.forSourceId(item.sourceId)
        if (catalog != null) {
            val handle = try { catalog.fetchFile(item.id, BookFormat.Epub) } catch (_: Exception) { null }
            if (handle is CatalogFileHandle.Local) {
                return EpubOpenResult.Success(handle.path.toPath(), lastPosition = null, temporary = false)
            }
        }
        return epubRepository.openEpubForMetadata(item)
    }
}
