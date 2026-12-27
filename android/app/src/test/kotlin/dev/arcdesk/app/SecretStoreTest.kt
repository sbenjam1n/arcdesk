package dev.arcdesk.app

import dev.arcdesk.app.secrets.BlobCipher
import dev.arcdesk.app.secrets.SecretStore
import dev.arcdesk.app.secrets.SecureSshKeyStorage
import dev.arcdesk.core.ssh.SshKeyType
import dev.arcdesk.core.ssh.SshKeys
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** Execution plan 5.10: secrets are kept encrypted, and only ciphertext reaches the app's files. */
class SecretStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    /** AES-GCM with a key in memory, standing in for the Keystore's (not in Robolectric). */
    private class MemoryCipher : BlobCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun encrypt(plain: ByteArray): ByteArray =
            Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key); iv + doFinal(plain) }
        override fun decrypt(blob: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding")
            .run { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12)); doFinal(blob, 12, blob.size - 12) }
    }

    private val cipher = MemoryCipher()

    /** Every byte the store left on disk, for looking for plaintext in. */
    private fun allBytes(dir: File): String = dir.walk().filter { it.isFile }.joinToString("\n") { it.readBytes().decodeToString() }

    @Test fun secretsSurviveARestartAndOnlyCiphertextIsWritten() {
        val dir = tmp.newFolder("secrets")
        SecretStore(dir, cipher).apply {
            put(SecretStore.password("vnc", "desk"), "hunter22".toByteArray())
            put(SecretStore.password("ssh", "box"), "pässwörd".toByteArray())
        }
        val again = SecretStore(dir, cipher)
        assertEquals(listOf("ssh-password:box", "vnc-password:desk"), again.names())
        assertEquals("hunter22", again.get("vnc-password:desk")!!.decodeToString())
        assertArrayEquals("pässwörd".toCharArray(), again.chars("ssh-password:box"))
        assertNull(again.get("vnc-password:other"))
        val disk = allBytes(dir)
        assertFalse(disk.contains("hunter22") || disk.contains("pässwörd") || disk.contains("desk"))
        again.delete("vnc-password:desk")
        assertEquals(listOf("ssh-password:box"), SecretStore(dir, cipher).names())
    }

    @Test fun anotherKeyCannotReadTheFiles() {
        val dir = tmp.newFolder("secrets")
        SecretStore(dir, cipher).put("vnc-password:desk", "hunter22".toByteArray())
        val other = SecretStore(dir, MemoryCipher())
        assertTrue(runCatching { other.get("vnc-password:desk") }.exceptionOrNull() is javax.crypto.AEADBadTagException)
    }

    @Test fun anImportFileIsTakenInAndWiped() {
        val dir = tmp.newFolder("secrets")
        val file = tmp.root.resolve("secrets-import")
        file.writeText("vnc-password:desk=a=b c\n\nnot a secret\r\nssh-password:box=s3cret\n")
        val store = SecretStore(dir, cipher)
        assertEquals(2, store.import(file))
        assertFalse(file.exists())
        assertEquals("a=b c", store.get("vnc-password:desk")!!.decodeToString())
        assertEquals("s3cret", store.get("ssh-password:box")!!.decodeToString())
        assertEquals(0, store.import(file))
    }

    @Test fun sshKeysAreEncryptedAndSurviveARestart() {
        val secrets = SecretStore(tmp.newFolder("secrets"), cipher)
        val dir = tmp.newFolder("keys")
        val info = SshKeys(SecureSshKeyStorage(dir, secrets)).generate(SshKeyType.ED25519, "arcdesk")
        val again = SecureSshKeyStorage(dir, SecretStore(tmp.root.resolve("secrets"), cipher))
        assertEquals(listOf(info), again.list())
        val pem = again.privateKey(info.id)!!.decodeToString()
        assertTrue(pem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        SshKeys(again).auth("me", info.id)
        val disk = allBytes(tmp.root)
        assertFalse(disk.contains("PRIVATE KEY"))
        assertFalse(pem.lines().drop(1).filter { it.length > 20 }.any { disk.contains(it) })
        assertTrue(disk.contains(info.publicKey.split(' ')[1]))       // the public side isn't secret
        again.delete(info.id)
        assertTrue(SecureSshKeyStorage(dir, secrets).list().isEmpty())
        assertTrue(secrets.names().isEmpty())
    }

    @Test fun keysLeftUnencryptedBy57AreMovedIn() {
        // 5.7's FileSshKeyStorage: <hex id>.key as written, and <hex id>.properties
        val memory = dev.arcdesk.core.ssh.InMemorySshKeyStorage()
        val info = SshKeys(memory).generate(SshKeyType.ED25519, "old")
        val pem = memory.privateKey(info.id)!!
        val dir = tmp.newFolder("keys")
        val n = info.id.toByteArray().joinToString("") { "%02x".format(it) }.take(64)
        File(dir, "$n.key").writeBytes(pem)
        Properties().apply {
            this["id"] = info.id; this["type"] = info.type; this["fingerprint"] = info.fingerprint
            this["publicKey"] = info.publicKey; this["comment"] = info.comment; this["encrypted"] = "false"
            File(dir, "$n.properties").outputStream().use { store(it, null) }
        }
        val secrets = SecretStore(tmp.newFolder("secrets"), cipher)
        val storage = SecureSshKeyStorage(dir, secrets)
        assertEquals(1, storage.migrated)
        assertFalse(File(dir, "$n.key").exists())
        assertEquals(listOf(info), storage.list())
        assertArrayEquals(pem, storage.privateKey(info.id))
        assertFalse(allBytes(tmp.root).contains("PRIVATE KEY"))
        assertEquals(0, SecureSshKeyStorage(dir, secrets).migrated)
    }
}
