package com.riffle.feature.source.ui

import androidx.lifecycle.SavedStateHandle
import com.riffle.core.database.AnnotationDao
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.database.DirtySourceItem
import com.riffle.core.domain.AnnotationSweepEnqueuer
import com.riffle.core.domain.AnnotationSyncConfig
import com.riffle.core.domain.AnnotationSyncConfigStore
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.AuthenticateResult
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.ReadaloudLinkReconciler
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.StorytellerReadaloudCacheSyncer
import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.Library
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import com.riffle.core.sources.SourceAdapter
import com.riffle.core.sources.auth.OpenIdSignIn
import com.riffle.core.sources.auth.OpenIdSignInResult
import com.riffle.core.sources.auth.SignInOptions
import com.riffle.core.sync.AnnotationSyncStatusStore
import com.riffle.core.sync.CycleOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AddSourceViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun fakeServer() = Source(
        id = "s1",
        url = SourceUrl.parse("https://abs.example.com")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "",
    )

    private fun fakePending(
        libraries: List<Library> = listOf(
            Library("lib-1", "Books", "book", false),
            Library("lib-2", "Comics", "book", false),
        ),
    ) = PendingSource(
        url = SourceUrl.parse("https://abs.example.com")!!,
        username = "admin",
        userId = "uid",
        token = "tok",
        password = "",
        insecureConnectionAllowed = false,
        libraries = libraries,
    )

    private fun singleLibraryPending() =
        fakePending(libraries = listOf(Library("lib-1", "Books", "book", false)))

    /**
     * Test double that plays the roles of both `SourceRepository` (for commit / remove tracking)
     * and `SourceAdapter` (for the auth-result stub + call-time capture). Kept as a
     * single class so callers pass one object into `makeVm` and read `lastInsecureAllowed` /
     * `lastServerType` off the same handle they asserted `removedIds` on.
     */
    private class RecordingRepository(
        private val authResult: AuthenticateResult,
        private val commitResult: CommitSourceResult = CommitSourceResult.Success(
            Source(
                id = "s1",
                url = SourceUrl.parse("https://abs.example.com")!!,
                isActive = true,
                insecureConnectionAllowed = false,
                username = "",
            )
        ),
        private val storedById: Map<String, Source> = emptyMap(),
    ) : SourceRepository,
        SourceAdapter {
        var commitCallCount = 0
        var lastCommitted: PendingSource? = null
        var lastInsecureAllowed: Boolean? = null
        var lastServerType: com.riffle.core.models.ServerType? = null
        val removedIds = mutableListOf<String>()
        override fun observeAll(): Flow<List<Source>> = emptyFlow()
        override suspend fun getActive(): Source? = null
        override suspend fun getById(sourceId: String): Source? = storedById[sourceId]
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult {
            commitCallCount += 1
            lastCommitted = pending
            return commitResult
        }
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {
            removedIds += sourceId
        }
        override suspend fun getSourceVersion(sourceId: String): String? = null

        // SourceAdapter role — the ViewModel dispatches auth via a per-SourceType map,
        // so advertise SourceType.ABS (every AddSourceViewModel test uses the default AUDIOBOOKSHELF
        // backend) and capture args for assertions.
        override val sourceType: com.riffle.core.models.SourceType =
            com.riffle.core.models.SourceType.ABS
        var lastUsername: String? = null
        var lastPassword: String? = null
        override suspend fun authenticate(
            url: SourceUrl,
            username: String,
            password: String,
            insecureAllowed: Boolean,
            serverType: com.riffle.core.models.ServerType,
        ): AuthenticateResult {
            lastInsecureAllowed = insecureAllowed
            lastServerType = serverType
            lastUsername = username
            lastPassword = password
            return authResult
        }
    }

    private class RecordingConfigStore(initial: AnnotationSyncConfig? = null,) : AnnotationSyncConfigStore {
        private val state = MutableStateFlow(initial)
        var saved: AnnotationSyncConfig? = null
        var clearCount = 0
        override fun observe(): StateFlow<AnnotationSyncConfig?> = state
        override suspend fun save(config: AnnotationSyncConfig) {
            saved = config
            state.value = config
        }
        override suspend fun clear() {
            clearCount += 1
            state.value = null
        }
    }

    private class CountingTokenStorage(private val passwords: MutableMap<String, String> = mutableMapOf(),) : com.riffle.core.domain.TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun deleteToken(sourceId: String) {}
        override suspend fun savePassword(sourceId: String, password: String) {
            passwords[sourceId] = password
        }
        override suspend fun getPassword(sourceId: String): String? = passwords[sourceId]
        override suspend fun deletePassword(sourceId: String) {
            passwords.remove(sourceId)
        }
    }

    private fun fakeRepo(authResult: AuthenticateResult): SourceRepository =
        RecordingRepository(authResult)

    private object NullConfigStore : AnnotationSyncConfigStore {
        override fun observe(): StateFlow<AnnotationSyncConfig?> = MutableStateFlow(null)
        override suspend fun save(config: AnnotationSyncConfig) {}
        override suspend fun clear() {}
    }

    private class MutableClock(var nowMs: Long = 0L) : com.riffle.core.common.Clock {
        override fun nowMs(): Long = nowMs
        override fun nowNs(): Long = nowMs * 1_000_000L
    }

    private class NoopTokenStorage : com.riffle.core.domain.TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun deleteToken(sourceId: String) {}
        override suspend fun savePassword(sourceId: String, password: String) {}
        override suspend fun getPassword(sourceId: String): String? = null
        override suspend fun deletePassword(sourceId: String) {}
    }

    private inner class TestApplicationScope : ApplicationScope {
        override val coroutineScope: CoroutineScope = CoroutineScope(testDispatcher)
        override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job =
            coroutineScope.launch(block = block)
        override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T =
            coroutineScope.block()
    }

    private class NoopApplicationScope : ApplicationScope {
        override val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Default)
        override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job =
            coroutineScope.launch(block = block)
        override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T =
            coroutineScope.block()
    }

    private class NoopStorytellerSyncer : StorytellerReadaloudCacheSyncer {
        override suspend fun syncStale() {}
    }

    private class NoopReadaloudLinkReconciler : ReadaloudLinkReconciler {
        override suspend fun reconcileLinks() {}
    }

    private class RecordingStorytellerSyncer : StorytellerReadaloudCacheSyncer {
        var syncStaleCallCount = 0
        override suspend fun syncStale() {
            syncStaleCallCount++
        }
    }

    private class RecordingReadaloudLinkReconciler : ReadaloudLinkReconciler {
        var reconcileCallCount = 0
        override suspend fun reconcileLinks() {
            reconcileCallCount++
        }
    }

    private fun makeVm(
        repository: SourceRepository,
        savedState: SavedStateHandle = SavedStateHandle(),
        configStore: AnnotationSyncConfigStore = NullConfigStore,
        tokenStorage: com.riffle.core.domain.TokenStorage = NoopTokenStorage(),
        statusStore: AnnotationSyncStatusStore = AnnotationSyncStatusStore(),
        clock: com.riffle.core.common.Clock = MutableClock(),
        annotationDao: AnnotationDao = stubAnnotationDao(pendingBookCount = 0),
        bannerTicker: Flow<Unit> = flowOf(Unit),
        // Explicit interface types here pin the Koin binding contract: the graph registers
        // StorytellerReadaloudCacheSyncer and ReadaloudLinkReconciler (not the concrete classes).
        // If AddSourceViewModel is changed back to request the concrete types, this won't compile.
        storytellerSyncer: StorytellerReadaloudCacheSyncer = NoopStorytellerSyncer(),
        readaloudMatcher: ReadaloudLinkReconciler = NoopReadaloudLinkReconciler(),
        // Default to TestApplicationScope so Storyteller post-auth sync runs on testDispatcher
        // and is drained by advanceUntilIdle(). Tests that want to observe sync must pass
        // TestApplicationScope() explicitly; tests that don't care use the default.
        applicationScope: ApplicationScope = TestApplicationScope(),
        openIdSignIn: OpenIdSignIn = FakeOpenIdSignIn(),
    ): AddSourceViewModel = AddSourceViewModel(
        repository = repository,
        // `RecordingRepository` implements both SourceRepository and SourceAdapter, so
        // when tests pass one in it doubles as the ABS-keyed authenticator. Anything else falls
        // back to an empty map; the vast majority of tests never enter the auth path.
        authenticators = (repository as? SourceAdapter)
            ?.let { mapOf(it.sourceType to it) }
            ?: emptyMap(),
        openIdSignIn = openIdSignIn,
        webdavConfigStore = configStore,
        // No test drives the WebDAV *connect* path (only init/edit/remove), matching the
        // relaxed mock the Android version passed for the WebDAV target factory.
        webdavConnectionTester = WebdavConnectionTester { WebdavTestOutcome.Success },
        webdavStatusStore = statusStore,
        sweepEnqueuer = AnnotationSweepEnqueuer { },
        progressSyncTrigger = ProgressSyncTrigger { },
        storytellerSyncer = storytellerSyncer,
        readaloudMatcher = readaloudMatcher,
        tokenStorage = tokenStorage,
        clock = clock,
        annotationDao = annotationDao,
        bannerTicker = bannerTicker,
        strings = FakeSourceUiStrings,
        applicationScope = applicationScope,
        dispatchers = object : DispatcherProvider {
            override val main get() = testDispatcher
            override val mainImmediate get() = testDispatcher
            override val io get() = testDispatcher
            override val default get() = testDispatcher
        },
        savedStateHandle = savedState,
    )

    /**
     * Stands in for the Compose-resource-backed [SourceUiStrings]. Every string below is copied
     * verbatim from the `Context.getString` stubs the Android version of this test installed on a
     * mocked `Context`, and from `app/src/main/res/values/strings.xml`, so the assertions on
     * `vm.error`, `banner.prescription` and `banner.lastSyncRelative` keep pinning exactly the
     * same user-visible copy they always did.
     */
    private object FakeSourceUiStrings : SourceUiStrings {
        override suspend fun enterValidUrl() = "Enter a valid URL (e.g. https://abs.example.com)"
        override suspend fun parseWebdavUrl() =
            "Could not parse URL \u2014 it should look like https://example.com/dav/path"
        override suspend fun authFailedCheckCredentials() =
            "Authentication failed \u2014 check your username and password."
        override suspend fun couldntReachServer(detail: String?) = "Couldn't reach the server: $detail"
        override suspend fun tlsError(detail: String?) = "TLS error: $detail"
        override suspend fun sourceHttpError(code: Int) = "Source returned HTTP $code."
        override suspend fun couldntSaveSource(detail: String?) = "Couldn't save source: $detail"
        override suspend fun connectionFailed(detail: String?) = "Connection failed: $detail"
        override suspend fun connectedLibraryLoadFailed(detail: String?) =
            "Connected, but couldn't load libraries: $detail"
        override suspend fun webdavAuthFailedPrescription() =
            "Authentication failed \u2014 your credentials may have expired. " +
                "Re-enter them below; sync will retry once saved."
        override suspend fun webdavTlsFailedPrescription() =
            "TLS error \u2014 the server's certificate could not be verified. " +
                "Update the URL below; sync will retry once saved."
        override suspend fun sourceHttpRetry(code: Int) =
            "Source returned HTTP $code. Will retry automatically."
        override suspend fun syncFailedRetry() = "Sync failed. Will retry automatically."
        override suspend fun couldntReachServerRetry() =
            "Couldn't reach the server. Will retry automatically when connectivity returns."
        override suspend fun booksPendingSyncShortly(count: Int) =
            "$count book(s) pending \u00b7 will sync shortly."
        override suspend fun booksPendingWaitingFirstSync(count: Int) =
            "$count book(s) pending \u00b7 waiting for first sync."
        override suspend fun never() = "Never"
        override suspend fun justNow() = "just now"
        override suspend fun minutesAgo(minutes: Long) = "$minutes min ago"
        override suspend fun hoursAgo(hours: Long) = "$hours h ago"
        override suspend fun daysAgo(days: Long) = "$days d ago"
        override suspend fun browserSignInAccountMismatch() = "Signed in as a different account"
        override suspend fun browserSignInRedirectNotAllowed() = "Redirect not allowed"
        override suspend fun browserSignInRefused(detail: String) = "Sign-in was refused: $detail"
        override suspend fun browserSignInFailed(detail: String?) = "Sign-in failed: $detail"
    }

    private class FakeOpenIdSignIn(
        var options: SignInOptions = SignInOptions.PasswordOnly,
        var result: OpenIdSignInResult = OpenIdSignInResult.Cancelled,
        var waitUntilCancelled: Boolean = false,
    ) : OpenIdSignIn {
        val optionsRequestedFor = mutableListOf<String>()
        var signInCalls = 0
        var lastExpectedUserId: String? = null
        var lastInsecureAllowed: Boolean? = null
        var wasCancelled = false

        override suspend fun signInOptions(url: SourceUrl, insecureAllowed: Boolean): SignInOptions {
            optionsRequestedFor += url.value
            return options
        }

        override suspend fun signIn(url: SourceUrl, insecureAllowed: Boolean, expectedUserId: String?): OpenIdSignInResult {
            signInCalls += 1
            lastExpectedUserId = expectedUserId
            lastInsecureAllowed = insecureAllowed
            if (waitUntilCancelled) {
                try {
                    awaitCancellation()
                } finally {
                    wasCancelled = true
                }
            }
            return result
        }
    }

    private val ssoOnly = SignInOptions(password = false, openId = true, openIdButtonText = "Login with SSO")

    private fun stubAnnotationDao(pendingBookCount: Int): AnnotationDao = object : AnnotationDao {
        override fun observeForItem(sourceId: String, itemId: String) = flowOf(emptyList<AnnotationEntity>())
        override fun observeForSource(sourceId: String) = flowOf(emptyList<AnnotationEntity>())
        override suspend fun getForItem(sourceId: String, itemId: String) = emptyList<AnnotationEntity>()
        override suspend fun getAllForItemIncludingDeleted(sourceId: String, itemId: String) = emptyList<AnnotationEntity>()
        override suspend fun getById(id: String): AnnotationEntity? = null
        override suspend fun getByItemAndCfi(sourceId: String, itemId: String, cfi: String): AnnotationEntity? = null
        override suspend fun findImageForFigure(
            sourceId: String,
            itemId: String,
            chapterHref: String,
            imageHref: String?,
            imageSvg: String?,
        ): AnnotationEntity? = null
        override suspend fun upsert(entity: AnnotationEntity) {}
        override suspend fun upsertAll(annotations: List<AnnotationEntity>) {}
        override suspend fun tombstone(id: String, updatedAt: Long, deviceId: String) {}
        override suspend fun recolor(id: String, color: String, updatedAt: Long, deviceId: String) {}
        override suspend fun updateNote(id: String, note: String?, updatedAt: Long, deviceId: String) {}
        override fun observeAnnotationsByPosition(sourceId: String, itemId: String) = flowOf(emptyList<AnnotationEntity>())
        override suspend fun renameBookmark(id: String, title: String, updatedAt: Long, deviceId: String) {}
        override fun observePendingCountForBook(sourceId: String, itemId: String) = flowOf(0)
        override fun observePendingBookCountAcrossAll() = flowOf(pendingBookCount)
        override suspend fun dirtySourceItems() = emptyList<DirtySourceItem>()
        override suspend fun markSynced(ids: List<String>, syncedAt: Long) {}
        override suspend fun purgeAgedTombstones(sourceId: String, itemId: String, cutoff: Long): Int = 0
        override suspend fun backfillNullOriginFontFamily(
            sourceId: String,
            itemId: String,
            fontFamily: String,
            updatedAt: Long,
            deviceId: String,
        ): Int = 0

        override suspend fun healSentinelOriginFontFamily(
            sourceId: String,
            itemId: String,
            sentinel: String,
            fontFamily: String,
            updatedAt: Long,
            deviceId: String,
        ): Int = 0

        override fun observeBooksWithHighlights(sourceId: String) =
            flowOf(emptyList<com.riffle.core.database.BookHighlightSummary>())
        override suspend fun updateEmphasisStyles(id: String, emphasisStyles: String, updatedAt: Long, deviceId: String): Int = 0
    }

    @Test
    fun `updateHost auto-splits a pasted http url into scheme and host`() {
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())))
        vm.updateHost("http://abs.example.com")
        assertEquals("http://", vm.scheme)
        assertEquals("abs.example.com", vm.host)
    }

    @Test
    fun `updateScheme ignores values that are not http or https`() {
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())))
        val before = vm.scheme
        vm.updateScheme("ftp://")
        assertEquals(before, vm.scheme)
    }

    @Test
    fun `onConnect with http url shows insecure warning`() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())))
        vm.updateScheme("http://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(InsecureConnectionType.HTTP, vm.insecureWarning)
        assertNull(vm.error)
    }

    @Test
    fun `onConnect success emits navigateToSelectLibraries with pending server and does not commit`() = runTest {
        val pending = fakePending()
        val repo = RecordingRepository(AuthenticateResult.Success(pending))
        val vm = makeVm(repo)
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.password = "pass"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        val emitted = vm.navigateToSelectLibraries.first()
        assertSame(pending, emitted)
        assertEquals(0, repo.commitCallCount)
        assertNull(vm.error)
    }

    @Test
    fun `onConnect success with single library auto-commits and emits navigateHome`() = runTest {
        val pending = singleLibraryPending()
        val repo = RecordingRepository(AuthenticateResult.Success(pending))
        val vm = makeVm(repo)
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.password = "pass"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        vm.navigateHome.first()
        assertEquals(1, repo.commitCallCount)
        assertNull(vm.error)
    }

    @Test
    fun `onConnect success with single library surfaces commit failure as error`() = runTest {
        val pending = singleLibraryPending()
        val repo = RecordingRepository(
            authResult = AuthenticateResult.Success(pending),
            commitResult = CommitSourceResult.Failure(RuntimeException("disk full")),
        )
        val vm = makeVm(repo)
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.password = "pass"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, repo.commitCallCount)
        assertNotNull(vm.error)
        assertTrue(vm.error?.contains("disk full") == true)
        assertFalse(vm.isLoading)
    }

    @Test
    fun `onConnect wrong credentials sets error`() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("Bad creds")))
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.password = "wrong"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Bad creds", vm.error)
    }

    @Test
    fun `onConnect network error sets connection-failed message`() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.NetworkError(Exception("timeout"))))
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.error?.contains("Connection failed") == true)
    }

    @Test
    fun `onInsecureWarningDismissed clears warning`() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())))
        vm.updateScheme("http://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.onConnect()
        vm.onInsecureWarningDismissed()
        assertNull(vm.insecureWarning)
    }

    @Test
    fun `onInsecureWarningAccepted calls authenticate with insecureAllowed true`() = runTest {
        val repo = RecordingRepository(AuthenticateResult.Success(fakePending()))
        val vm = makeVm(repo)
        vm.updateScheme("http://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.onInsecureWarningAccepted()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(repo.lastInsecureAllowed == true, "insecureAllowed must be true")
    }

    @Test
    fun `isLoading is false after login completes`() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("x")))
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.isLoading)
    }

    @Test
    fun `init with type=storyteller and editId prefills url username password from repo and token storage`() = runTest {
        val storyteller = Source(
            id = "st-1",
            url = SourceUrl.parse("http://media-server:8001")!!,
            isActive = false,
            insecureConnectionAllowed = true,
            username = "plamen",
            serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
        )
        val repo = RecordingRepository(
            authResult = AuthenticateResult.WrongCredentials("x"),
            storedById = mapOf("st-1" to storyteller),
        )
        val tokens = CountingTokenStorage(mutableMapOf("st-1" to "remembered"))
        val savedState = SavedStateHandle(mapOf("type" to "storyteller", "editId" to "st-1"))

        val vm = makeVm(repo, savedState = savedState, tokenStorage = tokens)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(AddSourceBackend.Storyteller, vm.backend)
        assertTrue(vm.isEditing)
        assertEquals("http://", vm.scheme)
        assertEquals("media-server:8001", vm.host)
        assertEquals("plamen", vm.username)
        assertEquals("remembered", vm.password)
    }

    // Regression pin: `parseBackend` used to accept any `SourceType.name.lowercase()` route
    // param, so `type=local_files` / `type=chitanka` / `type=gutenberg` would produce a
    // `Credentialed` backend — those SourceTypes have no SourceAdapter binding, so
    // tapping Connect would throw `IllegalStateException("no SourceAdapter bound
    // for ...")` on the UI thread. Gate the fallback on `descriptor.hasCredentials` so bad
    // deep links round-trip to the safe ABS default instead of crashing.
    @Test
    fun `init with type of a non-credentialed SourceType falls back to ABS instead of crashing`() = runTest {
        val savedState = SavedStateHandle(mapOf("type" to "local_files"))
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = savedState,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val backend = vm.backend
        assertTrue(backend is AddSourceBackend.Credentialed)
        assertEquals(
            com.riffle.core.models.SourceType.ABS,
            (backend as AddSourceBackend.Credentialed).sourceType,
        )
    }

    @Test
    fun `init with type=webdav and existing config enters edit mode with all fields prefilled`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig(
            baseUrl = "https://dav.example.com/store",
            username = "syncuser",
            password = "syncpass",
        )
        val store = RecordingConfigStore(initial = existing)
        val savedState = SavedStateHandle(mapOf("type" to "webdav"))

        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = savedState,
            configStore = store,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(AddSourceBackend.Webdav, vm.backend)
        assertTrue(vm.isEditingWebdav)
        assertEquals("https://", vm.scheme)
        assertEquals("dav.example.com/store", vm.host)
        assertEquals("syncuser", vm.username)
        assertEquals("syncpass", vm.password)
        assertNotNull(vm.webdavBanner.value)
    }

    @Test
    fun `init with type=webdav and no config stays in add mode and blanks the form`() = runTest {
        val savedState = SavedStateHandle(mapOf("type" to "webdav"))
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = savedState,
            configStore = RecordingConfigStore(initial = null),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(AddSourceBackend.Webdav, vm.backend)
        assertFalse(vm.isEditingWebdav)
        assertEquals("", vm.host)
        assertEquals("", vm.username)
        assertEquals("", vm.password)
        assertNull(vm.webdavBanner.value)
    }

    @Test
    fun `webdavBanner re-evaluates when the status store reports a new outcome`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig(
            baseUrl = "https://dav.example.com/store",
            username = "syncuser",
            password = "syncpass",
        )
        val store = RecordingConfigStore(initial = existing)
        val statusStore = AnnotationSyncStatusStore()
        // Seed an offline failure — UI should land on Pending.
        statusStore.report(CycleOutcome.Failed.Network(1_000L, "offline"))

        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "webdav")),
            configStore = store,
            statusStore = statusStore,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val pending = vm.webdavBanner.value
        assertNotNull(pending)
        assertEquals(WebdavBannerKind.Pending, pending!!.kind)
        // No successful sync yet → "Never", NOT "just now"/"1 d ago" derived from the failed attempt.
        assertEquals("Never", pending.lastSyncRelative)

        // Connectivity returns, sweep succeeds. Banner must flip Pending → Synced without the
        // screen being re-entered.
        statusStore.report(CycleOutcome.Success(atMs = 1_000_000L))
        testDispatcher.scheduler.advanceUntilIdle()

        val synced = vm.webdavBanner.value
        assertNotNull(synced)
        assertEquals(WebdavBannerKind.Synced, synced!!.kind)
        assertEquals("just now", synced.lastSyncRelative)
    }

    /**
     * Regression: the AddServer WebDAV banner and the main Settings row derive their kind from the
     * same [com.riffle.app.feature.annotationsync.deriveAnnotationSyncKind] function, so a Success
     * outcome with un-pushed books must downgrade to Pending on the banner too — otherwise the
     * banner would say "Synced" while Settings said "N book(s) pending". Pin the banner side here;
     * `SettingsViewModelTest` pins the Settings side; both would flip if the shared rule regressed.
     */
    @Test
    fun `webdavBanner is Pending when Success outcome has pending books unsynced`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig(
            baseUrl = "https://dav.example.com/store",
            username = "syncuser",
            password = "syncpass",
        )
        val statusStore = AnnotationSyncStatusStore().apply {
            report(CycleOutcome.Success(1_000L))
        }
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "webdav")),
            configStore = RecordingConfigStore(initial = existing),
            statusStore = statusStore,
            annotationDao = stubAnnotationDao(pendingBookCount = 2),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val banner = vm.webdavBanner.value
        assertNotNull(banner)
        assertEquals(WebdavBannerKind.Pending, banner!!.kind)
        assertTrue(
            banner.prescription?.contains("2 book") == true,
            "prescription should mention pending books, got: ${banner.prescription}",
        )
    }

    /**
     * Complements the previous test: when the pending count reactively drops to 0 (books get
     * pushed), the banner must flip Pending → Synced without navigating away and back. This is the
     * "update in realtime" half of the invariant — the Settings row also observes the same
     * pending-book count Flow, so both surfaces move together.
     */
    @Test
    fun `webdavBanner flips Pending to Synced when pending book count reactively drops to 0`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig(
            baseUrl = "https://dav.example.com/store",
            username = "syncuser",
            password = "syncpass",
        )
        val statusStore = AnnotationSyncStatusStore().apply {
            report(CycleOutcome.Success(1_000L))
        }
        val pending = MutableStateFlow(2)
        val dao = object : AnnotationDao {
            override fun observeForItem(sourceId: String, itemId: String) = flowOf(emptyList<AnnotationEntity>())
            override fun observeForSource(sourceId: String) = flowOf(emptyList<AnnotationEntity>())
            override suspend fun getForItem(sourceId: String, itemId: String) = emptyList<AnnotationEntity>()
            override suspend fun getAllForItemIncludingDeleted(sourceId: String, itemId: String) = emptyList<AnnotationEntity>()
            override suspend fun getById(id: String): AnnotationEntity? = null
            override suspend fun getByItemAndCfi(sourceId: String, itemId: String, cfi: String): AnnotationEntity? = null
            override suspend fun findImageForFigure(
                sourceId: String,
                itemId: String,
                chapterHref: String,
                imageHref: String?,
                imageSvg: String?,
            ): AnnotationEntity? = null
            override suspend fun upsert(entity: AnnotationEntity) {}
            override suspend fun upsertAll(annotations: List<AnnotationEntity>) {}
            override suspend fun tombstone(id: String, updatedAt: Long, deviceId: String) {}
            override suspend fun recolor(id: String, color: String, updatedAt: Long, deviceId: String) {}
            override suspend fun updateNote(id: String, note: String?, updatedAt: Long, deviceId: String) {}
            override fun observeAnnotationsByPosition(sourceId: String, itemId: String) = flowOf(emptyList<AnnotationEntity>())
            override suspend fun renameBookmark(id: String, title: String, updatedAt: Long, deviceId: String) {}
            override fun observePendingCountForBook(sourceId: String, itemId: String) = flowOf(0)
            override fun observePendingBookCountAcrossAll() = pending
            override suspend fun dirtySourceItems() = emptyList<DirtySourceItem>()
            override suspend fun markSynced(ids: List<String>, syncedAt: Long) {}
            override suspend fun purgeAgedTombstones(sourceId: String, itemId: String, cutoff: Long): Int = 0
            override suspend fun backfillNullOriginFontFamily(
                sourceId: String,
                itemId: String,
                fontFamily: String,
                updatedAt: Long,
                deviceId: String,
            ): Int = 0
            override suspend fun healSentinelOriginFontFamily(
                sourceId: String,
                itemId: String,
                sentinel: String,
                fontFamily: String,
                updatedAt: Long,
                deviceId: String,
            ): Int = 0
            override fun observeBooksWithHighlights(sourceId: String) =
                flowOf(emptyList<com.riffle.core.database.BookHighlightSummary>())
            override suspend fun updateEmphasisStyles(id: String, emphasisStyles: String, updatedAt: Long, deviceId: String): Int = 0
        }
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "webdav")),
            configStore = RecordingConfigStore(initial = existing),
            statusStore = statusStore,
            annotationDao = dao,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(WebdavBannerKind.Pending, vm.webdavBanner.value!!.kind)

        pending.value = 0
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(WebdavBannerKind.Synced, vm.webdavBanner.value!!.kind)
    }

    /**
     * Regression: when offline, WorkManager gates the sweep on CONNECTED and no CycleOutcome
     * reports fire. Without a wall-clock ticker in the combine, the "Last sync N ago" string
     * froze at whatever elapsed value was computed when connectivity dropped and never advanced.
     * The banner must re-emit on ticker signals alone so "1 h ago" becomes "2 h ago" without any
     * upstream state change. In production the ticker fires once a minute
     * ([WebdavBannerTickerModule]); here the test drives it explicitly.
     */
    @Test
    fun `webdavBanner lastSyncRelative advances with wall-clock time when no cycle outcomes fire`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig(
            baseUrl = "https://dav.example.com/store",
            username = "syncuser",
            password = "syncpass",
        )
        val statusStore = AnnotationSyncStatusStore()
        val clock = MutableClock(nowMs = 0L)
        // Successful sync 1 hour ago.
        val oneHourMs = 60L * 60L * 1_000L
        clock.nowMs = oneHourMs
        statusStore.report(CycleOutcome.Success(atMs = 0L))
        val ticker = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }

        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "webdav")),
            configStore = RecordingConfigStore(initial = existing),
            statusStore = statusStore,
            clock = clock,
            bannerTicker = ticker,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("1 h ago", vm.webdavBanner.value!!.lastSyncRelative)

        // Simulate going offline for another hour: only wall-clock advances. No config change,
        // no new CycleOutcome. Banner must still update because the ticker fires the combine,
        // which re-reads clock.nowMs().
        clock.nowMs = 2 * oneHourMs
        ticker.emit(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("2 h ago", vm.webdavBanner.value!!.lastSyncRelative)
    }

    @Test
    fun `onRemove for WebDAV clears the config store and emits navigateHome`() = runTest {
        val existing = com.riffle.core.domain.AnnotationSyncConfig("https://dav.example.com", "u", "p")
        val store = RecordingConfigStore(initial = existing)
        val savedState = SavedStateHandle(mapOf("type" to "webdav"))
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = savedState,
            configStore = store,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onRemove()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, store.clearCount)
        vm.navigateHome.first()
    }

    @Test
    fun `edit mode with wrong credentials does NOT remove the existing server`() = runTest {
        val storyteller = Source(
            id = "st-1",
            url = SourceUrl.parse("https://story.example.com")!!,
            isActive = false,
            insecureConnectionAllowed = false,
            username = "plamen",
            serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
        )
        val repo = RecordingRepository(
            authResult = AuthenticateResult.WrongCredentials("Bad creds"),
            storedById = mapOf("st-1" to storyteller),
        )
        val savedState = SavedStateHandle(mapOf("type" to "storyteller", "editId" to "st-1"))
        val vm = makeVm(repo, savedState = savedState)
        testDispatcher.scheduler.advanceUntilIdle()

        vm.password = "wrong-password"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Bad creds", vm.error)
        assertTrue(repo.removedIds.isEmpty(), "existing server must survive a failed edit attempt")
    }

    @Test
    fun `onRemove for Storyteller calls repository remove with the editing id and navigates home`() = runTest {
        val storyteller = Source(
            id = "st-1",
            url = SourceUrl.parse("http://media-server:8001")!!,
            isActive = false,
            insecureConnectionAllowed = true,
            username = "plamen",
            serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE,
        )
        val repo = RecordingRepository(
            authResult = AuthenticateResult.WrongCredentials("x"),
            storedById = mapOf("st-1" to storyteller),
        )
        val savedState = SavedStateHandle(mapOf("type" to "storyteller", "editId" to "st-1"))
        val vm = makeVm(repo, savedState = savedState)
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onRemove()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("st-1"), repo.removedIds)
        vm.navigateHome.first()
    }

    @Test
    fun `onConnect trims leading and trailing whitespace from username and password before authenticating`() = runTest {
        // Regression: a physical keyboard on iOS can insert a trailing space into a text field
        // (e.g. from autocorrect or a keyboard layout mismatch). The ViewModel must strip
        // whitespace from both credentials before passing them to the authenticator so that
        // "test " is treated identically to "test".
        val repo = RecordingRepository(AuthenticateResult.Success(singleLibraryPending()))
        val vm = makeVm(repo)
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.updateUsername(" admin ")
        vm.updatePassword(" pass ")
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("admin", repo.lastUsername)
        assertEquals("pass", repo.lastPassword)
    }

    @Test
    fun updateUsernameStripsTabCharacter() {
        // On iOS a hardware Tab key press inserts a '\t' into the next focused field.
        // updateUsername must strip it so the phantom character never enters the credential.
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("x")))
        vm.updateUsername("admin\t")
        assertEquals("admin", vm.username)
    }

    @Test
    fun updatePasswordStripsTabCharacter() {
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("x")))
        vm.updatePassword("\tpass")
        assertEquals("pass", vm.password)
    }

    @Test
    fun updateHostStripsTabCharacter() {
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("x")))
        vm.updateHost("abs.example.com\t")
        assertEquals("abs.example.com", vm.host)
    }

    // Regression: AndroidOnboardingSlot.Credentials only stored SourceType (not serverType), so
    // initialBackend=AddSourceBackend.Storyteller produced routeType="audiobookshelf" instead of
    // "storyteller". The ViewModel then parsed it as AUDIOBOOKSHELF, making the form show
    // "Add Audiobookshelf" and save the source with the wrong server type.
    @Test
    fun `init with type=storyteller resolves backend as Storyteller not Audiobookshelf`() {
        val savedState = SavedStateHandle(mapOf("type" to "storyteller"))
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials("x")), savedState = savedState)
        assertEquals(AddSourceBackend.Storyteller, vm.backend)
        val credentialed = vm.backend as? AddSourceBackend.Credentialed
        assertEquals(com.riffle.core.models.ServerType.STORYTELLER_SERVICE, credentialed?.serverType)
        assertEquals("storyteller", credentialed?.routeType)
    }

    @Test
    fun `type=audiobookshelf and type=storyteller produce distinct backends with distinct routeTypes`() {
        val absVm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "audiobookshelf")),
        )
        val stVm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials("x")),
            savedState = SavedStateHandle(mapOf("type" to "storyteller")),
        )
        val abs = absVm.backend as? AddSourceBackend.Credentialed
        val st = stVm.backend as? AddSourceBackend.Credentialed
        assertEquals(com.riffle.core.models.ServerType.AUDIOBOOKSHELF, abs?.serverType)
        assertEquals(com.riffle.core.models.ServerType.STORYTELLER_SERVICE, st?.serverType)
        assertTrue(abs?.routeType != st?.routeType, "Audiobookshelf and Storyteller must have distinct routeTypes")
    }

    // Regression: syncStale() + reconcileLinks() ran on Dispatchers.Main inside viewModelScope
    // before _navigateHome was sent. This blocked the UI thread for ~45s (heavy fuzzy matching).
    // Fix: send _navigateHome first to close the form, then launch sync in ApplicationScope
    // (survives ViewModel clearance) on Dispatchers.Default.
    @Test
    fun `Storyteller auth success sends navigateHome and runs sync in survivable scope`() = runTest {
        val pending = singleLibraryPending().copy(serverType = com.riffle.core.models.ServerType.STORYTELLER_SERVICE)
        val repo = RecordingRepository(AuthenticateResult.Success(pending))
        val syncer = RecordingStorytellerSyncer()
        val reconciler = RecordingReadaloudLinkReconciler()
        val vm = makeVm(
            repo,
            savedState = SavedStateHandle(mapOf("type" to "storyteller")),
            storytellerSyncer = syncer,
            readaloudMatcher = reconciler,
            // TestApplicationScope runs launchSurvivable on testDispatcher, so
            // advanceUntilIdle() drains both the ViewModel coroutine and the survivable launch.
            applicationScope = TestApplicationScope(),
        )
        vm.updateScheme("https://")
        vm.updateHost("storyteller.example.com")
        vm.username = "admin"
        vm.password = "pass"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        vm.navigateHome.first()
        assertEquals(1, repo.commitCallCount)
        assertEquals(1, syncer.syncStaleCallCount, "syncStale must be called after Storyteller auth")
        assertEquals(1, reconciler.reconcileCallCount, "reconcileLinks must be called after Storyteller auth")
    }

    @Test
    fun `ABS auth success does not call syncStale or reconcileLinks`() = runTest {
        val pending = singleLibraryPending()
        val repo = RecordingRepository(AuthenticateResult.Success(pending))
        val syncer = RecordingStorytellerSyncer()
        val reconciler = RecordingReadaloudLinkReconciler()
        val vm = makeVm(
            repo,
            savedState = SavedStateHandle(mapOf("type" to "audiobookshelf")),
            storytellerSyncer = syncer,
            readaloudMatcher = reconciler,
        )
        vm.updateScheme("https://")
        vm.updateHost("abs.example.com")
        vm.username = "admin"
        vm.password = "pass"
        vm.onConnect()
        testDispatcher.scheduler.advanceUntilIdle()
        vm.navigateHome.first()
        assertEquals(0, syncer.syncStaleCallCount, "syncStale must NOT be called for non-Storyteller auth")
        assertEquals(0, reconciler.reconcileCallCount, "reconcileLinks must NOT be called for non-Storyteller auth")
    }

    @Test
    fun typedAudiobookshelfUrlLoadsTheServersSignInOptions() = runTest {
        val openId = FakeOpenIdSignIn(options = ssoOnly)
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())), openIdSignIn = openId)

        vm.updateHost("abs.example.com")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ssoOnly, vm.signInOptions)
        assertEquals(listOf("https://abs.example.com"), openId.optionsRequestedFor)
    }

    @Test
    fun signInOptionsWaitForTypingToSettle() = runTest {
        val openId = FakeOpenIdSignIn(options = ssoOnly)
        val vm = makeVm(fakeRepo(AuthenticateResult.Success(fakePending())), openIdSignIn = openId)

        vm.updateHost("abs")
        vm.updateHost("abs.ex")
        vm.updateHost("abs.example.com")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("https://abs.example.com"), openId.optionsRequestedFor)
    }

    @Test
    fun nonAudiobookshelfBackendsNeverQuerySignInOptions() = runTest {
        val openId = FakeOpenIdSignIn(options = ssoOnly)
        val vm = makeVm(
            fakeRepo(AuthenticateResult.Success(fakePending())),
            savedState = SavedStateHandle(mapOf("type" to "storyteller")),
            openIdSignIn = openId,
        )

        vm.updateHost("st.example.com")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(emptyList(), openId.optionsRequestedFor)
        assertEquals(SignInOptions.PasswordOnly, vm.signInOptions)
    }

    @Test
    fun browserSignInWithOneLibraryCommitsAndNavigatesHome() = runTest {
        val repo = RecordingRepository(AuthenticateResult.WrongCredentials())
        val pending = singleLibraryPending()
        val openId = FakeOpenIdSignIn(options = ssoOnly, result = OpenIdSignInResult.Success(pending))
        val vm = makeVm(repo, openIdSignIn = openId)
        vm.updateHost("abs.example.com")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        vm.navigateHome.first()
        assertSame(pending, repo.lastCommitted)
        assertNull(openId.lastExpectedUserId)
        assertEquals(false, openId.lastInsecureAllowed)
        assertFalse(vm.isAwaitingBrowserSignIn)
        assertNull(vm.error)
    }

    @Test
    fun browserSignInWithSeveralLibrariesGoesToLibrarySelection() = runTest {
        val repo = RecordingRepository(AuthenticateResult.WrongCredentials())
        val pending = fakePending()
        val vm = makeVm(repo, openIdSignIn = FakeOpenIdSignIn(result = OpenIdSignInResult.Success(pending)))
        vm.updateHost("abs.example.com")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertSame(pending, vm.navigateToSelectLibraries.first())
        assertEquals(0, repo.commitCallCount)
    }

    @Test
    fun browserReauthMustReturnAsTheStoredAccountAndKeepsTheSourceId() = runTest {
        val stored = fakeServer().copy(id = "abs-1", absUserId = "u-1")
        val repo = RecordingRepository(AuthenticateResult.WrongCredentials(), storedById = mapOf("abs-1" to stored))
        val openId = FakeOpenIdSignIn(options = ssoOnly, result = OpenIdSignInResult.Success(singleLibraryPending()))
        val vm = makeVm(
            repo,
            savedState = SavedStateHandle(mapOf("type" to "audiobookshelf", "editId" to "abs-1")),
            openIdSignIn = openId,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("u-1", openId.lastExpectedUserId)
        assertEquals("abs-1", repo.lastCommitted?.editingSourceId)
        assertEquals(ssoOnly, vm.signInOptions)
    }

    @Test
    fun browserSignInAsAnotherAccountShowsAnErrorAndSavesNothing() = runTest {
        val repo = RecordingRepository(AuthenticateResult.WrongCredentials())
        val vm = makeVm(repo, openIdSignIn = FakeOpenIdSignIn(result = OpenIdSignInResult.AccountMismatch))
        vm.updateHost("abs.example.com")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Signed in as a different account", vm.error)
        assertEquals(0, repo.commitCallCount)
    }

    @Test
    fun unlistedRedirectUriExplainsWhatTheServerAdminMustChange() = runTest {
        val vm = makeVm(
            fakeRepo(AuthenticateResult.WrongCredentials()),
            openIdSignIn = FakeOpenIdSignIn(result = OpenIdSignInResult.RedirectNotAllowed("Invalid redirect_uri")),
        )
        vm.updateHost("abs.example.com")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Redirect not allowed", vm.error)
    }

    @Test
    fun cancelledBrowserSignInLeavesNoError() = runTest {
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials()), openIdSignIn = FakeOpenIdSignIn(result = OpenIdSignInResult.Cancelled))
        vm.updateHost("abs.example.com")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.error)
        assertFalse(vm.isAwaitingBrowserSignIn)
    }

    @Test
    fun cancelStopsTheWaitingBrowserSignIn() = runTest {
        val openId = FakeOpenIdSignIn(waitUntilCancelled = true)
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials()), openIdSignIn = openId)
        vm.updateHost("abs.example.com")
        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.isAwaitingBrowserSignIn)

        vm.onCancelBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(openId.wasCancelled)
        assertFalse(vm.isAwaitingBrowserSignIn)
    }

    @Test
    fun browserSignInOverHttpAsksForConsentFirst() = runTest {
        val openId = FakeOpenIdSignIn(result = OpenIdSignInResult.Cancelled)
        val vm = makeVm(fakeRepo(AuthenticateResult.WrongCredentials()), openIdSignIn = openId)
        vm.updateScheme("http://")
        vm.updateHost("abs.local")

        vm.onBrowserSignIn()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(InsecureConnectionType.HTTP, vm.insecureWarning)
        assertEquals(0, openId.signInCalls)

        vm.onInsecureWarningAccepted()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, openId.signInCalls)
        assertEquals(true, openId.lastInsecureAllowed)
    }

    @Test
    fun acceptingTheHttpWarningForPasswordLoginStillUsesPasswordLogin() = runTest {
        val repo = RecordingRepository(AuthenticateResult.Success(singleLibraryPending()))
        val openId = FakeOpenIdSignIn()
        val vm = makeVm(repo, openIdSignIn = openId)
        vm.updateScheme("http://")
        vm.updateHost("abs.local")
        vm.username = "admin"
        vm.password = "pass"

        vm.onConnect()
        vm.onInsecureWarningAccepted()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, repo.lastInsecureAllowed)
        assertEquals(0, openId.signInCalls)
    }
}
