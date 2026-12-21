package com.riffle.feature.source.ui

import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.Library
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SelectLibrariesViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `onContinue for a re-auth removes the old source before committing the replacement`() = runTest {
        val repo = RecordingRepository()
        val vm = SelectLibrariesViewModel(repo, FakeSourceUiStrings)
        vm.bind(pending(editingSourceId = "old-source-id"))

        vm.onContinue()
        advanceUntilIdle()

        assertEquals(listOf("old-source-id"), repo.removedIds)
        assertEquals(1, repo.commitCallCount)
        assertEquals(
            listOf("remove:old-source-id", "commit"),
            repo.callLog,
            "old source must be removed before the replacement is committed so no duplicate remains",
        )
    }

    @Test
    fun `onContinue for a fresh add does not remove any source`() = runTest {
        val repo = RecordingRepository()
        val vm = SelectLibrariesViewModel(repo, FakeSourceUiStrings)
        vm.bind(pending(editingSourceId = null))

        vm.onContinue()
        advanceUntilIdle()

        assertTrue(repo.removedIds.isEmpty(), "a fresh add must not remove any source")
        assertEquals(1, repo.commitCallCount)
    }

    private fun pending(editingSourceId: String?) = PendingSource(
        url = SourceUrl.parse("https://abs.example.com")!!,
        username = "test",
        userId = "u1",
        token = "tok",
        password = "pw",
        insecureConnectionAllowed = false,
        libraries = listOf(
            Library("lib-1", "Books", "book", false),
            Library("lib-2", "Comics", "book", false),
        ),
        editingSourceId = editingSourceId,
    )

    private class RecordingRepository : SourceRepository {
        var commitCallCount = 0
        val removedIds = mutableListOf<String>()
        val callLog = mutableListOf<String>()

        override fun observeAll(): Flow<List<Source>> = emptyFlow()
        override suspend fun getActive(): Source? = null
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult {
            commitCallCount += 1
            callLog += "commit"
            return CommitSourceResult.Success(
                Source(
                    id = "new-source-id",
                    url = pending.url,
                    isActive = true,
                    insecureConnectionAllowed = false,
                    username = pending.username,
                ),
            )
        }
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {
            removedIds += sourceId
            callLog += "remove:$sourceId"
        }
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private object FakeSourceUiStrings : SourceUiStrings {
        override suspend fun enterValidUrl() = "enterValidUrl"
        override suspend fun parseWebdavUrl() = "parseWebdavUrl"
        override suspend fun authFailedCheckCredentials() = "authFailedCheckCredentials"
        override suspend fun couldntReachServer(detail: String?) = "couldntReachServer:$detail"
        override suspend fun tlsError(detail: String?) = "tlsError:$detail"
        override suspend fun sourceHttpError(code: Int) = "sourceHttpError:$code"
        override suspend fun couldntSaveSource(detail: String?) = "couldntSaveSource:$detail"
        override suspend fun connectionFailed(detail: String?) = "connectionFailed:$detail"
        override suspend fun connectedLibraryLoadFailed(detail: String?) = "connectedLibraryLoadFailed:$detail"
        override suspend fun webdavAuthFailedPrescription() = "webdavAuthFailedPrescription"
        override suspend fun webdavTlsFailedPrescription() = "webdavTlsFailedPrescription"
        override suspend fun sourceHttpRetry(code: Int) = "sourceHttpRetry:$code"
        override suspend fun syncFailedRetry() = "syncFailedRetry"
        override suspend fun couldntReachServerRetry() = "couldntReachServerRetry"
        override suspend fun booksPendingSyncShortly(count: Int) = "booksPendingSyncShortly:$count"
        override suspend fun booksPendingWaitingFirstSync(count: Int) = "booksPendingWaitingFirstSync:$count"
        override suspend fun never() = "never"
        override suspend fun justNow() = "justNow"
        override suspend fun minutesAgo(minutes: Long) = "minutesAgo:$minutes"
        override suspend fun hoursAgo(hours: Long) = "hoursAgo:$hours"
        override suspend fun daysAgo(days: Long) = "daysAgo:$days"
    }
}
