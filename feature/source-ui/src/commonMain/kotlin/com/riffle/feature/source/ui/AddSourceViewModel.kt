package com.riffle.feature.source.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.common.Clock
import com.riffle.core.database.AnnotationDao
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
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.WebSourceDescriptors
import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.sources.SourceAdapter
import com.riffle.core.sources.auth.OpenIdSignIn
import com.riffle.core.sources.auth.OpenIdSignInResult
import com.riffle.core.sources.auth.SignInOptions
import com.riffle.core.sync.AnnotationSyncStatusStore
import com.riffle.core.sync.CycleOutcome
import com.riffle.feature.settings.AnnotationSyncKind
import com.riffle.feature.settings.deriveAnnotationSyncKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backend kind selectable in [AddSourceScreen]. WebDAV lives here as a peer to the browsable
 * catalog sources because it shares the same URL+username+password form shape — it's not a
 * content source in the domain sense (no [SourceType], no catalog), just a sync sidecar.
 *
 * Any new credentialed catalog source (Komga, Kavita, Calibre-Web, …) is a
 * [Credentialed(sourceType, serverType)] value — the screen and ViewModel look every piece of
 * per-source copy up on the [com.riffle.core.domain.WebSourceDescriptor] for `sourceType`, so
 * adding one doesn't grow either the enum or the screen's `when` blocks.
 */
sealed class AddSourceBackend {
    /**
     * String used as the `type=` route param when navigating to `AddSourceScreen`. Kept as a
     * property here (instead of on the callers or the enum's `.name`) so the sealed class stays
     * the single source of truth for both parse and serialise directions.
     */
    abstract val routeType: String

    /**
     * Any credentialed browsable source. `sourceType` picks the descriptor + authenticator;
     * `serverType` disambiguates ABS's Audiobookshelf/Storyteller split (a placeholder
     * [ServerType.AUDIOBOOKSHELF] is passed for non-ABS sources, which ignore it).
     */
    data class Credentialed(val sourceType: SourceType, val serverType: ServerType,) : AddSourceBackend() {
        override val routeType: String = when (sourceType) {
            // ABS carries two product-server variants under one SourceType until #441 — the
            // routes stay `type=audiobookshelf` / `type=storyteller` to preserve deep links.
            SourceType.ABS -> when (serverType) {
                ServerType.AUDIOBOOKSHELF -> "audiobookshelf"
                ServerType.STORYTELLER_SERVICE -> "storyteller"
            }
            else -> sourceType.name.lowercase()
        }
    }

    /** The annotation-sync WebDAV sidecar (ADR 0033) — a peer to Add Source, not a catalog. */
    object Webdav : AddSourceBackend() {
        override val routeType: String = "webdav"
    }

    companion object {
        /** Ready-to-navigate handles the Settings screens use to launch the shared Add form. */
        val Audiobookshelf: AddSourceBackend =
            Credentialed(SourceType.ABS, ServerType.AUDIOBOOKSHELF)
        val Storyteller: AddSourceBackend =
            Credentialed(SourceType.ABS, ServerType.STORYTELLER_SERVICE)
    }
}

