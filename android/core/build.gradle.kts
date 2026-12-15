// Platform-neutral ArcDesk core (decision D10): glasses protocols, head tracking, pose,
// the ADIM sample format, config and screen geometry. JVM target today; the Android
// target is added with the app module (execution plan phase 5).
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvmToolchain(17)
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Shared fixtures live at the repo root (testdata/), used by the Python tests too.
tasks.withType<Test>().configureEach {
    systemProperty("arcdesk.testdata", rootProject.projectDir.parentFile.resolve("testdata").absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
