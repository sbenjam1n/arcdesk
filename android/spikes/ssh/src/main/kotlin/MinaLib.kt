package dev.arcdesk.spike.ssh

import org.apache.sshd.client.SshClient
import org.apache.sshd.client.channel.ClientChannelEvent
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.common.NamedResource
import org.apache.sshd.common.config.keys.FilePasswordProvider
import org.apache.sshd.common.kex.KexProposalOption
import org.apache.sshd.common.util.buffer.ByteArrayBuffer
import org.apache.sshd.common.util.net.SshdSocketAddress
import org.apache.sshd.common.util.security.SecurityUtils
import org.apache.sshd.core.CoreModuleProperties
import java.io.InputStream
import java.io.OutputStream
import java.security.PublicKey
import java.time.Duration

class MinaLib : SshLib {
    override val name = "mina"
    private val client = SshClient.setUpDefaultClient()
    private lateinit var session: ClientSession

    override fun connect(host: String, port: Int, hostKey: (PublicKey, ByteArray) -> Boolean) {
        client.setServerKeyVerifier { _, _, key -> hostKey(key, ByteArrayBuffer().apply { putRawPublicKey(key) }.compactData) }
        if (keepAliveSeconds > 0) {
            // keepalive@openssh.com with a reply; the session closes after 5 unanswered
            CoreModuleProperties.HEARTBEAT_INTERVAL.set(client, Duration.ofSeconds(keepAliveSeconds.toLong()))
            CoreModuleProperties.HEARTBEAT_REQUEST.set(client, "keepalive@openssh.com")
            CoreModuleProperties.HEARTBEAT_REPLY_WAIT.set(client, Duration.ofSeconds(keepAliveSeconds.toLong()))
            CoreModuleProperties.HEARTBEAT_NO_REPLY_MAX.set(client, 5)
        }
        client.start()
        session = client.connect("arcdesk", host, port).verify(5_000).session
        // MINA checks the host key during key exchange, which runs in the background: wait for it
        session.waitFor(listOf(ClientSession.ClientSessionEvent.WAIT_AUTH, ClientSession.ClientSessionEvent.CLOSED), Duration.ofSeconds(10))
        if (session.isClosed || session.isClosing) throw java.io.IOException("session closed during key exchange")
    }
    override fun authPassword(user: String, password: String) {
        session.addPasswordIdentity(password)
        session.auth().verify(10_000)
    }
    override fun authKey(user: String, privateKeyPem: String, passphrase: String?) {
        val kps = SecurityUtils.loadKeyPairIdentities(session, NamedResource.ofName("key"), privateKeyPem.byteInputStream(),
                                                      passphrase?.let { FilePasswordProvider.of(it) } ?: FilePasswordProvider.EMPTY)
        kps.forEach { session.addPublicKeyIdentity(it) }
        session.auth().verify(10_000)
    }
    override fun exec(command: String): String = session.executeRemoteCommand(command)
    override fun shell(cols: Int, rows: Int): Shell {
        val ch = session.createShellChannel()
        ch.ptyType = "xterm-256color"; ch.ptyColumns = cols; ch.ptyLines = rows
        ch.open().verify(5_000)
        return object : Shell {
            override val input: InputStream = ch.invertedOut
            override val output: OutputStream = ch.invertedIn
            override fun resize(cols: Int, rows: Int) { ch.sendWindowChange(cols, rows) }
            override fun close() { ch.close(false); ch.waitFor(listOf(ClientChannelEvent.CLOSED), 2_000) }
        }
    }
    override fun direct(host: String, port: Int): Pair<InputStream, OutputStream> {
        val ch = session.createDirectTcpipChannel(SshdSocketAddress("127.0.0.1", 0), SshdSocketAddress(host, port))
        ch.open().verify(5_000)
        return ch.invertedOut to ch.invertedIn
    }
    override var keepAliveSeconds = 0
    override val negotiated: String get() = listOf(KexProposalOption.ALGORITHMS, KexProposalOption.SERVERKEYS, KexProposalOption.C2SENC, KexProposalOption.C2SMAC)
        .joinToString(", ") { session.getNegotiatedKexParameter(it) ?: "-" }
    override val connected: Boolean get() = session.isOpen
    override fun close() { if (::session.isInitialized) session.close(false); client.stop() }
}
