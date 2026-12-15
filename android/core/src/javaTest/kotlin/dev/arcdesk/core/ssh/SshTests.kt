package dev.arcdesk.core.ssh

import java.io.InputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * SSH connection and host service (execution plan 4.3, 4.4) against an in-process server. Runs on the
 * JVM (SshTest) and under Robolectric (AndroidSshTest), where Android's own security providers are in
 * place. The Docker integration tests do the same against OpenSSH.
 */
abstract class SshTests {
    private val servers = mutableListOf<TestSshServer>()
    private val closeables = mutableListOf<AutoCloseable>()
    private fun server(s: TestSshServer = TestSshServer()) = s.also { servers += it }
    @AfterTest fun cleanup() { closeables.reversed().forEach { runCatching { it.close() } }; servers.forEach { it.close() } }

    private val prompted = CopyOnWriteArrayList<HostKey>()
    private fun connection(server: TestSshServer, known: KnownHosts, accept: Boolean = true,
                           auth: SshAuth = SshAuth.Password("arcdesk") { "arcdesk1".toCharArray() }) =
        SshConnection("127.0.0.1", server.port, auth, known, { _, _, key, _ -> prompted += key; accept }, keepAliveSeconds = 0)
            .also { closeables += it }

    /** Lines from [i] until one contains [marker], or fails after [timeoutMs]. */
    private fun readUntil(i: InputStream, marker: String, timeoutMs: Long = 5_000): String {
        val sb = StringBuilder()
        val t = thread(isDaemon = true) {
            try { while (marker !in sb) { val b = i.read(); if (b < 0) break; synchronized(sb) { sb.append(b.toChar()) } } } catch (_: Exception) {}
        }
        t.join(timeoutMs)
        synchronized(sb) { assertTrue(marker in sb, "no '$marker' in: $sb"); return sb.toString() }
    }

    private fun waitFor(timeoutMs: Long = 10_000, what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) { if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what"); Thread.sleep(20) }
    }

    @Test fun bouncyCastleIsTheProviderSshjUses() {
        SshCrypto.install()
        val bc = Security.getProvider("BC")
        assertEquals("org.bouncycastle.jce.provider.BouncyCastleProvider", bc.javaClass.name, "provider BC is ${bc.javaClass.name}")
        KeyFactory.getInstance("Ed25519", "BC")                     // what Android's own cut-down "BC" lacks
        println("SSH crypto: ${SshCrypto.provider}; providers: ${Security.getProviders().joinToString { it.name }}")
    }

    @Test fun androidsOwnBcProviderIsReplaced() {
        SshCrypto.install()
        val bundled = Security.getProvider("BC")
        Security.removeProvider("BC")
        // stands in for the platform's cut-down provider of the same name
        @Suppress("DEPRECATION") val platform = object : Provider("BC", 1.0, "platform BouncyCastle stand-in") {}
        Security.addProvider(platform)
        try {
            assertTrue(SshCrypto.ensureBouncyCastle(), "it should replace the stand-in")
            assertEquals<Class<*>>(BouncyCastleProvider::class.java, Security.getProvider("BC").javaClass)
            assertTrue(Security.getProviders().none { p -> p == platform })
            assertTrue(!SshCrypto.ensureBouncyCastle(), "and leave the bundled one alone")
        } finally {
            if (Security.getProvider("BC")?.javaClass != BouncyCastleProvider::class.java) { Security.removeProvider("BC"); Security.addProvider(bundled) }
        }
    }

    @Test fun hostKeyIsAskedOnceThenTrustedAndAChangeIsBlocked() {
        val s = server()
        val known = InMemoryKnownHosts()
        connection(s, known).apply { connect(); close() }
        assertEquals(1, prompted.size, "first use asks")
        val key = prompted.single()
        assertEquals(listOf(key), known.keys("127.0.0.1", s.port))
        assertTrue(key.fingerprint.startsWith("SHA256:") && key.type == "ecdsa-sha2-nistp256", "$key")

        connection(s, known).apply { connect(); assertEquals(key, hostKey); close() }
        assertEquals(1, prompted.size, "a known key does not ask again")

        s.stop(); s.start(TestSshServer.newHostKey())                 // same host and port, new key
        val e = assertFailsWith<HostKeyChangedException> { connection(s, known).connect() }
        assertEquals(key, e.known)
        assertTrue(e.permanent && e.presented != key)
        assertEquals(1, prompted.size, "a changed key never asks")
        assertEquals(listOf(key), known.keys("127.0.0.1", s.port), "the accepted key stays")
    }

    @Test fun aDeclinedHostKeyIsNotStored() {
        val s = server()
        val known = InMemoryKnownHosts()
        val e = assertFailsWith<HostKeyDeclinedException> { connection(s, known, accept = false).connect() }
        assertTrue(e.permanent)
        assertEquals(emptyList(), known.keys("127.0.0.1", s.port))
    }

