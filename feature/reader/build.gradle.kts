plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:domain"))
            api(project(":core:models"))
            api(project(":core:data"))
            // TimeRemaining — the chapter-map time estimates in ChapterMapDerivations return it.
            api(project(":core:common"))
            // AnnotationEntity's TYPE_* constants: the highlight merge/overlap logic and the
            // annotations panel both key off them, and the repo forbids re-declaring the literals
            // (issue #1066, moved here from `app` so their tests run on iOS too).
            api(project(":core:database-api"))
            api(project(":core:sync"))
            // ReaderSync/ReaderSyncFactory (issue #1065) moved here from jvmMain; they talk to
            // catalog progress-peer capabilities and log through the typed Logger channels.
            api(project(":core:catalog"))
            api(project(":core:logging"))
            api(project(":core:dictionary"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.koin.core)
            // Shared footnote detection (FootnoteResolver) parses chapter HTML on both platforms.
            implementation(libs.ksoup)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.jsoup)
        }
        iosTest.dependencies {
            // The real iOS Room database, so annotation repairs are tested against the store iOS ships.
            implementation(project(":core:database"))
        }
    }
}
