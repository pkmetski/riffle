package com.riffle.core.data

import com.riffle.core.common.FileStore
import java.io.File

/**
 * Test [FileStore] that maps specific namespaces to caller-provided directory roots, standing in for
 * the production [AndroidContentFileStore] when a test needs the artifact to land in an exact temp
 * folder. Unmapped namespaces fall back to `<fallback>/<namespace>`.
 */
class TestNamespaceFileStore(
    private val roots: Map<String, File>,
    private val fallback: File? = null,
) : FileStore {

    override fun resolve(namespace: String, relativePath: String): String {
        val base = roots[namespace] ?: File(fallback ?: roots.values.first().parentFile, namespace)
        return if (relativePath.isEmpty()) {
            base.apply { mkdirs() }.absolutePath
        } else {
            File(base, relativePath).also { it.parentFile?.mkdirs() }.absolutePath
        }
    }

    override fun exists(namespace: String, relativePath: String): Boolean =
        File(resolve(namespace, relativePath)).exists()
}
