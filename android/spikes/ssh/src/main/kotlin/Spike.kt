package dev.arcdesk.spike.ssh

import dev.arcdesk.core.vnc.RfbClient
import dev.arcdesk.core.vnc.RfbTransport
import dev.arcdesk.core.vnc.ServerEvent
import dev.arcdesk.core.vnc.Encoding
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64

/** What ArcDesk needs from an SSH library (R§12), for one library. */
interface SshLib : AutoCloseable {
    val name: String
    /** Connects and verifies the host key: [hostKey] gets the server's key and returns whether to trust it. */
    fun connect(host: String, port: Int, hostKey: (PublicKey, ByteArray) -> Boolean)
    fun authPassword(user: String, password: String)
    fun authKey(user: String, privateKeyPem: String, passphrase: String?)
    fun exec(command: String): String
    fun shell(cols: Int, rows: Int): Shell
    /** A direct-tcpip channel to [host]:[port] as seen from the server: the VNC transport (4.8). */
    fun direct(host: String, port: Int): Pair<InputStream, OutputStream>
    /** Keepalive requests every this many seconds, with replies; set before [connect] (both libraries read it there). */
    var keepAliveSeconds: Int
    val negotiated: String
    val connected: Boolean
}

interface Shell : AutoCloseable {
    val input: InputStream
    val output: OutputStream
    fun resize(cols: Int, rows: Int)
}

/** OpenSSH's fingerprint: SHA256 of the key blob, base64 without padding. */
fun fingerprint(blob: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))

class StreamTransport(private val i: InputStream, private val o: OutputStream, private val onClose: () -> Unit) : RfbTransport {
    override fun read(buf: ByteArray, off: Int, len: Int) = i.read(buf, off, len)
    override fun write(data: ByteArray) { o.write(data); o.flush() }
    override fun close() = onClose()
}
