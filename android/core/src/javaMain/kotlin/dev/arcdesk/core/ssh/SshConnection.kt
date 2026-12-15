package dev.arcdesk.core.ssh

import dev.arcdesk.core.vnc.RfbTransport
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.keepalive.KeepAliveRunner
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.transport.DisconnectListener
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** How to log in. Secrets are asked for when needed and wiped after use (index R§12). */
sealed class SshAuth(val user: String) {
    class Password(user: String, val password: () -> CharArray) : SshAuth(user)
    /** A private key in OpenSSH or PEM format; [passphrase] is asked for only if the key is encrypted. */
    class Key(user: String, val privateKey: () -> String, val passphrase: () -> CharArray? = { null }) : SshAuth(user)
}

/** [permanent]: retrying cannot help (a host key problem, a refused login), so reconnecting stops. */
open class SshException(message: String, cause: Throwable? = null, val permanent: Boolean = false) : IOException(message, cause)

class HostKeyChangedException(val host: String, val port: Int, val known: HostKey, val presented: HostKey) : SshException(
    "the host key of $host:$port has changed: ${presented.type} ${presented.fingerprint}, but ${known.fingerprint} was accepted before. " +
        "This can mean someone is intercepting the connection; it stays blocked until the old key is removed.", permanent = true)

class HostKeyDeclinedException(val host: String, val port: Int, val key: HostKey) :
    SshException("the host key of $host:$port (${key.type} ${key.fingerprint}) was not accepted", permanent = true)

class SshAuthException(message: String, cause: Throwable? = null) : SshException(message, cause, permanent = true)

data class ExecResult(val stdout: String, val stderr: String, val exitStatus: Int?)

/**
 * One SSH connection to one host, with sshj (execution plan 4.3, decision D4). Shells, commands and
 * tunnels share it as channels. Host keys are checked against [knownHosts] with trust on first use
 * (4.4). Keepalives (`keepalive@openssh.com` with replies, every [keepAliveSeconds]) close the
 * connection after [keepAliveMaxMissed] go unanswered, so a server that vanished behind a NAT is
 * noticed. They are set before connecting, because sshj starts them there.
 *
 * Single use: after it closes, [SshHost] makes a new one.
 */
