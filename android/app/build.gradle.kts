// The ArcDesk Android app (execution plan phase 5). For now a placeholder Activity that links the
// core, so the build, lint and CI cover the Android side; AGP 9 compiles the Kotlin itself.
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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
}
