package com.riffle.core.data

import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryEntity
import com.riffle.core.database.SourceDao
import com.riffle.core.database.SourceEntity
import com.riffle.core.domain.AuthenticateResult
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.LibraryVisibilityPreferencesStore
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceFilesCleaner
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.Library
import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsApi
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.AbsServerInfoApi
import com.riffle.core.network.KavitaServerInfoApi
import com.riffle.core.network.KomgaServerInfoApi
import com.riffle.core.network.NetworkLibrary
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.StorytellerApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceRepositoryTest {

    private val fakeServerInfoApi = object : AbsServerInfoApi {
        override suspend fun getServerInfo(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
        override suspend fun getCurrentUserId(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
    }

    /** ServerInfo API stub that returns a fixed user id (or null) so backfill tests can drive both
     *  the success and failure paths of [SourceRepositoryImpl.ensureSyncNamespace] for ABS. */
    private class RecordingServerInfoApi(private val userId: String?) : AbsServerInfoApi {
        var getCurrentUserIdCalls = 0
        override suspend fun getServerInfo(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
        override suspend fun getCurrentUserId(baseUrl: String, token: String, insecureAllowed: Boolean): String? {
            getCurrentUserIdCalls++
            return userId
        }
    }

    private class FakeTokenStorage : TokenStorage {
        val tokens = mutableMapOf<String, String>()
        val passwords = mutableMapOf<String, String>()
        override suspend fun saveToken(sourceId: String, token: String) {
            tokens[sourceId] = token
        }
        override suspend fun getToken(sourceId: String) = tokens[sourceId]
        override suspend fun deleteToken(sourceId: String) {
            tokens.remove(sourceId)
        }
        override suspend fun savePassword(sourceId: String, password: String) {
            passwords[sourceId] = password
        }
        override suspend fun getPassword(sourceId: String) = passwords[sourceId]
        override suspend fun deletePassword(sourceId: String) {
            passwords.remove(sourceId)
        }
    }

    private fun fakeTokenStorage() = FakeTokenStorage()

    private class FakeServerDao(initial: List<SourceEntity>) : SourceDao {
        val store = initial.toMutableList()
        val graphDeletedSourceIds = mutableListOf<String>()
        override fun observeAll() = flowOf(store.toList())
        override suspend fun getActive() = store.firstOrNull { it.isActive }
        override suspend fun getById(id: String): SourceEntity? = store.firstOrNull { it.id == id }
        override suspend fun getByType(type: String): SourceEntity? = store.firstOrNull { it.type == type }
        override suspend fun upsert(source: SourceEntity) {
            store.removeAll { it.id == source.id }
            store.add(source)
        }
        override suspend fun clearActiveFlag() {
            store.replaceAll { it.copy(isActive = false) }
        }
        override suspend fun setActive(id: String) {
            store.replaceAll { if (it.id == id) it.copy(isActive = true) else it }
        }
        override suspend fun setActiveAtomic(id: String) {
            clearActiveFlag()
            setActive(id)
        }
        override suspend fun upsertAsFirstIfNoActive(source: SourceEntity): SourceEntity {
            val toInsert = source.copy(isActive = getActive() == null)
            upsert(toInsert)
            return toInsert
        }
        override suspend fun deleteById(id: String) {
            store.removeAll { it.id == id }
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
        override suspend fun deleteSourceGraph(id: String) {
            graphDeletedSourceIds += id
            deleteById(id)
        }
        override suspend fun setAbsUserId(id: String, absUserId: String) {
            store.replaceAll { if (it.id == id) it.copy(absUserId = absUserId) else it }
        }
        fun allCount(): Int = store.size
    }

    private fun fakeDao(vararg initial: SourceEntity): FakeServerDao = FakeServerDao(initial.toList())

    private fun fakeLibraryDao() = object : LibraryDao {
        val rows = mutableMapOf<String, MutableList<LibraryEntity>>()
        override suspend fun replaceAllForSource(sourceId: String, libraries: List<LibraryEntity>) {
            rows[sourceId] = libraries.toMutableList()
        }
        override suspend fun upsertAll(libraries: List<LibraryEntity>) {
            libraries.forEach { rows.getOrPut(it.sourceId) { mutableListOf() }.add(it) }
        }
        override fun observeBySourceId(sourceId: String): Flow<List<LibraryEntity>> =
            flowOf(rows[sourceId].orEmpty().toList())
        override suspend fun libraryIdsForSource(sourceId: String): List<String> =
            rows[sourceId].orEmpty().map { it.id }
        override suspend fun getById(sourceId: String, libraryId: String): LibraryEntity? =
            rows[sourceId].orEmpty().firstOrNull { it.id == libraryId }
        override suspend fun deleteBySourceId(sourceId: String) {
            rows.remove(sourceId)
        }
        override suspend fun deleteById(sourceId: String, libraryId: String) {
            rows[sourceId]?.removeIf { it.id == libraryId }
        }
        override suspend fun setUnsupported(sourceId: String, libraryId: String, isUnsupported: Boolean) {
            rows[sourceId]?.replaceAll { if (it.id == libraryId) it.copy(isUnsupported = isUnsupported) else it }
        }
        fun allEntities(): List<LibraryEntity> = rows.values.flatten()
    }

    private fun fakeVisibilityStore() = object : LibraryVisibilityPreferencesStore {
        val hidden = mutableMapOf<String, MutableSet<String>>()
        override fun hiddenLibraryIds(sourceId: String): Flow<Set<String>> =
            flowOf(hidden[sourceId].orEmpty())
        override suspend fun hideLibrary(sourceId: String, libraryId: String) {
            hidden.getOrPut(sourceId) { mutableSetOf() }.add(libraryId)
        }
        override suspend fun showLibrary(sourceId: String, libraryId: String) {
            hidden[sourceId]?.remove(libraryId)
        }
    }

    private class RecordingFilesCleaner : SourceFilesCleaner {
        val cleanedServerIds = mutableListOf<String>()
        override suspend fun deleteAllForSource(sourceId: String) {
            cleanedServerIds += sourceId
        }
    }

    private fun fakeFilesCleaner() = RecordingFilesCleaner()

    private class RecordingSidecarPurger : com.riffle.core.domain.ReadaloudSidecarPurger {
        val purgedSourceIds = mutableListOf<String>()
        override fun purgeSource(storytellerSourceId: String) {
            purgedSourceIds += storytellerSourceId
        }
    }

    private fun fakeSidecarPurger() = RecordingSidecarPurger()

    private fun fakeLibraryItemDao() = object : com.riffle.core.database.LibraryItemDao {
        val deletedLibraryIds = mutableListOf<String>()
        private val rows = mutableMapOf<String, MutableList<com.riffle.core.database.LibraryItemEntity>>()
        fun seed(libraryId: String, items: List<com.riffle.core.database.LibraryItemEntity>) {
            rows[libraryId] = items.toMutableList()
        }
        fun itemsFor(libraryId: String): List<com.riffle.core.database.LibraryItemEntity> = rows[libraryId].orEmpty()
        override fun observeByLibraryId(sourceId: String, libraryId: String) =
            flowOf(rows[libraryId].orEmpty().filter { it.sourceId == sourceId }.toList())
        override fun observeUngroupedByLibraryId(sourceId: String, libraryId: String) =
            flowOf(rows[libraryId].orEmpty().filter { it.sourceId == sourceId }.toList())
        override fun observeInProgress(sourceId: String, libraryId: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeFinished(sourceId: String, libraryId: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeRecentlyAdded(sourceId: String, libraryId: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeAllBooks(sourceId: String, libraryId: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override suspend fun getById(sourceId: String, itemId: String) = rows.values.flatten().firstOrNull { it.id == itemId }
        override suspend fun listByLibraryId(sourceId: String, libraryId: String) =
            rows[libraryId].orEmpty().filter { it.sourceId == sourceId }.toList()
        override suspend fun listByIds(sourceId: String, itemIds: List<String>): List<com.riffle.core.database.LibraryItemEntity> {
            val idSet = itemIds.toHashSet()
            return rows.values.flatten().filter { it.sourceId == sourceId && it.id in idSet }
        }
        override fun observeById(sourceId: String, itemId: String) = flowOf(rows.values.flatten().firstOrNull { it.id == itemId })
        override suspend fun findSourceIdForItem(itemId: String): String? = rows.values.flatten().firstOrNull { it.id == itemId }?.sourceId
        override suspend fun upsertAll(items: List<com.riffle.core.database.LibraryItemEntity>) {
            items.groupBy { it.libraryId }.forEach { (libraryId, entities) ->
                rows.getOrPut(libraryId) { mutableListOf() }.addAll(entities)
            }
        }
        override suspend fun insertOrIgnore(items: List<com.riffle.core.database.LibraryItemEntity>) = Unit
        override suspend fun updateMetadata(
            sourceId: String,
            id: String,
            libraryId: String,
            title: String,
            author: String,
            coverUrl: String?,
            ebookFileIno: String?,
            ebookFormat: String,
            hasAudio: Boolean,
            audioDurationSec: Double,
            description: String?,
            seriesName: String?,
            publishedYear: String?,
            genres: String,
            publisher: String?,
            language: String?,
            lastOpenedAt: Long?,
            addedAt: Long,
            isbn: String?,
            asin: String?,
            finishedAt: Long?,
            pageCount: Int?,
        ) = Unit
        override suspend fun deleteByLibraryId(sourceId: String, libraryId: String) {
            deletedLibraryIds += libraryId
            rows[libraryId]?.removeAll { it.sourceId == sourceId }
            if (rows[libraryId]?.isEmpty() == true) rows.remove(libraryId)
        }
        override suspend fun deleteById(sourceId: String, itemId: String) {
            rows.forEach { (_, v) -> v.removeAll { it.sourceId == sourceId && it.id == itemId } }
        }
        override suspend fun deleteByIds(sourceId: String, itemIds: List<String>) = Unit
        override suspend fun idsForLibrary(sourceId: String, libraryId: String): List<String> = emptyList()
        override suspend fun updateLastOpenedAt(sourceId: String, itemId: String, timestamp: Long) {}
        override suspend fun getLastOpenedAtMap(sourceId: String, libraryId: String) = emptyList<com.riffle.core.database.LastOpenedAtRow>()
        override suspend fun getReadingProgressMap(sourceId: String, libraryId: String) = emptyList<com.riffle.core.database.ReadingProgressRow>()
        override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {}
        override suspend fun updateReadingProgressStamped(sourceId: String, itemId: String, progress: Float, updatedAt: Long) {}
        override suspend fun updateReadingProgressFromServer(sourceId: String, itemId: String, progress: Float, serverUpdatedAt: Long) {}
        override suspend fun updateLibraryId(sourceId: String, itemId: String, libraryId: String) {}
        override suspend fun updateFinishedAt(sourceId: String, itemId: String, finishedAt: Long?) {}
        override suspend fun backfillPageCountFromMetricsCache() {}
        override suspend fun updatePageCountIfNull(sourceId: String, itemId: String, pageCount: Int) {}
        override suspend fun listMatchableBySourceType(serverType: String) = emptyList<com.riffle.core.database.MatchableItemRow>()
        override fun observeBySource(sourceId: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeInProgressAllSources() = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeAllSources() = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
        override fun observeItemsMissingPageCount(ebookFormat: String) = flowOf(emptyList<com.riffle.core.database.LibraryItemEntity>())
    }

    // Constructs the refactored SourceRepositoryImpl. Since `authenticate` is no longer part of
    // SourceRepository (the ViewModel now calls CredentialedAuthenticator directly), tests that
    // exercise auth build the authenticator separately via [buildAbsAuth]; only the repo itself
    // and its installer are wired here.
    private fun buildRepo(
        dao: SourceDao,
        tokens: TokenStorage,
        absApi: AbsApi,
        storytellerApi: StorytellerApi,
        serverInfoApi: AbsServerInfoApi,
        libraryApi: AbsLibraryApi,
        libraryDao: LibraryDao,
        @Suppress("UNUSED_PARAMETER") libraryItemDao: com.riffle.core.database.LibraryItemDao,
        visibilityStore: LibraryVisibilityPreferencesStore,
        filesCleaner: SourceFilesCleaner,
        sidecarPurger: com.riffle.core.domain.ReadaloudSidecarPurger = fakeSidecarPurger(),
    ): SourceRepositoryImpl {
        val sidecarPurgerProvider = { sidecarPurger }

        // absApi/storytellerApi/libraryApi are still accepted so callers that don't hit the auth
        // path can leave them as `error`-throwing stubs unchanged. They're wired into the auth
        // helper below on demand.
        @Suppress("UNUSED_PARAMETER")
        val unused1 = absApi

        @Suppress("UNUSED_PARAMETER")
        val unused2 = storytellerApi

        @Suppress("UNUSED_PARAMETER")
        val unused3 = libraryApi
        val installer = com.riffle.core.data.credentialed.CredentialedSourceInstaller(
            sourceDao = dao,
            libraryDao = libraryDao,
            tokenStorage = tokens,
            visibilityStore = visibilityStore,
        )
        // The repository dispatches remote-user-id probes through per-SourceType resolvers.
        // Wire a live ABS resolver so ensureSyncNamespace's backfill path is exercised, and use
        // the resolver map as the extension point for adding future source-kind probes.
        val absResolver = com.riffle.core.data.sync.AbsRemoteUserIdResolver(serverInfoApi)
        val resolvers = mapOf<com.riffle.core.models.SourceType, com.riffle.core.domain.RemoteUserIdResolver>(
            com.riffle.core.models.SourceType.ABS to absResolver,
        )
        val fakeKomgaServerInfoApi = object : KomgaServerInfoApi {
            override suspend fun getServerVersion(baseUrl: String, username: String, password: String, insecureAllowed: Boolean): String? = null
        }
        val fakeKavitaServerInfoApi = object : KavitaServerInfoApi {
            override suspend fun getServerVersion(baseUrl: String, apiKey: String, insecureAllowed: Boolean): String? = null
        }
        return SourceRepositoryImpl(
            dao = dao,
            tokenStorage = tokens,
            serverInfoApi = serverInfoApi,
            komgaServerInfoApi = fakeKomgaServerInfoApi,
            kavitaServerInfoApi = fakeKavitaServerInfoApi,
            filesCleaner = filesCleaner,
            sidecarPurger = sidecarPurgerProvider,
            installer = installer,
            remoteUserIdResolvers = resolvers,
        )
    }

    /** Builds the SourceType.ABS authenticator on its own. Used by the auth-focussed tests. */
    private fun buildAbsAuth(
        absApi: AbsApi,
        libraryApi: AbsLibraryApi,
        storytellerApi: StorytellerApi,
    ): com.riffle.core.sources.abs.AbsSourceAdapter =
        com.riffle.core.sources.abs.AbsSourceAdapter(
            absApi = absApi,
            libraryApi = libraryApi,
            storytellerApi = storytellerApi,
        )

    private val storytellerApiNotCalled = StorytellerApi { _, _, _, _ -> error("should not be called") }
    private fun storytellerApiReturning(result: NetworkResult<String>) = StorytellerApi { _, _, _, _ -> result }

    private fun libsApiReturning(result: NetworkResult<List<com.riffle.core.network.NetworkLibrary>>) = object : AbsLibraryApi {
        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean) = result
        override suspend fun getLibraryItems(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkLibraryItem>> =
            throw NotImplementedError()
        override suspend fun getSeries(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkSeries>> =
            throw NotImplementedError()
        override suspend fun getCollections(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkCollection>> =
            throw NotImplementedError()
    }

    private val libsApiNotCalled = object : AbsLibraryApi {
        override suspend fun getLibraries(
            baseUrl: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkLibrary>> =
            error("should not be called")
        override suspend fun getLibraryItems(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkLibraryItem>> =
            error("should not be called")
        override suspend fun getSeries(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkSeries>> =
            error("should not be called")
        override suspend fun getCollections(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<com.riffle.core.network.NetworkCollection>> =
            error("should not be called")
    }

    // Settings renders sources as ABS → LocalFiles → Chitanka; the drawer source-switcher must
    // agree, and neither surface may reshuffle when the active source changes.
    @Test
    fun `observeAll orders sources by SourceType (ABS, LocalFiles, Chitanka) regardless of active`() = runTest {
        val abs1 = SourceEntity("abs-1", "https://abs-1", isActive = false, insecureConnectionAllowed = false, username = "a", type = "ABS")
        val abs2 = SourceEntity("abs-2", "https://abs-2", isActive = false, insecureConnectionAllowed = false, username = "b", type = "ABS")
        val local = SourceEntity("local", "content://local", isActive = false, insecureConnectionAllowed = false, username = "", type = "LOCAL_FILES")
        val chitanka = SourceEntity("chit", "https://chitanka.info", isActive = false, insecureConnectionAllowed = false, username = "", type = "CHITANKA")

        // Feed the DAO in an order that deliberately mixes types so any missing sort would show.
        val dao = fakeDao(chitanka, abs2, local, abs1)
        val repo = buildRepo(
            dao, fakeTokenStorage(), AbsApi { _, _, _, _ -> error("not called") }, storytellerApiNotCalled,
            fakeServerInfoApi, libsApiNotCalled, fakeLibraryDao(), fakeLibraryItemDao(),
            fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val idsInactive = repo.observeAll().first().map { it.id }
        assertEquals(listOf("abs-2", "abs-1", "local", "chit"), idsInactive)

        // Flipping active must NOT reshuffle the switcher order.
        dao.setActiveAtomic("chit")
        val idsAfterActive = repo.observeAll().first().map { it.id }
        assertEquals(idsInactive, idsAfterActive)
    }

    // The 4 tests below exercise the ABS authenticator directly (formerly they hit
    // SourceRepository.authenticate, which delegated here). The repo builder is still called so
    // the "persists nothing" assertions can inspect an untouched DAO/library table alongside the
    // auth result.
    @Test
    fun `authenticate success returns PendingSource with libraries and persists nothing`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Success(com.riffle.core.network.NetworkLoginUser("uid-1", "tok-xyz", "admin")) }
        val libsApi = libsApiReturning(
            NetworkResult.Success(
                listOf(
                    NetworkLibrary(id = "lib-1", name = "Books", mediaType = "book", audiobooksOnly = false),
                    NetworkLibrary(id = "lib-2", name = "Audiobooks", mediaType = "book", audiobooksOnly = false),
                    NetworkLibrary(id = "lib-3", name = "Podcasts", mediaType = "podcast", audiobooksOnly = false),
                )
            )
        )
        buildRepo(dao, tokens, absApi, storytellerApiNotCalled, fakeServerInfoApi, libsApi, libDao, fakeLibraryItemDao(), visibility, fakeFilesCleaner())
        val auth = buildAbsAuth(absApi, libsApi, storytellerApiNotCalled)
        val url = SourceUrl.parse("https://abs.example.com")!!

        val result = auth.authenticate(url, "admin", "pass", insecureAllowed = false, serverType = ServerType.AUDIOBOOKSHELF)

        assertTrue(result is AuthenticateResult.Success)
        val pending = (result as AuthenticateResult.Success).pending
        assertEquals("tok-xyz", pending.token)
        assertEquals(listOf("lib-1", "lib-2"), pending.libraries.map { it.id }) // podcast filtered out
        assertEquals(0, dao.allCount())
        assertNull(tokens.getToken("any"))
        assertTrue(libDao.allEntities().isEmpty())
    }

    @Test
    fun `authenticate wrong credentials surfaces message and persists nothing`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val auth = buildAbsAuth(absApi, libsApiNotCalled, storytellerApiNotCalled)

        val result = auth.authenticate(SourceUrl.parse("https://x")!!, "u", "p", false, ServerType.AUDIOBOOKSHELF)

        assertTrue(result is AuthenticateResult.WrongCredentials)
        // The unified classifier maps 401 → Auth; the authenticator surfaces a fixed user-facing message.
        assertTrue((result as AuthenticateResult.WrongCredentials).message.isNotBlank())
        assertEquals(0, dao.allCount())
    }

    @Test
    fun `authenticate library fetch failure surfaces LibraryFetchFailed and persists nothing`() = runTest {
        val tokens = fakeTokenStorage()
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Success(com.riffle.core.network.NetworkLoginUser("uid", "tok", "u")) }
        val cause = RuntimeException("boom")
        val libsApi = libsApiReturning(NetworkResult.Offline(cause))
        val auth = buildAbsAuth(absApi, libsApi, storytellerApiNotCalled)

        val result = auth.authenticate(SourceUrl.parse("https://x")!!, "u", "p", false, ServerType.AUDIOBOOKSHELF)

        assertTrue(result is AuthenticateResult.LibraryFetchFailed)
        assertSame(cause, (result as AuthenticateResult.LibraryFetchFailed).cause)
        assertNull(tokens.getToken("any"))
    }

    @Test
    fun `authenticate returns InsecureConnection when network signals self-signed`() = runTest {
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.InsecureConnection(InsecureConnectionType.SELF_SIGNED) }
        val auth = buildAbsAuth(absApi, libsApiNotCalled, storytellerApiNotCalled)

        val result = auth.authenticate(
            SourceUrl.parse("https://abs.example.com")!!,
            "admin",
            "pass",
            insecureAllowed = false,
            serverType = ServerType.AUDIOBOOKSHELF,
        )

        assertTrue(result is AuthenticateResult.InsecureConnection)
    }

    @Test
    fun `commit writes source token library cache and hidden ids together`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val url = SourceUrl.parse("https://abs.example.com")!!
        val pending = PendingSource(
            url = url,
            username = "admin", userId = "uid-1", token = "tok-xyz", password = "",
            insecureConnectionAllowed = false,
            libraries = listOf(
                Library("lib-1", "Books", "book", false),
                Library("lib-2", "Audiobooks", "book", false),
            ),
        )

        val result = repo.commit(pending, hiddenLibraryIds = setOf("lib-2"))

        assertTrue(result is CommitSourceResult.Success)
        val source = (result as CommitSourceResult.Success).source
        assertEquals(url, source.url)
        assertTrue(source.isActive) // first source becomes active
        assertEquals("tok-xyz", tokens.getToken(source.id))
        assertEquals(2, libDao.allEntities().size)
        assertEquals(setOf("lib-2"), visibility.hidden[source.id])
    }

    @Test
    fun `authenticate STORYTELLER returns PendingSource with synthetic Readaloud library and serverType STORYTELLER`() = runTest {
        val dao = fakeDao()
        val absApi = AbsApi { _, _, _, _ -> error("ABS auth must not be called for Storyteller") }
        val storyteller = storytellerApiReturning(NetworkResult.Success("tok-st"))
        val auth = buildAbsAuth(absApi, libsApiNotCalled, storyteller)

        val result = auth.authenticate(
            SourceUrl.parse("http://media-source:8001")!!, "plamen", "pw", insecureAllowed = false,
            serverType = ServerType.STORYTELLER_SERVICE,
        )

        assertTrue(result is AuthenticateResult.Success)
        val pending = (result as AuthenticateResult.Success).pending
        assertEquals("tok-st", pending.token)
        assertEquals(ServerType.STORYTELLER_SERVICE, pending.serverType)
        // Storyteller contributes no browsable Library (ADR 0032) — the namespace row is created
        // at commit time, not surfaced as a pending library.
        assertTrue(pending.libraries.isEmpty())
        assertEquals(0, dao.allCount())
    }

    @Test
    fun `authenticate STORYTELLER wrong credentials surfaces WrongCredentials`() = runTest {
        val absApi = AbsApi { _, _, _, _ -> error("ABS auth must not be called for Storyteller") }
        val storyteller = storytellerApiReturning(NetworkResult.Auth)
        val auth = buildAbsAuth(absApi, libsApiNotCalled, storyteller)

        val result = auth.authenticate(
            SourceUrl.parse("http://media-source:8001")!!, "plamen", "wrong", insecureAllowed = false,
            serverType = ServerType.STORYTELLER_SERVICE,
        )

        assertTrue(result is AuthenticateResult.WrongCredentials)
    }

    @Test
    fun `two Storyteller services commit independently, each with their own Readaloud library row`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val storyteller = storytellerApiReturning(NetworkResult.Success("tok-st"))
        val repo =
            buildRepo(dao, tokens, absApi, storyteller, fakeServerInfoApi, libsApiNotCalled, libDao, fakeLibraryItemDao(), visibility, fakeFilesCleaner())

        val pendingA = PendingSource(
            url = SourceUrl.parse("http://media-source:8001")!!,
            username = "plamen", userId = "", token = "tok-A", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            serverType = ServerType.STORYTELLER_SERVICE,
        )
        val pendingB = PendingSource(
            url = SourceUrl.parse("https://readalouds.example.com")!!,
            username = "plamen", userId = "", token = "tok-B", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            serverType = ServerType.STORYTELLER_SERVICE,
        )

        val resultA = repo.commit(pendingA, hiddenLibraryIds = emptySet())
        val resultB = repo.commit(pendingB, hiddenLibraryIds = emptySet())

        assertTrue(resultA is CommitSourceResult.Success)
        assertTrue(resultB is CommitSourceResult.Success)
        val serverA = (resultA as CommitSourceResult.Success).source
        val serverB = (resultB as CommitSourceResult.Success).source

        assertEquals(2, dao.allCount())
        assertEquals(ServerType.STORYTELLER_SERVICE, serverA.serverType)
        assertEquals(ServerType.STORYTELLER_SERVICE, serverB.serverType)
        // Each source gets its own Readaloud library row with a distinct source-scoped id —
        // the disambiguation requested in #34's acceptance criterion. The library name itself
        // remains the working "Readalouds" label; the active-source context (drawer header /
        // Source Switcher) surfaces which source you're viewing.
        val libs = libDao.allEntities()
        assertEquals(2, libs.size)
        val libA = libs.single { it.sourceId == serverA.id }
        val libB = libs.single { it.sourceId == serverB.id }
        assertEquals(SourceRepositoryImpl.readaloudLibraryId(serverA.id), libA.id)
        assertEquals(SourceRepositoryImpl.readaloudLibraryId(serverB.id), libB.id)
        assertTrue("Readaloud library ids must be distinct across servers", libA.id != libB.id)
        assertEquals("readaloud", libA.mediaType)
        assertEquals("readaloud", libB.mediaType)
    }

    @Test
    fun `commit Storyteller pending materialises Readaloud library with source-scoped id`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val pending = PendingSource(
            url = SourceUrl.parse("http://media-source:8001")!!,
            username = "plamen", userId = "", token = "tok-st", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            serverType = ServerType.STORYTELLER_SERVICE,
        )

        val result = repo.commit(pending, hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        val source = (result as CommitSourceResult.Success).source
        val lib = libDao.allEntities().single()
        assertEquals(SourceRepositoryImpl.readaloudLibraryId(source.id), lib.id)
        assertEquals("readaloud", lib.mediaType)
        assertEquals(source.id, lib.sourceId)
    }

    @Test
    fun `commit Storyteller source is never marked active even when no source is active`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val pending = PendingSource(
            url = SourceUrl.parse("http://media-source:8001")!!,
            username = "plamen", userId = "", token = "tok-st", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            serverType = ServerType.STORYTELLER_SERVICE,
        )

        val result = repo.commit(pending, hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        // Storyteller is a Settings-only readaloud backend (ADR 0032) — it must never become the
        // active browsable Source, even when it is the first source added.
        assertFalse((result as CommitSourceResult.Success).source.isActive)
        assertEquals(null, dao.getActive())
    }

    @Test
    fun `commit persists serverType STORYTELLER and round-trips it`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val pending = PendingSource(
            url = SourceUrl.parse("http://media-source:8001")!!,
            username = "plamen", userId = "uid-1", token = "tok-st", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
        )

        val result = repo.commit(pending, hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        val source = (result as CommitSourceResult.Success).source
        assertEquals(com.riffle.core.models.ServerType.STORYTELLER_SERVICE, source.serverType)
    }

    // Pre-refactor SourceRepositoryImpl.commit hard-coded `SourceEntity.type = "ABS"` for every
    // committed source. The credentialed-source refactor (issue #526) fixed that by reading
    // pending.sourceType. A future Komga source will pass its own SourceType through PendingSource
    // and expect the persisted row to carry it — asserting that here so a regression would flip red.
    @Test
    fun `commit stamps SourceEntity type from pending sourceType, not hard-coded ABS`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        // Stand-in for a hypothetical Komga PendingSource — SourceType.CHITANKA is a convenient
        // non-ABS enum value that already exists in the domain. The point is that the persisted
        // row echoes back whatever SourceType the caller supplied, not the pre-refactor "ABS"
        // literal.
        val pending = PendingSource(
            url = SourceUrl.parse("https://example.invalid")!!,
            username = "u", userId = "uid", token = "t", password = "",
            insecureConnectionAllowed = false,
            libraries = emptyList(),
            sourceType = com.riffle.core.models.SourceType.CHITANKA,
        )

        val result = repo.commit(pending, hiddenLibraryIds = emptySet())

        assertTrue(result is CommitSourceResult.Success)
        val source = (result as CommitSourceResult.Success).source
        assertEquals(com.riffle.core.models.SourceType.CHITANKA, source.type)
        // And it round-trips through the DAO so subsequent reads pick up the correct type.
        assertEquals("CHITANKA", dao.getById(source.id)?.type)
    }

    @Test
    fun `remove deletes source entity and token`() = runTest {
        val entity = SourceEntity("srv-1", "https://abs.example.com", true, false, username = "")
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage()
        tokens.tokens["srv-1"] = "tok"
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val repo = buildRepo(
            dao,
            tokens,
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )
        repo.remove("srv-1")
        assertEquals(listOf("srv-1"), dao.graphDeletedSourceIds)
        assertTrue("token not deleted", tokens.tokens.isEmpty())
        assertNull("entity not deleted from store", dao.getActive())
    }

    @Test
    fun `commit persists the user-entered password alongside the token`() = runTest {
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val pending = PendingSource(
            url = SourceUrl.parse("https://abs.example.com")!!,
            username = "admin", userId = "uid-1", token = "tok-xyz", password = "hunter2",
            insecureConnectionAllowed = false,
            libraries = listOf(Library("lib-1", "Books", "book", false)),
        )

        val result = repo.commit(pending, hiddenLibraryIds = emptySet())
        assertTrue(result is CommitSourceResult.Success)
        val id = (result as CommitSourceResult.Success).source.id
        assertEquals("hunter2", tokens.getPassword(id))
    }

    @Test
    fun `remove also deletes the stored password`() = runTest {
        val entity = SourceEntity("srv-1", "https://abs.example.com", true, false, username = "")
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage()
        tokens.tokens["srv-1"] = "tok"
        tokens.passwords["srv-1"] = "hunter2"
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val repo = buildRepo(
            dao,
            tokens,
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )
        repo.remove("srv-1")
        assertTrue("password not deleted", tokens.passwords.isEmpty())
    }

    @Test
    fun `remove deletes the source's downloaded and cached files on disk`() = runTest {
        val entity = SourceEntity("srv-1", "https://abs.example.com", true, false, username = "")
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage()
        tokens.tokens["srv-1"] = "tok"
        val cleaner = fakeFilesCleaner()
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val repo = buildRepo(
            dao,
            tokens,
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            cleaner,
        )

        repo.remove("srv-1")

        assertEquals("on-disk files not cleaned for the removed source", listOf("srv-1"), cleaner.cleanedServerIds)
    }

    @Test
    fun `remove delegates Storyteller source Room cleanup to source graph delete`() = runTest {
        val entity = SourceEntity("st-1", "http://media-source:8001", true, false, username = "plamen", serverType = "STORYTELLER_SERVICE")
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage()
        tokens.tokens["st-1"] = "tok-st"
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo = buildRepo(
            dao,
            tokens,
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )

        repo.remove("st-1")

        assertEquals(listOf("st-1"), dao.graphDeletedSourceIds)
        assertEquals("source entity not deleted", 0, dao.allCount())
        assertTrue("token not deleted", tokens.tokens.isEmpty())
    }

    @Test
    fun `remove delegates ABS source Room cleanup to source graph delete`() = runTest {
        val entity = SourceEntity("abs-1", "https://abs.example.com", true, false, username = "u")
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage()
        tokens.tokens["abs-1"] = "tok"
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo = buildRepo(
            dao,
            tokens,
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )

        repo.remove("abs-1")

        assertEquals(listOf("abs-1"), dao.graphDeletedSourceIds)
        assertEquals(0, dao.allCount())
    }

    @Test
    fun `setActive changes active source`() = runTest {
        val e1 = SourceEntity("s1", "https://one.example.com", true, false, username = "")
        val e2 = SourceEntity("s2", "https://two.example.com", false, false, username = "")
        val dao = fakeDao(e1, e2)
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val repo = buildRepo(
            dao,
            fakeTokenStorage(),
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )
        repo.setActive("s2")
        assertEquals("s2", dao.getActive()?.id)
    }

    @Test
    fun `setActive ignores a Storyteller source so it never becomes the active browsable source`() = runTest {
        val abs = SourceEntity("abs", "https://abs.example.com", true, false, username = "")
        val st = SourceEntity("st", "http://media-source:8001", false, false, username = "", serverType = ServerType.STORYTELLER_SERVICE.name)
        val dao = fakeDao(abs, st)
        val absApi = AbsApi { _, _, _, _ -> NetworkResult.Auth }
        val repo = buildRepo(
            dao,
            fakeTokenStorage(),
            absApi,
            storytellerApiNotCalled,
            fakeServerInfoApi,
            libsApiNotCalled,
            fakeLibraryDao(),
            fakeLibraryItemDao(),
            fakeVisibilityStore(),
            fakeFilesCleaner(),
        )

        repo.setActive("st")

        // ADR 0032: a Storyteller Source is a Settings-only readaloud backend and can never be the
        // active browsable Source — the previously active ABS source stays active.
        assertEquals("abs", dao.getActive()?.id)
    }

    // ===== absUserId (annotation-sync cross-device namespace) =====

    @Test
    fun `commit ABS source persists pending userId as absUserId so annotation sync can namespace files`() = runTest {
        // The original WebDAV annotation-sync bug: device A and device B both add the same ABS
        // source, get different randomly-minted local servers.id values, and their WebDAV paths
        // (keyed on servers.id) never overlap — neither sees the other's files. Fix: persist the
        // ABS-side stable user.id at commit time and use it as the WebDAV path namespace.
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val result = repo.commit(
            PendingSource(
                url = SourceUrl.parse("https://abs.example.com")!!,
                username = "admin", userId = "abs-user-uuid-shared", token = "tok", password = "",
                insecureConnectionAllowed = false,
                libraries = emptyList(),
            ),
            hiddenLibraryIds = emptySet(),
        )

        assertTrue(result is CommitSourceResult.Success)
        val source = (result as CommitSourceResult.Success).source
        assertEquals("abs-user-uuid-shared", source.absUserId)
        // And it round-trips through the DAO so subsequent reads pick it up without a fetch.
        assertEquals("abs-user-uuid-shared", dao.getById(source.id)?.absUserId)
    }

    @Test
    fun `commit Storyteller source leaves absUserId null — annotations live on ABS, not Storyteller`() = runTest {
        // Storyteller's auth response carries no user id (auth is username + token). Annotations
        // are ABS-side only (ADR 0028), so a Storyteller source has nothing to namespace.
        val dao = fakeDao()
        val tokens = fakeTokenStorage()
        val libDao = fakeLibraryDao()
        val visibility = fakeVisibilityStore()
        val absApi = AbsApi { _, _, _, _ -> error("not called") }
        val repo =
            buildRepo(
                dao,
                tokens,
                absApi,
                storytellerApiNotCalled,
                fakeServerInfoApi,
                libsApiNotCalled,
                libDao,
                fakeLibraryItemDao(),
                visibility,
                fakeFilesCleaner(),
            )

        val result = repo.commit(
            PendingSource(
                url = SourceUrl.parse("http://media-source:8001")!!,
                username = "plamen", userId = "", token = "tok-st", password = "",
                insecureConnectionAllowed = false,
                libraries = emptyList(),
                serverType = ServerType.STORYTELLER_SERVICE,
            ),
            hiddenLibraryIds = emptySet(),
        )

        assertTrue(result is CommitSourceResult.Success)
        assertEquals(null, (result as CommitSourceResult.Success).source.absUserId)
    }

    @Test
    fun `ensureSyncNamespace returns the persisted value without hitting the network`() = runTest {
        val entity = SourceEntity("abs-1", "https://abs.example.com", true, false, username = "u", absUserId = "persisted-user-id")
        val infoApi = RecordingServerInfoApi(userId = "should-not-be-called")
        val repo = buildRepo(
            fakeDao(entity), fakeTokenStorage(), AbsApi { _, _, _, _ -> error("not called") },
            storytellerApiNotCalled, infoApi, libsApiNotCalled,
            fakeLibraryDao(), fakeLibraryItemDao(), fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val result = repo.ensureSyncNamespace("abs-1")

        assertEquals(
            com.riffle.core.domain.SyncNamespace.Configured(
                "${com.riffle.core.domain.AbsWebSourceDescriptor.ABS_NAMESPACE_PREFIX}persisted-user-id",
            ),
            result,
        )
        assertEquals("must not /api/me when value is already cached", 0, infoApi.getCurrentUserIdCalls)
    }

    @Test
    fun `ensureSyncNamespace backfills a null column from api me and persists it`() = runTest {
        // Legacy row added before the absUserId column existed. The first sync attempt fetches
        // /api/me via the ABS resolver, persists the result, and subsequent calls are cache hits.
        val entity = SourceEntity("abs-legacy", "https://abs.example.com", true, false, username = "u", absUserId = null)
        val dao = fakeDao(entity)
        val tokens = fakeTokenStorage().also { it.tokens["abs-legacy"] = "tok-cached" }
        val infoApi = RecordingServerInfoApi(userId = "fetched-user-id")
        val repo = buildRepo(
            dao, tokens, AbsApi { _, _, _, _ -> error("not called") },
            storytellerApiNotCalled, infoApi, libsApiNotCalled,
            fakeLibraryDao(), fakeLibraryItemDao(), fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val first = repo.ensureSyncNamespace("abs-legacy")
        val second = repo.ensureSyncNamespace("abs-legacy")

        val expected = com.riffle.core.domain.SyncNamespace.Configured(
            "${com.riffle.core.domain.AbsWebSourceDescriptor.ABS_NAMESPACE_PREFIX}fetched-user-id",
        )
        assertEquals(expected, first)
        assertEquals(expected, second)
        // Persisted, so the second call is a DAO read — not a second network round-trip.
        assertEquals(1, infoApi.getCurrentUserIdCalls)
        assertEquals("fetched-user-id", dao.getById("abs-legacy")?.absUserId)
    }

    @Test
    fun `ensureSyncNamespace returns PendingRemoteId when api me fails so callers skip sync instead of breaking`() = runTest {
        val entity = SourceEntity("abs-1", "https://abs.example.com", true, false, username = "u", absUserId = null)
        val tokens = fakeTokenStorage().also { it.tokens["abs-1"] = "tok" }
        val infoApi = RecordingServerInfoApi(userId = null) // simulates offline / 5xx / parse error
        val repo = buildRepo(
            fakeDao(entity), tokens, AbsApi { _, _, _, _ -> error("not called") },
            storytellerApiNotCalled, infoApi, libsApiNotCalled,
            fakeLibraryDao(), fakeLibraryItemDao(), fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val result = repo.ensureSyncNamespace("abs-1")

        assertEquals(
            "sync must skip silently — local DB stays the source of truth",
            com.riffle.core.domain.SyncNamespace.PendingRemoteId,
            result,
        )
    }

    @Test
    fun `ensureSyncNamespace returns LocalOnly for a Storyteller source without fetching api me`() = runTest {
        val entity = SourceEntity("st-1", "http://media-source:8001", false, false, username = "u", serverType = ServerType.STORYTELLER_SERVICE.name)
        val infoApi = RecordingServerInfoApi(userId = "should-not-be-called")
        val repo = buildRepo(
            fakeDao(entity), fakeTokenStorage(), AbsApi { _, _, _, _ -> error("not called") },
            storytellerApiNotCalled, infoApi, libsApiNotCalled,
            fakeLibraryDao(), fakeLibraryItemDao(), fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val result = repo.ensureSyncNamespace("st-1")

        assertTrue(
            "Storyteller resolves to LocalOnly via the descriptor — no network probe runs",
            result is com.riffle.core.domain.SyncNamespace.LocalOnly,
        )
        assertEquals(0, infoApi.getCurrentUserIdCalls)
    }

    @Test
    fun `ensureSyncNamespace returns LocalOnly for an unknown source id`() = runTest {
        val repo = buildRepo(
            fakeDao(), fakeTokenStorage(), AbsApi { _, _, _, _ -> error("not called") },
            storytellerApiNotCalled, fakeServerInfoApi, libsApiNotCalled,
            fakeLibraryDao(), fakeLibraryItemDao(), fakeVisibilityStore(), fakeFilesCleaner(),
        )

        val result = repo.ensureSyncNamespace("does-not-exist")

        assertTrue(result is com.riffle.core.domain.SyncNamespace.LocalOnly)
    }
}
