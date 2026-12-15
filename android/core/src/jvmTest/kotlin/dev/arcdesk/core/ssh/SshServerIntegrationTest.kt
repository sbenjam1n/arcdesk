package dev.arcdesk.core.ssh

import dev.arcdesk.core.vnc.Encoding
import dev.arcdesk.core.vnc.RfbClient
import dev.arcdesk.core.vnc.ServerEvent
import java.io.File
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The SSH service against OpenSSH in the SSH test container (execution plan 4.3, 4.4, 4.5, 4.8). Skipped
 * unless ARCDESK_SSH_SERVER=host:port is set; run with android/testinfra/ssh/run-ssh-tests.sh, which
 * also sets ARCDESK_SSH_KEYS (keys made by ssh-keygen and authorized), ARCDESK_SSH_HOSTKEYS
 * (type=SHA256:... as ssh-keygen shows them) and ARCDESK_SSH_CONTAINER (for docker exec and pause).
 */
class SshServerIntegrationTest {
    private val server = System.getenv("ARCDESK_SSH_SERVER")?.takeIf { it.isNotBlank() }
    private val keysDir = System.getenv("ARCDESK_SSH_KEYS")?.let(::File)
    private val container = System.getenv("ARCDESK_SSH_CONTAINER")?.takeIf { it.isNotBlank() }
    private val expectedHostKeys: Map<String, String> = System.getenv("ARCDESK_SSH_HOSTKEYS").orEmpty()
        .split(",").filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=") }
    private val host get() = server!!.substringBefore(":")
    private val port get() = server!!.substringAfter(":").toInt()
    private val password = SshAuth.Password("arcdesk") { "arcdesk1".toCharArray() }
    private val closeables = mutableListOf<AutoCloseable>()
    @AfterTest fun cleanup() {
        container?.let { docker("unpause", it, check = false) }
        closeables.reversed().forEach { runCatching { it.close() } }
    }

    private fun connection(auth: SshAuth = password, known: KnownHosts = InMemoryKnownHosts(), keepAlive: Int = 0, prompt: HostKeyPrompt = HostKeyPrompt { _, _, _, _ -> true }) =
        SshConnection(host, port, auth, known, prompt, keepAliveSeconds = keepAlive).also { closeables += it }

    private fun docker(vararg args: String, input: String? = null, check: Boolean = true): String {
        val p = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        p.outputStream.use { o -> input?.let { o.write(it.toByteArray()) } }
        val out = p.inputStream.readBytes().decodeToString()
        val code = p.waitFor()
        if (check) assertEquals(0, code, "docker ${args.joinToString(" ")}: $out")
        return out
    }

    private fun readUntil(i: InputStream, marker: String, timeoutMs: Long = 10_000): String {
        val sb = StringBuilder()
        val t = thread(isDaemon = true) {
            try { while (marker !in synchronized(sb) { sb.toString() }) { val b = i.read(); if (b < 0) break; synchronized(sb) { sb.append(b.toChar()) } } } catch (_: Exception) {}
        }
        t.join(timeoutMs)
        synchronized(sb) { assertTrue(marker in sb, "no '$marker' in: $sb"); return sb.toString() }
    }

