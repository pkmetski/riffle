package com.riffle.feature.reader.session

import com.riffle.feature.reader.LocatorJson
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ServerJumpCoordinatorTest {

    private fun locatorJson(href: String, progression: Double = 0.0): LocatorJson =
        """{"href":"$href","locations":{"progression":$progression}}"""

    @Test
    fun `requestJump emits to serverLocatorEvents`() = runTest(UnconfinedTestDispatcher()) {
        val sjc = ServerJumpCoordinator<LocatorJson>()
        val received = mutableListOf<LocatorJson>()
        val job = launch { sjc.serverLocatorEvents.collect { received.add(it) } }
        sjc.requestJump(locatorJson("a.html", 0.1))
        job.cancel()
        assertEquals(1, received.size)
        assertEquals(locatorJson("a.html", 0.1), received.first())
    }

    @Test
    fun `markSuppressNext drops next requestJumpWithSuppressCheck exactly once`() = runTest(UnconfinedTestDispatcher()) {
        val sjc = ServerJumpCoordinator<LocatorJson>()
        val received = mutableListOf<LocatorJson>()
        val job = launch { sjc.serverLocatorEvents.collect { received.add(it) } }
        sjc.markSuppressNext()
        sjc.requestJumpWithSuppressCheck(locatorJson("a.html"))
        assertEquals(0, received.size, "first jump suppressed")
        sjc.requestJumpWithSuppressCheck(locatorJson("b.html"))
        assertEquals(1, received.size, "second jump passes")
        job.cancel()
    }

    @Test
    fun `requestJump ignores suppress latch`() = runTest(UnconfinedTestDispatcher()) {
        val sjc = ServerJumpCoordinator<LocatorJson>()
        val received = mutableListOf<LocatorJson>()
        val job = launch { sjc.serverLocatorEvents.collect { received.add(it) } }
        sjc.markSuppressNext()
        sjc.requestJump(locatorJson("a.html"))
        assertEquals(1, received.size, "unconditional jump bypasses suppress")
        job.cancel()
    }

    @Test
    fun `consumePendingStamp returns then clears`() {
        val sjc = ServerJumpCoordinator<LocatorJson>()
        assertNull(sjc.consumePendingStamp())
        sjc.setPendingStamp(42L)
        assertEquals(42L, sjc.consumePendingStamp())
        assertNull(sjc.consumePendingStamp(), "stamp cleared after consumption")
    }

    @Test
    fun `reset clears suppress and pending stamp`() = runTest(UnconfinedTestDispatcher()) {
        val sjc = ServerJumpCoordinator<LocatorJson>()
        sjc.markSuppressNext()
        sjc.setPendingStamp(7L)
        sjc.reset()
        val received = mutableListOf<LocatorJson>()
        val job = launch { sjc.serverLocatorEvents.collect { received.add(it) } }
        sjc.requestJumpWithSuppressCheck(locatorJson("a.html"))
        assertEquals(1, received.size, "reset cleared suppress")
        assertNull(sjc.consumePendingStamp(), "reset cleared pending stamp")
        job.cancel()
    }
}
