// Execution plan 4.1 (decision D4): sshj against Apache MINA SSHD, each on its own classpath, with
// and without BouncyCastle. Run by android/testinfra/ssh/run-ssh-spike.sh; needs the core's JVM jar.
plugins {
    kotlin("jvm") version "2.5.0"
    application
}
repositories { mavenCentral() }
kotlin { jvmToolchain(17) }

val lib = (findProperty("lib") as String?) ?: "sshj"
val bc = (findProperty("bc") as String?) == "true"
dependencies {
    implementation(files("../../core/build/libs/core-jvm.jar"))   // RfbClient, for VNC through the tunnel
    when (lib) {
        "sshj" -> implementation("com.hierynomus:sshj:0.50.0")
        "mina" -> implementation("org.apache.sshd:sshd-core:2.20.1")
        else -> error("lib must be sshj or mina")
    }
    if (bc) { implementation("org.bouncycastle:bcprov-jdk18on:1.87"); implementation("org.bouncycastle:bcpkix-jdk18on:1.87") }
    // both libraries call SLF4J; with no binding it is silent (-Pdebug=true logs to stderr)
    if (findProperty("debug") == "true") runtimeOnly(if (lib == "mina") "org.slf4j:slf4j-simple:1.7.36" else "org.slf4j:slf4j-simple:2.0.17")
}
// both harnesses are in the source set; only the chosen library's compiles
sourceSets.main { kotlin.exclude(if (lib == "sshj") "**/Mina*.kt" else "**/Sshj*.kt") }
application { mainClass.set("dev.arcdesk.spike.ssh.MainKt") }

tasks.register<Copy>("runtimeJars") {
    from(configurations.runtimeClasspath); from(tasks.jar)
    into(layout.buildDirectory.dir("jars-$lib" + (if (bc) "-bc" else "")))
}
