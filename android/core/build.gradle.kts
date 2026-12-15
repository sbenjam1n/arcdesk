// Platform-neutral ArcDesk core (decision D10): glasses protocols, head tracking, pose,
// the ADIM sample format, config, screen geometry and the VNC client. Targets: the JVM (tests,
// headless tools) and Android (the app; minSdk 29 per D2).
//
// Source sets: commonMain (pure Kotlin), javaMain (java.* APIs that both the JVM and Android
// have: zlib, sockets, TLS, locks), jvmMain (desktop only: ImageIO), androidMain (Android APIs).
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
    id("com.android.lint")                           // lint for the Android code (NewApi against minSdk 29)
}

kotlin {
    jvmToolchain(17)
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }   // expect/actual classes are Beta (KT-61573)
    jvm()
    android {
        namespace = "dev.arcdesk.core"
        compileSdk = 37
        minSdk = 29
        // host tests: commonTest and javaTest against the Android target; Robolectric for Android APIs
        withHostTestBuilder {}.configure { isIncludeAndroidResources = true }
    }

    // javaMain: shared by the JVM and Android targets
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("java") {
                withJvm()
                withCompilations { it.platformType == org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.androidJvm }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // SSH (execution plan 4.3, decision D4): sshj with BouncyCastle, for the JVM and Android alike
        getByName("javaMain").dependencies {
            implementation("com.hierynomus:sshj:0.50.0")
            implementation("org.bouncycastle:bcprov-jdk18on:1.87")
            implementation("org.bouncycastle:bcpkix-jdk18on:1.87")
        }
        // an in-process SSH server for the SSH tests (test only)
        getByName("javaTest").dependencies {
            implementation("org.apache.sshd:sshd-core:2.20.1")
        }
        getByName("androidHostTest").dependencies {
            implementation("junit:junit:4.13.2")
            implementation("org.robolectric:robolectric:4.18.1")
        }
    }


}

// Shared fixtures live at the repo root (testdata/), used by the Python tests too.
tasks.withType<Test>().configureEach {
    systemProperty("arcdesk.testdata", rootProject.projectDir.parentFile.resolve("testdata").absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Headless VNC demo (execution plan 3.13): ./gradlew :core:vncShot -Pargs="HOST PORT OUTDIR [--layout 3x1920x1080]"
tasks.register<JavaExec>("vncShot") {
    group = "application"
    description = "Connect to a VNC server and save one PNG per remote screen"
    val main = kotlin.jvm().compilations.getByName("main")
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("dev.arcdesk.core.vnc.VncShotKt")
    args((providers.gradleProperty("args").orNull ?: "").split(" ").filter { it.isNotBlank() })
}

// Full stack traces for repeated exceptions, so fuzzing failures always name the line (3.11).
tasks.withType<Test>().configureEach { jvmArgs("-XX:-OmitStackTraceInFastThrow") }

lint {
    // TrulyRandom is about the SecureRandom flaw of Android 4.3 and older (minSdk is 29). It checks
    // bytecode, so Kotlin's @Suppress cannot reach it.
    disable += "TrulyRandom"
}
