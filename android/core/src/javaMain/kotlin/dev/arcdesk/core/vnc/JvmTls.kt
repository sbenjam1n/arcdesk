package dev.arcdesk.core.vnc

import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * TLS for VeNCrypt (index VNC-04) with the JVM's SSLEngine, so it runs over any [RfbTransport]:
 * a socket, an SSH channel or a test pipe. Android has the same API.
 *
 * A server certificate is trusted when its SHA-256 fingerprint is in [pins] (as `openssl x509
 * -fingerprint -sha256` prints it; case, colons and spaces are ignored), or when it chains to
 * [trustedCas] or (with [systemTrust]) the system's trust store and names [host]. Otherwise the
 * upgrade fails with [UntrustedCertificateException], which carries the fingerprint for the app to
 * show; if the user accepts it, the app reconnects with it pinned. TLS 1.2 and 1.3 only.
 */
class JvmTls(
    private val host: String,
    private val port: Int,
    pins: Collection<String> = emptyList(),
    private val trustedCas: List<X509Certificate> = emptyList(),
    private val systemTrust: Boolean = true,
) : TlsUpgrade {
    private val pins = pins.map { normalize(it) }.toSet()

    /** The server's certificate, once seen. */
    var peerCertificate: X509Certificate? = null
        private set
    var protocol: String? = null
        private set
    var cipherSuite: String? = null
        private set

    override fun upgrade(transport: RfbTransport): RfbTransport {
        val trust = Trust()
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(trust), null)
        val engine = ctx.createSSLEngine(host, port)
        engine.useClientMode = true
        val p = engine.sslParameters
        p.endpointIdentificationAlgorithm = "HTTPS"           // host-name check for chain-validated certificates
        p.protocols = engine.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        engine.sslParameters = p
        val tls = TlsTransport(transport, engine)
        try {
            tls.handshake()
        } catch (e: SSLException) {
            tls.sendPendingAlert()
            trust.rejected?.let { throw UntrustedCertificateException(fingerprint(it), it.subjectX500Principal.name) }
            throw RfbException("TLS handshake failed: ${e.message}", e)
        }
        protocol = engine.session.protocol
        cipherSuite = engine.session.cipherSuite
        return tls
    }

    // Lint (CustomX509TrustManager) warns about any custom trust manager because many trust everything.
    // This one accepts a certificate only on an exact SHA-256 pin; everything else goes to the
    // platform's own trust managers, host-name check included, and is refused if they refuse it.
    @Suppress("CustomX509TrustManager")
    private inner class Trust : X509ExtendedTrustManager() {
        var rejected: X509Certificate? = null

        private fun chainTrust(): List<X509ExtendedTrustManager> {
            val out = mutableListOf<X509ExtendedTrustManager>()
            if (trustedCas.isNotEmpty()) {
                val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
                trustedCas.forEachIndexed { i, c -> ks.setCertificateEntry("ca$i", c) }
                out += managers(ks)
            }
            if (systemTrust) out += managers(null)
            return out
        }

        private fun managers(ks: KeyStore?) = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(ks) }.trustManagers.filterIsInstance<X509ExtendedTrustManager>()

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("no server certificate")
            peerCertificate = leaf
            if (fingerprint(leaf).let { normalize(it) } in pins) return
            var last: CertificateException? = null
            for (m in chainTrust()) {
                try { m.checkServerTrusted(chain, authType, engine); return } catch (e: CertificateException) { last = e }
            }
            rejected = leaf
            throw last ?: CertificateException("certificate not pinned")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, socket: java.net.Socket?) =
            throw CertificateException("only SSLEngine connections")
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) =
            throw CertificateException("only SSLEngine connections")
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, socket: java.net.Socket?) =
            throw CertificateException("client side only")
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine?) =
            throw CertificateException("client side only")
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            throw CertificateException("client side only")
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        /** SHA-256 of the certificate, as `AB:CD:...` (the form `openssl x509 -fingerprint -sha256` prints). */
        fun fingerprint(c: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }

        internal fun normalize(pin: String) = pin.filter { it.isLetterOrDigit() }.uppercase()
    }
}

/**
 * An [RfbTransport] that runs TLS over another one. The reader thread reads; any thread may write
 * (writes are serialized here, and SSLEngine allows wrap and unwrap to run at the same time).
 */
