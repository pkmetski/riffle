import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    // org.jetbrains.compose registers the iOS resource-sync wiring on
    // embedAndSignAppleFrameworkForXcode; without it, Compose resources from dependency
    // modules (e.g. :feature:source-ui strings/drawables) never reach the app bundle and
    // stringResource() crashes with MissingResourceException at runtime.
    alias(libs.plugins.jetbrains.compose)
    alias(libs.plugins.ktlint)
}

kotlin {
    val xcf = XCFramework("Riffle")

    // Modules whose declarations must appear in the generated Riffle framework under their
    // plain Kotlin names. Without `export`, Kotlin/Native either omits a dependency's
    // declarations entirely (anything not reachable from `shared`'s own public API — e.g.
    // ColumnSnap) or emits them under a module-name prefix (SourceType → ModelsSourceType).
    // The Swift unit-test target (iosAppUnitTests) asserts directly against this shared
    // Kotlin code, so it needs the real, stable names.
    val exportedModules = listOf(
        ":core:data",
        ":core:database-api",
        ":core:domain",
        ":core:models",
        ":core:sync",
        ":feature:library",
        ":feature:player",
        ":feature:reader",
        ":feature:settings",
    )

    iosArm64 {
        // The iOS *test* executable links SQLDelight's NativeSqliteDriver (IosKoinGraphTest starts
        // the real Koin graph, which opens the database). The app's framework gets -lsqlite3 from
        // Xcode's OTHER_LDFLAGS, but a Kotlin/Native test binary has no Xcode build settings, so
        // without this it fails to link with "Undefined symbols: _sqlite3_bind_blob…". Scoped to
        // the test binary so the shipped framework's link graph is untouched.
        binaries.getTest("DEBUG").linkerOpts("-lsqlite3")
        binaries.framework {
            baseName = "Riffle"
            isStatic = true
            exportedModules.forEach { export(project(it)) }
            xcf.add(this)
        }
    }
    iosSimulatorArm64 {
        // The iOS *test* executable links SQLDelight's NativeSqliteDriver (IosKoinGraphTest starts
        // the real Koin graph, which opens the database). The app's framework gets -lsqlite3 from
        // Xcode's OTHER_LDFLAGS, but a Kotlin/Native test binary has no Xcode build settings, so
        // without this it fails to link with "Undefined symbols: _sqlite3_bind_blob…". Scoped to
        // the test binary so the shipped framework's link graph is untouched.
        binaries.getTest("DEBUG").linkerOpts("-lsqlite3")
        binaries.framework {
            baseName = "Riffle"
            isStatic = true
            exportedModules.forEach { export(project(it)) }
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            // `api` (not `implementation`) is required for the `export(...)` calls above:
            // Kotlin/Native only exports declarations reachable through the api configuration.
            api(project(":core:data"))
            api(project(":core:database-api"))
            api(project(":core:domain"))
            api(project(":core:models"))
            api(project(":core:sync"))
            api(project(":feature:player"))
            api(project(":feature:reader"))
            api(project(":feature:settings"))
            implementation(project(":core:logging"))
            implementation(project(":core:net"))
            implementation(project(":feature:downloads"))
            api(project(":feature:library"))
            implementation(project(":core:sources"))
            implementation(project(":feature:source"))
            // The design system: RiffleTheme/RiffleIcons, the cover renderer, the shared library
            // leaves and the composeResources string bundle the iOS screens now localise against.
            implementation(project(":feature:design-system"))
            implementation(project(":feature:source-ui"))
            // The shared reader overlays (chapter map + reading-progress labels) both hosts render.
            implementation(project(":feature:reader-ui"))
            // The shared audiobook-player chrome both hosts render (AudiobookPlayerBody).
            implementation(project(":feature:player-ui"))
            // The shared library-browsing surfaces both hosts render (playlists, facet
            // drill-ins, annotation search results).
            implementation(project(":feature:library-ui"))
            // The shared Settings screens both hosts render.
            implementation(project(":feature:settings-ui"))
            // The shared app shell (section nav, back stacks, drawer, startup routing).
            implementation(project(":feature:shell-ui"))
            implementation(project(":feature:navigation"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.ui)
            implementation(libs.compose.foundation)
            implementation(compose.components.resources)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.androidx.lifecycle.viewmodel)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            // O'Reilly lazy-loading helpers (OReillyEpub.buildChapterXhtml) for IosLazyChapterFetcherImpl.
            implementation(project(":core:catalog-oreilly"))
            // KomgaCatalogFactory for the real CatalogRegistry on iOS.
            implementation(project(":core:catalog-komga"))
            implementation(project(":core:catalog-kavita"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
        }
        iosTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.okio.fakefilesystem)
        }
    }
}

compose.resources {
    packageOfResClass = "com.riffle.shared.generated.resources"
    publicResClass = true
}
