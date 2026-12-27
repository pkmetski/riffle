package com.riffle.core.data.pdfcover

import com.riffle.core.common.FileStore
import com.riffle.core.data.NS_PDF_CACHE
import com.riffle.core.data.NS_PDF_DOWNLOADS
import com.riffle.core.database.LocalFilesFileDao
import com.riffle.core.models.LibraryItem

interface LocalPdfBytesProvider {
    suspend fun localPdfPath(item: LibraryItem): String?
}

class DefaultLocalPdfBytesProvider(
    private val localFilesFileDao: LocalFilesFileDao,
    private val fileStore: FileStore,
) : LocalPdfBytesProvider {
    override suspend fun localPdfPath(item: LibraryItem): String? {
        localFilesFileDao.findById(item.sourceId, item.id)?.copiedPath?.let { return it }

        val relative = "${item.sourceId}/${item.id}.pdf"
        if (fileStore.exists(NS_PDF_DOWNLOADS, relative)) return fileStore.resolve(NS_PDF_DOWNLOADS, relative)
        if (fileStore.exists(NS_PDF_CACHE, relative)) return fileStore.resolve(NS_PDF_CACHE, relative)
        return null
    }
}
