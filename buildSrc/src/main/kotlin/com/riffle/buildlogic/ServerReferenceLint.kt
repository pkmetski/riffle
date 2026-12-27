package com.riffle.buildlogic

import java.io.File

/**
 * Pure detector for `Server`-typed identifiers (`\bServer[A-Z]…`) and the bare
 * literal `serverId` outside a grandfathered allowlist. Analogue of
 * `RiffleLogTagLint` — the gradle task `checkNoServerReferences` is a thin
 * wrapper around [findServerReferenceOffenders].
 *
 * The taxonomy is now Source/Service (ADR 0049). New Kotlin sites introducing
 * `ServerFoo` or `serverId` are treated as drift; the allowlist grandfathers
 * every file that legitimately carries the old spelling today (Storyteller-
 * adjacent internals, the `ServerType` enum, historical Room migration SQL
 * that must remain verbatim, and the few identifier holdouts).
 */
object ServerReferenceLint {

    val SERVER_IDENT_PATTERN: Regex = Regex("""\bServer[A-Z]""")
    val SERVER_ID_PATTERN: Regex = Regex("""\bserverId\b""")

    /**
     * Project-relative paths grandfathered from the lint. Drop entries as follow-up
     * PRs migrate each file to Source/Service spelling. Add a new entry only when a
     * file legitimately refers to "server" (ABS URL forms, AbsServer HTTP client
     * types, Storyteller service internals, or the ServerType enum itself).
     */
    val ALLOWLIST: Set<String> = setOf(
        // The ServerType enum itself is the taxonomy hinge — the enum name stays.
        "core/models/src/commonMain/kotlin/com/riffle/core/models/ServerType.kt",
        // Room database + migrations reference historical `serverId` columns and
        // `servers` table in SQL that must remain verbatim to preserve migration
        // history. Identifier holdouts (ServerRepository comment) live here too.
        "core/database/src/commonMain/kotlin/com/riffle/core/database/RiffleDatabase.kt",
        // Domain models that still carry `serverType: ServerType` parameters.
        "core/models/src/commonMain/kotlin/com/riffle/core/models/Source.kt",
        "core/domain/src/commonMain/kotlin/com/riffle/core/domain/PendingSource.kt",
        "core/models/src/commonMain/kotlin/com/riffle/core/models/ReadingSession.kt",
        "core/domain/src/commonMain/kotlin/com/riffle/core/domain/ProgressReconciler.kt",
        "core/domain/src/commonMain/kotlin/com/riffle/core/domain/ProgressSyncController.kt",
        "core/domain/src/commonMain/kotlin/com/riffle/core/domain/HighlightsResumeStore.kt",
        // commonMain implementation overrides HighlightsResumeStore's grandfathered `serverId` parameters.
        "core/data/src/commonMain/kotlin/com/riffle/core/data/HighlightsResumeStoreImpl.kt",
        // WebSourceDescriptor + its ABS/Storyteller subclasses branch on ServerType to pick the
        // right AddSource copy, icon URL, and namespace shape per credentialed web source (ADR
        // 0053). Same grandfathering rationale as SourceRepository / Source.
        "core/domain/src/commonMain/kotlin/com/riffle/core/domain/WebSourceDescriptor.kt",
        // KMP source adapters still thread the grandfathered ServerType field through
        // credentialed source setup. Moving source sets does not introduce new debt.
        "core/sources/src/commonMain/kotlin/com/riffle/core/sources/SourceAdapter.kt",
        "core/sources/src/commonMain/kotlin/com/riffle/core/sources/abs/AbsSourceAdapter.kt",
        "core/sources/src/commonMain/kotlin/com/riffle/core/sources/komga/KomgaSourceAdapter.kt",
        "core/sources/src/commonMain/kotlin/com/riffle/core/sources/kavita/KavitaSourceAdapter.kt",
        // WebDAV's ServerError is an HTTP result, not the Source/Service taxonomy. Moved
        // jvmMain -> commonMain so Kotlin/Native can run the WebDAV client (#1072); same
        // grandfathered name, new path.
        "core/sources/src/commonMain/kotlin/com/riffle/core/sources/webdav/WebDavAnnotationSyncTarget.kt",
        // The adapter from the WebDAV target onto the shared WebdavConnectionTester seam. Same
        // rationale: it consumes the grandfathered TestConnectionResult.ServerError HTTP branch
        // and maps it to WebdavTestOutcome.HttpError. Moved out of :app into feature:source-ui
        // once the WebDAV client became multiplatform (#1072), so iOS binds the real tester.
        "feature/source-ui/src/commonMain/kotlin/com/riffle/feature/source/ui/WebDavTargetConnectionTester.kt",
        // Credentialed-authenticator layer (ADR 0053 Phase 7) — the ABS and Komga authenticators
        // set `serverType` on the installed Source; the abstract Authenticator carries the field
        // through. Same rationale as SourceRepositoryImpl / AbsApiClient.
        "core/data/src/androidMain/kotlin/com/riffle/core/data/credentialed/CredentialedAuthenticator.kt",
        "core/data/src/androidMain/kotlin/com/riffle/core/data/credentialed/CredentialedSourceInstaller.kt",
        "core/data/src/androidMain/kotlin/com/riffle/core/data/credentialed/AbsCredentialedAuthenticator.kt",
        "core/data/src/androidMain/kotlin/com/riffle/core/data/credentialed/KomgaCredentialedAuthenticator.kt",
        // Source-type picker + icon resolver map ServerType → labels/icons in the add-source flow.
        "app/src/main/kotlin/com/riffle/app/feature/server/SourceTypePickerScreen.kt",
        "app/src/main/kotlin/com/riffle/app/ui/source/SourceIcon.kt",
        "app/src/main/kotlin/com/riffle/app/ui/source/SourceIconResolver.kt",
        // Data layer: Source repo carries the serverType field; Storyteller +
        // WebDAV internals + reading-session repo pass `serverType` through.
        "core/data/src/androidMain/kotlin/com/riffle/core/data/SourceRepositoryImpl.kt",
        // #1101: the entity→domain projection and the version probe moved out of
        // SourceRepositoryImpl into commonMain so iOS runs the same code. Both branch on the
        // legitimate `serverType: ServerType` field (Storyteller peers have no version endpoint).
        "core/data/src/commonMain/kotlin/com/riffle/core/data/sources/SourceEntityMapping.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/sources/SourceVersionResolver.kt",
        // Moved androidMain -> commonMain for iOS parity (issue #1065); same grandfathered
        // ServerType usage, just a new path.
        "core/data/src/commonMain/kotlin/com/riffle/core/data/StorytellerReadaloudSyncer.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/ReadaloudReviewRepositoryImpl.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/ReadaloudMatchingService.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/ReadingSessionRepositoryImpl.kt",
        "core/data/src/androidMain/kotlin/com/riffle/core/data/WebDavAnnotationSyncTarget.kt",
        "core/data/src/androidMain/kotlin/com/riffle/core/data/PreferenceStoreFactories.kt",
        // Existing ABS bookmark synchronization sites branch on the grandfathered
        // ServerType/NetworkResult.ServerError names.
        "core/data/src/commonMain/kotlin/com/riffle/core/data/AnnotationSyncTargetHolder.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/absbookmark/AbsBookmarkAnnotationSyncTarget.kt",
        "core/data/src/commonMain/kotlin/com/riffle/core/data/absbookmark/AbsBookmarkAnnotationSyncTargetFactory.kt",
        // Network clients — ABS and Storyteller HTTP surfaces carry `serverType`.
        "core/net/src/commonMain/kotlin/com/riffle/core/network/AbsApiClient.kt",
        "core/net/src/commonMain/kotlin/com/riffle/core/network/StorytellerApi.kt",
        "core/net/src/commonMain/kotlin/com/riffle/core/network/StorytellerApiClient.kt",
        "core/net/src/commonMain/kotlin/com/riffle/core/network/NetworkResult.kt",
        // Catalog abs adapter carries ServerException. Moved to commonMain with the ABS
        // progress peer (#1071 §P0.1); the grandfathered spelling moved with it.
        "core/catalog/src/commonMain/kotlin/com/riffle/core/catalog/abs/CatalogException.kt",
        // App-side view-models + screens that thread ServerType through and the
        // reader session `ServerJumpCoordinator` identifier holdout.
        "app/src/main/kotlin/com/riffle/app/feature/reader/EpubReaderViewModel.kt",
        "app/src/main/kotlin/com/riffle/app/feature/reader/session/ServerJumpCoordinator.kt",
        "app/src/main/kotlin/com/riffle/app/feature/reader/session/ReaderSessionLifecycle.kt",
        "app/src/main/kotlin/com/riffle/app/feature/reader/session/PositionOrchestrator.kt",
        "app/src/main/kotlin/com/riffle/app/feature/settings/SettingsViewModel.kt",
        "app/src/main/kotlin/com/riffle/app/feature/settings/SettingsScreen.kt",
        // Split-out sections + Readaloud drill-in for Settings. Same ServerType / serverType
        // usage as SettingsScreen — routing per-source rendering and identifying the Storyteller
        // Service. Rename to Source-flavoured identifiers happens with the broader taxonomy sweep.
        // Lifted out of :app into feature:source-ui so both hosts render one Sources list
        // (#1072); still branches on the grandfathered ServerType to keep Storyteller Services
        // out of the list and to title the ABS/Storyteller row.
        "feature/source-ui/src/commonMain/kotlin/com/riffle/feature/source/ui/settings/SourcesSection.kt",
        "app/src/main/kotlin/com/riffle/app/feature/settings/sections/ReadaloudSection.kt",
        "app/src/main/kotlin/com/riffle/app/feature/settings/readaloud/ReadaloudSettingsScreen.kt",
        "app/src/main/kotlin/com/riffle/app/feature/settings/readaloud/ReadaloudMatchesViewModel.kt",
        "app/src/main/kotlin/com/riffle/app/feature/audiobook/AudiobookPlayerViewModel.kt",
        // NavigationDrawerViewModel moved to the shared :feature:navigation commonMain source set
        // (Android↔iOS test parity). It still filters on the grandfathered ServerType enum.
        "feature/navigation/src/commonMain/kotlin/com/riffle/feature/navigation/NavigationDrawerViewModel.kt",
        "app/src/main/kotlin/com/riffle/app/feature/navigation/NavigationDrawerComposable.kt",
        "app/src/main/kotlin/com/riffle/app/feature/server/AddSourceViewModel.kt",
        // Resource-ID resolver for add-source copy maps ServerType → string resource per ABS variant.
        "app/src/main/kotlin/com/riffle/app/ui/source/WebSourceUi.kt",
        "app/src/main/kotlin/com/riffle/app/feature/annotations/AnnotationsListViewModel.kt",
        // iOS SourceRepository mirrors CredentialedSourceInstaller's toDomain() and threads
        // the same grandfathered ServerType field through. Same rationale as androidMain impl.
        "core/data/src/iosMain/kotlin/com/riffle/core/data/IosSourceRepositoryImpl.kt",
        // iOS LocalFiles source installer must stamp ServerType.AUDIOBOOKSHELF on the synthetic
        // LOCAL_FILES SourceEntity — the field is required by SourceDao.upsertAsFirstIfNoActive;
        // using the typed constant is the only way to avoid a string-literal divergence (AGENTS.md).
        "core/data/src/iosMain/kotlin/com/riffle/core/data/localfiles/IosLocalFilesSourceInstaller.kt",
        // Android onboarding slot mirrors SourceOnboardingHost.kt (iOS) — constructs
        // AddSourceBackend.Credentialed(type, ServerType.AUDIOBOOKSHELF) to derive the routeType
        // string for the named Koin viewModel. Same pattern, same ServerType-at-boundary rationale.
        "app/src/main/kotlin/com/riffle/app/navigation/AndroidOnboardingSlot.kt",
    )

