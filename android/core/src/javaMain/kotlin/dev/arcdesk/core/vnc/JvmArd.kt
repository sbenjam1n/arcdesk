package dev.arcdesk.core.vnc

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** [ArdCrypto] with java.math and javax.crypto, which the JVM and Android both have. */
object JvmArd : ArdCrypto {
    private val random = SecureRandom()

    override fun agree(generator: Int, prime: ByteArray, peerPublic: ByteArray): Pair<ByteArray, ByteArray> {
        val p = BigInteger(1, prime)
        val g = BigInteger.valueOf(generator.toLong())
        val y = BigInteger(1, peerPublic)
        val two = BigInteger.valueOf(2)
        if (!p.testBit(0) || p.bitLength() < 8 * Ard.MIN_KEY_BYTES - 7) throw RfbException("the server's login group is unusable")
        if (g < two || g >= p - BigInteger.ONE) throw RfbException("the server's login generator $generator is unusable")
        // 1 and p - 1 would make the shared secret predictable
        if (y < two || y > p - two) throw RfbException("the server's login key is out of range")
        var x: BigInteger
        do x = BigInteger(p.bitLength(), random) while (x < two || x >= p - BigInteger.ONE)
        return fixed(g.modPow(x, p), prime.size) to fixed(y.modPow(x, p), prime.size)
    }

    /** [v] as exactly [n] unsigned big-endian bytes. */
    internal fun fixed(v: BigInteger, n: Int): ByteArray {
        val b = v.toByteArray()                       // may start with a sign byte, or be shorter
        return when {
            b.size == n -> b
            b.size > n -> b.copyOfRange(b.size - n, b.size)
            else -> ByteArray(n - b.size) + b
        }
    }

    override fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    // ECB is what the protocol uses, for one 128-byte block of credentials (see [Ard]); nothing else uses this.
    @Suppress("GetInstance")
    override fun aesEcb(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(data)

    override fun randomBytes(n: Int): ByteArray = ByteArray(n).also(random::nextBytes)
}
