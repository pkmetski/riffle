plugins {
    `kotlin-dsl`
}

repositories {
    // GCS-backed Maven Central mirror ahead of mavenCentral() to dodge CI 429s (see settings.gradle.kts).
    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
    mavenCentral()
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.named<Test>("test") {
    useJUnit()
}
