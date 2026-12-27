plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
}

kotlin {
    android {
        namespace = "com.riffle.core.data"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 24

        withHostTest {}

        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.okio.fakefilesystem)
            // Tests that verify descriptor-to-catalog-ROOT alignment (e.g. SingletonWebSourceInstallerTest).
            implementation(project(":core:catalog-chitanka"))
            implementation(project(":core:catalog-gutenberg"))
            implementation(project(":core:catalog-radio-es"))
            implementation(libs.ktor.client.mock)
        }
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.okio)
            implementation(project(":core:common"))
            implementation(project(":core:domain"))
            implementation(project(":core:models"))
            implementation(project(":core:database-api"))
            implementation(project(":core:catalog"))
            implementation(project(":core:dictionary"))
            // SingletonWebSourceInstaller (commonMain since the Add-Source picker went shared)
            // logs through the typed Logger channels.
            implementation(project(":core:logging"))
            // ItemProgressPuller / IosCatalogProgressRemoteFactory (issue #1065) use the
            // ProgressReconciler primitives (ProgressRemoteFactory, ReconcileLocks) shared with
            // Android's server-sync wiring.
            implementation(project(":core:sync"))
            // CatalogRemoteProgressIndex drives the WebDAV PROPFIND enumeration. It moved out of
            // androidMain once core:sources' webdav package became multiplatform (#1072), which
            // is what gives iOS the clean-row branch of cross-device progress at all.
            implementation(project(":core:sources"))
            // SourceVersionResolver / AbsRemoteUserIdResolver / KomgaRemoteUserIdResolver (#1101) —
            // the server-info and Komga /users/me clients are commonMain in core:net and
            // core:catalog-komga, so the version and sync-namespace lookups are shared with iOS.
            implementation(project(":core:net"))
            implementation(project(":core:catalog-komga"))
            // KavitaAnnotationSyncTarget (native annotation sync, #831) reuses the shared W3C codec
            // and reconciles against Kavita's annotation API + ksoup text-anchor converter, both
            // commonMain so iOS runs the same path.
            implementation(project(":core:catalog-kavita"))
        }
        androidMain.dependencies {
            implementation(project(":core:sources"))
            implementation(project(":core:network"))
            implementation(project(":core:database"))
            implementation(project(":core:catalog-chitanka"))
            implementation(project(":core:catalog-gutenberg"))
            implementation(project(":core:catalog-radio-es"))
            implementation(project(":core:catalog-komga"))
            implementation(project(":core:catalog-oreilly"))
            implementation(project(":core:logging"))
            implementation(libs.androidx.work.runtime.ktx)
            implementation(libs.androidx.lifecycle.process)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.androidx.documentfile)
            implementation(libs.androidx.security.crypto)
            implementation(libs.koin.android)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.okhttp)
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.koin.core)
            implementation(project(":core:database"))
            implementation(project(":core:net"))
            implementation(project(":core:logging"))
        }
        iosTest.dependencies {
            // Ktor's MockEngine is the KMP stand-in for the JVM tests' MockWebServer — it lets the
            // iOS audiobook download/cache tests drive the real Ktor streaming path (issue #1065).
            implementation(libs.ktor.client.mock)
            // sqlite-bundled is transitively provided by core:database's iosMain dependency on
            // sqlite-bundled (needed for BundledSQLiteDriver). No separate declaration needed.
        }
        // Shared JVM-only test helpers visible to both jvmTest and androidHostTest.
        // OkHttp/System.getenv prevent these from living in commonTest (iOS target would reject them).
        val sharedJvmTestDir = "src/sharedJvmTest/kotlin"
        jvmTest { kotlin.srcDirs(sharedJvmTestDir) }
        getByName("androidHostTest") { kotlin.srcDirs(sharedJvmTestDir) }

        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.okhttp.mockwebserver)
            implementation(libs.mockk)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.okhttp.mockwebserver)
            implementation(libs.mockk)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            // Production dependencies only in androidMain that jvmTest tests also need
            implementation(project(":core:database"))
            implementation(project(":core:network"))
            implementation(project(":core:sync"))
            implementation(project(":core:sources"))
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    add("androidMainImplementation", platform(libs.koin.bom))
}

// testAndroidHostTest compiles commonTest together with androidHostTest sources, so without a
// filter the 500+ commonTest tests double-run (once in jvmTest via the Unit job, once here via
// the Integration job on Robolectric). Exclude all commonTest-originating classes so only the
// androidHostTest-specific tests run under Robolectric.
tasks.withType<Test>().configureEach {
    if (name.contains("AndroidHostTest", ignoreCase = true)) {
        val commonTestSrcDir = project.file("src/commonTest/kotlin")
        val commonTestClasses = commonTestSrcDir.walkTopDown()
            .filter { it.extension == "kt" }
            .map { it.relativeTo(commonTestSrcDir).path.removeSuffix(".kt").replace('/', '.') }
            .toList()
        filter { commonTestClasses.forEach { excludeTestsMatching(it) } }
    }
}

// When -PintegrationTests is set (Integration CI job), run only the MockWebServer suites.
// When absent (Unit CI job), exclude them so they don't run in both jobs.
tasks.withType<Test>().configureEach {
    if (name.contains("jvmTest", ignoreCase = true)) {
        if (project.hasProperty("integrationTests")) {
            filter {
                includeTestsMatching("com.riffle.core.data.ProgressSyncCycleTest")
                includeTestsMatching("com.riffle.core.data.ProgressSyncIntegrationTest")
                includeTestsMatching("com.riffle.core.data.ReadingSessionIntegrationTest")
                isFailOnNoMatchingTests = true
            }
        } else {
            filter {
                excludeTestsMatching("com.riffle.core.data.ProgressSyncCycleTest")
                excludeTestsMatching("com.riffle.core.data.ProgressSyncIntegrationTest")
                excludeTestsMatching("com.riffle.core.data.ReadingSessionIntegrationTest")
            }
        }
    }
}