    @Test fun keyLoginAsksForThePassphraseOnlyWhenTheKeyIsEncrypted() {
        val s = server()
        val known = InMemoryKnownHosts()
        var asked = 0
        fun keyAuth(pem: String, passphrase: String) = SshAuth.Key("arcdesk", { pem }, { asked++; passphrase.toCharArray() })

        // Ed25519 in OpenSSH's format with a passphrase, as ssh-keygen makes by default
        val ed = KeyPairGenerator.getInstance("Ed25519", BouncyCastleProvider()).generateKeyPair()
        s.authorize(ed.public)
        val encrypted = TestSshServer.openSshPrivateKey(ed, "correct horse")
        assertTrue(encrypted.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        connection(s, known, auth = keyAuth(encrypted, "correct horse")).apply {
            connect()
            assertEquals("ed25519-ok\n", exec("echo ed25519-ok").stdout)
            close()
        }
        assertEquals(1, asked, "an encrypted key asks once")
        val wrong = assertFailsWith<SshAuthException> { connection(s, known, auth = keyAuth(encrypted, "wrong")).connect() }
        assertTrue(wrong.permanent, "a wrong passphrase is not retried")

        // ECDSA without a passphrase
        asked = 0
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        s.authorize(ec.public)
        connection(s, known, auth = keyAuth(TestSshServer.openSshPrivateKey(ec), "unused")).apply {
            connect()
            assertEquals("ecdsa-ok\n", exec("echo ecdsa-ok").stdout)
            close()
        }
        assertEquals(0, asked, "an unencrypted key does not ask")
    }

    @Test fun aWrongPasswordIsPermanent() {
        val s = server()
        val e = assertFailsWith<SshAuthException> { connection(s, InMemoryKnownHosts(), auth = SshAuth.Password("arcdesk") { "nope".toCharArray() }).connect() }
        assertTrue(e.permanent)
    }

    @Test fun twoShellsAnExecAndATunnelShareOneConnection() {
        val s = server()
        val c = connection(s, InMemoryKnownHosts())
        c.connect()
        val a = c.shell(cols = 80, rows = 24).also { closeables += it }
        val b = c.shell(cols = 120, rows = 40).also { closeables += it }
        readUntil(a.input, "ready"); readUntil(b.input, "ready")
        a.output.apply { write("hello a\nsize\n".toByteArray()); flush() }
        b.output.apply { write("hello b\n".toByteArray()); flush() }
        b.resize(132, 50)
        b.output.apply { write("size\n".toByteArray()); flush() }
        assertTrue("echo: hello a" in readUntil(a.input, "size: 80x24"))
        assertTrue("echo: hello b" in readUntil(b.input, "size: 132x50"))
        assertEquals(ExecResult("exec-c\n", "", 0), c.exec("echo exec-c"))
        assertEquals(ExecResult("", "boom\n", 3), c.exec("fail"))
        val t = c.tunnel(s.vncPort)
        val greeting = ByteArray(12).also { var n = 0; while (n < 12) n += t.read(it, n, 12 - n).also { k -> check(k > 0) } }
        assertEquals("RFB 003.008\n", greeting.decodeToString())
        t.write("ping".toByteArray())
        val echo = ByteArray(4).also { var n = 0; while (n < 4) n += t.read(it, n, 4 - n).also { k -> check(k > 0) } }
        assertEquals("ping", echo.decodeToString())
        a.output.apply { write("exit\n".toByteArray()); flush() }
        waitFor(what = "shell a to exit") { a.exitStatus == 0 }
        assertTrue(b.isOpen, "closing one shell leaves the other")
        assertEquals(1, s.sessions.get(), "everything went over one connection")
        println("SSH: ${c.algorithms}")
    }

    @Test fun hostReconnectsWithBackoffAfterTheServerRestarts() {
        val s = server()
        val known = InMemoryKnownHosts()
        val host = SshHost("test", { connection(s, known) }, Backoff(initialMs = 100, maxMs = 400, jitter = 0.0)).also { closeables += it }
        val states = CopyOnWriteArrayList<SshHost.State>()
        host.addListener { states += it }
        val first = host.connection(10_000)
        assertEquals("one\n", first.exec("echo one").stdout)

        s.stop()
        waitFor(what = "a reconnect attempt to fail") { states.count { it is SshHost.State.Waiting } >= 2 }
        s.start()
        waitFor(what = "the connection to come back") { (host.state as? SshHost.State.Connected)?.connection?.isConnected == true }
        val second = host.connection()
        assertTrue(second !== first, "a new connection")
        assertEquals("two\n", second.exec("echo two").stdout)
        val kinds = states.map { it::class.simpleName }.distinct()
        assertEquals(listOf("Connecting", "Connected", "Waiting"), kinds.take(3), "$kinds")
        val delays = states.filterIsInstance<SshHost.State.Waiting>().map { it.delayMs }
        assertEquals(100L, delays.first(), "backoff starts at its initial delay: $delays")
        assertTrue(delays.zipWithNext().all { (x, y) -> y >= x }, "and grows: $delays")
        assertEquals(1, prompted.size, "the host key was asked for once, not again on reconnect")
    }

    @Test fun hostStopsOnAChangedKeyInsteadOfRetrying() {
        val s = server()
        val known = InMemoryKnownHosts()
        val host = SshHost("test", { connection(s, known) }, Backoff(initialMs = 50, maxMs = 100, jitter = 0.0)).also { closeables += it }
        host.connection(10_000)
        s.stop(); s.start(TestSshServer.newHostKey())
        waitFor(what = "the host to fail") { host.state is SshHost.State.Failed }
        assertIs<HostKeyChangedException>((host.state as SshHost.State.Failed).cause)
        val sessions = s.sessions.get()
        Thread.sleep(500)
        assertEquals(sessions, s.sessions.get(), "no more attempts after a permanent failure")
        assertFailsWith<HostKeyChangedException> { host.connection(1_000) }
    }
}
