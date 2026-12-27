package dev.arcdesk.app.secrets

import dev.arcdesk.core.ssh.SshKeyInfo
import dev.arcdesk.core.ssh.SshKeyStorage
import java.io.File
import java.security.KeyStore
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts and decrypts small secrets; [KeystoreCipher] on the phone. */
interface BlobCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key made in, and never leaving, the Android Keystore (execution plan 5.10,
 * index R§12, SSH-06): the key can't be read out of the phone, by a backup or by anyone with the
 * app's files. A blob is the 12-byte IV the Keystore chose, then the ciphertext and its tag.
 */
class KeystoreCipher(private val alias: String = "arcdesk-secrets", private val newKey: (String) -> SecretKey = ::generate) : BlobCipher {
    private val key: SecretKey by lazy {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: newKey(alias)
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key)      // the Keystore picks the IV: callers may not
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, IV))
        return c.doFinal(blob, IV, blob.size - IV)
    }

    companion object {
        const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV = 12

        private fun generate(alias: String): SecretKey {
            val g = KeyGenerator.getInstance("AES", PROVIDER)
            g.init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    alias, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return g.generateKey()
        }
    }
}

/**
 * Named secrets, each encrypted in its own file under [dir] (execution plan 5.10): VNC and SSH
 * passwords by host, private SSH keys by id. Names are not secret; the files hold only ciphertext.
 */
class SecretStore(private val dir: File, private val cipher: BlobCipher) {
    init { dir.mkdirs() }

    private fun file(name: String) = File(dir, name.toByteArray().joinToString("") { "%02x".format(it) } + ".bin")

    @Synchronized fun put(name: String, value: ByteArray) {
        val tmp = File(dir, "${file(name).name}.tmp")
        tmp.writeBytes(cipher.encrypt(value))
        if (!tmp.renameTo(file(name))) { tmp.delete(); error("could not store $name") }
    }

    /** The secret's bytes, or null if there is none. The caller wipes them when done. */
    @Synchronized fun get(name: String): ByteArray? = file(name).takeIf { it.exists() }?.let { cipher.decrypt(it.readBytes()) }

    @Synchronized fun has(name: String): Boolean = file(name).exists()

    /** The secret as characters, for APIs that take a char array the caller can wipe. */
    fun chars(name: String): CharArray? = get(name)?.let { b ->
        val cb = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b))
        CharArray(cb.remaining()).also { cb.get(it); cb.array().fill('\u0000'); b.fill(0) }
    }

    @Synchronized fun delete(name: String) {
        val f = file(name)
        if (f.exists()) { f.writeBytes(ByteArray(f.length().toInt())); f.delete() }
    }

    @Synchronized fun names(): List<String> = dir.listFiles { f -> f.name.endsWith(".bin") }.orEmpty().map { f ->
        f.name.removeSuffix(".bin").chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()
    }.sorted()

    /**
     * Takes in the secrets of an import file, `name=value` a line, and wipes and deletes the file.
     * Until the phone UI (5.9) asks for passwords, this is how they get in: a debug build's files
     * can be written with `adb shell run-as`. Returns how many it took.
     */
    fun import(file: File): Int {
        if (!file.exists()) return 0
        val bytes = file.readBytes()
        var n = 0
        try {
            for (line in bytes.decodeToString().lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val value = line.substring(eq + 1).toByteArray()
                put(line.substring(0, eq).trim(), value)
                value.fill(0)
                n++
            }
        } finally {
            bytes.fill(0)
            file.writeBytes(ByteArray(file.length().toInt()))
            file.delete()
        }
        return n
    }

    companion object {
        /** A host's password: [kind] is "vnc" or "ssh". */
        fun password(kind: String, hostId: String) = "$kind-password:$hostId"
        /** The passphrase of an encrypted SSH key. */
        fun passphrase(keyId: String) = "ssh-passphrase:$keyId"
    }
}

/**
 * SSH keys with their private side in [secrets] (index SSH-06), and the public side, which is not
 * secret, as properties in [dir]. Private keys that 5.7's file storage left unencrypted in [dir]
 * are moved in on first use, and their files wiped and deleted.
 */
class SecureSshKeyStorage(private val dir: File, private val secrets: SecretStore) : SshKeyStorage {
    /** Keys moved in from unencrypted files. */
    var migrated = 0; private set

    init {
        dir.mkdirs()
        dir.listFiles { f -> f.name.endsWith(".key") }?.forEach { key ->
            val props = File(dir, key.name.removeSuffix(".key") + ".properties")
            if (props.exists()) {
                val bytes = key.readBytes()
                secrets.put("ssh-key:${info(props).id}", bytes)
                bytes.fill(0)
                migrated++
            }
            // overwrite before deleting, so the plaintext doesn't linger in the file's blocks
            key.writeBytes(ByteArray(key.length().toInt()))
            key.delete()
        }
    }

    private fun name(id: String) = id.toByteArray().joinToString("") { "%02x".format(it) }.take(64)

    private fun info(f: File): SshKeyInfo {
        val p = Properties().apply { f.inputStream().use { load(it) } }
        return SshKeyInfo(p.getProperty("id"), p.getProperty("type"), p.getProperty("fingerprint"), p.getProperty("publicKey"),
                          p.getProperty("comment"), p.getProperty("encrypted").toBoolean())
    }

    @Synchronized override fun put(info: SshKeyInfo, privateKey: ByteArray) {
        secrets.put("ssh-key:${info.id}", privateKey)
        val p = Properties()
        p["id"] = info.id; p["type"] = info.type; p["fingerprint"] = info.fingerprint
        p["publicKey"] = info.publicKey; p["comment"] = info.comment; p["encrypted"] = info.encrypted.toString()
        File(dir, "${name(info.id)}.properties").outputStream().use { p.store(it, null) }
    }

    @Synchronized override fun privateKey(id: String): ByteArray? = secrets.get("ssh-key:$id")

    @Synchronized override fun list(): List<SshKeyInfo> =
        dir.listFiles { f -> f.name.endsWith(".properties") }.orEmpty().sortedBy { it.name }.map(::info)
            .filter { secrets.has("ssh-key:${it.id}") }

    @Synchronized override fun delete(id: String) {
        secrets.delete("ssh-key:$id")
        File(dir, "${name(id)}.properties").delete()
    }
}
