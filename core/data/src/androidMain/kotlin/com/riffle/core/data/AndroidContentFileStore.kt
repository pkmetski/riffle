package com.riffle.core.data

import com.riffle.core.common.FileStore
import java.io.File

/**
 * The one [FileStore] every Android content artifact flows through — the reader/writer repositories
 * and the Downloads scanner alike — so a cached or downloaded book resolves to the same directory no
 * matter which side asks. The namespace→directory mapping is owned by [AndroidContentDirs]; unknown
 * namespaces fall back to `filesDir/<namespace>`, matching the app-wide [FilesdirFileStore].
 */
internal class AndroidContentFileStore(
    private val filesDir: File,
    private val cacheDir: File,
) : FileStore {

    override fun resolve(namespace: String, relativePath: String): String {
        val root = AndroidContentDirs.rootFor(namespace, filesDir, cacheDir)
        return if (relativePath.isEmpty()) {
            root.apply { mkdirs() }.absolutePath
        } else {
            File(root, relativePath).also { it.parentFile?.mkdirs() }.absolutePath
        }
    }

    override fun exists(namespace: String, relativePath: String): Boolean =
        File(resolve(namespace, relativePath)).exists()
}