    data class Offender(
        val file: File,
        val lineNumber: Int,
        val line: String,
        val kind: Kind,
    ) {
        enum class Kind(val label: String) {
            SERVER_IDENT("Server-typed identifier (\\bServer[A-Z])"),
            SERVER_ID("bare `serverId` literal"),
        }

        fun render(projectRoot: File): String =
            "${file.relativeTo(projectRoot)}:$lineNumber — ${kind.label} — ${line.trim()}"
    }

    /**
     * Walks [scanRoots] and returns every offending line. Files in [allowlist]
     * (paths relative to [projectRoot]) are skipped entirely. Test source sets
     * are also skipped — fixtures legitimately reference the taxonomy under test.
     */
    fun findServerReferenceOffenders(
        scanRoots: List<File>,
        projectRoot: File,
        allowlist: Set<String> = ALLOWLIST,
    ): List<Offender> {
        val offenders = mutableListOf<Offender>()
        scanRoots
            .asSequence()
            .filter { it.exists() }
            .flatMap { it.walkTopDown() }
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { TEST_SOURCE_SET_PATTERN.containsMatchIn(it.invariantSeparatorsPath) }
            .forEach { f ->
                val rel = f.relativeTo(projectRoot).path
                if (rel in allowlist) return@forEach
                f.useLines { lines ->
                    lines.forEachIndexed { idx, line ->
                        val trimmed = line.trimStart()
                        // Skip comment-only lines so KDoc / historical notes don't trip.
                        if (trimmed.startsWith("//") ||
                            trimmed.startsWith("*") ||
                            trimmed.startsWith("/*")
                        ) return@forEachIndexed
                        if (SERVER_IDENT_PATTERN.containsMatchIn(line)) {
                            offenders += Offender(f, idx + 1, line, Offender.Kind.SERVER_IDENT)
                        }
                        if (SERVER_ID_PATTERN.containsMatchIn(line)) {
                            offenders += Offender(f, idx + 1, line, Offender.Kind.SERVER_ID)
                        }
                    }
                }
            }
        return offenders
    }

    private val TEST_SOURCE_SET_PATTERN = Regex("""(?:^|/)src/(?:test|androidTest|[^/]+Test)/""")
}
