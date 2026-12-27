// The ArcDesk Android app (execution plan phase 5): the foreground service that draws on the glasses
// through a Presentation, and the phone-side Activity. AGP 9 compiles the Kotlin itself.
plugins {
    id("com.android.application")
}

android {
    namespace = "dev.arcdesk.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.arcdesk.app"
        minSdk = 29                       // D2
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }
    packaging {
        resources {
            // BouncyCastle's three jars (bcprov, bcpkix, bcutil) carry the same MIT licence file: keep one copy
            pickFirsts += "META-INF/LICENSE.md"
        }
    }
    lint {
        checkDependencies = true          // also the core's Android code (NewApi against minSdk 29)
        warningsAsErrors = true
        lintConfig = file("lint.xml")
        // Still reported, but a dependency's new release is not a build failure: upgrades are made on
        // purpose (JUnit stays on 5 because Jazzer 0.30 is built for it).
        informational += "NewerVersionAvailable"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true     // Robolectric reads the manifest and resources
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
}
