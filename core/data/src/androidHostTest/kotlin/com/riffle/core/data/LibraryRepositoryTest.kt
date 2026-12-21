package com.riffle.core.data

import com.riffle.core.database.CollectionDao
import com.riffle.core.database.CollectionEntity
import com.riffle.core.database.CollectionItemEntity
import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryEntity
import com.riffle.core.database.LibraryItemEntity
import com.riffle.core.database.SeriesDao
import com.riffle.core.database.SeriesEntity
import com.riffle.core.database.SeriesItemEntity
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.NetworkCollection
import com.riffle.core.network.NetworkLibrary
import com.riffle.core.network.NetworkLibraryItem
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.NetworkSeries
import com.riffle.core.network.NetworkSeriesItem
import com.riffle.core.network.NetworkUserMediaProgress
import com.riffle.core.sync.DirtyProgressLedger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LibraryRepositoryTest {

    private val fakeServerRepository = object : SourceRepository {
        private val backing = MutableStateFlow<List<Source>>(emptyList())
        var activeServer: Source?
            get() = backing.value.firstOrNull { it.isActive }
            set(value) {
                backing.value = listOfNotNull(value)
            }
        fun setServers(servers: List<Source>) {
            backing.value = servers
        }
        override fun observeAll() = backing
        override suspend fun getActive() = backing.value.firstOrNull { it.isActive }
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
            CommitSourceResult.Failure(IOException())
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private val fakeTokenStorage = object : TokenStorage {
        val tokens = mutableMapOf<String, String>()
        override suspend fun saveToken(sourceId: String, token: String) {
            tokens[sourceId] = token
        }
        override suspend fun getToken(sourceId: String) = tokens[sourceId]
        override suspend fun deleteToken(sourceId: String) {
            tokens.remove(sourceId)
        }
    }

    private class FakeLibraryDao : LibraryDao {
        val upserted = mutableListOf<LibraryEntity>()
        private val roomData = mutableMapOf<String, MutableStateFlow<List<LibraryEntity>>>()

        fun seedData(sourceId: String, entities: List<LibraryEntity>) {
            roomData.getOrPut(sourceId) { MutableStateFlow(emptyList()) }.value = entities
        }

        override fun observeBySourceId(sourceId: String): Flow<List<LibraryEntity>> =
            roomData.getOrPut(sourceId) { MutableStateFlow(emptyList()) }

        override suspend fun libraryIdsForSource(sourceId: String): List<String> =
            roomData[sourceId]?.value.orEmpty().map { it.id }

        override suspend fun getById(sourceId: String, libraryId: String): LibraryEntity? =
            roomData[sourceId]?.value.orEmpty().firstOrNull { it.id == libraryId }

        override suspend fun upsertAll(libraries: List<LibraryEntity>) {
            upserted.addAll(libraries)
            libraries.groupBy { it.sourceId }.forEach { (sourceId, items) ->
                roomData.getOrPut(sourceId) { MutableStateFlow(emptyList()) }.value = items
            }
        }

        override suspend fun deleteBySourceId(sourceId: String) {
            roomData[sourceId]?.value = emptyList()
        }

        override suspend fun deleteById(sourceId: String, libraryId: String) {
            val flow = roomData[sourceId] ?: return
            flow.value = flow.value.filterNot { it.id == libraryId }
        }

        override suspend fun setUnsupported(sourceId: String, libraryId: String, isUnsupported: Boolean) {
            val flow = roomData[sourceId] ?: return
            flow.value = flow.value.map { if (it.id == libraryId) it.copy(isUnsupported = isUnsupported) else it }
        }
    }

    private class FakeSeriesDao : SeriesDao {
        val upsertedSeries = mutableListOf<SeriesEntity>()
        val upsertedItems = mutableListOf<SeriesItemEntity>()
        private val seriesData = mutableMapOf<String, MutableStateFlow<List<SeriesEntity>>>()
        private val itemData = mutableMapOf<String, MutableStateFlow<List<LibraryItemEntity>>>()

        override fun observeByLibraryId(libraryId: String): Flow<List<SeriesEntity>> =
            seriesData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }

        override fun observeItemsBySeriesId(sourceId: String, seriesId: String): Flow<List<LibraryItemEntity>> =
            itemData.getOrPut(seriesId) { MutableStateFlow(emptyList()) }

        override suspend fun findSeriesIdForItem(sourceId: String, itemId: String): String? = null

        private val continueSeriesData = mutableMapOf<String, MutableStateFlow<List<LibraryItemEntity>>>()

        override fun observeContinueSeriesItems(sourceId: String, libraryId: String): Flow<List<LibraryItemEntity>> =
            continueSeriesData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }

        fun seedContinueSeriesItems(libraryId: String, items: List<LibraryItemEntity>) {
            continueSeriesData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }.value = items
        }

        override suspend fun upsertAll(series: List<SeriesEntity>) {
            upsertedSeries.addAll(series)
            series.groupBy { it.libraryId }.forEach { (libraryId, list) ->
                seriesData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }.value = list
            }
        }

        override suspend fun upsertAllItems(items: List<SeriesItemEntity>) {
            upsertedItems.addAll(items)
        }

        override suspend fun deleteByLibraryId(libraryId: String) {
            seriesData[libraryId]?.value = emptyList()
        }

        override suspend fun deleteItemsByLibraryId(libraryId: String) {}

        override fun observeContinueSeriesAllSources(): Flow<List<LibraryItemEntity>> =
            MutableStateFlow(emptyList())

        fun seedItems(seriesId: String, items: List<LibraryItemEntity>) {
            itemData.getOrPut(seriesId) { MutableStateFlow(emptyList()) }.value = items
        }
    }

    private class FakeCollectionDao : CollectionDao {
        val upsertedCollections = mutableListOf<CollectionEntity>()
        val upsertedItems = mutableListOf<CollectionItemEntity>()
        private val collectionData = mutableMapOf<String, MutableStateFlow<List<CollectionEntity>>>()
        private val itemData = mutableMapOf<String, MutableStateFlow<List<LibraryItemEntity>>>()

        override fun observeByLibraryId(libraryId: String): Flow<List<CollectionEntity>> =
            collectionData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }

        override fun observeItemsByCollectionId(sourceId: String, collectionId: String): Flow<List<LibraryItemEntity>> =
            itemData.getOrPut(collectionId) { MutableStateFlow(emptyList()) }

        override suspend fun upsertAll(collections: List<CollectionEntity>) {
            upsertedCollections.addAll(collections)
            collections.groupBy { it.libraryId }.forEach { (libraryId, list) ->
                collectionData.getOrPut(libraryId) { MutableStateFlow(emptyList()) }.value = list
            }
        }

        override suspend fun upsertAllItems(items: List<CollectionItemEntity>) {
            upsertedItems.addAll(items)
        }

        override suspend fun deleteByLibraryId(libraryId: String) {
            collectionData[libraryId]?.value = emptyList()
        }

        override suspend fun deleteItemsByLibraryId(libraryId: String) {}

        fun seedItems(collectionId: String, items: List<LibraryItemEntity>) {
            itemData.getOrPut(collectionId) { MutableStateFlow(emptyList()) }.value = items
        }
    }

    /** In-memory [DirtyProgressLedger] whose "dirty ebook" set can be seeded per test to model
     *  a pending offline reader-close save without wiring the real position DAOs. */
    internal class FakeDirtyProgressLedger(
        val ebookDirty: MutableMap<String, MutableList<String>> = mutableMapOf(),
        val audioDirty: MutableMap<String, MutableList<String>> = mutableMapOf(),
    ) : DirtyProgressLedger {
        override suspend fun serversWithDirty(): List<String> =
            (ebookDirty.keys + audioDirty.keys).toList().distinct()
        override suspend fun dirtyEbookItems(sourceId: String): List<String> =
            ebookDirty[sourceId].orEmpty()
        override suspend fun dirtyAudioItems(sourceId: String): List<String> =
            audioDirty[sourceId].orEmpty()
    }

    private fun makeRepo(
        libraryDao: FakeLibraryDao = FakeLibraryDao(),
        libraryItemDao: FakeLibraryItemDao = FakeLibraryItemDao(),
        seriesDao: FakeSeriesDao = FakeSeriesDao(),
        collectionDao: FakeCollectionDao = FakeCollectionDao(),
        dirtyProgressLedger: DirtyProgressLedger = FakeDirtyProgressLedger(),
        api: AbsLibraryApi = object : AbsLibraryApi {
            override suspend fun getLibraries(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<com.riffle.core.network.NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<com.riffle.core.network.NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<com.riffle.core.network.NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<com.riffle.core.network.NetworkCollection>> =
                NetworkResult.Success(emptyList())
        },
        sessionApi: com.riffle.core.network.AbsSessionApi = NoopAbsSessionApi,
        sourceAuthState: com.riffle.core.domain.SourceAuthState = com.riffle.core.domain.SourceAuthState(),
    ) = LibraryRepositoryImpl(
        InlineCatalogRegistry(
            testAbsCatalog(
                libraryApi = api,
                sessionApi = sessionApi,
                baseUrl = fakeServerRepository.activeServer?.url?.value ?: "http://abs",
            )
        ),
        libraryDao, libraryItemDao, seriesDao, collectionDao,
        fakeServerRepository, com.riffle.core.domain.TestClock(),
        com.riffle.core.logging.RecordingLogger(),
        dirtyProgressLedger,
        sourceAuthState,
    )

    private fun authFailingApi() = object : AbsLibraryApi {
        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
            NetworkResult.Auth
        override suspend fun getLibraryItems(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<NetworkLibraryItem>> = NetworkResult.Auth
        override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
            NetworkResult.Auth
        override suspend fun getCollections(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<List<NetworkCollection>> = NetworkResult.Auth
    }

    private fun activeServer(id: String = "s1") = Source(
        id = id,
        url = SourceUrl.parse("https://abs.example.com")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "",
    )

    // ── refreshLibraries ─────────────────────────────────────────────────────

    @Test
    fun `refreshLibraries filters non-book libraries`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibrary("lib-1", "Books", "book", audiobooksOnly = false),
                        NetworkLibrary("lib-2", "Audiobooks", "book", audiobooksOnly = true),
                        NetworkLibrary("lib-3", "Podcasts", "podcast", audiobooksOnly = false),
                    )
                )
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryDao = dao, api = api).refreshLibraries()
        assertEquals(2, dao.upserted.size)
        assertTrue(dao.upserted.all { it.mediaType == "book" })
    }

    @Test
    fun `refreshLibraries caches to Room with correct sourceId`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(listOf(NetworkLibrary("lib-1", "Books", "book", audiobooksOnly = false)))
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryDao = dao, api = api).refreshLibraries()
        assertEquals("s1", dao.upserted[0].sourceId)
    }

    @Test
    fun `refreshLibraries returns NetworkError when network fails`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Offline(IOException("timeout"))
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        val result = makeRepo(api = api).refreshLibraries()
        assertTrue(result is LibraryRefreshResult.NetworkError)
    }

    @Test
    fun `refreshLibraries returns NoActiveServer when no source configured`() = runTest {
        fakeServerRepository.activeServer = null
        val result = makeRepo().refreshLibraries()
        assertTrue(result is LibraryRefreshResult.NoActiveServer)
    }

    @Test
    fun `refreshLibraries marks source needing reauth on Auth failure`() = runTest {
        // ABS 3 invalidated legacy tokens: the stored token 401s, the catalog surfaces
        // CatalogException.Auth, and the repository must mark the source so the library shows a
        // re-auth banner instead of a spurious "offline".
        fakeServerRepository.activeServer = activeServer()
        val authState = com.riffle.core.domain.SourceAuthState()
        val api = authFailingApi()
        makeRepo(api = api, sourceAuthState = authState).refreshLibraries()
        assertTrue("an Auth failure must mark the source needing reauth", authState.needsReauth("s1"))
    }

    @Test
    fun `refreshLibraries clears reauth mark on success`() = runTest {
        // Re-login triggers a successful refresh, which must clear the banner.
        fakeServerRepository.activeServer = activeServer()
        val authState = com.riffle.core.domain.SourceAuthState()
        authState.markNeedsReauth("s1")
        makeRepo(sourceAuthState = authState).refreshLibraries()
        assertFalse("a successful refresh must clear the reauth mark", authState.needsReauth("s1"))
    }

    @Test
    fun `refreshLibraries does not mark reauth on a plain network error`() = runTest {
        // A timeout is genuinely offline, not an expired token — it must not trigger the banner.
        fakeServerRepository.activeServer = activeServer()
        val authState = com.riffle.core.domain.SourceAuthState()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Offline(IOException("timeout"))
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> = NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> = NetworkResult.Success(emptyList())
        }
        makeRepo(api = api, sourceAuthState = authState).refreshLibraries()
        assertFalse("a plain network error must not mark the source needing reauth", authState.needsReauth("s1"))
    }

    // ── observeLibraries ─────────────────────────────────────────────────────

    @Test
    fun `observeLibraries emits from Room for active source`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryDao()
        dao.seedData("s1", listOf(LibraryEntity("lib-1", "Books", "book", "s1")))
        val result = makeRepo(libraryDao = dao).observeLibraries().first()
        assertEquals(1, result.size)
        assertEquals("lib-1", result[0].id)
    }

    @Test
    fun `observeLibraries emits empty list when no active source`() = runTest {
        fakeServerRepository.activeServer = null
        val result = makeRepo().observeLibraries().first()
        assertTrue(result.isEmpty())
    }

    // ── refreshLibraryItems ───────────────────────────────────────────────────

    @Test
    fun `refreshLibraryItems marks source needing reauth on Auth failure`() = runTest {
        // The browse sweep hits an expired token (ABS 3): the catalog surfaces CatalogException.Auth
        // and the repository must mark the source so the re-auth banner shows.
        fakeServerRepository.activeServer = activeServer()
        val authState = com.riffle.core.domain.SourceAuthState()
        makeRepo(api = authFailingApi(), sourceAuthState = authState).refreshLibraryItems("lib-1")
        assertTrue("an Auth failure during item refresh must mark the source needing reauth", authState.needsReauth("s1"))
    }

    @Test
    fun `refreshLibraryItems clears reauth mark on success`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val authState = com.riffle.core.domain.SourceAuthState()
        authState.markNeedsReauth("s1")
        makeRepo(sourceAuthState = authState).refreshLibraryItems("lib-1")
        assertFalse("a successful item refresh must clear the reauth mark", authState.needsReauth("s1"))
    }

    @Test
    fun `refreshLibraryItems caches items to Room`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.42f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        val items = dao.itemsFor("lib-1")
        assertEquals(1, items.size)
        assertEquals("item-1", items[0].id)
        assertEquals(0.42f, items[0].readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems deduplicates items with same title`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.5f, ebookFormat = EbookFormat.Epub),
                        NetworkLibraryItem("item-2", "lib-1", "my book", "Author A", 0.5f, ebookFormat = EbookFormat.Epub),
                        NetworkLibraryItem("item-3", "lib-1", "Other Book", "Author B", 0f, ebookFormat = EbookFormat.Epub),
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(2, dao.itemsFor("lib-1").size)
    }

    @Test
    fun `refreshLibraryItems lifts lastOpenedAt from source mediaProgress when newer than local`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.4f, lastOpenedAt = 1_000L, addedAt = 0L),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.4f, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.4f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(5_000L, dao.itemsFor("lib-1").first { it.id == "item-1" }.lastOpenedAt)
    }

    @Test
    fun `refreshLibraryItems keeps local lastOpenedAt when newer than source mediaProgress`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.4f, lastOpenedAt = 9_000L, addedAt = 0L),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.4f, lastUpdate = 1_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.4f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(9_000L, dao.itemsFor("lib-1").first { it.id == "item-1" }.lastOpenedAt)
    }

    @Test
    fun `refreshLibraryItems keeps local readingProgress when the position row is locally dirty`() = runTest {
        // Reproduces the offline-read regression: local has 0.75 from an offline reader-close that
        // hasn't yet been pushed to the server (so `reading_positions` for this item is dirty per
        // ADR 0036). The library refresh MUST NOT overwrite the pending local edit — the ADR-0036
        // sweep will resolve it and mirror the final fraction via UiProgressSink. This supersedes
        // the older `lastOpenedAt == null` gate; the definitive "pending local edit" signal is a
        // dirty position row, not "was ever opened".
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.75f, addedAt = 0L),
            )
        )
        val ledger = FakeDirtyProgressLedger(ebookDirty = mutableMapOf("s1" to mutableListOf("item-1")))
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.42f, lastUpdate = 1_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.42f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api, dirtyProgressLedger = ledger).refreshLibraryItems("lib-1")
        assertEquals(0.75f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems adopts server readingProgress on a subsequent refresh for a row never opened locally (#528)`() = runTest {
        // Regression: a Komga row was inserted with readingProgress=0 because the first
        // pullAllProgress missed it (network flake, race, or the server only started tracking
        // progress after install). Because updateMetadata preserves readingProgress, later
        // refreshes never fixed it and the book was invisibly absent from "In Progress". A row
        // that has never been opened locally (readingProgress=0 AND lastOpenedAt=null) must adopt
        // the server value on the next refresh that supplies one.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Book", "A", null, 0f, addedAt = 0L),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.18f, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.18f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems adopts server readingProgress on a previously-opened locally-clean row`() = runTest {
        // Direct regression for the "progress sync doesn't refresh the library UI" bug: a book
        // was previously opened locally (lastOpenedAt set) but the local edit was long since
        // pushed and cleaned — position row is NOT dirty. Server progress advanced on another
        // device to 0.42. The library grid / detail view read `library_items.readingProgress`;
        // without this adoption, the blue bar and % stay stale (at the old value or 0) until
        // the user reopens the book on this device. The older `lastOpenedAt == null` gate was
        // the wrong proxy for "protect a pending local edit" — "was opened" ≠ "has pending edit".
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Book", "A", null, 0f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.42f, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.42f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems keeps local readingProgress when position row is dirty even on previously-opened row`() = runTest {
        // Combined boundary: previously-opened + non-zero local + pending offline edit. The dirty
        // ledger flag is the gate — the library refresh must not clobber 0.75f, and the sweep
        // will later push it and mirror the final value.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Book", "A", null, 0.75f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val ledger = FakeDirtyProgressLedger(ebookDirty = mutableMapOf("s1" to mutableListOf("item-1")))
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.42f, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0.42f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api, dirtyProgressLedger = ledger).refreshLibraryItems("lib-1")
        assertEquals(0.75f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems keeps local readingProgress when position row is dirty via AUDIO`() = runTest {
        // Same invariant, audio side: a dirty audiobook_positions row for this item must also
        // gate off the ebookProgress adoption, because they're the same "activity" per ADR 0035
        // and either dimension being pending push means the library refresh must defer.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Book", "A", null, 0.75f, addedAt = 0L),
            )
        )
        val ledger = FakeDirtyProgressLedger(audioDirty = mutableMapOf("s1" to mutableListOf("item-1")))
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.42f, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0.42f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api, dirtyProgressLedger = ledger).refreshLibraryItems("lib-1")
        assertEquals(0.75f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems derives the audio fraction instead of clobbering with the stored scalar`() = runTest {
        // Regression for the "progress bar jumps back and forth on detail open/close" bug: an
        // audio-dimension item whose server record has ebookProgress=0 plus authoritative
        // currentTime/duration (59/100). The detail screen's per-item refreshItemProgress derives
        // 0.59 and writes it; the bulk library refresh on the home screen's ON_RESUME used to
        // write back the collapsed stored scalar (or 0), ping-ponging the card between the two
        // values on every navigation. Both writers must derive the same unified fraction.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Book", "A", null, 0.59f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf(
                        "item-1" to com.riffle.core.network.NetworkUserMediaProgress(
                            ebookProgress = null, lastUpdate = 5_000L,
                            currentTime = 59.0, duration = 100.0, isFinished = false,
                        )
                    )
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.59f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems keeps existing readingProgress when the payload carries no meaningful progress`() = runTest {
        // A record whose every progress dimension is empty (fresh item, or an audio-only book
        // whose duration hasn't populated server-side yet) must not clobber a previously-adopted
        // non-zero value — same guard refreshItemProgress applies to the per-item pull.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Book", "A", null, 0.59f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = null, lastUpdate = 5_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.59f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems seeds a newly inserted audiobook row from the audio position`() = runTest {
        // ADR 0035: audiobook-only items must surface in "In Progress" too. The bulk /api/me
        // mapping no longer folds the stored scalar into ebookProgress when audio position data
        // is present, so the insert seed must derive the fraction from currentTime/duration.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao() // no pre-existing items
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf(
                        "item-1" to com.riffle.core.network.NetworkUserMediaProgress(
                            ebookProgress = null, lastUpdate = 1_000L,
                            currentTime = 25.0, duration = 100.0, isFinished = false,
                        )
                    )
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.25f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems uses source readingProgress when no local record exists`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao() // no pre-existing items
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf("item-1" to com.riffle.core.network.NetworkUserMediaProgress(ebookProgress = 0.80f, lastUpdate = 1_000L))
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(0.80f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    // markItemOpened's session-push now lives in RecordItemOpened (see RecordItemOpenedTest).

    @Test
    fun `refreshLibraryItems preserves lastOpenedAt across refresh`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        // Seed an existing item with a known lastOpenedAt
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.4f, lastOpenedAt = 99_000L, addedAt = 0L),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "My Book", "Author A", 0.4f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(99_000L, dao.itemsFor("lib-1").first { it.id == "item-1" }.lastOpenedAt)
    }

    @Test
    fun `refreshLibraryItems persists finishedAt from source progress`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Dune", "Herbert", 1f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf(
                        "item-1" to com.riffle.core.network.NetworkUserMediaProgress(
                            ebookProgress = 1f,
                            lastUpdate = 1_000L,
                            finishedAt = 1_700_000_000_000L,
                        ),
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(1_700_000_000_000L, dao.itemsFor("lib-1").first().finishedAt)
    }

    @Test
    fun `refreshLibraryItems persists addedAt from network`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Dune", "Herbert", null, ebookFormat = EbookFormat.Epub, addedAt = 1_708_369_906_982L)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(1_708_369_906_982L, dao.itemsFor("lib-1").first().addedAt)
    }

    @Test
    fun `refreshLibraryItems appends updatedAt as cache-buster to cover URL`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Dune", "Herbert", null, ebookFormat = EbookFormat.Epub, updatedAt = 1_762_902_014_957L)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(
            "https://abs.example.com/api/items/item-1/cover?t=1762902014957",
            dao.itemsFor("lib-1").first().coverUrl,
        )
    }

    @Test
    fun `refreshLibraryItems uses plain cover URL when updatedAt is absent`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Dune", "Herbert", null, ebookFormat = EbookFormat.Epub, updatedAt = null)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertEquals(
            "https://abs.example.com/api/items/item-1/cover",
            dao.itemsFor("lib-1").first().coverUrl,
        )
    }

    @Test
    fun `observeRecentlyAddedItems emits items from DAO ordered by addedAt`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Older Book", "Author", null, 0f, addedAt = 1_000L),
                LibraryItemEntity("s1", "item-2", "lib-1", "Newer Book", "Author", null, 0f, addedAt = 2_000L),
            )
        )
        val result = makeRepo(libraryItemDao = dao).observeRecentlyAddedItems("lib-1").first()
        assertEquals(2, result.size)
        assertEquals(2_000L, result[0].addedAt)
        assertEquals(1_000L, result[1].addedAt)
    }

    @Test
    fun `refreshLibraryItems returns NetworkError when network fails`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Offline(IOException("timeout"))
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        val result = makeRepo(api = api).refreshLibraryItems("lib-1")
        assertTrue(result is LibraryRefreshResult.NetworkError)
    }

    @Test
    fun `refreshLibraryItems persists hasAudio from network`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Foundation's Edge", "Asimov", null, ebookFormat = EbookFormat.Unsupported, hasAudio = true)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        assertTrue(dao.upserted[0].hasAudio)
    }

    @Test
    fun `hasAudio maps from entity to domain`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Audiobook", "Author", null, 0f, hasAudio = true, addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertTrue(item.hasAudio)
    }

    // ── observeLibraryItems ───────────────────────────────────────────────────

    @Test
    fun `observeLibraryItems emits from Room`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.5f, addedAt = 0L)))
        val result = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()
        assertEquals(1, result.size)
        assertEquals("item-1", result[0].id)
        assertFalse(result[0].isCached)
    }

    // ── issue #113: two Servers, colliding item ids — shelves follow the active Source ─────────

    @Test
    fun `marking read on the active source clears In Progress despite a stale duplicate on another source`() = runTest {
        // Two ABS Servers point at the same instance, so item ids and libraryId collide (issue
        // #113). markAsRead set the active Source's (s1) row to finished (1.0); the inactive
        // duplicate (s2) still holds the old fraction. The In Progress shelf must follow the
        // active Source, not surface the stale duplicate — otherwise the finished book stays
        // pinned to In Progress while book detail (which reads the active Source's row) shows 100%.
        fakeServerRepository.activeServer = activeServer(id = "s1")
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 1.0f, addedAt = 0L),
                LibraryItemEntity("s2", "item-1", "lib-1", "My Book", "Author A", null, 0.45f, addedAt = 0L),
            )
        )
        val repo = makeRepo(libraryItemDao = dao)

        val inProgress = repo.observeInProgressItems("lib-1").first()
        val finished = repo.observeFinishedItems("lib-1").first()

        assertTrue("a finished book must not remain in In Progress", inProgress.isEmpty())
        assertEquals(listOf("item-1"), finished.map { it.id })
    }

    @Test
    fun `library shelves re-resolve when active source changes`() = runTest {
        // ADR 0031: library-item flows resolve activeServerId via flatMapLatest, so when the user
        // switches Servers, subsequent emissions come only from the new Source's DAO scope —
        // never a stale snapshot of the previous Source's rows.
        fakeServerRepository.activeServer = activeServer(id = "s1")
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-shared", "S1 Book", "Author", null, 0.5f, addedAt = 0L),
                LibraryItemEntity("s2", "item-1", "lib-shared", "S2 Book", "Author", null, 0.2f, addedAt = 0L),
                LibraryItemEntity("s2", "item-99", "lib-shared", "S2 Other", "Author", null, 0.1f, addedAt = 0L),
            )
        )
        val repo = makeRepo(libraryItemDao = dao)

        val initial = repo.observeLibraryItems("lib-shared").first()
        assertEquals(listOf("item-1"), initial.map { it.id })
        assertEquals(0.5f, initial[0].readingProgress, 0.001f)

        fakeServerRepository.activeServer = activeServer(id = "s2")
        val afterSwitch = repo.observeLibraryItems("lib-shared").first()
        assertEquals(setOf("item-1", "item-99"), afterSwitch.map { it.id }.toSet())
        assertEquals(0.2f, afterSwitch.first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `library shelves exclude rows owned by inactive duplicate servers`() = runTest {
        // The active Source (s1) has the in-progress copy; an inactive duplicate (s2) carries a
        // different fraction for the same id. Every shelf must show only the active Source's row.
        fakeServerRepository.activeServer = activeServer(id = "s1")
        val dao = FakeLibraryItemDao()
        // Seed the inactive duplicate first so a naive distinctBy{id} would keep the wrong row.
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s2", "item-1", "lib-1", "My Book", "Author A", null, 0.9f, addedAt = 0L),
                LibraryItemEntity("s1", "item-1", "lib-1", "My Book", "Author A", null, 0.5f, addedAt = 0L),
            )
        )
        val repo = makeRepo(libraryItemDao = dao)

        val all = repo.observeLibraryItems("lib-1").first()
        val inProgress = repo.observeInProgressItems("lib-1").first()

        assertEquals(1, all.size)
        assertEquals(0.5f, all[0].readingProgress, 0.001f)
        assertEquals(listOf(0.5f), inProgress.map { it.readingProgress })
    }

    // ── toDomain: ebookFormat → isReadable (regression) ─────────────────────

    @Test
    fun `epub ebookFormat maps to isReadable true`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Dune", "Herbert", null, 0f, ebookFormat = "epub", addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Epub, item.ebookFormat)
        assertTrue(item.isReadable)
    }

    @Test
    fun `pdf ebookFormat maps to isReadable true`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Dune", "Herbert", null, 0f, ebookFormat = "pdf", addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Pdf, item.ebookFormat)
        assertTrue(item.isReadable)
    }

    @Test
    fun `unsupported ebookFormat maps to isReadable false`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Dune", "Herbert", null, 0f, ebookFormat = "unsupported", addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Unsupported, item.ebookFormat)
        assertFalse(item.isReadable)
    }

    @Test
    fun `unknown ebookFormat string maps to isReadable false`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        // "azw3" is not in the supported set — must fall back to Unsupported. (CBZ was previously
        // used as the "unknown" sentinel; it's now a supported format — ADR 0050.)
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Book", "Author", null, 0f, ebookFormat = "azw3", addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Unsupported, item.ebookFormat)
        assertFalse(item.isReadable)
    }

    @Test
    fun `cbz ebookFormat string maps to Cbz and isReadable true`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeLibraryItemDao()
        dao.upsertAll(listOf(LibraryItemEntity("s1", "item-1", "lib-1", "Comic", "Author", null, 0f, ebookFormat = "cbz", addedAt = 0L)))
        val item = makeRepo(libraryItemDao = dao).observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Cbz, item.ebookFormat)
        assertTrue(item.isReadable)
    }

    // ── refreshLibraryItems: format round-trip ────────────────────────────────

    @Test
    fun `refreshLibraryItems stores epub format and item is observed as supported`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Dune", "Herbert", 0f, EbookFormat.Epub),
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        val repo = makeRepo(libraryItemDao = dao, api = api)
        repo.refreshLibraryItems("lib-1")
        val item = repo.observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Epub, item.ebookFormat)
        assertTrue(item.isReadable)
    }

    @Test
    fun `refreshLibraryItems stores null ebookFormat as unsupported`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Audiobook", "Author", 0f, EbookFormat.Unsupported),
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        val repo = makeRepo(libraryItemDao = dao, api = api)
        repo.refreshLibraryItems("lib-1")
        val item = repo.observeLibraryItems("lib-1").first()[0]
        assertEquals(EbookFormat.Unsupported, item.ebookFormat)
        assertFalse(item.isReadable)
    }

    // ── refreshSeries ─────────────────────────────────────────────────────────

    @Test
    fun `refreshSeries fetches from API and caches series to Room`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeSeriesDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(
                    listOf(
                        NetworkSeries(
                            "ser-1", "lib-1", "Stormlight",
                            listOf(
                                NetworkSeriesItem("item-1", "lib-1", "WoK", "Sanderson", "1", 0.5f, EbookFormat.Epub),
                                NetworkSeriesItem("item-2", "lib-1", "WoR", "Sanderson", "2", 0f, EbookFormat.Epub),
                            )
                        ),
                    )
                )
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(seriesDao = dao, api = api).refreshSeries("lib-1")
        assertEquals(1, dao.upsertedSeries.size)
        assertEquals("ser-1", dao.upsertedSeries[0].id)
        assertEquals(2, dao.upsertedSeries[0].bookCount)
        assertEquals(2, dao.upsertedItems.size)
        assertEquals(1f, dao.upsertedItems[0].sequenceOrder, 0.001f)
        assertEquals(2f, dao.upsertedItems[1].sequenceOrder, 0.001f)
    }

    @Test
    fun `refreshSeries returns NetworkError when network fails`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Offline(IOException("timeout"))
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        val result = makeRepo(api = api).refreshSeries("lib-1")
        assertTrue(result is LibraryRefreshResult.NetworkError)
    }

    // Regression: LocalFilesCatalog delivers items in SeriesEntryOrdering order but only some
    // carry a numeric sequence. If refreshSeries fell back to (index+1) for null sequences, a
    // book with real sequence "10" would land at sequenceOrder=10.0 while an unnumbered book
    // at list index 2 would land at 3.0 — reordering "10" AFTER the unnumbered one when the
    // DAO sorts by sequenceOrder ASC. The fix shifts null-sequence rows past the max numeric.
    @Test
    fun `refreshSeries places null-sequence entries after every numeric entry in the same series`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeSeriesDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(
                    listOf(
                        NetworkSeries(
                            "ser-1", "lib-1", "Cycle",
                            listOf(
                                NetworkSeriesItem("num-1", "lib-1", "One", "A", "1", 0f, EbookFormat.Epub),
                                NetworkSeriesItem("num-10", "lib-1", "Ten", "A", "10", 0f, EbookFormat.Epub),
                                NetworkSeriesItem("no-seq", "lib-1", "Extra", "A", null, 0f, EbookFormat.Epub),
                            )
                        ),
                    )
                )
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(seriesDao = dao, api = api).refreshSeries("lib-1")
        val ordered = dao.upsertedItems.sortedBy { it.sequenceOrder }
        assertEquals(listOf("num-1", "num-10", "no-seq"), ordered.map { it.itemId })
        // Extra's sequenceOrder must exceed 10 so it doesn't slot between "1" and "10" — the
        // whole point of the fix. (Old (index+1) fallback would have given it 3.0.)
        val extra = dao.upsertedItems.first { it.itemId == "no-seq" }
        assertTrue(
            "null-sequence sequenceOrder (${extra.sequenceOrder}) must exceed the max numeric (10)",
            extra.sequenceOrder > 10f,
        )
    }

    @Test
    fun `refreshSeries uses first book updatedAt as cache-buster in cover URL`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeSeriesDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(
                    listOf(
                        NetworkSeries(
                            "ser-1", "lib-1", "Stormlight",
                            listOf(
                                NetworkSeriesItem("item-1", "lib-1", "WoK", "Sanderson", "1", 0f, EbookFormat.Epub, updatedAt = 1_762_902_014_957L),
                                NetworkSeriesItem("item-2", "lib-1", "WoR", "Sanderson", "2", 0f, EbookFormat.Epub, updatedAt = 1_762_000_000_000L),
                            )
                        ),
                    )
                )
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(seriesDao = dao, api = api).refreshSeries("lib-1")
        assertEquals(
            "https://abs.example.com/api/items/item-1/cover?t=1762902014957",
            dao.upsertedSeries.first().coverUrl,
        )
    }

    @Test
    fun `refreshSeries uses plain cover URL when first book updatedAt is absent`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeSeriesDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(
                    listOf(
                        NetworkSeries(
                            "ser-1", "lib-1", "Stormlight",
                            listOf(
                                NetworkSeriesItem("item-1", "lib-1", "WoK", "Sanderson", "1", 0f, EbookFormat.Epub, updatedAt = null),
                            )
                        ),
                    )
                )
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(seriesDao = dao, api = api).refreshSeries("lib-1")
        assertEquals(
            "https://abs.example.com/api/items/item-1/cover",
            dao.upsertedSeries.first().coverUrl,
        )
    }

    // ── observeSeries ─────────────────────────────────────────────────────────

    @Test
    fun `observeSeries emits from Room scoped to libraryId`() = runTest {
        val dao = FakeSeriesDao()
        dao.upsertAll(listOf(SeriesEntity("ser-1", "lib-1", "Stormlight", null, 2)))
        val result = makeRepo(seriesDao = dao).observeSeries("lib-1").first()
        assertEquals(1, result.size)
        assertEquals("ser-1", result[0].id)
        assertEquals("Stormlight", result[0].name)
    }

    // ── refreshCollections ────────────────────────────────────────────────────

    @Test
    fun `refreshCollections fetches from API and caches collections to Room`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeCollectionDao()
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(
                    listOf(
                        NetworkCollection(
                            "col-1", "lib-1", "Favorites",
                            listOf(
                                NetworkLibraryItem("item-1", "lib-1", "Book A", "Author", 0.3f, EbookFormat.Epub),
                                NetworkLibraryItem("item-2", "lib-1", "Book B", "Author", 0f, EbookFormat.Epub),
                            )
                        ),
                    )
                )
        }
        makeRepo(collectionDao = dao, api = api).refreshCollections("lib-1")
        assertEquals(1, dao.upsertedCollections.size)
        assertEquals("col-1", dao.upsertedCollections[0].id)
        assertEquals(2, dao.upsertedCollections[0].bookCount)
        assertEquals(2, dao.upsertedItems.size)
    }

    @Test
    fun `refreshCollections returns NetworkError when network fails`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val api = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(emptyList())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Offline(IOException("timeout"))
        }
        val result = makeRepo(api = api).refreshCollections("lib-1")
        assertTrue(result is LibraryRefreshResult.NetworkError)
    }

    // ── observeCollections ────────────────────────────────────────────────────

    @Test
    fun `observeCollections emits from Room scoped to libraryId`() = runTest {
        val dao = FakeCollectionDao()
        dao.upsertAll(listOf(CollectionEntity("col-1", "lib-1", "Favorites", 3)))
        val result = makeRepo(collectionDao = dao).observeCollections("lib-1").first()
        assertEquals(1, result.size)
        assertEquals("col-1", result[0].id)
        assertEquals("Favorites", result[0].name)
    }

    // ── observeSeriesItems ────────────────────────────────────────────────────

    @Test
    fun `observeSeriesItems emits items from Room in series order`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeSeriesDao()
        val item1 = LibraryItemEntity("s1", "item-1", "lib-1", "WoK", "Sanderson", null, 0.5f, addedAt = 0L)
        val item2 = LibraryItemEntity("s1", "item-2", "lib-1", "WoR", "Sanderson", null, 0f, addedAt = 0L)
        dao.seedItems("ser-1", listOf(item1, item2))
        val result = makeRepo(seriesDao = dao).observeSeriesItems("ser-1").first()
        assertEquals(2, result.size)
        assertEquals("item-1", result[0].id)
        assertEquals("item-2", result[1].id)
    }

    // ── observeContinueSeriesItems ────────────────────────────────────────────

    @Test
    fun `observeContinueSeriesItems maps entities from DAO`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeSeriesDao()
        val repo = makeRepo(seriesDao = dao)
        dao.seedContinueSeriesItems(
            "lib-1",
            listOf(
                LibraryItemEntity(
                    sourceId = "s1", id = "item-42", libraryId = "lib-1",
                    title = "Abaddon's Gate", author = "James S. A. Corey",
                    coverUrl = null, readingProgress = 0f, addedAt = 0L,
                ),
                LibraryItemEntity(
                    sourceId = "s1", id = "item-43", libraryId = "lib-1",
                    title = "Cibola Burn", author = "James S. A. Corey",
                    coverUrl = null, readingProgress = 0f, addedAt = 0L,
                ),
            )
        )

        val result = repo.observeContinueSeriesItems("lib-1").first()

        assertEquals(2, result.size)
        assertEquals("item-42", result[0].id)
        assertEquals("Abaddon's Gate", result[0].title)
        assertEquals("James S. A. Corey", result[0].author)
        assertEquals("item-43", result[1].id)
    }

    // ── observeCollectionItems ────────────────────────────────────────────────

    @Test
    fun `observeCollectionItems emits items from Room`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        val dao = FakeCollectionDao()
        val item1 = LibraryItemEntity("s1", "item-1", "lib-1", "Book A", "Author", null, 0f, addedAt = 0L)
        dao.seedItems("col-1", listOf(item1))
        val result = makeRepo(collectionDao = dao).observeCollectionItems("col-1").first()
        assertEquals(1, result.size)
        assertEquals("item-1", result[0].id)
    }

    // ── refreshItemProgress ───────────────────────────────────────────────────

    /** Fake session API that returns a canned [com.riffle.core.network.NetworkServerProgress] from
     *  `getProgress` (the endpoint `AbsCatalog.pullProgress(itemId)` calls). */
    private class FakeGetProgressApi(
        private val response: com.riffle.core.network.NetworkServerProgress,
    ) : com.riffle.core.network.AbsSessionApi {
        override suspend fun getProgress(
            baseUrl: String, libraryItemId: String, token: String, insecureAllowed: Boolean,
        ): NetworkResult<com.riffle.core.network.NetworkServerProgress> = NetworkResult.Success(response)

        override suspend fun syncEbookProgress(
            baseUrl: String, libraryItemId: String,
            payload: com.riffle.core.network.NetworkEbookProgressPayload,
            token: String, insecureAllowed: Boolean,
        ): NetworkResult<Long> = NetworkResult.Success(0L)

        override suspend fun syncAudiobookProgress(
            baseUrl: String, libraryItemId: String,
            payload: com.riffle.core.network.NetworkAudiobookProgressPayload,
            token: String, insecureAllowed: Boolean,
        ): NetworkResult<Long> = NetworkResult.Success(0L)
    }

    @Test
    fun `refreshItemProgress adopts server ebookProgress into library_items on a clean row`() = runTest {
        // Direct fix for the "details page shows stale %" bug — details ON_RESUME triggers this
        // path, and it must land the just-pulled server fraction in the UI column the details
        // screen observes.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Book", "A", null, 0.10f, addedAt = 0L),
            )
        )
        val session = FakeGetProgressApi(
            com.riffle.core.network.NetworkServerProgress(
                ebookLocation = "epubcfi(/6/4)", ebookProgress = 0.63f, lastUpdate = 5_000L,
            )
        )
        val result = makeRepo(libraryItemDao = dao, sessionApi = session)
            .refreshItemProgress("s1", "item-1")
        assertEquals(LibraryRefreshResult.Success, result)
        assertEquals(0.63f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshItemProgress does NOT overwrite readingProgress when the position row is dirty`() = runTest {
        // Same "protect a pending offline edit" invariant as refreshLibraryItems: a dirty ebook
        // (or audio) row means the ADR-0036 sweep owns this item. The details page pull must not
        // land a server value here — the sweep + UiProgressSink will resolve it.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Book", "A", null, 0.75f, addedAt = 0L),
            )
        )
        val ledger = FakeDirtyProgressLedger(ebookDirty = mutableMapOf("s1" to mutableListOf("item-1")))
        val session = FakeGetProgressApi(
            com.riffle.core.network.NetworkServerProgress(
                ebookLocation = "epubcfi(/6/4)", ebookProgress = 0.42f, lastUpdate = 5_000L,
            )
        )
        val result = makeRepo(libraryItemDao = dao, dirtyProgressLedger = ledger, sessionApi = session)
            .refreshItemProgress("s1", "item-1")
        assertEquals(LibraryRefreshResult.Success, result)
        assertEquals(0.75f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    /**
     * Regression pin for the "details % gets clobbered to 0" data-loss variant of the audio-remote
     * bug: when pullProgress returns an empty payload (no ebook progress, no audio dimension —
     * e.g. audio metadata still being scanned server-side, or transient partial payload), the
     * writer MUST skip rather than overwrite a previously-adopted non-zero readingProgress with 0.
     */
    @Test
    fun `refreshItemProgress does NOT overwrite readingProgress when server payload has no meaningful progress`() = runTest {
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Book", "A", null, 0.42f, addedAt = 0L),
            )
        )
        val session = FakeGetProgressApi(
            com.riffle.core.network.NetworkServerProgress(
                ebookLocation = "", ebookProgress = 0f,
                currentTime = 0.0, duration = 0.0, lastUpdate = 5_000L,
            )
        )
        val result = makeRepo(libraryItemDao = dao, sessionApi = session)
            .refreshItemProgress("s1", "item-1")
        assertEquals(LibraryRefreshResult.Success, result)
        assertEquals(0.42f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshItemProgress derives audio fraction from currentTime and duration when ebookProgress is 0`() = runTest {
        // Single-item pullProgress (unlike pullAllProgress) does NOT apply the audio->ebookProgress
        // fallback that AbsApiClient does for the /me/progress bulk endpoint (ADR 0035). Ensure
        // `refreshItemProgress` still computes the unified library fraction for an audio-only
        // book: 900s / 3600s = 0.25.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity("s1", "item-1", "lib-1", "Audio", "A", null, 0f, addedAt = 0L),
            )
        )
        val session = FakeGetProgressApi(
            com.riffle.core.network.NetworkServerProgress(
                ebookLocation = "", ebookProgress = 0f,
                currentTime = 900.0, duration = 3600.0, lastUpdate = 5_000L,
            )
        )
        makeRepo(libraryItemDao = dao, sessionApi = session).refreshItemProgress("s1", "item-1")
        assertEquals(0.25f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems derives readingProgress from ebookProgress not sticky isFinished flag`() = runTest {
        // Regression: ABS's isFinished/finishedAt are sticky and are NOT cleared automatically
        // when another device advances the reading position past a previously-finished book.
        // pullAllProgress was trusting those flags, so unifiedLibraryFraction() returned 1f even
        // when ebookProgress = 0.6. The book vanished from "Continue Reading" and the grid still
        // showed 100%. The fix: derive isFinished from position data — if ebookProgress > 0, use
        // ebookProgress >= 1f; only fall back to the explicit flags when there is no position data.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        // Pre-existing row: book was previously fully read (readingProgress = 1.0).
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Book", "A", null, 1.0f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val api = object : AbsLibraryApi {
            // ABS returns ebookProgress=0.6 (user resumed on another device) but isFinished/finishedAt
            // are still sticky from the previous completion — they were never cleared by ABS.
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf(
                        "item-1" to com.riffle.core.network.NetworkUserMediaProgress(
                            ebookProgress = 0.6f,
                            lastUpdate = 15_000L,
                            isFinished = true,
                            finishedAt = 5_000L,
                        )
                    )
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Book", "A", 0.6f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        // 0.6 — not 1.0 (sticky flag) and not 0 (uninitialised)
        assertEquals(0.6f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    @Test
    fun `refreshLibraryItems derives audio readingProgress from position not sticky isFinished flag`() = runTest {
        // Same invariant, audio dimension: currentTime=36/duration=60 → fraction=0.6 even when
        // ABS's sticky isFinished=true would otherwise cause unifiedLibraryFraction() to return 1f.
        fakeServerRepository.activeServer = activeServer()
        fakeTokenStorage.tokens["s1"] = "tok"
        val dao = FakeLibraryItemDao()
        dao.upsertAll(
            listOf(
                LibraryItemEntity(
                    "s1", "item-1", "lib-1", "Audio Book", "A", null, 1.0f,
                    lastOpenedAt = 10_000L, addedAt = 0L,
                ),
            )
        )
        val api = object : AbsLibraryApi {
            override suspend fun getUserProgress(
                baseUrl: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<Map<String, NetworkUserMediaProgress>> =
                com.riffle.core.network.NetworkResult.Success(
                    mapOf(
                        "item-1" to com.riffle.core.network.NetworkUserMediaProgress(
                            ebookProgress = null,
                            lastUpdate = 15_000L,
                            currentTime = 36.0,
                            duration = 60.0,
                            isFinished = true,
                            finishedAt = 5_000L,
                        )
                    )
                )
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> =
                NetworkResult.Success(emptyList())
            override suspend fun getLibraryItems(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkLibraryItem>> =
                NetworkResult.Success(
                    listOf(
                        NetworkLibraryItem("item-1", "lib-1", "Audio Book", "A", 0f, ebookFormat = EbookFormat.Epub)
                    )
                )
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkSeries>> =
                NetworkResult.Success(emptyList())
            override suspend fun getCollections(
                baseUrl: String,
                libraryId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<List<NetworkCollection>> =
                NetworkResult.Success(emptyList())
        }
        makeRepo(libraryItemDao = dao, api = api).refreshLibraryItems("lib-1")
        // 36/60 = 0.6 — not 1.0 from the sticky isFinished flag
        assertEquals(0.6f, dao.itemsFor("lib-1").first { it.id == "item-1" }.readingProgress, 0.001f)
    }

    // ── Storyteller refresh ───────────────────────────────────────────────────

    private fun storytellerServer() = Source(
        id = "st-1",
        url = SourceUrl.parse("http://media-source:8001")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "plamen",
        serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
    )

    // Storyteller is never the active/browsable source (ADR 0032), so refreshLibraryItems/
    // refreshSeries/refreshCollections no longer have a Storyteller branch. The readaloud-matcher /
    // syncer dispatch lives in the RefreshLibraryItems use-case — see core/domain tests.
}