class AddSourceViewModel constructor(
    private val repository: SourceRepository,
    // Per-SourceType credentialed authenticators (ADR 0053). Injected as a Koin map binding —
    // adding a new credentialed source contributes one entry to the map without touching this
    // ViewModel. Kept out of SourceRepository to avoid rippling a `sourceType` param through
    // every anonymous test fake for a Kotlin interface method with a single production caller.
    private val authenticators: Map<SourceType, SourceAdapter>,
    private val openIdSignIn: OpenIdSignIn,
    private val webdavConfigStore: AnnotationSyncConfigStore,
    private val webdavConnectionTester: WebdavConnectionTester,
    private val webdavStatusStore: AnnotationSyncStatusStore,
    private val sweepEnqueuer: AnnotationSweepEnqueuer,
    private val progressSyncTrigger: ProgressSyncTrigger,
    private val storytellerSyncer: StorytellerReadaloudCacheSyncer,
    private val readaloudMatcher: ReadaloudLinkReconciler,
    private val tokenStorage: TokenStorage,
    private val clock: Clock,
    private val annotationDao: AnnotationDao,
    private val bannerTicker: Flow<Unit>,
    private val strings: SourceUiStrings,
    private val applicationScope: ApplicationScope,
    private val dispatchers: DispatcherProvider,
    devDefaults: DevSourceDefaults = DevSourceDefaults.Empty,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    var backend by mutableStateOf<AddSourceBackend>(
        AddSourceBackend.Credentialed(SourceType.ABS, ServerType.AUDIOBOOKSHELF),
    )
        private set

    /** Source id when editing an existing Storyteller/ABS server; null for add or for WebDAV. */
    var editingServerId by mutableStateOf<String?>(null)
        private set

    /** True when the WebDAV backend already has a saved config (so we're editing, not adding). */
    var isEditingWebdav by mutableStateOf(false)
        private set
    val isEditing: Boolean get() = editingServerId != null || isEditingWebdav

    var scheme by mutableStateOf(initialScheme(devDefaults.url))
        private set
    var host by mutableStateOf(stripScheme(devDefaults.url))
        private set
    val url: String get() = scheme + host
    var username by mutableStateOf(devDefaults.username)
    var password by mutableStateOf(devDefaults.password)
    var isLoading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    /**
     * Reactive banner state derived from the stored WebDAV config, the in-memory cycle outcome,
     * and the last-success timestamp — so when the periodic sweep flips Failed.Network → Success
     * in the background, the on-screen card updates without the screen being re-entered. Caller
     * (the WebDAV screen) is responsible for only rendering this on the WebDAV backend; it stays
     * non-null whenever a config exists, regardless of which backend the user is editing.
     */
    val webdavBanner: StateFlow<WebdavBanner?> = combine(
        webdavConfigStore.observe(),
        webdavStatusStore.lastCycleOutcome,
        webdavStatusStore.lastSuccessAtMs,
        annotationDao.observePendingBookCountAcrossAll(),
        bannerTicker,
    ) { config, outcome, lastSuccessAtMs, pendingCount, _ ->
        config?.let { webdavBanner(it, outcome, pendingCount, lastSuccessAtMs) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var insecureWarning by mutableStateOf<InsecureConnectionType?>(null)

    var signInOptions by mutableStateOf(SignInOptions.PasswordOnly)
        private set

    var isAwaitingBrowserSignIn by mutableStateOf(false)
        private set

    private enum class SignInMethod { Password, OpenId }

    private var methodAwaitingInsecureConsent = SignInMethod.Password
    private var signInOptionsJob: Job? = null
    private var browserSignInJob: Job? = null
    private var editingSourceInsecureAllowed = false
    private var editingSourceUserId: String? = null

    private val _navigateToSelectLibraries = Channel<PendingSource>(Channel.CONFLATED)
    val navigateToSelectLibraries = _navigateToSelectLibraries.receiveAsFlow()

    private val _navigateHome = Channel<Unit>(Channel.CONFLATED)
    val navigateHome = _navigateHome.receiveAsFlow()

    init {
        backend = parseBackend(savedStateHandle.get<String>("type"))
        editingServerId = savedStateHandle.get<String>("editId")?.takeIf { it.isNotEmpty() }
        viewModelScope.launch { initFromRoute() }
    }

    private val offersBrowserSignIn: Boolean
        get() = backend == AddSourceBackend.Audiobookshelf

    private fun refreshSignInOptionsSoon() {
        if (!offersBrowserSignIn) return
        signInOptionsJob?.cancel()
        val serverUrl = SourceUrl.parse(url.trim())
        if (serverUrl == null) {
            signInOptions = SignInOptions.PasswordOnly
            return
        }
        signInOptionsJob = viewModelScope.launch {
            delay(SIGN_IN_OPTIONS_DEBOUNCE_MS)
            signInOptions = openIdSignIn.signInOptions(serverUrl, editingSourceInsecureAllowed)
        }
    }

    private suspend fun initFromRoute() {
        when (backend) {
            is AddSourceBackend.Credentialed -> {
                // Fixed-host credentialed sources (O'Reilly) have no user-entered URL — stamp the
                // descriptor's base host so `url` resolves and the URL field can be suppressed.
                val descriptor = com.riffle.core.domain.WebSourceDescriptors.forType((backend as AddSourceBackend.Credentialed).sourceType)
                if (descriptor?.hasNetworkHost == false) {
                    applyUrl(descriptor.urlPlaceholder.orEmpty())
                }
                val id = editingServerId ?: return
                val server = repository.getById(id) ?: return
                // tokenStorage.getPassword calls the Keychain on iOS — a blocking syscall that
                // can take 1–5 seconds on first access after app launch. Dispatch off Main so
                // the UI thread stays responsive while we wait.
                val resolvedPassword = withContext(dispatchers.io) {
                    tokenStorage.getPassword(id).orEmpty()
                }
                editingSourceInsecureAllowed = server.insecureConnectionAllowed
                editingSourceUserId = server.absUserId
                applyUrl(server.url.value)
                username = server.username
                password = resolvedPassword
            }
            AddSourceBackend.Webdav -> {
                // awaitLoad() is a no-op on Android (synchronous Keychain read in constructor)
                // but on iOS it waits for IosAnnotationSyncConfigStore's background Keychain read
                // to complete before we call observe().value — otherwise observe().first() returns
                // the initial null (not-yet-loaded) instead of the stored config.
                val existing = withContext(dispatchers.io) {
                    webdavConfigStore.awaitLoad()
                    webdavConfigStore.observe().value
                }
                if (existing != null) {
                    isEditingWebdav = true
                    applyUrl(existing.baseUrl)
                    username = existing.username
                    password = existing.password
                    // Banner content is driven by the reactive `webdavBanner` StateFlow above —
                    // intentionally no one-shot snapshot here, so the card refreshes when the
                    // background sweep flips the outcome.
                } else {
                    // Fresh WebDAV add — wipe ABS dev defaults so the form starts clean.
                    applyUrl("")
                    username = ""
                    password = ""
                }
            }
        }
    }

    private fun applyUrl(raw: String) {
        applyUrlParts(raw)
        refreshSignInOptionsSoon()
    }

    private fun applyUrlParts(raw: String) {
        when {
            raw.startsWith("https://") -> {
                scheme = "https://"
                host = raw.substring(8)
            }
            raw.startsWith("http://") -> {
                scheme = "http://"
                host = raw.substring(7)
            }
            else -> {
                host = raw
            }
        }
    }

    fun updateUsername(value: String) {
        // Tab characters are injected into the next-focused field on iOS when the user presses Tab
        // on a hardware keyboard to advance focus — strip them so the credential is never corrupted.
        username = value.replace("\t", "")
    }

    fun updatePassword(value: String) {
        password = value.replace("\t", "")
    }

    fun updateScheme(value: String) {
        if (value == "http://" || value == "https://") {
            scheme = value
            refreshSignInOptionsSoon()
        }
    }

    fun updateHost(value: String) {
        val stripped = value.replace("\t", "")
        val lower = stripped.lowercase()
        when {
            lower.startsWith("https://") -> {
                scheme = "https://"
                host = stripped.substring(8)
            }
            lower.startsWith("http://") -> {
                scheme = "http://"
                host = stripped.substring(7)
            }
            else -> host = stripped
        }
        refreshSignInOptionsSoon()
    }

    private fun initialScheme(devUrl: String): String =
        if (devUrl.startsWith("http://")) "http://" else "https://"

    private fun stripScheme(devUrl: String): String = when {
        devUrl.startsWith("https://") -> devUrl.substring(8)
        devUrl.startsWith("http://") -> devUrl.substring(7)
        else -> devUrl
    }

    fun onConnect() {
        error = null
        when (backend) {
            is AddSourceBackend.Credentialed -> connectServer()
            AddSourceBackend.Webdav -> connectWebdav()
        }
    }

    private fun connectServer() {
        val serverUrl = SourceUrl.parse(url.trim())
        if (serverUrl == null) {
            // Resolving localized copy is suspending on Compose Multiplatform, so the invalid-URL
            // message lands on the next dispatch instead of synchronously. No behavioural
            // difference for the user: nothing else is scheduled in between.
            viewModelScope.launch { error = strings.enterValidUrl() }
            return
        }
        if (serverUrl.value.startsWith("http://")) {
            methodAwaitingInsecureConsent = SignInMethod.Password
            insecureWarning = InsecureConnectionType.HTTP
            return
        }
        doAuthenticate(serverUrl, insecureAllowed = false)
    }

    fun onBrowserSignIn() {
        error = null
        val serverUrl = SourceUrl.parse(url.trim())
        if (serverUrl == null) {
            viewModelScope.launch { error = strings.enterValidUrl() }
            return
        }
        if (serverUrl.value.startsWith("http://") && !editingSourceInsecureAllowed) {
            methodAwaitingInsecureConsent = SignInMethod.OpenId
            insecureWarning = InsecureConnectionType.HTTP
            return
        }
        doBrowserSignIn(serverUrl, insecureAllowed = editingSourceInsecureAllowed)
    }

    fun onCancelBrowserSignIn() {
        browserSignInJob?.cancel()
        browserSignInJob = null
        isAwaitingBrowserSignIn = false
    }

    private fun doBrowserSignIn(serverUrl: SourceUrl, insecureAllowed: Boolean) {
        browserSignInJob?.cancel()
        browserSignInJob = viewModelScope.launch {
            isAwaitingBrowserSignIn = true
            try {
                when (val result = openIdSignIn.signIn(serverUrl, insecureAllowed, expectedUserId = editingSourceUserId)) {
                    is OpenIdSignInResult.Success -> onAuthenticated(result.pending, ServerType.AUDIOBOOKSHELF)
                    OpenIdSignInResult.Cancelled -> Unit
                    OpenIdSignInResult.AccountMismatch -> error = strings.browserSignInAccountMismatch()
                    is OpenIdSignInResult.RedirectNotAllowed -> error = strings.browserSignInRedirectNotAllowed()
                    is OpenIdSignInResult.ProviderError -> error = strings.browserSignInRefused(result.message)
                    is OpenIdSignInResult.InsecureConnection -> {
                        methodAwaitingInsecureConsent = SignInMethod.OpenId
                        insecureWarning = result.type
                    }
                    is OpenIdSignInResult.LibraryFetchFailed ->
                        error = strings.connectedLibraryLoadFailed(result.cause.message)
                    is OpenIdSignInResult.Failed -> error = strings.browserSignInFailed(result.cause.message)
                }
            } finally {
                isAwaitingBrowserSignIn = false
            }
        }
    }

    private fun connectWebdav() {
        val config = AnnotationSyncConfig(url.trim(), username.trim(), password.trim())
        viewModelScope.launch {
            isLoading = true
            when (val result = webdavConnectionTester.test(config)) {
                WebdavTestOutcome.UnparseableUrl -> error = strings.parseWebdavUrl()
                WebdavTestOutcome.Success -> {
                    webdavConfigStore.save(config)
                    sweepEnqueuer.enqueue()
                    progressSyncTrigger.sweepNow()
                    _navigateHome.send(Unit)
                }
                WebdavTestOutcome.AuthFailed -> error = strings.authFailedCheckCredentials()
                is WebdavTestOutcome.InvalidUrl -> error = result.message
                is WebdavTestOutcome.NetworkError -> error = strings.couldntReachServer(result.message)
                is WebdavTestOutcome.TlsError -> error = strings.tlsError(result.message)
                is WebdavTestOutcome.HttpError -> error = strings.sourceHttpError(result.code)
            }
            isLoading = false
        }
    }

    fun onInsecureWarningAccepted() {
        insecureWarning = null
        val serverUrl = SourceUrl.parse(url.trim()) ?: return
        when (methodAwaitingInsecureConsent) {
            SignInMethod.Password -> doAuthenticate(serverUrl, insecureAllowed = true)
            SignInMethod.OpenId -> doBrowserSignIn(serverUrl, insecureAllowed = true)
        }
    }

    fun onInsecureWarningDismissed() {
        insecureWarning = null
    }

    private fun doAuthenticate(serverUrl: SourceUrl, insecureAllowed: Boolean) {
        val credentialed = backend as? AddSourceBackend.Credentialed ?: return
        val serverType = credentialed.serverType
        val sourceType = credentialed.sourceType
        val authenticator = authenticators[sourceType]
            ?: error("no CredentialedAuthenticator bound for $sourceType — check CredentialedAuthenticatorModule")
        viewModelScope.launch {
            isLoading = true
            when (val result = authenticator.authenticate(serverUrl, username.trim(), password.trim(), insecureAllowed, serverType)) {
                is AuthenticateResult.Success -> onAuthenticated(result.pending, serverType)
                is AuthenticateResult.WrongCredentials -> error = result.message
                is AuthenticateResult.NetworkError -> error = strings.connectionFailed(result.cause.message)
                is AuthenticateResult.LibraryFetchFailed ->
                    error = strings.connectedLibraryLoadFailed(result.cause.message)
                is AuthenticateResult.InsecureConnection -> {
                    methodAwaitingInsecureConsent = SignInMethod.Password
                    insecureWarning = result.type
                }
            }
            isLoading = false
        }
    }

    private suspend fun onAuthenticated(pending: PendingSource, serverType: ServerType) {
        if (pending.libraries.size <= 1) {
            // Re-auth/edit commits in place by reusing the existing source id, so the
            // user's downloads, annotations and reading progress — all keyed on that id —
            // survive. Nothing is removed first, so a failed edit (wrong password, network
            // blip) never destroys the source either.
            val toCommit = editingServerId?.let { pending.copy(editingSourceId = it) } ?: pending
            when (val c = repository.commit(toCommit, hiddenLibraryIds = emptySet())) {
                is CommitSourceResult.Success -> {
                    _navigateHome.send(Unit)
                    if (serverType == ServerType.STORYTELLER_SERVICE) {
                        applicationScope.launchSurvivable {
                            runCatching { storytellerSyncer.syncStale() }
                            runCatching { readaloudMatcher.reconcileLinks() }
                        }
                    }
                }
                is CommitSourceResult.Failure ->
                    error = strings.couldntSaveSource(c.cause.message)
            }
        } else {
            val toSend = editingServerId?.let { pending.copy(editingSourceId = it) } ?: pending
            _navigateToSelectLibraries.send(toSend)
        }
    }

    /** Remove the current backend's stored configuration. Only meaningful in edit mode. */
    fun onRemove() {
        viewModelScope.launch {
            when (backend) {
                is AddSourceBackend.Credentialed ->
                    editingServerId?.let { repository.remove(it) }
                AddSourceBackend.Webdav -> webdavConfigStore.clear()
            }
            _navigateHome.send(Unit)
        }
    }

    private suspend fun webdavBanner(
        config: AnnotationSyncConfig,
        outcome: CycleOutcome,
        pendingBookCount: Int,
        lastSuccessAtMs: Long?,
    ): WebdavBanner {
        // Kind comes from the shared derivation so this banner cannot disagree with the Settings
        // "WebDAV" row (see [AnnotationSyncKind]). Prescription copy stays local because the
        // banner surfaces action guidance the Settings row does not.
        val bannerKind = when (deriveAnnotationSyncKind(config, outcome, pendingBookCount)) {
            AnnotationSyncKind.Synced -> WebdavBannerKind.Synced
            AnnotationSyncKind.Pending -> WebdavBannerKind.Pending
            AnnotationSyncKind.Error -> WebdavBannerKind.Error
            // config is non-null on this code path (banner is hidden otherwise), so Local is
            // unreachable — fall back to Pending defensively.
            AnnotationSyncKind.Local -> WebdavBannerKind.Pending
        }
        val prescription = when {
            outcome is CycleOutcome.Failed.Auth -> strings.webdavAuthFailedPrescription()
            outcome is CycleOutcome.Failed.Tls -> strings.webdavTlsFailedPrescription()
            outcome is CycleOutcome.Failed.Server -> strings.sourceHttpRetry(outcome.code)
            outcome is CycleOutcome.Failed.Unknown -> strings.syncFailedRetry()
            outcome is CycleOutcome.Failed.Network -> strings.couldntReachServerRetry()
            outcome is CycleOutcome.Success && pendingBookCount > 0 ->
                strings.booksPendingSyncShortly(pendingBookCount)
            outcome is CycleOutcome.NeverRun && pendingBookCount > 0 ->
                strings.booksPendingWaitingFirstSync(pendingBookCount)
            else -> null
        }
        return WebdavBanner(
            kind = bannerKind,
            host = webdavHostOf(config.baseUrl),
            baseUrl = config.baseUrl,
            username = config.username,
            lastSyncRelative = relativeSuccessTime(lastSuccessAtMs),
            prescription = prescription,
        )
    }

    /**
     * Renders "Last sync" as the elapsed time since the most recent *successful* push — not the
     * most recent attempt. A failing retry every few minutes would otherwise slide this forward to
     * "just now" while sync is in fact still broken.
     */
    private suspend fun relativeSuccessTime(lastSuccessAtMs: Long?): String {
        if (lastSuccessAtMs == null) return strings.never()
        val elapsedSec = (clock.nowMs() - lastSuccessAtMs) / 1_000L
        return when {
            elapsedSec < 60 -> strings.justNow()
            elapsedSec < 3_600 -> strings.minutesAgo(elapsedSec / 60)
            elapsedSec < 86_400 -> strings.hoursAgo(elapsedSec / 3_600)
            else -> strings.daysAgo(elapsedSec / 86_400)
        }
    }

    companion object {
        /** Koin named qualifier for the [webdavBanner]'s wall-clock ticker (once a minute). */
        const val WEBDAV_BANNER_TICKER = "webdavBannerTicker"

        internal const val SIGN_IN_OPTIONS_DEBOUNCE_MS = 500L
    }
}

enum class WebdavBannerKind { Synced, Pending, Error }

data class WebdavBanner(
    val kind: WebdavBannerKind,
    val host: String,
    val baseUrl: String,
    val username: String,
    val lastSyncRelative: String,
    val prescription: String?,
)

// Route param → backend mapping. Kept as a `when` so each Storyteller-like sub-flavour lives
// in one obvious place. Non-ABS sources use their SourceType name in lower-kebab; ABS routes
// spell their ServerType flavour to keep the "type=audiobookshelf/storyteller" URLs stable.
private fun parseBackend(raw: String?): AddSourceBackend = when (raw?.lowercase()) {
    null, "", "audiobookshelf" ->
        AddSourceBackend.Credentialed(SourceType.ABS, ServerType.AUDIOBOOKSHELF)
    "storyteller" ->
        AddSourceBackend.Credentialed(SourceType.ABS, ServerType.STORYTELLER_SERVICE)
    "webdav" -> AddSourceBackend.Webdav
    else -> {
        // Match any *credentialed* SourceType by lowercase name (SourceType.KOMGA → "komga").
        // Gate on the descriptor's `hasCredentials` so a bad deep link (`type=local_files`,
        // `type=chitanka`, `type=gutenberg`) can't produce a Credentialed backend that later
        // crashes in doAuthenticate with "no CredentialedAuthenticator bound for LOCAL_FILES".
        // ServerType.AUDIOBOOKSHELF is a filler — non-ABS descriptors ignore the discriminator.
        val lower = raw.lowercase()
        val descriptor = WebSourceDescriptors.all
            .firstOrNull { it.type.name.lowercase() == lower && it.hasCredentials }
        if (descriptor != null) {
            AddSourceBackend.Credentialed(descriptor.type, ServerType.AUDIOBOOKSHELF)
        } else {
            AddSourceBackend.Credentialed(SourceType.ABS, ServerType.AUDIOBOOKSHELF)
        }
    }
}
