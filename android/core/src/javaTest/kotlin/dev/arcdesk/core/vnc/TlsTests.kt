package dev.arcdesk.core.vnc

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * VeNCrypt over TLS (execution plan 3.9, index VNC-04) against an in-process server with a
 * self-signed certificate. The Docker integration tests cover the real servers and a CA chain.
 * Runs on the JVM (TlsTest: the JDK's TLS) and under Robolectric (AndroidTlsTest: Conscrypt,
 * Android's TLS provider, for both ends).
 */
abstract class TlsTests {
    companion object {
        private const val STORE_PW = "changeit"

        /** A self-signed EC certificate for 127.0.0.1, made with the JDK's keytool. */
        private val keyStore: KeyStore by lazy {
            val dir = createTempDirectory("arcdesk-tls").toFile()
            try {
                val f = File(dir, "server.p12")
                val keytool = File(System.getProperty("java.home"), "bin/keytool").path
                val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                    "-dname", "CN=arcdesk-unit-test", "-ext", "san=ip:127.0.0.1", "-validity", "7",
                    "-keystore", f.path, "-storetype", "PKCS12", "-storepass", STORE_PW, "-keypass", STORE_PW)
                    .redirectErrorStream(true).start()
                val out = p.inputStream.readBytes().decodeToString()
                check(p.waitFor() == 0) { "keytool failed: $out" }
                KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, STORE_PW.toCharArray()) } }
            } finally {
                dir.deleteRecursively()
            }
        }
        val cert: X509Certificate get() = keyStore.getCertificate("server") as X509Certificate
        private val serverContext: SSLContext by lazy {
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, STORE_PW.toCharArray()) }
            // the default provider: under Robolectric that is Conscrypt, which also breaks the JDK's
            // own TLS (its EC parameters come from Conscrypt), so both ends use Conscrypt there
            SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        }
    }

    /** A VeNCrypt server for one connection. After TLS it runs [afterTls] with the chosen subtype. */
    private class Server(
        private val subtypes: List<Int>,
        private val afterTls: (Int, DataInputStream, OutputStream) -> Unit = { _, _, _ -> },
    ) : AutoCloseable {
        private val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = ss.localPort
        val done = CompletableFuture<Unit>()

        init {
            thread(isDaemon = true, name = "tls-test-server") {
                try {
                    ss.accept().use { s ->
                        s.soTimeout = 10_000
                        val i = DataInputStream(s.getInputStream())
                        val o = DataOutputStream(s.getOutputStream())
                        o.write("RFB 003.008\n".toByteArray()); i.readFully(ByteArray(12))
                        o.write(byteArrayOf(1, SecurityType.VENCRYPT.toByte()))
                        check(i.read() == SecurityType.VENCRYPT) { "client did not choose VeNCrypt" }
                        o.write(byteArrayOf(0, 2))
                        val v = ByteArray(2).also { i.readFully(it) }
                        check(v.contentEquals(byteArrayOf(0, 2))) { "VeNCrypt version ${v.toList()}" }
                        o.write(0); o.write(subtypes.size); subtypes.forEach { o.writeInt(it) }
                        val chosen = i.readInt()
                        check(chosen in subtypes) { "client chose $chosen" }
                        o.write(1)
                        val tls = serverContext.socketFactory.createSocket(s, "localhost", s.port, true) as SSLSocket   // (Android has no InputStream overload)
                        tls.useClientMode = false
                        tls.startHandshake()
                        val i2 = DataInputStream(tls.inputStream)
                        afterTls(chosen, i2, tls.outputStream)
                        val _ = i2.readBytes()                // whatever else the client sends, until it closes
                    }
                    done.complete(Unit)
                } catch (e: Throwable) {
                    done.completeExceptionally(e)
                }
            }
        }

        override fun close() = ss.close()
    }

    private fun client(port: Int, tls: JvmTls, password: String? = "secret", user: String? = null) =
        RfbClient(SocketTransport("127.0.0.1", port, readTimeoutMs = 10_000), password = { password }, username = { user },
                  tls = tls, requireEncryption = true)

    /** After TLS: SecurityResult OK and a ServerInit. */
    private val accept: (Int, DataInputStream, OutputStream) -> Unit = { _, _, o -> o.write(Srv().s32(0).serverInit(8, 8).toByteArray()); o.flush() }

    /** Handshake, close, and check the server side finished cleanly. */
    private fun connectAndClose(server: Server, c: RfbClient): RfbClient {
        try {
            c.handshake()
        } catch (e: Exception) {
            // say why the server side gave up, if it did
            runCatching { server.done.get(2, TimeUnit.SECONDS) }.exceptionOrNull()?.let { e.addSuppressed(it.cause ?: it) }
            throw e
        }
        c.close()
        server.done.get(10, TimeUnit.SECONDS)
        return c
    }

    private fun pinned(port: Int) = JvmTls("127.0.0.1", port, pins = listOf(JvmTls.fingerprint(cert)))

    /** Client messages after the handshake, by type; fails on anything it cannot parse. */
    private fun clientMessages(b: ByteArray): Map<Int, Int> {
        val counts = mutableMapOf<Int, Int>()
        val i = DataInputStream(b.inputStream())
        while (i.available() > 0) {
            val t = i.read()
            when (t) {
                0 -> i.readFully(ByteArray(19))                               // SetPixelFormat
                2 -> { i.read(); i.readFully(ByteArray(4 * i.readUnsignedShort())) }   // SetEncodings
                3 -> i.readFully(ByteArray(9))                                // FramebufferUpdateRequest
                4 -> i.readFully(ByteArray(7))                                // KeyEvent
                5 -> i.readFully(ByteArray(5))                                // PointerEvent
                else -> fail("unexpected client message type $t at ${b.size - i.available() - 1}")
            }
            counts[t] = (counts[t] ?: 0) + 1
        }
        return counts
    }

    @Test fun pinnedCertificateCarriesAWholeSessionBothWays() {
        val w = 640
        val h = 480
        val img = image(w, h, Random(1), colours = 4096)
        val challenge = Random(2).nextBytes(16)
        var received = ByteArray(0)
        Server(listOf(VeNCrypt.X509_VNC)) { _, i, o ->
            o.write(challenge)
            val resp = ByteArray(16).also { i.readFully(it) }
            check(resp.contentEquals(Des.vncResponse("secret", challenge))) { "wrong VNC response" }
            o.write(Srv().s32(0).toByteArray()); o.flush()                    // SecurityResult: OK
            ByteArray(1).also { i.readFully(it) }                             // ClientInit
            val s = Srv().serverInit(w, h).update(1).rectHeader(0, 0, w, h, Encoding.RAW)
            Enc.raw(s, img, w, Rect(0, 0, w, h))
            o.write(s.toByteArray()); o.flush()
            received = i.readBytes()                                          // until the client closes
        }.use { server ->
            val tls = pinned(server.port)
            val c = client(server.port, tls)
            c.handshake()
            println("client TLS provider ${SSLContext.getInstance("TLS").provider.name}: ${tls.protocol} ${tls.cipherSuite}")
            assertTrue(c.encrypted)
            assertEquals(VeNCrypt.X509_VNC, c.vencryptSubtype)
            assertEquals("TLSv1.3", tls.protocol)
            // another thread sends input while this one reads 1.2 MB: writes and reads share the TLS session
            val sender = thread { repeat(2000) { c.pointer(it % w, it % h, 0) } }
            c.readMessage()
            sender.join()
            c.key(0x61, true)
            c.close()
            server.done.get(10, TimeUnit.SECONDS)
            assertContentEquals(img, c.fb.pixels)
            val counts = clientMessages(received)
            assertEquals(2000, counts[5], "pointer events: $counts")
            assertEquals(1, counts[4], "key events: $counts")
        }
    }

    @Test fun unknownCertificateIsRefusedWithItsFingerprint() {
        for (tls in listOf<(Int) -> JvmTls>(
            { JvmTls("127.0.0.1", it) },                                                     // system trust only
            { JvmTls("127.0.0.1", it, pins = listOf("00:11:22")) },                          // another pin
        )) Server(listOf(VeNCrypt.X509_VNC)).use { server ->
            val e = assertFailsWith<UntrustedCertificateException> { client(server.port, tls(server.port)).handshake() }
            assertEquals(JvmTls.fingerprint(cert), e.sha256)
            assertTrue("arcdesk-unit-test" in e.subject, e.subject)
        }
    }

    @Test fun pinsIgnoreCaseAndSeparators() {
        val loose = JvmTls.fingerprint(cert).replace(":", " ").lowercase()
        Server(listOf(VeNCrypt.X509_NONE), accept).use { server ->
            connectAndClose(server, client(server.port, JvmTls("127.0.0.1", server.port, pins = listOf(loose))))
        }
    }

    @Test fun trustedCaChecksTheHostName() {
        Server(listOf(VeNCrypt.X509_NONE), accept).use { server ->
            connectAndClose(server, client(server.port, JvmTls("127.0.0.1", server.port, trustedCas = listOf(cert), systemTrust = false)))
        }
        Server(listOf(VeNCrypt.X509_NONE)).use { server ->
            assertFailsWith<UntrustedCertificateException> {
                client(server.port, JvmTls("vnc.example.invalid", server.port, trustedCas = listOf(cert), systemTrust = false)).handshake()
            }
        }
    }

    @Test fun serverOrderPicksTheSubtype() {
        // X509None first: no password is asked for
        Server(listOf(VeNCrypt.X509_NONE, VeNCrypt.X509_VNC), accept).use { server ->
            val c = RfbClient(SocketTransport("127.0.0.1", server.port, readTimeoutMs = 10_000), password = { fail("asked for a password") },
                              tls = pinned(server.port))
            assertEquals(VeNCrypt.X509_NONE, connectAndClose(server, c).vencryptSubtype)
        }
    }

    @Test fun x509PlainSendsTheUserNameOnlyInsideTls() {
        Server(listOf(VeNCrypt.X509_PLAIN)) { _, i, o ->
            val ul = i.readInt()
            val pl = i.readInt()
            val user = String(ByteArray(ul).also { i.readFully(it) })
            val pw = String(ByteArray(pl).also { i.readFully(it) })
            check(user == "alice" && pw == "pässwörd") { "got $user / $pw" }
            accept(0, i, o)
        }.use { server ->
            val c = client(server.port, pinned(server.port), password = "pässwörd", user = "alice")
            assertEquals(VeNCrypt.X509_PLAIN, connectAndClose(server, c).vencryptSubtype)
        }
    }

    @Test fun anonymousTlsOnlyIsReportedSoTheAppCanFallBack() {
        Server(listOf(VeNCrypt.TLS_VNC, VeNCrypt.TLS_NONE)).use { server ->
            val e = assertFailsWith<AnonymousTlsOnlyException> { client(server.port, pinned(server.port)).handshake() }
            assertEquals(listOf(VeNCrypt.TLS_VNC, VeNCrypt.TLS_NONE), e.offered)
        }
    }

    @Test fun requireEncryptionRefusesUnencryptedServers() {
        val v38 = Srv().bytes("RFB 003.008\n".toByteArray()).u8(2).u8(SecurityType.NONE).u8(SecurityType.VNC_AUTH).toByteArray()
        val v33 = Srv().bytes("RFB 003.003\n".toByteArray()).s32(SecurityType.NONE).toByteArray()
        for ((name, bytes, tls) in listOf(
            Triple("3.8 without TLS configured", v38, null),
            Triple("3.8 with TLS configured", v38, JvmTls("127.0.0.1", 1)),
            Triple("3.3", v33, JvmTls("127.0.0.1", 1)),
        )) {
            var closed = false
            val t = ReplayTransport(bytes)
            val watched = object : RfbTransport by t { override fun close() { closed = true; t.close() } }
            val e = assertFailsWith<RfbException>(name) { RfbClient(watched, tls = tls, requireEncryption = true).handshake() }
            assertTrue(closed, "$name: the connection was left open")
            assertTrue("encrypt" in e.message!!, "$name: ${e.message}")
            // nothing was sent after the version: no security type chosen, no password
            assertEquals(12L, t.written, "$name: client sent ${t.written} bytes")
        }
    }
}
