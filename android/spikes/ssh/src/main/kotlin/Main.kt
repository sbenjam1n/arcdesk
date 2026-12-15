package dev.arcdesk.spike.ssh

import dev.arcdesk.core.vnc.Encoding
import dev.arcdesk.core.vnc.RfbClient
import dev.arcdesk.core.vnc.ServerEvent
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs the spike's checks against the SSH test container (android/testinfra/ssh) with one library.
 * Environment: ARCDESK_SSH_SERVER host:port, ARCDESK_SSH_KEYS (directory of client keys),
 * ARCDESK_SSH_HOSTKEYS (the server's host key fingerprints, "type=SHA256:..." separated by commas),
 * ARCDESK_SSH_CONTAINER (for docker pause).
 */
fun main(args: Array<String>) {
    val (host, portS) = System.getenv("ARCDESK_SSH_SERVER").split(":")
    val port = portS.toInt()
    val keys = File(System.getenv("ARCDESK_SSH_KEYS"))
    val hostFps = System.getenv("ARCDESK_SSH_HOSTKEYS").split(",").associate { it.substringAfter("=") to it.substringBefore("=") }
    var hostKeyType = "?"
    val container = System.getenv("ARCDESK_SSH_CONTAINER")
    val libName = args.firstOrNull() ?: "sshj"
    val bc = runCatching { Class.forName("org.bouncycastle.jce.provider.BouncyCastleProvider") }.isSuccess
    val make: () -> SshLib = { newLib(libName) }
    val results = mutableListOf<Triple<String, Boolean, String>>()
    fun check(name: String, block: () -> String) {
        val t0 = System.nanoTime()
        // each check on its own thread with a time limit, so one hang does not stop the rest
        val task = java.util.concurrent.FutureTask(block)
        Thread(task, "check").apply { isDaemon = true; start() }
        val r = try { true to task.get(90, TimeUnit.SECONDS) }
                catch (e: java.util.concurrent.TimeoutException) { false to "timed out after 90 s" }
                catch (e: java.util.concurrent.ExecutionException) { val c = e.cause!!; false to "${c.javaClass.simpleName}: ${c.message?.take(160)}" }
        val ms = (System.nanoTime() - t0) / 1_000_000
        results += Triple(name, r.first, "${r.second} [$ms ms]")
        println("${if (r.first) "PASS" else "FAIL"} $name: ${r.second} [$ms ms]")
    }
    fun session(trust: (String) -> Boolean = { fp -> hostFps[fp]?.also { hostKeyType = it } != null }): SshLib =
        make().also { s -> s.connect(host, port) { _, blob -> trust(fingerprint(blob)) } }

    println("== ${libName}${if (bc) " + BouncyCastle" else ""} on JDK ${System.getProperty("java.version")}")
    check("host key: refuses an unknown key") {
        val s = make()
        try { s.connect(host, port) { _, _ -> false }; s.close(); error("connected with an untrusted host key") }
        catch (e: IllegalStateException) { throw e }
        catch (e: Exception) { "refused (${e.javaClass.simpleName})" }
    }
    check("password login") { session().use { it.authPassword("arcdesk", "arcdesk1"); "host key $hostKeyType; ${it.negotiated}" } }
    check("wrong password refused") {
        session().use { s -> try { s.authPassword("arcdesk", "wrong"); error("logged in") } catch (e: IllegalStateException) { throw e } catch (e: Exception) { "refused (${e.javaClass.simpleName})" } }
    }
    for ((file, pass) in listOf("id_ed25519" to null, "id_ed25519_pass" to "correct horse", "id_ecdsa" to null, "id_rsa" to null)) {
        check("key login: $file") { session().use { it.authKey("arcdesk", File(keys, file).readText(), pass); it.exec("whoami").trim() } }
    }
    val s = try { session().also { it.authKey("arcdesk", File(keys, "id_ed25519").readText(), null) } }
            catch (e: Exception) { println("FAIL no session for the remaining checks: $e"); println("== $libName${if (bc) " + BC" else ""}: stopped"); exitProcess(1) }
    check("exec") { val out = s.exec("echo \$((6*7)); uname -s"); check(out == "42\nLinux\n") { "got '$out'" }; out.replace("\n", " ").trim() }
    check("pty shell: size and resize") {
        s.shell(80, 24).use { sh ->
            sh.resize(100, 30)
            sh.output.write("stty size; echo TERM=\$TERM; exit\n".toByteArray()); sh.output.flush()
            val out = readAll(sh.input, 5000)
            check("30 100" in out) { "no '30 100' in: ${out.takeLast(200)}" }
            out.lines().first { it.startsWith("TERM=") }.trim()
        }
    }
    check("two shells, an exec and a forward on one connection") {
        val a = s.shell(80, 24); val b = s.shell(80, 24)
        val (vi, vo) = s.direct("127.0.0.1", 5901)
        val version = ByteArray(12).also { var n = 0; while (n < 12) { val k = vi.read(it, n, 12 - n); check(k > 0) { "forward closed" }; n += k } }.decodeToString()
        a.output.write("echo shell-a; exit\n".toByteArray()); a.output.flush()
        b.output.write("echo shell-b; exit\n".toByteArray()); b.output.flush()
        val x = s.exec("echo exec-c")
        val ra = readAll(a.input, 5000); val rb = readAll(b.input, 5000)
        check("shell-a" in ra && "shell-b" in rb && x.trim() == "exec-c") { "a=$ra b=$rb x=$x" }
        a.close(); b.close(); vo.close()
        "ok; the forward read ${version.trim()}"
    }
    check("VNC through the tunnel: full Raw frame") {
        val (vi, vo) = s.direct("127.0.0.1", 5901)
        val c = RfbClient(StreamTransport(vi, vo) { vi.close(); vo.close() }, password = { "arcdesk1" }, preferred = listOf(Encoding.RAW),
                          offerContinuousUpdates = false)
        c.handshake()
        val t0 = System.nanoTime()
        // as in the integration tests' fullFrame: Xvnc answers the first request with the layout only
        c.requestUpdate(incremental = false)
        var area = 0L
        while (area < c.fb.width.toLong() * c.fb.height) {
            val e = c.readMessage()
            if (e is ServerEvent.Update) { area += e.changedArea; c.requestUpdate(incremental = true) }
        }
        val sec = (System.nanoTime() - t0) / 1e9
        val mb = c.bytesReceived / 1e6
        c.close()
        "%dx%d, %.1f MB in %.2f s = %.0f Mbit/s".format(c.fb.width, c.fb.height, mb, sec, mb * 8 / sec)
    }
    runCatching { s.close() }
    check("keepalive notices a frozen server") {
        val s = make().apply { keepAliveSeconds = 2 }
        s.connect(host, port) { _, blob -> fingerprint(blob) in hostFps }
        s.authKey("arcdesk", File(keys, "id_ed25519").readText(), null)
        Runtime.getRuntime().exec(arrayOf("docker", "pause", container)).waitFor(10, TimeUnit.SECONDS)
        try {
            val t0 = System.nanoTime()
            // the libraries notice on their own thread; nothing is sent from here
            while (s.connected && System.nanoTime() - t0 < 40_000_000_000L) Thread.sleep(200)
            check(!s.connected) { "still 'connected' after 40 s" }
            "connection closed after %.1f s".format((System.nanoTime() - t0) / 1e9)
        } finally {
            Runtime.getRuntime().exec(arrayOf("docker", "unpause", container)).waitFor(10, TimeUnit.SECONDS)
            runCatching { s.close() }
        }
    }
    val failed = results.count { !it.second }
    println("== ${libName}${if (bc) " + BC" else ""}: ${results.size - failed}/${results.size} passed")
    exitProcess(if (failed == 0) 0 else 1)
}

/** Everything until the channel closes, or [timeoutMs]. */
fun readAll(i: InputStream, timeoutMs: Long): String {
    val out = java.io.ByteArrayOutputStream()
    val t = thread(isDaemon = true) { try { i.copyTo(out) } catch (_: Exception) {} }
    t.join(timeoutMs)
    return out.toString(Charsets.UTF_8)
}
