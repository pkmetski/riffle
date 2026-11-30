package com.riffle.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosAppUpdatePreferencesStoreImplTest {

    private val keys = listOf("auto_update_enabled", "beta_updates_enabled", "seen_update_version_name")

    @BeforeTest
    fun clear() = keys.forEach { NSUserDefaults.standardUserDefaults.removeObjectForKey(it) }

    @AfterTest
    fun cleanup() = keys.forEach { NSUserDefaults.standardUserDefaults.removeObjectForKey(it) }

    private fun buildStore() = AppUpdatePreferencesStoreImpl(IosKeyValueStore())

    @Test
    fun `defaults to auto-update on and zero seen version`() = runTest {
        val store = buildStore()

        assertTrue(store.autoUpdateEnabled.first())
        assertEquals("", store.seenUpdateVersionName.first())
    }

    @Test
    fun `setAutoUpdateEnabled is observable without a restart`() = runTest {
        val store = buildStore()

        store.setAutoUpdateEnabled(true)

        assertTrue(store.autoUpdateEnabled.first(), "the flow must replay the new value")
    }

    @Test
    fun `setSeenUpdateVersionName is observable without a restart`() = runTest {
        val store = buildStore()

        store.setSeenUpdateVersionName("2.51.0-beta.2")

        assertEquals("2.51.0-beta.2", store.seenUpdateVersionName.first())
    }

    @Test
    fun `values persist across store instances`() = runTest {
        buildStore().apply {
            setAutoUpdateEnabled(true)
            setSeenUpdateVersionName("1.7.0")
        }

        val reopened = buildStore()

        assertTrue(reopened.autoUpdateEnabled.first(), "auto-update must survive a new instance")
        assertEquals("1.7.0", reopened.seenUpdateVersionName.first())
    }

    @Test
    fun `betaUpdatesEnabled persists across store instances`() = runTest {
        buildStore().setBetaUpdatesEnabled(true)

        val reopened = buildStore()

        assertTrue(reopened.betaUpdatesEnabled.first(), "betaUpdatesEnabled must survive a new instance")
    }

    @Test
    fun `seenUpdateVersionName persists across store instances`() = runTest {
        buildStore().setSeenUpdateVersionName("9.9.9")

        val reopened = buildStore()

        assertEquals("9.9.9", reopened.seenUpdateVersionName.first(), "seen version name must survive a new instance")
    }

    @Test
    fun `betaUpdatesEnabled defaults to false`() = runTest {
        val store = buildStore()
        assertFalse(store.betaUpdatesEnabled.first(), "betaUpdatesEnabled should default to false")
    }

    @Test
    fun `setBetaUpdatesEnabled is observable without a restart`() = runTest {
        val store = buildStore()
        store.setBetaUpdatesEnabled(true)
        assertTrue(store.betaUpdatesEnabled.first(), "the flow must replay the new value")
    }

    @Test
    fun `seenUpdateVersionName defaults to empty`() = runTest {
        val store = buildStore()
        assertEquals("", store.seenUpdateVersionName.first(), "seen version name should default to empty")
    }
}
