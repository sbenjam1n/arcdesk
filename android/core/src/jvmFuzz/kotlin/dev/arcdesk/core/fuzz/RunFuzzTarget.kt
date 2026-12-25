package dev.arcdesk.core.fuzz

import org.junit.platform.engine.discovery.DiscoverySelectors
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder
import org.junit.platform.launcher.core.LauncherFactory
import org.junit.platform.launcher.listeners.SummaryGeneratingListener
import kotlin.system.exitProcess

/**
 * Runs one fuzz test, `Class#method`, outside Gradle, so `testinfra/fuzz/run-fuzz.sh` can fuzz
 * several targets in parallel (Jazzer fuzzes one target per JVM). Exits 1 if it found something.
 */
fun main(args: Array<String>) {
    require(args.size == 1 && '#' in args[0]) { "usage: RunFuzzTarget DecoderFuzz#hextile" }
    val (cls, name) = args[0].split('#')
    val c = Class.forName(if ('.' in cls) cls else "dev.arcdesk.core.fuzz.$cls")
    val m = c.declaredMethods.single { it.name == name }
    val summary = SummaryGeneratingListener()
    LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectMethod(c, m)).build(), summary)
    val s = summary.summary
    s.failures.forEach { println("FINDING in ${it.testIdentifier.displayName}: ${it.exception}") }
    println("RESULT ${args[0]}: ${s.testsSucceededCount} passed, ${s.testsFailedCount} failed")
    exitProcess(if (s.totalFailureCount > 0) 1 else 0)
}
