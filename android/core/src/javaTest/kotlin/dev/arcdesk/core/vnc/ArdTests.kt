package dev.arcdesk.core.vnc

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Apple Remote Desktop login (security type 30, execution plan 3.9, index VNC-03) against a scripted
 * server that plays macOS's side: its greeting and security types as this Mac's Screen Sharing sent
 * them (plan 2.4), a 1024-bit group, then the result. The test decrypts what the client sent with the
 * server's half of the exchange. Runs on the JVM (ArdTest) and under Robolectric (AndroidArdTest:
 * Android's MD5 and AES).
 */
abstract class ArdTests {
    companion object {
        /** RFC 2409's 1024-bit MODP group (Oakley group 2), generator 2: the size macOS uses. */
        val PRIME: BigInteger = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE65381FFFFFFFFFFFFFFFF", 16)
        const val KEY = 128
        val MAC_TYPES = listOf(30, 33, 36, 2, 35)
    }

    private val rnd = SecureRandom()
    private val serverSecret = BigInteger(1023, rnd).add(BigInteger.TWO)
    private val serverPublic = BigInteger.TWO.modPow(serverSecret, PRIME)

    private fun fixed(v: BigInteger) = JvmArd.fixed(v, KEY)

    /** macOS's side up to the security result; [group] writes the generator, key length, prime and public key. */
    private fun mac(types: List<Int> = MAC_TYPES, result: Int = 0, reason: String = "",
                    group: Srv.() -> Unit = { u16(2); u16(KEY); bytes(fixed(PRIME)); bytes(fixed(serverPublic)) }): Srv {
        val s = Srv().bytes("RFB 003.889\n".toByteArray()).u8(types.size).apply { types.forEach { u8(it) } }
        if (30 in types) s.group()
        s.s32(result)
        if (result != 0) s.str(reason) else s.serverInit(64, 48, "Mac")
        return s
    }

    /** What the server learns from the client's answer: the decrypted user name and password fields. */
    private fun decrypt(sent: ByteArray): Pair<ByteArray, ByteArray> {
        val at = 12 + 1                                   // our version, then the chosen type
        val cipher = sent.copyOfRange(at, at + 128)
        val clientPublic = BigInteger(1, sent.copyOfRange(at + 128, at + 128 + KEY))
        val key = MessageDigest.getInstance("MD5").digest(fixed(clientPublic.modPow(serverSecret, PRIME)))
        val plain = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(cipher)
        return plain.copyOfRange(0, 64) to plain.copyOfRange(64, 128)
    }

    private fun field(s: String): ByteArray = s.encodeToByteArray() + byteArrayOf(0)

    @Test
    fun aMacLogsInWithTheUserNameAndPassword() {
        val t = ScriptedTransport(mac().toByteArray())
        val c = RfbClient(t, password = { "pässwörd" }, username = { "alice" }, ard = JvmArd)
        c.handshake()
        assertEquals(SecurityType.ARD, c.securityType)
        assertEquals("Mac", c.desktopName)
        val sent = t.sent.toByteArray()
        assertEquals(30, sent[12].toInt())
        val (user, pw) = decrypt(sent)
        assertContentEquals(field("alice"), user.copyOf(6))
        assertContentEquals(field("pässwörd"), pw.copyOf(field("pässwörd").size))
        assertTrue(t.consumedAll)
    }

    @Test
    fun theRestOfEachFieldIsRandom() {
        val a = Ard.credentials("bob", "pw", ByteArray(128) { 7 })
        assertContentEquals(field("bob") + ByteArray(60) { 7 }, a.copyOfRange(0, 64))
        assertContentEquals(field("pw") + ByteArray(61) { 7 }, a.copyOfRange(64, 128))
        // two answers to the same server differ: fresh padding and a fresh key each time
        val one = Ard.response(JvmArd, 2, fixed(PRIME), fixed(serverPublic), "bob", "pw")
        val two = Ard.response(JvmArd, 2, fixed(PRIME), fixed(serverPublic), "bob", "pw")
        assertEquals(128 + KEY, one.size)
        assertTrue(!one.contentEquals(two))
    }

    @Test
    fun withoutAUserNameTheVncPasswordIsUsed() {
        val t = ScriptedTransport(Srv().bytes("RFB 003.889\n".toByteArray()).u8(5).apply { MAC_TYPES.forEach { u8(it) } }
            .bytes(ByteArray(16)).s32(0).serverInit(64, 48).toByteArray())
        val c = RfbClient(t, password = { "vncpw" }, ard = JvmArd)
        c.handshake()
        assertEquals(SecurityType.VNC_AUTH, c.securityType)
    }

