package dev.arcdesk.core.ssh

import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.session.SessionListener
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.Signal
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.shell.ShellFactory
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * An in-process SSH server for the SSH tests (Apache MINA SSHD, test only), so they run without Docker
 * on the JVM and under Robolectric. Login: arcdesk / arcdesk1, or a key in [authorizedFingerprints]. The shell echoes
 * each line as "echo: <line>"; "size" answers the terminal size after any resize; "exit" ends it.
 * Commands: "echo <text>" prints the text; "fail" prints to stderr and exits with 3. Forwarding is
 * allowed anywhere, and [vncPort] is a local socket that greets like a VNC server.
 */
class TestSshServer(hostKey: KeyPair = newHostKey()) : AutoCloseable {
    /** SSH sessions (TCP connections) the server has accepted, across restarts. */
    val sessions = AtomicInteger()
    /** Fingerprints (SHA256:...) of the client keys allowed to log in. */
    val authorizedFingerprints: MutableSet<String> = CopyOnWriteArraySet()
    fun authorize(key: PublicKey) { authorizedFingerprints += KeyUtils.getFingerPrint(key) }
    private val vnc = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val vncPort: Int = vnc.localPort
    private var hostKey = hostKey
    // MINA's server cannot be started twice, so a restart makes a new one on the same port
    @Volatile private var server: SshServer = newServer(0).also { it.start() }
    val port: Int = server.port

    init {
        thread(isDaemon = true, name = "test-vnc") {
            while (!vnc.isClosed) {
                val s = try { vnc.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { s.use { it.getOutputStream().apply { write("RFB 003.008\n".toByteArray()); flush() }; it.getInputStream().copyTo(it.getOutputStream()) } }
            }
        }
    }

    private fun newServer(port: Int) = SshServer.setUpDefaultServer().apply {
        host = "127.0.0.1"
        this.port = port
        keyPairProvider = KeyPairProvider.wrap(hostKey)
        passwordAuthenticator = PasswordAuthenticator { user, password, _ -> user == "arcdesk" && password == "arcdesk1" }
        publickeyAuthenticator = PublickeyAuthenticator { user, key, _ -> user == "arcdesk" && KeyUtils.getFingerPrint(key) in authorizedFingerprints }
        shellFactory = ShellFactory { EchoShell() }
        setCommandFactory { _, command -> ExecCommand(command) }
        forwardingFilter = AcceptAllForwardingFilter.INSTANCE
        addSessionListener(object : SessionListener {
            override fun sessionCreated(session: Session) { sessions.incrementAndGet() }
        })
    }

    /** Stops listening and drops every connection, as a server reboot would. */
    fun stop() = server.stop(true)

    /** Listens again on the same port, optionally with a different host key. */
    fun start(hostKey: KeyPair? = null) {
        hostKey?.let { this.hostKey = it }
        server = newServer(port).also { it.start() }
    }

    override fun close() { runCatching { server.stop(true) }; runCatching { vnc.close() } }

    companion object {
        fun newHostKey(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

        /** [kp]'s private key in OpenSSH's own format, encrypted (bcrypt KDF, AES-256-CTR) when [passphrase] is given. */
        fun openSshPrivateKey(kp: KeyPair, passphrase: String? = null): String {
            val ctx = passphrase?.let { OpenSSHKeyEncryptionContext().apply { password = it; cipherName = "AES"; cipherType = "256"; cipherMode = "CTR" } }
            return ByteArrayOutputStream().also { OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(kp, "test", ctx, it) }.toString(Charsets.US_ASCII)
        }
    }
}

private abstract class TestCommand : Command {
    protected lateinit var input: InputStream
    protected lateinit var output: OutputStream
    protected lateinit var error: OutputStream
    protected lateinit var exit: ExitCallback
    override fun setInputStream(`in`: InputStream) { input = `in` }
    override fun setOutputStream(out: OutputStream) { output = out }
    override fun setErrorStream(err: OutputStream) { error = err }
    override fun setExitCallback(callback: ExitCallback) { exit = callback }
    override fun destroy(channel: ChannelSession) {}
    protected fun say(s: String, to: OutputStream = output) { to.write(s.toByteArray()); to.flush() }
}

private class EchoShell : TestCommand() {
    override fun start(channel: ChannelSession, env: Environment) {
        var size = "${env.env[Environment.ENV_COLUMNS]}x${env.env[Environment.ENV_LINES]}"
        env.addSignalListener({ _, _ -> size = "${env.env[Environment.ENV_COLUMNS]}x${env.env[Environment.ENV_LINES]}" }, Signal.WINCH)
        thread(isDaemon = true, name = "test-shell") {
            try {
                say("ready\n")
                val lines = input.bufferedReader()
                while (true) {
                    val line = lines.readLine() ?: break
                    when (line.trim()) {
                        "exit" -> break
                        "size" -> say("size: $size\n")
                        else -> say("echo: $line\n")
                    }
                }
                exit.onExit(0)
            } catch (_: Exception) {
                runCatching { exit.onExit(1) }
            }
        }
    }
}

private class ExecCommand(private val command: String) : TestCommand() {
    override fun start(channel: ChannelSession, env: Environment) {
        thread(isDaemon = true, name = "test-exec") {
            when {
                command.startsWith("echo ") -> { say(command.removePrefix("echo ") + "\n"); exit.onExit(0) }
                command == "fail" -> { say("boom\n", error); exit.onExit(3) }
                else -> { say("unknown command\n", error); exit.onExit(127) }
            }
        }
    }
}
