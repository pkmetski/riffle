plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ktlint)
}

kotlin {
    android {
        namespace = "com.riffle.core.logging"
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
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.koin.core)
        }
        iosMain.dependencies {
            implementation(libs.koin.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// jvmTest already covers commonTest (core:logging has jvm()). Limit testAndroidHostTest to
// AndroidLoggerBufferTest, the one test that needs the Android runtime, so commonTest does not
// run twice.
tasks.withType<Test>().configureEach {
    if (name.contains("AndroidHostTest", ignoreCase = true)) {
        filter {
            includeTestsMatching("com.riffle.core.logging.AndroidLoggerBufferTest")
        }
    }
}
