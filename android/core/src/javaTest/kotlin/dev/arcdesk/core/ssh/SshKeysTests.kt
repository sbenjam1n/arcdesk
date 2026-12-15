package dev.arcdesk.core.ssh

import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Key management (execution plan 4.5) against the in-process server; SshServerIntegrationTest checks the format with OpenSSH. */
abstract class SshKeysTests {
    private val server = TestSshServer()
    private val storage = InMemorySshKeyStorage()
    private val keys = SshKeys(storage)
    @AfterTest fun cleanup() = server.close()

    private fun login(auth: SshAuth): String =
        SshConnection("127.0.0.1", server.port, auth, InMemoryKnownHosts(), { _, _, _, _ -> true }, keepAliveSeconds = 0).use { c ->
            c.connect(); c.exec("echo in").stdout
        }

    @Test fun generatedKeysLogIn() {
        for (type in SshKeyType.entries) {
            val info = keys.generate(type, "phone ${type.name.lowercase()}")
            assertEquals(type.sshName, info.type)
            assertEquals(info.fingerprint, info.id)
            assertTrue(!info.encrypted)
            val (t, b64, comment) = info.publicKey.split(" ", limit = 3)
            assertEquals(type.sshName, t)
            assertEquals("phone ${type.name.lowercase()}", comment)
            Base64.getDecoder().decode(b64)
            val text = storage.privateKey(info.id)!!.decodeToString()
            assertTrue(text.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----\n") && text.endsWith("-----END OPENSSH PRIVATE KEY-----\n"), text)
            // the server computes the fingerprint its own way: they must agree
            server.authorizedFingerprints.clear(); server.authorizedFingerprints += info.fingerprint
            assertEquals("in\n", login(keys.auth("arcdesk", info.id)), "$type")
        }
        assertEquals(2, keys.list().size)
    }

    @Test fun aGeneratedKeyReimportsToTheSameKey() {
        val info = keys.generate(SshKeyType.ED25519, "x")
        val other = SshKeys(InMemorySshKeyStorage())
        assertEquals(info.copy(comment = "", publicKey = info.publicKey.removeSuffix(" x")), other.import(storage.privateKey(info.id)!!.decodeToString()))
    }

    @Test fun importsAnEncryptedKeyAndAsksForThePassphraseWhenUsed() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        server.authorize(kp.public)
        val text = TestSshServer.openSshPrivateKey(kp, "correct horse")
        var asked = 0
        val info = keys.import(text, "laptop") { asked++; "correct horse".toCharArray() }
        assertEquals(1, asked)
        assertTrue(info.encrypted)
        assertEquals("laptop", info.comment)
        assertTrue(storage.privateKey(info.id)!!.decodeToString().contains("OPENSSH PRIVATE KEY"), "stored as given, still encrypted")
        assertEquals("in\n", login(keys.auth("arcdesk", info.id) { asked++; "correct horse".toCharArray() }))
        assertEquals(2, asked)
    }

    @Test fun refusesAWrongPassphraseAndNonKeys() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val text = TestSshServer.openSshPrivateKey(kp, "correct horse")
        assertFailsWith<IllegalArgumentException> { keys.import(text) { "wrong".toCharArray() } }
        assertFailsWith<IllegalArgumentException> { keys.import(text) }                 // no passphrase given
        assertFailsWith<IllegalArgumentException> { keys.import("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI not a private key") }
        assertEquals(emptyList(), keys.list(), "nothing stored")
    }

    @Test fun deleteRemovesTheKey() {
        val info = keys.generate(SshKeyType.ED25519, "gone")
        val auth = keys.auth("arcdesk", info.id)
        keys.delete(info.id)
        assertEquals(emptyList(), keys.list())
        assertFailsWith<IllegalArgumentException> { keys.auth("arcdesk", info.id) }
        assertFailsWith<SshAuthException> { auth.privateKey() }
    }
}
