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
    jvm {
        // Coverage-guided fuzzing (execution plan 3.11): its own compilation, with the test helpers
        // (encoders, fixtures) in view, run on the JUnit Platform that Jazzer needs. See jvmFuzz below.
        compilations.create("fuzz") {
            associateWith(this@jvm.compilations.getByName("test"))
            defaultSourceSet.dependencies {
                implementation("com.code-intelligence:jazzer-junit:0.30.0")
                implementation("org.junit.jupiter:junit-jupiter-api:5.14.5")
                implementation("org.junit.jupiter:junit-jupiter-params:5.14.5")
                runtimeOnly("org.junit.jupiter:junit-jupiter-engine:5.14.5")
                runtimeOnly("org.junit.platform:junit-platform-launcher:1.14.5")
            }
        }
    }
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
            implementation("org.apache.sshd:sshd-core:2.21.0")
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

// Jazzer fuzz tests (execution plan 3.11, MT-9). By default they replay their seeds and any saved
// findings, which is quick and part of `check`. To fuzz one target with coverage guidance:
//   JAZZER_FUZZ=1 ./gradlew :core:jvmFuzz --tests 'dev.arcdesk.core.fuzz.DecoderFuzz.hextile'
// (one target per run; each stops after 10⁷ inputs or 3 hours). Findings are saved as crash-* files.
val fuzzCompilation = kotlin.jvm().compilations.getByName("fuzz")
val jvmFuzz = tasks.register<Test>("jvmFuzz") {
    group = "verification"
    description = "Jazzer fuzz tests: replays seeds and findings, or fuzzes with JAZZER_FUZZ=1"
    testClassesDirs = fuzzCompilation.output.classesDirs
    classpath = files(fuzzCompilation.output.allOutputs, fuzzCompilation.runtimeDependencyFiles)
    useJUnitPlatform()
    systemProperty("jazzer.instrument", "dev.arcdesk.**")
    providers.gradleProperty("fuzz.duration").orNull?.let { systemProperty("jazzer.max_duration", it) }   // e.g. -Pfuzz.duration=10m
    inputs.property("fuzzing", providers.environmentVariable("JAZZER_FUZZ").orElse(""))
    outputs.upToDateWhen { false }
    maxHeapSize = "2g"
}
tasks.named("check") { dependsOn(jvmFuzz) }
// For testinfra/fuzz/run-fuzz.sh: the fuzz classpath and the JDK to run it with.
tasks.register("fuzzClasspath") {
    val out = layout.buildDirectory.file("fuzz/classpath.txt")
    val cp = files(fuzzCompilation.output.allOutputs, fuzzCompilation.runtimeDependencyFiles)
    val java = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) }.map { it.executablePath.asFile.absolutePath }
    dependsOn(fuzzCompilation.compileTaskProvider)
    outputs.file(out)
    doLast { out.get().asFile.writeText(java.get() + "\n" + cp.files.joinToString(File.pathSeparator) + "\n") }
}

// Full stack traces for repeated exceptions, so fuzzing failures always name the line (3.11).
tasks.withType<Test>().configureEach { jvmArgs("-XX:-OmitStackTraceInFastThrow") }

lint {
    // TrulyRandom is about the SecureRandom flaw of Android 4.3 and older (minSdk is 29). It checks
    // bytecode, so Kotlin's @Suppress cannot reach it.
    disable += "TrulyRandom"
    informational += "NewerVersionAvailable"         // see the app's lint block
}
