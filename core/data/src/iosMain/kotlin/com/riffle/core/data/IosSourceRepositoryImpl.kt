package com.riffle.core.data

import com.riffle.core.data.sources.SourceVersionResolver
import com.riffle.core.data.sources.SyncNamespaceResolver
import com.riffle.core.data.sources.toDomain
import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryEntity
import com.riffle.core.database.SourceDao
import com.riffle.core.database.SourceEntity
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.ReadaloudSidecarPurger
import com.riffle.core.domain.RemoteUserIdResolver
import com.riffle.core.domain.SourceFilesCleaner
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.SyncNamespace
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.network.AbsServerInfoApi
import com.riffle.core.network.KomgaServerInfoApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import platform.Foundation.NSUUID

class IosSourceRepositoryImpl(
    private val dao: SourceDao,
    private val libraryDao: LibraryDao,
    private val tokenStorage: TokenStorage,
    absServerInfoApi: AbsServerInfoApi,
    komgaServerInfoApi: KomgaServerInfoApi,
    kavitaServerInfoApi: com.riffle.core.network.KavitaServerInfoApi,
    remoteUserIdResolvers: Map<SourceType, RemoteUserIdResolver>,
    private val dispatchers: DispatcherProvider,
    private val filesCleaner: SourceFilesCleaner,
    // Lambda to break the SourceRepository ↔ ReadaloudSidecarStore DI cycle, matching Android's
    // SourceRepositoryImpl: the store needs this repository for per-source credentials, and the
    // repository needs the purger to drop sidecars on source removal.
    private val sidecarPurger: () -> ReadaloudSidecarPurger,
) : SourceRepository {

    // The same commonMain lookups Android's SourceRepositoryImpl runs (#1101): the version used
    // to be a hard-coded null here, and ensureSyncNamespace fell through to the interface default
    // (LocalOnly for everything), which starved the annotation sweep of anything to push.
    private val versionResolver = SourceVersionResolver(tokenStorage, absServerInfoApi, komgaServerInfoApi, kavitaServerInfoApi)
    private val namespaceResolver = SyncNamespaceResolver(
        sourceLookup = { id -> dao.getById(id)?.toDomain() },
        tokenStorage = tokenStorage,
        remoteUserIdResolvers = remoteUserIdResolvers,
        persistRemoteId = { id, remoteId -> dao.setAbsUserId(id, remoteId) },
    )

    override fun observeAll(): Flow<List<Source>> =
        dao.observeAll().map { list ->
            list.map { it.toDomain() }.sortedBy { it.type.ordinal }
        }

    override suspend fun getActive(): Source? = dao.getActive()?.toDomain()

    override suspend fun getById(sourceId: String): Source? = dao.getById(sourceId)?.toDomain()

    override suspend fun commit(
        pending: PendingSource,
        hiddenLibraryIds: Set<String>,
    ): CommitSourceResult {
        val editingExisting = pending.editingSourceId?.let { dao.getById(it) }
        val id = pending.editingSourceId ?: NSUUID().UUIDString
        // Save credentials before inserting the row so the first observer read already sees the token.
        tokenStorage.saveToken(id, pending.token)
        tokenStorage.savePassword(id, pending.password)
        pending.refreshToken?.let { tokenStorage.saveRefreshToken(id, it) }
        return try {
            val entity = SourceEntity(
                id = id,
                url = pending.url.value,
                isActive = false,
                insecureConnectionAllowed = pending.insecureConnectionAllowed,
                username = pending.username,
                serverType = pending.serverType.name,
                absUserId = pending.userId.takeIf { it.isNotBlank() },
                type = pending.sourceType.name,
            )
            // In-place re-auth/edit: reuse the id and keep the row's existing active state, so the
            // user's source-keyed downloads, annotations and progress survive and the re-authenticated
            // source is not silently deactivated. Mirrors CredentialedSourceInstaller on Android.
            val inserted = if (editingExisting != null) {
                val preserved = entity.copy(isActive = editingExisting.isActive)
                dao.upsert(preserved)
                preserved
            } else {
                dao.upsertAsFirstIfNoActive(entity)
            }
            val libraryRows = pending.libraries.map {
                LibraryEntity(id = it.id, name = it.name, mediaType = it.mediaType, sourceId = id)
            }
            libraryDao.replaceAllForSource(sourceId = id, libraries = libraryRows)
            CommitSourceResult.Success(inserted.toDomain())
        } catch (t: Throwable) {
            // Only roll back credentials for a brand-new source. On an in-place edit the id belongs to
            // an existing source whose freshly re-authenticated credentials are valid; deleting them
            // would strand that surviving row with no token.
            if (editingExisting == null) {
                tokenStorage.deleteToken(id)
                tokenStorage.deletePassword(id)
                tokenStorage.deleteRefreshToken(id)
            }
            CommitSourceResult.Failure(t)
        }
    }

    override suspend fun setActive(sourceId: String) {
        dao.setActiveAtomic(sourceId)
    }

    override suspend fun clearActive() {
        dao.clearActiveFlag()
    }

    override suspend fun remove(sourceId: String) {
        dao.deleteSourceGraph(sourceId)
        tokenStorage.deleteToken(sourceId)
        tokenStorage.deletePassword(sourceId)
        tokenStorage.deleteRefreshToken(sourceId)
        // The file stores live outside the database, so the graph delete above doesn't touch
        // them — purge the source's downloaded/cached files so they don't leak on disk (#1101).
        filesCleaner.deleteAllForSource(sourceId)
        // Readaloud sidecars are keyed to the storyteller source id; a re-added source shouldn't
        // inherit sidecars from its predecessor (parity with Android's SourceRepositoryImpl).
        sidecarPurger().purgeSource(sourceId)
    }

    override suspend fun getSourceVersion(sourceId: String): String? {
        val source = dao.getById(sourceId)?.toDomain() ?: return null
        return versionResolver.resolve(source)
    }

    // Off Main for the same reason as Android: this runs on the reader cold-open path, and the
    // first call for a legacy row includes a network round-trip to fetch the remote user id.
    override suspend fun ensureSyncNamespace(sourceId: String): SyncNamespace = withContext(dispatchers.io) {
        namespaceResolver.resolve(sourceId)
    }
}