class SshConnection(
    val host: String,
    val port: Int = 22,
    private val auth: SshAuth,
    private val knownHosts: KnownHosts,
    private val prompt: HostKeyPrompt,
    val keepAliveSeconds: Int = 15,
    val keepAliveMaxMissed: Int = 3,
    val connectTimeoutMs: Int = 10_000,
) : AutoCloseable {
    private val ssh: SSHClient
    private var rejection: SshException? = null
    private val disconnectListeners = CopyOnWriteArrayList<(String) -> Unit>()

    /** The server's host key, once it has been presented. */
    @Volatile var hostKey: HostKey? = null
        private set
    /** Key exchange, host key, ciphers and MACs agreed with the server. */
    @Volatile var algorithms: String = ""
        private set

    init {
        SshCrypto.install()
        ssh = SSHClient(DefaultConfig().apply { keepAliveProvider = KeepAliveProvider.KEEP_ALIVE })
    }

    val isConnected: Boolean get() = ssh.isConnected && ssh.isAuthenticated

    /** Called once, on sshj's thread, when the connection ends for any reason after [connect]. */
    fun onDisconnect(listener: (String) -> Unit) { disconnectListeners += listener }

    fun connect() {
        ssh.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey) = checkHostKey(key)
            // so that sshj asks for a key type the user already accepted, as OpenSSH does
            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = knownHosts.keys(host, this@SshConnection.port).map { it.type }
        })
        ssh.transport.addAlgorithmsVerifier { a ->
            algorithms = "${a.keyExchangeAlgorithm}, ${a.signatureAlgorithm}, ${a.client2ServerCipherAlgorithm}, ${a.client2ServerMACAlgorithm}"
            true
        }
        if (keepAliveSeconds > 0) {
            val ka = ssh.connection.keepAlive
            ka.keepAliveInterval = keepAliveSeconds
            (ka as? KeepAliveRunner)?.maxAliveCount = keepAliveMaxMissed
        }
        ssh.connectTimeout = connectTimeoutMs
        ssh.transport.disconnectListener = DisconnectListener { reason, message ->
            disconnectListeners.forEach { runCatching { it("$reason${if (message.isNullOrBlank()) "" else ": $message"}") } }
        }
        try {
            ssh.connect(host, port)
        } catch (e: IOException) {
            close()
            throw rejection ?: SshException("could not connect to $host:$port: ${e.message}", e)
        }
        try {
            when (auth) {
                is SshAuth.Password -> {
                    val pw = auth.password()
                    try { ssh.authPassword(auth.user, pw) } finally { pw.fill('\u0000') }
                }
                is SshAuth.Key -> {
                    var asked: CharArray? = null
                    // the passphrase is asked for only if the key is encrypted; sshj wipes the copy it gets
                    val finder = object : PasswordFinder {
                        override fun reqPassword(resource: Resource<*>?): CharArray? = auth.passphrase()?.also { asked = it }?.copyOf()
                        override fun shouldRetry(resource: Resource<*>?) = false
                    }
                    try { ssh.authPublickey(auth.user, ssh.loadKeys(auth.privateKey(), null, finder)) } finally { asked?.fill('\u0000') }
                }
            }
        } catch (e: UserAuthException) {
            close()
            throw SshAuthException("$host:$port refused the login for ${auth.user}", e)
        } catch (e: IOException) {
            close()
            throw if (e is TransportException) SshException("connection to $host:$port lost while logging in: ${e.message}", e)
                  else SshAuthException("could not use the key for ${auth.user}: ${e.message}", e)
        }
    }

    private fun checkHostKey(key: PublicKey): Boolean {
        val presented = HostKey(KeyType.fromKey(key).toString(), fingerprint(key))
        hostKey = presented
        return when (val d = HostKeyCheck.decide(knownHosts.keys(host, port), presented)) {
            HostKeyDecision.Trusted -> true
            is HostKeyDecision.FirstUse ->
                if (prompt.trustFirstUse(host, port, presented, d.alsoKnown)) { knownHosts.add(host, port, presented); true }
                else { rejection = HostKeyDeclinedException(host, port, presented); false }
            is HostKeyDecision.Changed -> { rejection = HostKeyChangedException(host, port, d.known, presented); false }
        }
    }

    /** An interactive shell with a terminal of [cols]×[rows] (index SSH-02, 4.6). */
    fun shell(term: String = "xterm-256color", cols: Int = 80, rows: Int = 24): SshShell {
        val s = ssh.startSession()
        try {
            s.allocatePTY(term, cols, rows, 0, 0, emptyMap())
            return SshShell(s, s.startShell())
        } catch (e: Exception) {
            s.close(); throw e
        }
    }

    /** Runs [command] without a terminal and collects its output. */
    fun exec(command: String, timeoutMs: Long = 30_000): ExecResult = ssh.startSession().use { s ->
        val c = s.exec(command)
        var err = ""
        val errReader = thread(isDaemon = true, name = "ssh-exec-stderr") { err = c.errorStream.readBytes().decodeToString() }
        val out = c.inputStream.readBytes().decodeToString()
        errReader.join(timeoutMs)
        c.join(timeoutMs, TimeUnit.MILLISECONDS)
        ExecResult(out, err, c.exitStatus)
    }

    /**
     * A direct-tcpip channel to [remoteHost]:[remotePort] as the server sees it, for VNC over SSH (4.8,
     * index R§12). There is no local listening socket, so no other app on the phone can use the tunnel.
     */
    fun tunnel(remotePort: Int, remoteHost: String = "127.0.0.1"): SshTunnel = SshTunnel(ssh.newDirectConnection(remoteHost, remotePort))

    override fun close() {
        runCatching { ssh.disconnect() }
        runCatching { ssh.close() }
    }

    companion object {
        /** OpenSSH's fingerprint: SHA256 of the key blob, base64 without padding. */
        fun fingerprint(key: PublicKey): String =
            "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Buffer.PlainBuffer().putPublicKey(key).compactData))
    }
}

class SshShell internal constructor(private val session: Session, private val shell: Session.Shell) : AutoCloseable {
    val input: InputStream get() = shell.inputStream
    val output: OutputStream get() = shell.outputStream
    val isOpen: Boolean get() = shell.isOpen
    /** The shell's exit status once it has ended (sshj's session channel carries it for shells too). */
    val exitStatus: Int? get() = (shell as? Session.Command)?.exitStatus
    fun resize(cols: Int, rows: Int) = shell.changeWindowDimensions(cols, rows, 0, 0)
    override fun close() = session.close()
}

/** An SSH channel as the VNC client's transport. */
class SshTunnel internal constructor(private val channel: DirectConnection) : RfbTransport {
    private val input = channel.inputStream
    private val output = channel.outputStream
    override fun read(buf: ByteArray, off: Int, len: Int): Int = input.read(buf, off, len)
    override fun write(data: ByteArray) { output.write(data); output.flush() }
    override fun close() { runCatching { channel.close() } }
}
