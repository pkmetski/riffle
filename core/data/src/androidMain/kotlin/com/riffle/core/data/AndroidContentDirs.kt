package com.riffle.core.data

import java.io.File

/**
 * The single source of truth for where each content-artifact namespace lives on Android.
 *
 * Caches sit under `cacheDir` (the OS may reclaim them under storage pressure); downloads sit under
 * `filesDir` (persistent). Every reader/writer repository, the Downloads scanner, the local-store
 * migrator and the cache artifact scanner resolve their directories through here, so the write path
 * and the scan path can never again disagree about where an artifact lives.
 */
internal object AndroidContentDirs {

    fun rootFor(namespace: String, filesDir: File, cacheDir: File): File = when (namespace) {
        NS_EPUB_CACHE -> cacheDir.resolve("epubs")
        NS_EPUB_METADATA_TMP -> cacheDir.resolve("epub-metadata-tmp")
        NS_EPUB_DOWNLOADS -> filesDir.resolve("downloads/epubs")
        NS_PDF_CACHE -> cacheDir.resolve("pdfs")
        NS_PDF_DOWNLOADS -> filesDir.resolve("downloads/pdfs")
        NS_CBZ_CACHE -> cacheDir.resolve("cbz")
        NS_CBZ_DOWNLOADS -> filesDir.resolve("downloads/cbz")
        NS_AUDIOBOOK_CACHE -> cacheDir.resolve("audiobooks")
        NS_AUDIOBOOK_DOWNLOADS -> filesDir.resolve("audiobook-downloads")
        else -> File(filesDir, namespace)
    }
}