internal class TlsTransport(private val inner: RfbTransport, private val engine: SSLEngine) : RfbTransport {
    private var netIn: ByteBuffer = ByteBuffer.allocate(engine.session.packetBufferSize)       // write mode
    private var appIn: ByteBuffer = ByteBuffer.allocate(engine.session.applicationBufferSize)  // write mode
    private var netOut: ByteBuffer = ByteBuffer.allocate(engine.session.packetBufferSize)
    private val wrapLock = Any()
    @Volatile private var closed = false

    fun handshake() {
        engine.beginHandshake()
        while (true) {
            when (engine.handshakeStatus) {
                SSLEngineResult.HandshakeStatus.NEED_WRAP -> wrap(EMPTY)
                SSLEngineResult.HandshakeStatus.NEED_TASK -> runTasks()
                SSLEngineResult.HandshakeStatus.FINISHED, SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING, null -> return
                // NEED_UNWRAP, and on the JVM the DTLS-only NEED_UNWRAP_AGAIN (Android does not have it)
                else -> if (!unwrapOnce()) throw RfbException("the server closed the connection during the TLS handshake")
            }
        }
    }

    /** After a failed handshake: send the alert the engine has queued, so the server learns why. */
    fun sendPendingAlert() {
        try { engine.closeOutbound(); wrap(EMPTY) } catch (_: Exception) {}
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        try {
            while (true) {
                if (appIn.position() > 0) {
                    appIn.flip()
                    val n = minOf(len, appIn.remaining())
                    appIn.get(buf, off, n)
                    appIn.compact()
                    return n
                }
                if (closed || !unwrapOnce()) return -1
            }
        } catch (e: SSLException) {
            throw RfbException("TLS error: ${e.message}", e)
        }
    }

    /** One unwrap step; false at the end of the stream. */
    private fun unwrapOnce(): Boolean {
        netIn.flip()
        val res = try { engine.unwrap(netIn, appIn) } finally { netIn.compact() }
        when (res.status) {
            SSLEngineResult.Status.OK -> {}
            SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                val need = engine.session.packetBufferSize
                if (netIn.capacity() < need) { netIn.flip(); netIn = ByteBuffer.allocate(need).put(netIn) }   // flip() returns Buffer on Android
                if (!netIn.hasRemaining()) throw RfbException("TLS record larger than ${netIn.capacity()} bytes")
                val n = inner.read(netIn.array(), netIn.position(), netIn.remaining())
                if (n < 0) return false
                netIn.position(netIn.position() + n)
            }
            SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                // decrypted data waiting: read() drains it first; otherwise the buffer is too small
                if (appIn.position() == 0) appIn = ByteBuffer.allocate(engine.session.applicationBufferSize + appIn.capacity())
            }
            SSLEngineResult.Status.CLOSED -> { closed = true; return appIn.position() > 0 }
            null -> {}
        }
        // after the handshake: TLS 1.3 session tickets and key updates may need an answer
        var hs = res.handshakeStatus
        while (hs == SSLEngineResult.HandshakeStatus.NEED_TASK || (hs == SSLEngineResult.HandshakeStatus.NEED_WRAP && !closed)) {
            if (hs == SSLEngineResult.HandshakeStatus.NEED_TASK) runTasks() else wrap(EMPTY)
            hs = engine.handshakeStatus
        }
        return true
    }

    private fun wrap(src: ByteBuffer) = synchronized(wrapLock) {
        do {
            netOut.clear()
            val res = engine.wrap(src, netOut)
            when (res.status) {
                SSLEngineResult.Status.OK -> {}
                SSLEngineResult.Status.BUFFER_OVERFLOW -> { netOut = ByteBuffer.allocate(netOut.capacity() * 2); continue }
                SSLEngineResult.Status.CLOSED -> if (netOut.position() == 0) throw RfbException("the TLS connection is closed")
                else -> throw RfbException("TLS wrap: ${res.status}")
            }
            netOut.flip()
            if (netOut.hasRemaining()) inner.write(ByteArray(netOut.remaining()).also { netOut.get(it) })
            if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.NEED_TASK) runTasks()
        } while (src.hasRemaining())
    }

    private fun runTasks() { while (true) (engine.delegatedTask ?: return).run() }

    override fun write(data: ByteArray) {
        try { wrap(ByteBuffer.wrap(data)) } catch (e: SSLException) { throw RfbException("TLS error: ${e.message}", e) }
    }

    override fun close() {
        try { engine.closeOutbound(); if (!closed) wrap(EMPTY) } catch (_: Exception) {}
        inner.close()
    }

    private companion object { val EMPTY: ByteBuffer = ByteBuffer.allocate(0) }
}