    @Test
    fun aHostsSecuritySettingIsRequired() {
        // "vnc" on a Mac whose user name is set: the VNC password, not the account
        val t = ScriptedTransport(Srv().bytes("RFB 003.889\n".toByteArray()).u8(5).apply { MAC_TYPES.forEach { u8(it) } }
            .bytes(ByteArray(16)).s32(0).serverInit(64, 48).toByteArray())
        RfbClient(t, password = { "vncpw" }, username = { "alice" }, ard = JvmArd, requiredSecurity = SecurityType.VNC_AUTH).handshake()
        assertEquals(2, t.sent.toByteArray()[12].toInt())
        // "ard" against a server without it
        val e = assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(2).toByteArray()),
                username = { "alice" }, password = { "pw" }, ard = JvmArd, requiredSecurity = SecurityType.ARD).handshake()
        }
        assertEquals("the server doesn't offer macOS login (ARD) (it offers VNC password)", e.message)
        // "none" against RFB 3.3, where the server picks
        assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(Srv().bytes("RFB 003.003\n".toByteArray()).s32(2).bytes(ByteArray(16)).toByteArray()),
                password = { "pw" }, requiredSecurity = SecurityType.NONE).handshake()
        }
        // encryption required: ARD only encrypts the password
        assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac().toByteArray()), password = { "pw" }, username = { "alice" }, ard = JvmArd,
                requiredSecurity = SecurityType.ARD, requireEncryption = true).handshake()
        }
    }

    @Test
    fun theSettingNamesMapToTypes() {
        assertNull(SecurityType.forHost("auto"))
        assertNull(SecurityType.forHost(""))
        assertEquals(SecurityType.NONE, SecurityType.forHost("none"))
        assertEquals(SecurityType.VNC_AUTH, SecurityType.forHost("vnc"))
        assertEquals(SecurityType.ARD, SecurityType.forHost(" ARD "))
        assertEquals(SecurityType.VENCRYPT, SecurityType.forHost("vencrypt"))
        assertFailsWith<RfbException> { SecurityType.forHost("kerberos") }
    }

    @Test
    fun aRefusedLoginSaysWhy() {
        val e = assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac(result = 1, reason = "Authentication failure").toByteArray()),
                password = { "wrong" }, username = { "alice" }, ard = JvmArd).handshake()
        }
        assertEquals("authentication failed: Authentication failure", e.message)
    }

    @Test
    fun missingCredentialsAndOverlongOnesAreClearErrors() {
        // ARD is the only type offered: without a user name it says so
        val noUser = assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac(types = listOf(30)).toByteArray()), password = { "pw" }, ard = JvmArd).handshake()
        }
        assertEquals("the server needs a user name (macOS login)", noUser.message)
        val long = assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac().toByteArray()), password = { "pw" }, username = { "a".repeat(64) }, ard = JvmArd).handshake()
        }
        assertEquals("the user name is too long for a macOS login (at most 63 bytes)", long.message)
        // without ArdCrypto, a server offering only ARD is unsupported
        assertTrue("no supported security type" in assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac(types = listOf(30)).toByteArray()), password = { "pw" }, username = { "alice" }).handshake()
        }.message!!)
    }

    @Test
    fun unusableGroupsAndKeysAreRefused() {
        fun attempt(group: Srv.() -> Unit) = assertFailsWith<RfbException> {
            RfbClient(ScriptedTransport(mac(group = group).toByteArray()), password = { "pw" }, username = { "alice" }, ard = JvmArd).handshake()
        }.message!!
        assertEquals("the server's login key length (16 bytes) is unusable", attempt { u16(2); u16(16); bytes(ByteArray(32)) })
        assertEquals("the server's login key length (2048 bytes) is unusable", attempt { u16(2); u16(2048) })
        assertEquals("the server's login key is out of range", attempt { u16(2); u16(KEY); bytes(fixed(PRIME)); bytes(fixed(BigInteger.ONE)) })
        assertEquals("the server's login key is out of range",
            attempt { u16(2); u16(KEY); bytes(fixed(PRIME)); bytes(fixed(PRIME - BigInteger.ONE)) })
        assertEquals("the server's login group is unusable", attempt { u16(2); u16(KEY); bytes(fixed(PRIME - BigInteger.ONE)); bytes(fixed(serverPublic)) })
        assertEquals("the server's login generator 1 is unusable", attempt { u16(1); u16(KEY); bytes(fixed(PRIME)); bytes(fixed(serverPublic)) })
    }

    @Test
    fun numbersAreSentAtTheKeysFullLength() {
        assertContentEquals(ByteArray(127) + byteArrayOf(5), JvmArd.fixed(BigInteger.valueOf(5), 128))
        val top = BigInteger.ONE.shiftLeft(1023)              // toByteArray() adds a sign byte here
        assertEquals(129, top.toByteArray().size)
        assertContentEquals(byteArrayOf(0x80.toByte()) + ByteArray(127), JvmArd.fixed(top, 128))
    }
}
