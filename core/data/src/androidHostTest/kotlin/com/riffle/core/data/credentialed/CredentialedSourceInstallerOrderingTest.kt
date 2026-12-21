package com.riffle.core.data.credentialed

import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryEntity
import com.riffle.core.database.SourceDao
import com.riffle.core.database.SourceEntity
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.LibraryVisibilityPreferencesStore
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Library
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the credential-save-before-row-insert ordering in [CredentialedSourceInstaller.install].
 *
 * The bug this test guards against: `SourceDao.observeAll` is a Room Flow that fires the
 * instant the source row lands. The navigation-drawer's `showDownloadsLink` derivation reads
 * the token from `TokenStorage` synchronously to decide whether the Source supports Downloads.
 * If the installer inserts the row BEFORE saving the token, that first flow emission finds a
 * null token and the drawer hides Downloads — and the later token-save never re-triggers the
 * sources flow, so the link stays hidden until app restart.
 *
 * Reverting the fix (moving `sourceDao.upsertAsFirstIfNoActive` above the token saves in
 * `install`) flips these assertions red.
 */
class CredentialedSourceInstallerOrderingTest {

    @Test
    fun `saveToken runs before source row insert`() = runTest {
        val order = mutableListOf<String>()
        val tokens = RecordingTokenStorage(order)
        val dao = RecordingSourceDao(order)
        val installer = CredentialedSourceInstaller(
            sourceDao = dao,
            libraryDao = NoopLibraryDao,
            tokenStorage = tokens,
            visibilityStore = NoopVisibilityStore,
        )

        val result = installer.install(fakePending(), hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        // Token + password must be persisted BEFORE the source row lands, so any downstream
        // TokenStorage read triggered by SourceDao.observeAll's first emission already sees them.
        assertEquals(
            listOf("saveToken", "savePassword", "upsertAsFirstIfNoActive"),
            order.filter { it in setOf("saveToken", "savePassword", "upsertAsFirstIfNoActive", "upsert") },
        )
    }

    @Test
    fun `Storyteller commit also saves credentials before upsert`() = runTest {
        val order = mutableListOf<String>()
        val tokens = RecordingTokenStorage(order)
        val dao = RecordingSourceDao(order)
        val installer = CredentialedSourceInstaller(
            sourceDao = dao,
            libraryDao = NoopLibraryDao,
            tokenStorage = tokens,
            visibilityStore = NoopVisibilityStore,
        )

        val pending = fakePending().copy(
            serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
        )
        val result = installer.install(pending, hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        // Storyteller takes the non-active path (dao.upsert) but the ordering invariant is the
        // same — credentials first, then the row lands.
        assertEquals(
            listOf("saveToken", "savePassword", "upsert"),
            order.filter { it in setOf("saveToken", "savePassword", "upsertAsFirstIfNoActive", "upsert") },
        )
    }

    @Test
    fun `re-auth reuses the existing id and preserves its active state instead of recreating the source`() = runTest {
        // A re-auth must not mint a new id (which would orphan the user's downloads, annotations and
        // reading progress) nor silently deactivate the source. The installer reuses editingSourceId
        // via plain upsert and carries the existing row's isActive forward.
        val order = mutableListOf<String>()
        val existing = SourceEntity(
            id = "existing-id",
            url = "https://komga.example.com",
            isActive = true,
            insecureConnectionAllowed = false,
            username = "u",
            serverType = com.riffle.core.models.ServerType.AUDIOBOOKSHELF.name,
            absUserId = null,
            type = SourceType.KOMGA.name,
        )
        val dao = RecordingSourceDao(order, existing = existing)
        val installer = CredentialedSourceInstaller(
            sourceDao = dao,
            libraryDao = NoopLibraryDao,
            tokenStorage = RecordingTokenStorage(order),
            visibilityStore = NoopVisibilityStore,
        )

        val result = installer.install(
            fakePending().copy(editingSourceId = "existing-id", token = "Basic new"),
            hiddenLibraryIds = emptySet(),
        )

        assertTrue(result is CommitSourceResult.Success)
        assertEquals("existing-id", (result as CommitSourceResult.Success).source.id)
        assertTrue(
            "an in-place edit must not go through the first-source activation path",
            order.none { it == "upsertAsFirstIfNoActive" },
        )
        assertEquals(1, dao.upserted.size)
        assertTrue("the re-authenticated source must keep its active state", dao.upserted.single().isActive)
    }

    private fun fakePending() = PendingSource(
        url = SourceUrl.parse("https://komga.example.com")!!,
        username = "u",
        userId = "",
        token = "Basic dTpw",
        password = "p",
        insecureConnectionAllowed = false,
        libraries = listOf(Library("lib-1", "Comics", "book", false)),
        sourceType = SourceType.KOMGA,
    )

    private class RecordingTokenStorage(private val order: MutableList<String>) : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {
            order += "saveToken"
        }
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun deleteToken(sourceId: String) {
            order += "deleteToken"
        }
        override suspend fun savePassword(sourceId: String, password: String) {
            order += "savePassword"
        }
        override suspend fun getPassword(sourceId: String): String? = null
        override suspend fun deletePassword(sourceId: String) {
            order += "deletePassword"
        }
    }

    private class RecordingSourceDao(
        private val order: MutableList<String>,
        private val existing: SourceEntity? = null,
    ) : SourceDao {
        val upserted = mutableListOf<SourceEntity>()
        override fun observeAll(): Flow<List<SourceEntity>> = flowOf(emptyList())
        override suspend fun getActive(): SourceEntity? = null
        override suspend fun getById(id: String): SourceEntity? = existing?.takeIf { it.id == id }
        override suspend fun getByType(type: String): SourceEntity? = null
        override suspend fun upsert(source: SourceEntity) {
            order += "upsert"
            upserted += source
        }
        override suspend fun clearActiveFlag() {
            order += "clearActiveFlag"
        }
        override suspend fun setActive(id: String) {
            order += "setActive"
        }
        override suspend fun setActiveAtomic(id: String) {
            order += "setActiveAtomic"
        }
        override suspend fun upsertAsFirstIfNoActive(source: SourceEntity): SourceEntity {
            order += "upsertAsFirstIfNoActive"
            val stored = source.copy(isActive = true)
            upserted += stored
            return stored
        }
        override suspend fun deleteById(id: String) {
            order += "deleteById"
        }
        override suspend fun deleteReadaloudLinksForSource(id: String) = Unit
        override suspend fun deleteReadaloudCandidatesForSource(id: String) = Unit
        override suspend fun deleteReadaloudDismissalsForSource(id: String) = Unit
        override suspend fun deleteSeriesForSource(id: String) = Unit
        override suspend fun deleteSeriesItemsForSource(id: String) = Unit
        override suspend fun deleteCollectionsForSource(id: String) = Unit
        override suspend fun deleteCollectionItemsForSource(id: String) = Unit
        override suspend fun deletePlaylistItemsForSource(id: String) = Unit
        override suspend fun deletePlaylistsForSource(id: String) = Unit
        override suspend fun deleteReadingPositionsForSource(id: String) = Unit
        override suspend fun deleteBookFormattingPreferencesForSource(id: String) = Unit
        override suspend fun deleteAnnotationsForSource(id: String) = Unit
        override suspend fun deleteReadaloudResumePositionsForSource(id: String) = Unit
        override suspend fun deleteAudioPlaybackPreferencesForSource(id: String) = Unit
        override suspend fun deleteAudiobookPositionsForSource(id: String) = Unit
        override suspend fun deleteAudiobookBookmarksForSource(id: String) = Unit
        override suspend fun deleteTocCacheForSource(id: String) = Unit
        override suspend fun deleteAudiobookChapterCacheForSource(id: String) = Unit
        override suspend fun deleteLocalFilesFileFoldersForSource(id: String) = Unit
        override suspend fun deleteLocalFilesFilesForSource(id: String) = Unit
        override suspend fun deleteLocalFilesFoldersForSource(id: String) = Unit
        override suspend fun deleteLocalFileMetadataOverridesForSource(id: String) = Unit
        override suspend fun deleteRemoteItemFreshnessForSource(id: String) = Unit
        override suspend fun deletePublicationMetricsCacheForSource(id: String) = Unit
        override suspend fun deleteCoverGridScaleForSource(id: String) = Unit
        override suspend fun deleteLibraryItemsForSource(id: String) = Unit
        override suspend fun deleteLibrariesForSource(id: String) = Unit
        override suspend fun setAbsUserId(id: String, absUserId: String) {
            order += "setAbsUserId"
        }
    }

    private object NoopLibraryDao : LibraryDao {
        override suspend fun replaceAllForSource(sourceId: String, libraries: List<LibraryEntity>) = Unit
        override suspend fun upsertAll(libraries: List<LibraryEntity>) = Unit
        override fun observeBySourceId(sourceId: String): Flow<List<LibraryEntity>> = flowOf(emptyList())
        override suspend fun libraryIdsForSource(sourceId: String): List<String> = emptyList()
        override suspend fun getById(sourceId: String, libraryId: String): LibraryEntity? = null
        override suspend fun deleteBySourceId(sourceId: String) = Unit
        override suspend fun deleteById(sourceId: String, libraryId: String) = Unit
        override suspend fun setUnsupported(sourceId: String, libraryId: String, isUnsupported: Boolean) = Unit
    }

    private object NoopVisibilityStore : LibraryVisibilityPreferencesStore {
        override fun hiddenLibraryIds(sourceId: String): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun hideLibrary(sourceId: String, libraryId: String) = Unit
        override suspend fun showLibrary(sourceId: String, libraryId: String) = Unit
    }
}
