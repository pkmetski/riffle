package com.riffle.core.domain

/**
 * A published release, in the platform-neutral shape [AppUpdateVersions] compares. Android maps
 * its `GitHubRelease` (core:network) onto this; iOS decodes the GitHub API into it directly.
 */
data class ReleaseCandidate(
    val tagName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val body: String = "",
    val htmlUrl: String = "",
    val publishedAt: String = "",
    val prerelease: Boolean = false,
)

/**
 * Version-tag arithmetic and release comparison, shared so both platforms agree on what counts as
 * "newer". A drift here would have one platform offering an update the other considers stale.
 */
object AppUpdateVersions {

    /**
     * Pure comparison of [release] against the installed [currentVersionName]. An unparseable tag
     * is a [UpdateCheckResult.Failed]; anything not strictly newer by semver precedence (e.g. the
     * same build, an older one, or a dev build ahead of the latest release) is
     * [UpdateCheckResult.UpToDate].
     */
    fun evaluate(currentVersionName: String, release: ReleaseCandidate): UpdateCheckResult {
        val versionName = release.tagName.removePrefix("v")
        val versionCode = versionCodeOf(versionName)
            ?: return UpdateCheckResult.Failed("Unrecognized release tag '${release.tagName}'")
        return if (!isNewer(versionName, currentVersionName)) {
            UpdateCheckResult.UpToDate
        } else {
            UpdateCheckResult.UpdateAvailable(
                AvailableUpdate(
                    versionName = versionName,
                    versionCode = versionCode,
                    downloadUrl = release.downloadUrl,
                    sizeBytes = release.sizeBytes,
                    prerelease = release.prerelease,
                ),
            )
        }
    }

    fun listReleasesSince(releases: List<ReleaseCandidate>, sinceVersionName: String): List<ReleaseInfo> =
        releases.mapNotNull { release ->
            val versionName = release.tagName.removePrefix("v")
            val versionCode = versionCodeOf(versionName) ?: return@mapNotNull null
            if (!isNewer(versionName, sinceVersionName)) return@mapNotNull null
            ReleaseInfo(
                versionName = versionName,
                versionCode = versionCode,
                changelog = release.body.stripBadges(),
                downloadUrl = release.downloadUrl,
                sizeBytes = release.sizeBytes,
                releaseUrl = release.htmlUrl,
                publishedAt = release.publishedAt,
                prerelease = release.prerelease,
            )
        }

    /**
     * Drops Markdown badge lines ([![...](img)](url)) prepended by the release workflow so the
     * changelog screen shows only human-readable release notes.
     */
    private fun String.stripBadges(): String =
        lines().filterNot { it.trimStart().startsWith("[![") }.joinToString("\n").trim()

    /**
     * Mirrors the release workflow's tag→code formula:
     * vMAJOR.MINOR.PATCH → MAJOR*10000 + MINOR*100 + PATCH. Returns null for any tag that is not
     * three numeric dot-separated parts.
     */
    fun versionCodeOf(versionName: String): Int? {
        val parts = versionName.trim().substringBefore("-").split(".")
        if (parts.size != 3) return null
        val (maj, min, pat) = parts.map { it.toIntOrNull() ?: return null }
        return maj * 10000 + min * 100 + pat
    }

    // Suffix-aware unlike versionCodeOf, which collapses pre-releases onto their stable code and so
    // cannot tell beta.1 from beta.2; this is what distinguishes two pre-releases of the same core.
    fun isNewer(candidateVersionName: String, installedVersionName: String): Boolean =
        comparePrecedence(candidateVersionName, installedVersionName) > 0

    // An unparseable name sorts below every parseable one, so a blank/sentinel "since" includes all.
    fun comparePrecedence(a: String, b: String): Int {
        val pa = parse(a)
        val pb = parse(b)
        if (pa == null || pb == null) {
            return (if (pa != null) 1 else 0) - (if (pb != null) 1 else 0)
        }
        if (pa.code != pb.code) return pa.code.compareTo(pb.code)
        return comparePrerelease(pa.prerelease, pb.prerelease)
    }

    private data class ParsedVersion(val code: Int, val prerelease: List<String>)

    private fun parse(versionName: String): ParsedVersion? {
        val trimmed = versionName.trim().removePrefix("v")
        val code = versionCodeOf(trimmed) ?: return null
        val prerelease = if (trimmed.contains('-')) {
            trimmed.substringAfter('-').split('.').filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        return ParsedVersion(code, prerelease)
    }

    private fun comparePrerelease(a: List<String>, b: List<String>): Int {
        if (a.isEmpty() && b.isEmpty()) return 0
        if (a.isEmpty()) return 1
        if (b.isEmpty()) return -1
        for (i in 0 until minOf(a.size, b.size)) {
            val cmp = compareIdentifier(a[i], b[i])
            if (cmp != 0) return cmp
        }
        return a.size.compareTo(b.size)
    }

    private fun compareIdentifier(a: String, b: String): Int {
        val na = a.toIntOrNull()
        val nb = b.toIntOrNull()
        return when {
            na != null && nb != null -> na.compareTo(nb)
            na != null -> -1
            nb != null -> 1
            else -> a.compareTo(b)
        }
    }
}
