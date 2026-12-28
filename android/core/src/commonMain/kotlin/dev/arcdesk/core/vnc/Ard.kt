// Apple Remote Desktop authentication (RFB security type 30, index VNC-03): how macOS Screen Sharing
// logs in with a user account. The server sends a Diffie-Hellman group and its public key; the MD5
// of the shared secret is an AES-128 key; the client answers with its user name and password, each
// ending in a zero byte in a 64-byte field over random bytes, encrypted with AES-128 in ECB mode,
// followed by its own public key.
//
// Only the credentials are encrypted, with old crypto (a 1024-bit group on macOS, MD5, ECB), and
// nothing proves the server's identity. The session after it is not encrypted at all. ArcDesk uses it
// inside an SSH tunnel by default (index R§8.10, R§12).
package dev.arcdesk.core.vnc

/** The arithmetic ARD needs and common Kotlin lacks; [JvmArd] implements it for the JVM and Android. */
interface ArdCrypto {
    /**
     * One Diffie-Hellman exchange in the group ([generator], [prime]) with the server's [peerPublic].
     * Returns our public key and the shared secret, each an unsigned big-endian number [prime].size
     * bytes long. Throws [RfbException] if the group or the server's key is unusable.
     */
    fun agree(generator: Int, prime: ByteArray, peerPublic: ByteArray): Pair<ByteArray, ByteArray>

    fun md5(data: ByteArray): ByteArray

    /** AES-128 in ECB mode with no padding; [data] is a whole number of 16-byte blocks. */
    fun aesEcb(key: ByteArray, data: ByteArray): ByteArray

    fun randomBytes(n: Int): ByteArray
}

object Ard {
    /** Smallest key accepted: 512 bits. macOS uses 1024. */
    const val MIN_KEY_BYTES = 64
    /** Largest key accepted from the (untrusted) server: 4096 bits. Bounds the work a server can ask for. */
    const val MAX_KEY_BYTES = 512
    /** Each credential's field; it holds at most 63 bytes and a zero. */
    const val FIELD = 64

    /** The 128-byte block that gets encrypted: [user], then [password], each zero-terminated in its field over [random]. */
    fun credentials(user: String, password: String, random: ByteArray): ByteArray {
        require(random.size == 2 * FIELD)
        val out = random.copyOf()
        put(out, 0, user, "user name")
        put(out, FIELD, password, "password")
        return out
    }

    private fun put(out: ByteArray, at: Int, s: String, what: String) {
        val b = s.encodeToByteArray()
        if (b.size > FIELD - 1) throw RfbException("the $what is too long for a macOS login (at most ${FIELD - 1} bytes)")
        if (b.any { it == 0.toByte() }) throw RfbException("the $what contains a zero character")
        b.copyInto(out, at)
        out[at + b.size] = 0
    }

    /** The client's answer to the server's group and key: the encrypted credentials, then our public key. */
    fun response(crypto: ArdCrypto, generator: Int, prime: ByteArray, serverPublic: ByteArray, user: String, password: String): ByteArray {
        val (ours, shared) = crypto.agree(generator, prime, serverPublic)
        val key = crypto.md5(shared)
        return crypto.aesEcb(key, credentials(user, password, crypto.randomBytes(2 * FIELD))) + ours
    }
}
