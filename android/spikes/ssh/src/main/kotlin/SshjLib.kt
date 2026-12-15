package dev.arcdesk.spike.ssh

import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.password.PasswordUtils
import java.io.InputStream
import java.io.OutputStream
import java.security.PublicKey
import java.util.concurrent.TimeUnit

class SshjLib : SshLib {
    override val name = "sshj"
    private val ssh = SSHClient(DefaultConfig().apply { keepAliveProvider = KeepAliveProvider.KEEP_ALIVE })

    override fun connect(host: String, port: Int, hostKey: (PublicKey, ByteArray) -> Boolean) {
        ssh.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey) = hostKey(key, Buffer.PlainBuffer().putPublicKey(key).compactData)
            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
        })
        ssh.transport.addAlgorithmsVerifier { a ->
            algorithms = listOf(a.keyExchangeAlgorithm, a.signatureAlgorithm, a.client2ServerCipherAlgorithm, a.client2ServerMACAlgorithm).joinToString(", ")
            true
        }
        if (keepAliveSeconds > 0) ssh.connection.keepAlive.keepAliveInterval = keepAliveSeconds   // the thread starts at connect
        ssh.connectTimeout = 5_000
        ssh.timeout = 15_000
        ssh.connect(host, port)
    }
    override fun authPassword(user: String, password: String) = ssh.authPassword(user, password)
    override fun authKey(user: String, privateKeyPem: String, passphrase: String?) {
        val kp = ssh.loadKeys(privateKeyPem, null, passphrase?.let { PasswordUtils.createOneOff(it.toCharArray()) })
        ssh.authPublickey(user, kp)
    }
    override fun exec(command: String): String = ssh.startSession().use { s ->
        val c = s.exec(command)
        val out = c.inputStream.readBytes().decodeToString()
        c.join(10, TimeUnit.SECONDS)
        out
    }
    override fun shell(cols: Int, rows: Int): Shell {
        val s = ssh.startSession()
        s.allocatePTY("xterm-256color", cols, rows, 0, 0, emptyMap())
        val sh = s.startShell()
        return object : Shell {
            override val input: InputStream = sh.inputStream
            override val output: OutputStream = sh.outputStream
            override fun resize(cols: Int, rows: Int) = sh.changeWindowDimensions(cols, rows, 0, 0)
            override fun close() = s.close()
        }
    }
    override fun direct(host: String, port: Int): Pair<InputStream, OutputStream> {
        val d = ssh.newDirectConnection(host, port)
        return d.inputStream to d.outputStream
    }
    override var keepAliveSeconds = 0
    private var algorithms = "-"
    override val negotiated: String get() = algorithms
    override val connected: Boolean get() = ssh.isConnected
    override fun close() = ssh.close()
}