    private fun waitFor(timeoutMs: Long, what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) { if (System.currentTimeMillis() > end) throw AssertionError("timed out after $timeoutMs ms waiting for $what"); Thread.sleep(50) }
    }

    @Test fun hostKeyFingerprintMatchesSshKeygenAndAChangeIsBlocked() {
        if (server == null) return
        val seen = CopyOnWriteArrayList<HostKey>()
        val known = InMemoryKnownHosts()
        connection(known = known, prompt = { _, _, key, _ -> seen += key; true }).apply { connect(); println("SSH algorithms: $algorithms"); close() }
        val key = seen.single()
        val short = mapOf("ssh-ed25519" to "ed25519", "ecdsa-sha2-nistp256" to "ecdsa", "ssh-rsa" to "rsa").getValue(key.type)
        assertEquals(expectedHostKeys[short], key.fingerprint, "ArcDesk's fingerprint and ssh-keygen's must agree ($short)")
        connection(known = known, prompt = { _, _, _, _ -> error("a known key must not ask") }).apply { connect(); close() }
        // the same host presenting a different key of the same type
        val forged = InMemoryKnownHosts().apply { add(host, port, HostKey(key.type, "SHA256:" + "A".repeat(43))) }
        val e = runCatching { connection(known = forged).connect() }.exceptionOrNull()
        assertTrue(e is HostKeyChangedException && e.presented == key, "expected a hard block, got $e")
    }

    @Test fun keysFromSshKeygenLogIn() {
        if (server == null) return
        val keys = SshKeys(InMemorySshKeyStorage())
        for (name in listOf("id_ed25519", "id_ed25519_pass", "id_ecdsa", "id_rsa")) {
            val pass = if (name.endsWith("_pass")) "correct horse" else null
            val info = keys.import(File(keysDir, name).readText()) { pass?.toCharArray() }
            assertEquals(pass != null, info.encrypted, name)
            val pub = File(keysDir, "$name.pub").readText().trim().split(" ")
            assertEquals(pub.take(2), info.publicKey.split(" ").take(2), "$name: the public key ssh-keygen wrote")
            connection(keys.auth("arcdesk", info.id) { pass?.toCharArray() }).use { c ->
                c.connect()
                assertEquals("arcdesk\n", c.exec("id -un").stdout, name)
            }
        }
    }

    @Test fun generatedKeysAreReadByOpenSshAndLogIn() {
        if (server == null || container == null) return
        val storage = InMemorySshKeyStorage()
        val keys = SshKeys(storage)
        for (type in SshKeyType.entries) {
            val info = keys.generate(type, "arcdesk-test-${type.name.lowercase()}")
            // ssh-keygen derives the public key from ArcDesk's private key file
            val derived = docker("exec", "-i", container, "sh", "-c", "umask 077 && cat > /tmp/k && ssh-keygen -y -f /tmp/k; rm -f /tmp/k",
                                 input = storage.privateKey(info.id)!!.decodeToString()).trim()
            assertEquals(info.publicKey.split(" ").take(2), derived.split(" ").take(2), "$type: ssh-keygen -y")
            docker("exec", "-i", container, "sh", "-c", "cat >> /home/arcdesk/.ssh/authorized_keys", input = info.publicKey + "\n")
            connection(keys.auth("arcdesk", info.id)).use { c ->
                c.connect()
                assertEquals("arcdesk\n", c.exec("id -un").stdout, "$type")
            }
        }
    }

    @Test fun twoShellsAnExecAndVncShareOneConnection() {
        if (server == null) return
        val host = SshHost("it", { connection() }).also { closeables += it }
        val c = host.connection()
        val a = c.shell(cols = 80, rows = 24).also { closeables += it }
        val b = c.shell(cols = 100, rows = 30).also { closeables += it }
        a.output.apply { write("echo a=\$((6*7)); stty size\n".toByteArray()); flush() }
        b.output.apply { write("echo b=\$((7*8)); stty size\n".toByteArray()); flush() }
        assertTrue("24 80" in readUntil(a.input, "24 80").substringAfter("a=42"))
        assertTrue("30 100" in readUntil(b.input, "30 100").substringAfter("b=56"))
        b.resize(132, 50)
        b.output.apply { write("stty size\n".toByteArray()); flush() }
        readUntil(b.input, "50 132")
        assertEquals("arcdesk\n", c.exec("id -un").stdout)

        // VNC over SSH (4.8): Xvnc listens on the server's localhost only
        val vnc = RfbClient(c.tunnel(5901), password = { "arcdesk1" }, preferred = RfbClient.DEFAULT_ENCODINGS).also { closeables += AutoCloseable { it.close() } }
        vnc.handshake()
        var covered = 0L
        vnc.requestUpdate(incremental = false)
        val start = System.nanoTime()
        while (covered < vnc.fb.width.toLong() * vnc.fb.height) {
            val e = vnc.readMessage()
            if (e is ServerEvent.Update) { covered += e.changedArea; vnc.requestUpdate(incremental = true) }
        }
        println("VNC over SSH: ${vnc.fb.width}x${vnc.fb.height} in ${(System.nanoTime() - start) / 1_000_000} ms, ${vnc.encodingsSeen}")
        assertTrue(vnc.fb.width >= 640 && (vnc.encodingsSeen[Encoding.ZRLE] ?: 0) > 0, "${vnc.encodingsSeen}")

        if (container != null) {
            val conns = docker("exec", container, "ss", "-Htn", "state", "established", "( sport = :22 )").lines().filter { it.isNotBlank() }
            assertEquals(1, conns.size, "two shells, an exec and a VNC tunnel over one TCP connection: $conns")
        }
    }

    @Test fun reconnectsAfterTheConnectionIsKilledAndAfterTheServerFreezes() {
        if (server == null || container == null) return
        val known = InMemoryKnownHosts()
        val states = CopyOnWriteArrayList<Pair<Long, SshHost.State>>()
        val t0 = System.nanoTime()
        val host = SshHost("it", { connection(known = known, keepAlive = 2) }, Backoff(initialMs = 250, maxMs = 2_000)).also { closeables += it }
        host.addListener { states += (System.nanoTime() - t0) / 1_000_000 to it }
        val first = host.connection()

        // the server ends the connection (as sshd does on restart)
        docker("exec", container, "pkill", "-f", "sshd: arcdesk")
        waitFor(15_000, "a new connection after pkill") { host.connection(15_000) !== first }
        assertEquals("arcdesk\n", host.connection().exec("id -un").stdout)

        // the server stops answering without closing anything (a frozen VM, a NAT that dropped the mapping)
        val second = host.connection()
        val frozenAt = (System.nanoTime() - t0) / 1_000_000
        docker("pause", container)
        waitFor(20_000, "keepalives to notice the frozen server") { host.state !is SshHost.State.Connected }
        val noticed = (System.nanoTime() - t0) / 1_000_000 - frozenAt
        docker("unpause", container)
        waitFor(45_000, "a new connection after the freeze") { (host.state as? SshHost.State.Connected)?.connection?.let { it !== second && it.isConnected } == true }
        assertEquals("arcdesk\n", host.connection().exec("id -un").stdout)
        println("SSH reconnect: freeze noticed after $noticed ms; states: " +
            states.joinToString { (t, s) -> "$t ${s::class.simpleName}${(s as? SshHost.State.Waiting)?.let { "(${it.delayMs} ms)" } ?: ""}" })
        assertTrue(noticed < 15_000, "keepalives every 2 s, 3 missed: noticed after $noticed ms")
    }
}
