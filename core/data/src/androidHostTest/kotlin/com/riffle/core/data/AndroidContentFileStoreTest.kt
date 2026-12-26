package com.riffle.core.data

import com.riffle.core.domain.StoredMediaType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Regression guard for the Downloads-screen storage split: the reader/writer repositories and the
 * Downloads scanner must resolve every content namespace to the same on-disk directory. Before the
 * unify, Downloads was wired to a store that rooted every namespace at `filesDir/<namespace>` while
 * the readers wrote caches under `cacheDir/<type>s` and downloads under `filesDir/downloads/<type>s`,
 * so every cached or downloaded ebook/comic/audiobook was invisible to the Downloads screen.
 *
 * Android-only by construction: [AndroidContentFileStore] maps namespaces to Android `cacheDir`
 * vs `filesDir` using `java.io.File`, which has no `commonMain` equivalent. The iOS side cannot
 * split this way — it routes every content writer and the Downloads scanner through a single
 * uniform-rooting `IosFileStore` — so its parity counterpart is `IosDownloadsRepositoryTest`,
 * which exercises the iOS scan path. Hence the `Parity-skip` trailer on this class.
 */
class AndroidContentFileStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = AndroidContentFileStore(filesDir = tmp.newFolder("files"), cacheDir = tmp.newFolder("cache"))

    @Test
    fun `maps each content namespace to the reader directory`() {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        val store = AndroidContentFileStore(filesDir = filesDir, cacheDir = cacheDir)

        assertEquals(File(cacheDir, "epubs/src/item.epub").absolutePath, store.resolve(NS_EPUB_CACHE, "src/item.epub"))
        assertEquals(File(cacheDir, "epub-metadata-tmp/src/item.epub").absolutePath, store.resolve(NS_EPUB_METADATA_TMP, "src/item.epub"))
        assertEquals(File(filesDir, "downloads/epubs/src/item.epub").absolutePath, store.resolve(NS_EPUB_DOWNLOADS, "src/item.epub"))
        assertEquals(File(cacheDir, "pdfs/src/item.pdf").absolutePath, store.resolve(NS_PDF_CACHE, "src/item.pdf"))
        assertEquals(File(filesDir, "downloads/pdfs/src/item.pdf").absolutePath, store.resolve(NS_PDF_DOWNLOADS, "src/item.pdf"))
        assertEquals(File(cacheDir, "cbz/src/item.cbz").absolutePath, store.resolve(NS_CBZ_CACHE, "src/item.cbz"))
        assertEquals(File(filesDir, "downloads/cbz/src/item.cbz").absolutePath, store.resolve(NS_CBZ_DOWNLOADS, "src/item.cbz"))
        assertEquals(File(cacheDir, "audiobooks/src/item").absolutePath, store.resolve(NS_AUDIOBOOK_CACHE, "src/item"))
        assertEquals(File(filesDir, "audiobook-downloads/src/item").absolutePath, store.resolve(NS_AUDIOBOOK_DOWNLOADS, "src/item"))
    }

    @Test
    fun `falls back to filesDir for non-content namespaces`() {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        val store = AndroidContentFileStore(filesDir = filesDir, cacheDir = cacheDir)

        assertEquals(File(filesDir, "$NS_READALOUD_SIDECARS/src/item.epub").absolutePath, store.resolve(NS_READALOUD_SIDECARS, "src/item.epub"))
    }

    @Test
    fun `downloads scanner lists an ebook cached at the reader path`() = runTest {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        File(cacheDir, "epubs/src1/item1.epub").apply {
            parentFile!!.mkdirs()
            writeText("epub")
        }

        val repo = DownloadsRepositoryImpl(AndroidContentFileStore(filesDir = filesDir, cacheDir = cacheDir))

        assertTrue(
            "Downloads must list the cached ebook the reader wrote to cacheDir/epubs",
            repo.getCachedArtifacts().any { it.sourceId == "src1" && it.itemId == "item1" && it.mediaType == StoredMediaType.Epub },
        )
    }

    @Test
    fun `downloads scanner lists an audiobook cached at the reader path`() = runTest {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        val itemDir = File(cacheDir, "audiobooks/src1/audio1").apply { mkdirs() }
        itemDir.resolve("track-0").writeText("track")
        itemDir.resolve(AudiobookFilenames.MANIFEST).writeText("""{"tracks":[{"index":0,"file":"track-0"}],"chapters":[],"durationSec":1.0}""")

        val repo = DownloadsRepositoryImpl(AndroidContentFileStore(filesDir = filesDir, cacheDir = cacheDir))

        assertTrue(
            "Downloads must list the audiobook cached to cacheDir/audiobooks",
            repo.getCachedArtifacts().any { it.sourceId == "src1" && it.itemId == "audio1" && it.mediaType == StoredMediaType.Audiobook },
        )
    }
}
