pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // Google's GCS-backed full mirror of Maven Central. CI's shared GitHub Actions IPs get
        // 429-rate-limited by repo.maven.apache.org; the GCS mirror is not rate-limited, and
        // mavenCentral() stays below it as a fallback for anything the mirror lacks.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // GCS-backed Maven Central mirror ahead of mavenCentral() to dodge CI 429s (see above).
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        maven {
            url = uri("https://jitpack.io")
            // readium-adapter-pdfium-document pulls its PDF engine from this JitPack fork.
            content { includeGroup("com.github.marain87") }
        }
    }
}

// Synthesise local.properties when it is absent (e.g. fresh Conductor worktrees). KMP modules
// with Android targets require sdk.dir even when only an iOS framework is being built, because
// Gradle configures all modules. Resolution order matches the Android Gradle Plugin's own lookup:
// ANDROID_HOME → ANDROID_SDK_ROOT → the standard macOS install location.
val localPropsFile = file("local.properties")
if (!localPropsFile.exists()) {
    val sdkDir = System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: "${System.getProperty("user.home")}/Library/Android/sdk"
            .takeIf { java.io.File(it).isDirectory }
    if (sdkDir != null) {
        localPropsFile.writeText("sdk.dir=$sdkDir\n")
    }
}

rootProject.name = "riffle"

include(":app")
include(":core:common")
include(":core:dictionary")
include(":core:models")
include(":core:domain")
include(":core:net")
include(":core:network")
include(":core:sources")
include(":core:sync")
include(":core:database-api")
include(":core:database")
include(":core:data")
include(":core:logging")
include(":core:catalog")
include(":core:catalog-chitanka")
include(":core:catalog-gutenberg")
include(":core:catalog-radio-es")
include(":core:catalog-komga")
include(":core:catalog-kavita")
include(":feature:design-system")
include(":feature:downloads")
include(":core:catalog-oreilly")
include(":feature:library")
include(":feature:library-ui")
include(":feature:navigation")
include(":feature:settings")
include(":feature:settings-ui")
include(":feature:reader")
include(":feature:reader-ui")
include(":feature:source")
include(":feature:source-ui")
include(":feature:player")
include(":feature:player-ui")
include(":feature:shell-ui")
include(":shared")
