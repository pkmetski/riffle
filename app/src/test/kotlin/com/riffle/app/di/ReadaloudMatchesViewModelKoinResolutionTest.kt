package com.riffle.app.di

import com.riffle.core.domain.ReadaloudReviewRepository
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.usecase.ReadaloudReviewActions
import com.riffle.feature.settings.ui.readaloud.ReadaloudMatchesViewModel
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.assertNotNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Regression: ReadaloudMatchesViewModel was registered as `viewModel { savedStateHandle = get() }`
 * while AppShell resolves it via `koin.get { parametersOf(sourceId) }` (not koinViewModel), so the
 * graph had no SavedStateHandle to resolve and the Readaloud Matches screen crashed with
 * NoDefinitionFoundException. The definition must build the handle from the passed sourceId.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadaloudMatchesViewModelKoinResolutionTest {

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private val leafFakes = module {
        single<ReadaloudReviewRepository> { mockk(relaxed = true) }
        single<ReadaloudReviewActions> { mockk(relaxed = true) }
        single<SourceRepository> { mockk(relaxed = true) }
        single<TokenStorage> { mockk(relaxed = true) }
    }

    @Test
    fun resolvesViaParametersOfWithoutSavedStateHandleInGraph() {
        val koin = koinApplication {
            modules(riffleViewModelKoinModules())
            modules(leafFakes)
        }.koin

        val vm = koin.get<ReadaloudMatchesViewModel> { parametersOf("source-1") }

        assertNotNull(vm)
    }
}
