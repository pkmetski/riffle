package com.riffle.feature.source.ui.oreilly

import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the shared O'Reilly login logic (U-11). This is the single view-model both the Android
 * `OReillyLoginScreen` host and the iOS `IosOReillyLoginScreen` host drive, so running it in
 * commonTest exercises the iOS code path. Android counterpart: the same class, same test, on JVM.
 *
 * Uses an [UnconfinedTestDispatcher]-backed scope rather than `backgroundScope` because
 * `advanceUntilIdle()` does not drain background work on Kotlin/Native; Unconfined runs the launched
 * commit eagerly so the assertions see its effect.
 */
class OReillyLoginCommonViewModelTest {

    private class FakeSourceRepository(
        private val commitResult: CommitSourceResult,
    ) : SourceRepository {
        var committedToken: String? = null
        var committedType: SourceType? = null

        override fun observeAll(): Flow<List<Source>> = flowOf(emptyList())
        override suspend fun getActive(): Source? = null
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult {
            committedToken = pending.token
            committedType = pending.sourceType
            return commitResult
        }
        override suspend fun setActive(sourceId: String) = Unit
        override suspend fun remove(sourceId: String) = Unit
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private fun successRepo() = FakeSourceRepository(
        CommitSourceResult.Success(
            Source(
                id = "oreilly",
                url = SourceUrl.parse("https://learning.oreilly.com")!!,
                isActive = true,
                insecureConnectionAllowed = false,
                username = "",
            ),
        ),
    )

    @Test
    fun harvestingTheCookieCommitsTheSessionTokenAndSignalsDone() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val repo = successRepo()
        val vm = OReillyLoginCommonViewModel(repo, scope)

        var doneFired = false
        scope.launch { vm.done.collect { doneFired = true } }

        vm.onTokenHarvested("orm-jwt=abc; session=def")

        assertEquals("orm-jwt=abc; session=def", repo.committedToken, "full cookie header is the token")
        assertEquals(SourceType.OREILLY, repo.committedType)
        assertEquals(OReillyLoginCommonViewModel.State.Installing, vm.state.value)
        assertTrue(doneFired, "success signals done")
        scope.cancel()
    }

    @Test
    fun aFailedCommitMovesToErrorState() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val repo = FakeSourceRepository(CommitSourceResult.Failure(RuntimeException("disk full")))
        val vm = OReillyLoginCommonViewModel(repo, scope)

        vm.onTokenHarvested("orm-jwt=abc")

        assertEquals(OReillyLoginCommonViewModel.State.Error, vm.state.value)
        scope.cancel()
    }

    @Test
    fun retryFromErrorReturnsToSigningIn() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val repo = FakeSourceRepository(CommitSourceResult.Failure(RuntimeException("nope")))
        val vm = OReillyLoginCommonViewModel(repo, scope)

        vm.onTokenHarvested("orm-jwt=abc")
        assertEquals(OReillyLoginCommonViewModel.State.Error, vm.state.value)

        vm.retry()
        assertEquals(OReillyLoginCommonViewModel.State.SigningIn, vm.state.value)
        scope.cancel()
    }

    @Test
    fun repeatedHarvestsDoNotReInstall() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val repo = successRepo()
        val vm = OReillyLoginCommonViewModel(repo, scope)

        vm.onTokenHarvested("orm-jwt=abc")
        vm.onTokenHarvested("orm-jwt=abc")

        // Second call is a no-op while Installing — the cookie is committed once.
        assertEquals(OReillyLoginCommonViewModel.State.Installing, vm.state.value)
        scope.cancel()
    }
}
