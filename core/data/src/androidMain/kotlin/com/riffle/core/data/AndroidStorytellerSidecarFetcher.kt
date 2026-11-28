package com.riffle.core.data

import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.StorytellerBundleApi
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Android [StorytellerSidecarFetcher] (ADR 0040).
 *
 * **Fast path** ([StorytellerBundleApi.streamSidecar]): streams the bundle and stops at the first audio
 * entry — transfers only the ~1 MB non-audio prefix. Works when Storyteller packs SMIL before audio.
 *
 * **Full-download fallback** ([StorytellerBundleApi.downloadBundle]): when the fast path finds no SMIL
 * before the first audio entry, streams the entire bundle to a temp file and extracts with
 * [java.util.zip.ZipFile] random access. Both paths stream — the bundle is never held in memory.
 */
open class AndroidStorytellerSidecarFetcher(
    private val bundleApi: StorytellerBundleApi,
    private val tempDir: () -> File = { File(System.getProperty("java.io.tmpdir") ?: "/tmp") },
    private val dispatchers: DispatcherProvider,
) : StorytellerSidecarFetcher {

    override suspend fun fetch(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
    ): StorytellerSidecarFetcher.FetchResult = withContext(dispatchers.io) {
        val fastPath = bundleApi.streamSidecar(baseUrl, bookId, token, insecureAllowed) { stream ->
            runCatching { ReadaloudSidecarReader.readStreaming(stream.body) }.getOrNull()
        }
        if (fastPath !is NetworkResult.Success) return@withContext StorytellerSidecarFetcher.FetchResult.NetworkError
        fastPath.value?.let { return@withContext StorytellerSidecarFetcher.FetchResult.Success(it) }

        val tempFile = File.createTempFile("sidecar_$bookId", ".tmp", tempDir())
        try {
            val full = bundleApi.downloadBundle(baseUrl, bookId, token, insecureAllowed) { stream ->
                tempFile.outputStream().use { out -> stream.body.copyTo(out) }
            }
            if (full !is NetworkResult.Success) {
                StorytellerSidecarFetcher.FetchResult.NetworkError
            } else {
                val bytes = ReadaloudSidecarReader.readFromFile(tempFile)
                if (bytes != null) {
                    StorytellerSidecarFetcher.FetchResult.Success(bytes)
                } else {
                    StorytellerSidecarFetcher.FetchResult.NotAligned
                }
            }
        } catch (e: IOException) {
            StorytellerSidecarFetcher.FetchResult.NetworkError
        } finally {
            tempFile.delete()
        }
    }
}
