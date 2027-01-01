package com.riffle.core.data

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.Catalog
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CatalogFileStream
import com.riffle.core.catalog.CatalogHealth
import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.CatalogRoot
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.SortKey
import com.riffle.core.data.testing.TestApplicationScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SourceReachabilityObserverImplTest {

    private val probeInterval = 1_000L

    private fun source(id: String, type: SourceType = SourceType.ABS) = Source(
        id = id,
        url = SourceUrl.parse("http://$id.test")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "u",
        type = type,
    )

    private class FakeCatalog(
        var reachable: Boolean,
        override val sourceType: SourceType = SourceType.ABS,
    ) : Catalog {
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(rootId: String, sort: SortKey, page: Int, pageSize: Int, facet: FacetSelection?): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = throw UnsupportedOperationException()
        override suspend fun <T> withFileStream(
            itemId: String,
            format: BookFormat,
            handleHint: String?,
            block: suspend (CatalogFileStream) -> T,
        ): T = throw UnsupportedOperationException()
        override suspend fun connectivityCheck(): CatalogHealth = CatalogHealth(isReachable = reachable)
    }

    private class HangingCatalog(
        override val sourceType: SourceType = SourceType.ABS,
    ) : Catalog {
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(rootId: String, sort: SortKey, page: Int, pageSize: Int, facet: FacetSelection?): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = throw UnsupportedOperationException()
        override suspend fun <T> withFileStream(
            itemId: String,
            format: BookFormat,
            handleHint: String?,
            block: suspend (CatalogFileStream) -> T,
        ): T = throw UnsupportedOperationException()
        override suspend fun connectivityCheck(): CatalogHealth = kotlinx.coroutines.awaitCancellation()
    }

    private class ThrowingCatalog(
        override val sourceType: SourceType = SourceType.ABS,
    ) : Catalog {
        override suspend fun listRoots(): List<CatalogRoot> = emptyList()
        override suspend fun browse(rootId: String, sort: SortKey, page: Int, pageSize: Int, facet: FacetSelection?): List<CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int): List<CatalogItem> = emptyList()
        override suspend fun getItem(itemId: String): CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle = throw UnsupportedOperationException()
        override suspend fun <T> withFileStream(
            itemId: String,
            format: BookFormat,
            handleHint: String?,
            block: suspend (CatalogFileStream) -> T,
        ): T = throw UnsupportedOperationException()
        override suspend fun connectivityCheck(): CatalogHealth = throw RuntimeException("probe blew up")
    }

    private class FakeRegistry(private val catalogs: Map<String, Catalog?>) : CatalogRegistry {
        override suspend fun forActive(): Catalog? = catalogs.values.firstOrNull()
        override suspend fun forSource(source: Source): Catalog? = catalogs[source.id]
        override suspend fun forSourceId(sourceId: String): Catalog? = catalogs[sourceId]
    }

    private class FakeSourceRepository(sources: List<Source>) : com.riffle.core.domain.SourceRepository {
        private val flow = MutableStateFlow(sources)
        override fun observeAll() = flow
        override suspend fun getActive(): Source? = flow.value.firstOrNull { it.isActive }
        override suspend fun commit(pending: com.riffle.core.domain.PendingSource, hiddenLibraryIds: Set<String>) =
            com.riffle.core.domain.CommitSourceResult.Failure(RuntimeException())
        override suspend fun setActive(sourceId: String) = Unit
        override suspend fun remove(sourceId: String) = Unit
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private class FakeConnectivity(initial: Boolean) : ConnectivityObserver {
        private val _isOnline = MutableStateFlow(initial)
        override val isOnline: StateFlow<Boolean> = _isOnline
        fun setOnline(value: Boolean) {
            _isOnline.value = value
        }
    }

    private fun makeObserver(
        sources: List<Source>,
        catalogs: Map<String, Catalog?>,
        connectivity: FakeConnectivity,
        testScope: TestScope,
    ): SourceReachabilityObserverImpl {
        val dispatcher = UnconfinedTestDispatcher(testScope.testScheduler)
        val dispatchers = object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
        return SourceReachabilityObserverImpl(
            sourceRepository = FakeSourceRepository(sources),
            catalogRegistry = FakeRegistry(catalogs),
            connectivityObserver = connectivity,
            // backgroundScope, not a standalone CoroutineScope: reachability is now Eagerly, so its
            // perpetual probe loop must be torn down with the test or runTest never goes idle.
            applicationScope = TestApplicationScope(testScope.backgroundScope),
            dispatchers = dispatchers,
            probeIntervalMs = probeInterval,
        )
    }

    @Test
    fun isReachableTrueBeforeFirstProbeWhenOnline() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = true)), FakeConnectivity(true), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        // No time advanced yet: optimistic default must be online, never a false flash.
        assertTrue(reach.value)
    }

    @Test
    fun isReachableFalseWhenDeviceOffline() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = true)), FakeConnectivity(false), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(reach.value)
    }

    @Test
    fun probeFalseMarksSourceUnreachable() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = false)), FakeConnectivity(true), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(reach.value)
    }

    @Test
    fun probeThatThrowsMarksSourceUnreachable() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to ThrowingCatalog()), FakeConnectivity(true), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(reach.value)
    }

    @Test
    fun oneDeadSourceDoesNotDownOthers() = runTest {
        val observer = makeObserver(
            listOf(source("dead"), source("alive")),
            mapOf("dead" to FakeCatalog(reachable = false), "alive" to FakeCatalog(reachable = true)),
            FakeConnectivity(true),
            this,
        )
        val dead = observer.isReachable("dead")
        val alive = observer.isReachable("alive")
        backgroundScope.launch { dead.collect {} }
        backgroundScope.launch { alive.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(dead.value)
        assertTrue(alive.value)
    }

    @Test
    fun nullCatalogTreatedReachable() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to null), FakeConnectivity(true), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertTrue(reach.value)
    }

    @Test
    fun localFilesTreatedReachable() = runTest {
        val observer = makeObserver(
            listOf(source("local", type = SourceType.LOCAL_FILES)),
            mapOf("local" to null),
            FakeConnectivity(true),
            this,
        )
        val reach = observer.isReachable("local")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertTrue(reach.value)
    }

    @Test
    fun healsOnReconnect() = runTest {
        val catalog = FakeCatalog(reachable = false)
        val connectivity = FakeConnectivity(true)
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to catalog), connectivity, this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(reach.value)

        // Simulate portal login: server now reachable, and a transport blip forces a re-probe.
        catalog.reachable = true
        connectivity.setOnline(false)
        testScheduler.runCurrent()
        connectivity.setOnline(true)
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertTrue(reach.value)
    }

    @Test
    fun isReachableNowFalseWhenDeviceOffline() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = true)), FakeConnectivity(false), this)
        assertFalse(observer.isReachableNow("s1"))
    }

    @Test
    fun isReachableNowOptimisticWhenOnlineAndUnprobed() = runTest {
        // Probe hangs → the first result never lands, so isReachableNow is optimistically reachable
        // while online (no cold-start false-offline), until a probe actually resolves.
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to HangingCatalog()), FakeConnectivity(true), this)
        testScheduler.advanceTimeBy(probeInterval * 2)
        testScheduler.runCurrent()
        assertTrue(observer.isReachableNow("s1"))
    }

    @Test
    fun isReachableNowReflectsUnreachableWithoutAnyExternalSubscriber() = runTest {
        // The captive-portal guard (ReadaloudSession / LibraryItemDetail) reads isReachableNow with
        // nothing else collecting the observer. The eager probe must still make .value authoritative.
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = false)), FakeConnectivity(true), this)
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(observer.isReachableNow("s1"))
    }

    @Test
    fun isReachableReturnsTheSameInstancePerSource() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = true)), FakeConnectivity(true), this)
        // Repeated calls (e.g. a Room-backed flatMapLatest re-firing) must reuse one StateFlow, not
        // leak a fresh WhileSubscribed sharing coroutine into the application scope each time.
        assertSame(observer.isReachable("s1"), observer.isReachable("s1"))
    }

    @Test
    fun isReachableNowReflectsProbeWhenOnline() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = false)), FakeConnectivity(true), this)
        backgroundScope.launch { observer.reachability.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(observer.isReachableNow("s1"))
    }

    @Test
    fun periodicReprobeHealsStaleUnreachableWithoutReconnect() = runTest {
        // Owns the retired RiffleViewModel poll-retry / library-reemit claims: a source that was
        // unreachable must heal on the next periodic probe once the server responds again, with no
        // connectivity transition.
        val catalog = FakeCatalog(reachable = false)
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to catalog), FakeConnectivity(true), this)
        val reach = observer.isReachable("s1")
        backgroundScope.launch { reach.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(reach.value)

        catalog.reachable = true
        testScheduler.advanceTimeBy(probeInterval + 1)
        testScheduler.runCurrent()
        assertTrue(reach.value)
    }

    @Test
    fun anyUnreachableTrueWhenOneSourceDown() = runTest {
        val observer = makeObserver(
            listOf(source("dead"), source("alive")),
            mapOf("dead" to FakeCatalog(reachable = false), "alive" to FakeCatalog(reachable = true)),
            FakeConnectivity(true),
            this,
        )
        backgroundScope.launch { observer.anyUnreachable.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertTrue(observer.anyUnreachable.value)
    }

    @Test
    fun anyUnreachableTrueWhenDeviceOffline() = runTest {
        val observer = makeObserver(listOf(source("s1")), mapOf("s1" to FakeCatalog(reachable = true)), FakeConnectivity(false), this)
        backgroundScope.launch { observer.anyUnreachable.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertTrue(observer.anyUnreachable.value)
    }

    @Test
    fun anyUnreachableFalseWhenAllReachableAndOnline() = runTest {
        val observer = makeObserver(
            listOf(source("a"), source("b")),
            mapOf("a" to FakeCatalog(reachable = true), "b" to FakeCatalog(reachable = true)),
            FakeConnectivity(true),
            this,
        )
        backgroundScope.launch { observer.anyUnreachable.collect {} }
        testScheduler.advanceTimeBy(probeInterval / 2)
        testScheduler.runCurrent()
        assertFalse(observer.anyUnreachable.value)
    }
}
