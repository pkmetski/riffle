package com.riffle.core.domain

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppUpdatePreferencesStoreTest {

    private val fake = FakeAppUpdatePreferencesStore()

    @Test
    fun betaUpdatesEnabledDefaultsFalse() = runTest {
        assertFalse(fake.betaUpdatesEnabled.first(), "betaUpdatesEnabled should default to false")
    }

    @Test
    fun setBetaUpdatesEnabledPersists() = runTest {
        fake.setBetaUpdatesEnabled(true)
        assertTrue(fake.betaUpdatesEnabled.first(), "betaUpdatesEnabled should be true after setting true")
    }

    @Test
    fun seenUpdateVersionNameDefaultsEmpty() = runTest {
        assertEquals("", fake.seenUpdateVersionName.first(), "seenUpdateVersionName should default to empty")
    }

    @Test
    fun setSeenUpdateVersionNamePersists() = runTest {
        fake.setSeenUpdateVersionName("2.51.0-beta.2")
        assertEquals(
            "2.51.0-beta.2",
            fake.seenUpdateVersionName.first(),
            "seenUpdateVersionName should persist the set value",
        )
    }
}
