package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdateVersionsTest {

    @Test
    fun versionCodeOfParsesStandardTag() {
        assertEquals(10203, AppUpdateVersions.versionCodeOf("1.2.3"))
    }

    @Test
    fun versionCodeOfReturnsNullForMalformedTag() {
        assertNull(AppUpdateVersions.versionCodeOf("not-a-version"))
    }

    @Test
    fun evaluateReturnsUpdateAvailableWhenReleaseIsNewer() {
        val candidate = ReleaseCandidate(tagName = "v1.0.1", downloadUrl = "url", sizeBytes = 100L)
        val result = AppUpdateVersions.evaluate(currentVersionName = "1.0.0", release = candidate)
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
    }

    @Test
    fun evaluateReturnsUpToDateWhenReleaseIsNotNewer() {
        val candidate = ReleaseCandidate(tagName = "v1.0.0", downloadUrl = "url", sizeBytes = 100L)
        val result = AppUpdateVersions.evaluate(currentVersionName = "1.0.0", release = candidate)
        assertEquals(UpdateCheckResult.UpToDate, result)
    }

    @Test
    fun evaluateReturnsFailedForUnrecognizedTag() {
        val candidate = ReleaseCandidate(tagName = "nightly-2026-09-24", downloadUrl = "url", sizeBytes = 100L)
        val result = AppUpdateVersions.evaluate(currentVersionName = "1.0.0", release = candidate)
        assertTrue(result is UpdateCheckResult.Failed)
    }

    @Test
    fun badgeLinesAreStrippedFromChangelog() {
        val releases = listOf(
            ReleaseCandidate(
                tagName = "v1.0.1",
                downloadUrl = "",
                sizeBytes = 0L,
                body = "[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/pkmetski)\n\nReal release notes.",
            )
        )
        val result = AppUpdateVersions.listReleasesSince(releases, sinceVersionName = "")
        assertEquals("Real release notes.", result.single().changelog)
    }

    @Test
    fun changelogWithNoBadgeIsUnchanged() {
        val releases = listOf(
            ReleaseCandidate(
                tagName = "v1.0.1",
                downloadUrl = "",
                sizeBytes = 0L,
                body = "Bug fixes and improvements.",
            )
        )
        val result = AppUpdateVersions.listReleasesSince(releases, sinceVersionName = "")
        assertEquals("Bug fixes and improvements.", result.single().changelog)
    }

    @Test
    fun onlyBadgeLinesAreRemovedLeavingOtherMarkdown() {
        val body = """
            [![badge](https://img.shields.io/badge/foo-bar.svg)](https://example.com)

            ## What's new

            - Fixed a crash.
        """.trimIndent()
        val releases = listOf(
            ReleaseCandidate(tagName = "v1.0.1", downloadUrl = "", sizeBytes = 0L, body = body)
        )
        val result = AppUpdateVersions.listReleasesSince(releases, sinceVersionName = "")
        val changelog = result.single().changelog
        assertFalse(changelog.contains("[!["), "Badge line should have been stripped")
        assertTrue(changelog.contains("Fixed a crash"), "Real notes should be preserved")
    }

    @Test
    fun versionCodeOfStripsPreReleaseSuffix() {
        assertEquals(10500, AppUpdateVersions.versionCodeOf("1.5.0-beta1"))
        assertEquals(10500, AppUpdateVersions.versionCodeOf("1.5.0-rc2"))
        assertEquals(10500, AppUpdateVersions.versionCodeOf("1.5.0"))
    }

    @Test
    fun versionCodeOfReturnsNullForFourPartTagAfterStrip() {
        assertNull(AppUpdateVersions.versionCodeOf("1.5.0.1-beta1"))
    }

    @Test
    fun evaluateReturnsUpToDateWhenBetaMatchesInstalledVersionCode() {
        val candidate = ReleaseCandidate(tagName = "v1.5.0-beta1", downloadUrl = "", sizeBytes = 0)
        assertEquals(UpdateCheckResult.UpToDate, AppUpdateVersions.evaluate("1.5.0", candidate))
    }

    @Test
    fun evaluateOffersNextBetaOverInstalledBeta() {
        val candidate = ReleaseCandidate(tagName = "v2.51.0-beta.2", downloadUrl = "url", sizeBytes = 1)
        val result = AppUpdateVersions.evaluate("2.51.0-beta.1", candidate)
        assertTrue(result is UpdateCheckResult.UpdateAvailable, "beta.2 must be offered over installed beta.1")
        assertEquals("2.51.0-beta.2", (result as UpdateCheckResult.UpdateAvailable).update.versionName)
    }

    @Test
    fun evaluateDoesNotOfferSameBetaOverItself() {
        val candidate = ReleaseCandidate(tagName = "v2.51.0-beta.2", downloadUrl = "url", sizeBytes = 1)
        assertEquals(UpdateCheckResult.UpToDate, AppUpdateVersions.evaluate("2.51.0-beta.2", candidate))
    }

    @Test
    fun evaluateDoesNotOfferEarlierBetaOverLaterBeta() {
        val candidate = ReleaseCandidate(tagName = "v2.51.0-beta.1", downloadUrl = "url", sizeBytes = 1)
        assertEquals(UpdateCheckResult.UpToDate, AppUpdateVersions.evaluate("2.51.0-beta.2", candidate))
    }

    @Test
    fun evaluateOffersStableOverItsPrerelease() {
        val candidate = ReleaseCandidate(tagName = "v2.51.0", downloadUrl = "url", sizeBytes = 1)
        val result = AppUpdateVersions.evaluate("2.51.0-beta.2", candidate)
        assertTrue(result is UpdateCheckResult.UpdateAvailable, "stable must be offered over its own pre-release")
    }

    @Test
    fun evaluateDoesNotOfferPrereleaseOverStable() {
        val candidate = ReleaseCandidate(tagName = "v2.51.0-beta.2", downloadUrl = "url", sizeBytes = 1)
        assertEquals(UpdateCheckResult.UpToDate, AppUpdateVersions.evaluate("2.51.0", candidate))
    }

    @Test
    fun listReleasesSinceOffersNextBetaOverInstalledBeta() {
        val candidates = listOf(
            ReleaseCandidate(tagName = "v2.51.0-beta.2", downloadUrl = "url", sizeBytes = 1, prerelease = true),
            ReleaseCandidate(tagName = "v2.51.0-beta.1", downloadUrl = "url", sizeBytes = 1, prerelease = true),
        )
        val results = AppUpdateVersions.listReleasesSince(candidates, sinceVersionName = "2.51.0-beta.1")
        assertEquals(listOf("2.51.0-beta.2"), results.map { it.versionName })
    }

    @Test
    fun comparePrecedenceOrdersPrereleaseIdentifiers() {
        assertTrue(AppUpdateVersions.comparePrecedence("2.51.0-beta.2", "2.51.0-beta.1") > 0)
        assertTrue(AppUpdateVersions.comparePrecedence("2.51.0", "2.51.0-rc.1") > 0)
        assertTrue(AppUpdateVersions.comparePrecedence("2.51.0-alpha", "2.51.0-beta") < 0)
        assertTrue(AppUpdateVersions.comparePrecedence("2.51.0-beta.11", "2.51.0-beta.2") > 0)
        assertEquals(0, AppUpdateVersions.comparePrecedence("2.51.0-beta.1", "2.51.0-beta.1"))
    }

    @Test
    fun listReleasesSinceCarriesPrereleaseFlag() {
        val candidates = listOf(
            ReleaseCandidate(tagName = "v1.5.0-beta1", downloadUrl = "", sizeBytes = 0, prerelease = true),
            ReleaseCandidate(tagName = "v1.4.0", downloadUrl = "", sizeBytes = 0, prerelease = false),
        )
        val results = AppUpdateVersions.listReleasesSince(candidates, sinceVersionName = "")
        assertTrue(results.first { it.versionCode == 10500 }.prerelease)
        assertFalse(results.first { it.versionCode == 10400 }.prerelease)
    }
}
