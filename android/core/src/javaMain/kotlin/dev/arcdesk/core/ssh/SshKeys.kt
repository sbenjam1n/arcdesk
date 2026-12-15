package dev.arcdesk.core.ssh

import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** Key types ArcDesk generates (execution plan 4.5, index SSH-06). Imports accept whatever sshj reads. */
enum class SshKeyType(val sshName: String) { ED25519("ssh-ed25519"), ECDSA_P256("ecdsa-sha2-nistp256") }

/**
 * A key's public side and how it is kept. [publicKey] is the line for the server's `authorized_keys`.
 * [encrypted]: the stored private key needs a passphrase. Nothing here is secret.
 */
data class SshKeyInfo(val id: String, val type: String, val fingerprint: String, val publicKey: String, val comment: String, val encrypted: Boolean)

/**
 * Where private keys are kept. The Android implementation (5.10) encrypts them with an Android
 * Keystore key; the private key text passes through here and nowhere else.
 */
interface SshKeyStorage {
    fun put(info: SshKeyInfo, privateKey: ByteArray)
    fun privateKey(id: String): ByteArray?
    fun list(): List<SshKeyInfo>
    fun delete(id: String)
}

class InMemorySshKeyStorage : SshKeyStorage {
    private val keys = LinkedHashMap<String, Pair<SshKeyInfo, ByteArray>>()
    @Synchronized override fun put(info: SshKeyInfo, privateKey: ByteArray) { keys[info.id] = info to privateKey.copyOf() }
    @Synchronized override fun privateKey(id: String) = keys[id]?.second?.copyOf()
    @Synchronized override fun list() = keys.values.map { it.first }
    @Synchronized override fun delete(id: String) { keys.remove(id)?.second?.fill(0) }
}

/**
 * Generating, importing and using SSH keys (execution plan 4.5). Generated keys are written in
 * OpenSSH's own format, unencrypted: [SshKeyStorage] protects them at rest, and the format lets a
 * user export a key to `ssh` or `ssh-keygen` unchanged. Imported keys are kept as given (OpenSSH,
 * PEM or PKCS#8, PuTTY), encrypted or not. A key's id is its fingerprint.
 */
class SshKeys(private val storage: SshKeyStorage) {
    private val random = SecureRandom()

    init { SshCrypto.install() }

    fun list(): List<SshKeyInfo> = storage.list()
    fun delete(id: String) = storage.delete(id)

    fun generate(type: SshKeyType, comment: String): SshKeyInfo {
        val text = when (type) {
            SshKeyType.ED25519 -> {
                val kp = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(random)) }.generateKeyPair()
                val pub = (kp.public as Ed25519PublicKeyParameters).encoded
                val seed = (kp.private as Ed25519PrivateKeyParameters).encoded
                OpenSshKeyWriter.write(type.sshName, ssh { string(type.sshName); string(pub) }, comment, random) {
                    string(pub); string(seed + pub)
                }.also { seed.fill(0) }
            }
            SshKeyType.ECDSA_P256 -> {
                val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
                val q = point((kp.public as ECPublicKey))
                OpenSshKeyWriter.write(type.sshName, ssh { string(type.sshName); string("nistp256"); string(q) }, comment, random) {
                    string("nistp256"); string(q); mpint((kp.private as ECPrivateKey).s)
                }
            }
        }
        return store(text, comment) { null }
    }

    /**
     * Imports a private key. An encrypted key asks for its passphrase once here, to check it and read
     * the public key; the key is stored still encrypted, and [auth] asks again when it is used.
     * Throws [IllegalArgumentException] for text that is not a key sshj can read, or a wrong passphrase.
     */
    fun import(text: String, comment: String? = null, passphrase: () -> CharArray? = { null }): SshKeyInfo =
        store(text.trim() + "\n", comment, passphrase)

    /** Login with a stored key; [passphrase] is asked for only if the key is encrypted. */
    fun auth(user: String, id: String, passphrase: () -> CharArray? = { null }): SshAuth.Key {
        require(storage.list().any { it.id == id }) { "no key $id" }
        return SshAuth.Key(user, {
            val bytes = storage.privateKey(id) ?: throw SshAuthException("key $id was deleted")
            try { bytes.decodeToString() } finally { bytes.fill(0) }
        }, passphrase)
    }

    private fun store(text: String, comment: String?, passphrase: () -> CharArray?): SshKeyInfo {
        var asked = false
        val finder = object : PasswordFinder {
            override fun reqPassword(resource: Resource<*>?): CharArray? = passphrase()?.also { asked = true }
            override fun shouldRetry(resource: Resource<*>?) = false
        }
        val pub: PublicKey = try {
            // reading the private key too checks the passphrase; asked tells whether the key is encrypted
            SSHClient(DefaultConfig()).use { c -> c.loadKeys(text, null, finder).let { k -> k.private; k.public } }
        } catch (e: Exception) {
            throw IllegalArgumentException(if (asked) "wrong passphrase, or a damaged key" else "not a private key ArcDesk can read: ${e.message}", e)
        }
        val blob = Buffer.PlainBuffer().putPublicKey(pub).compactData
        val fp = SshConnection.fingerprint(pub)
        val c = comment ?: commentOf(text) ?: ""
        val info = SshKeyInfo(fp, KeyType.fromKey(pub).toString(), fp,
            "${KeyType.fromKey(pub)} ${Base64.getEncoder().encodeToString(blob)}${if (c.isBlank()) "" else " $c"}", c, asked)
        storage.put(info, text.toByteArray())
        return info
    }

    private fun commentOf(text: String): String? = Regex("^Comment: \"?([^\"\\r\\n]*)\"?", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)

    private fun point(k: ECPublicKey): ByteArray {
        fun fixed(b: BigInteger) = b.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
        return byteArrayOf(4) + fixed(k.w.affineX) + fixed(k.w.affineY)
    }
}

/** SSH wire encoding, just what the key writer needs. */
internal class SshWriter {
    val out = ByteArrayOutputStream()
    fun uint32(v: Int) { out.write(v ushr 24); out.write(v ushr 16); out.write(v ushr 8); out.write(v) }
    fun string(b: ByteArray) { uint32(b.size); out.write(b) }
    fun string(s: String) = string(s.toByteArray())
    fun mpint(v: BigInteger) = string(v.toByteArray())
}

internal fun ssh(build: SshWriter.() -> Unit): ByteArray = SshWriter().apply(build).out.toByteArray()

/** OpenSSH's private key format (`openssh-key-v1`, PROTOCOL.key), unencrypted. */
internal object OpenSshKeyWriter {
    fun write(keyType: String, publicBlob: ByteArray, comment: String, random: SecureRandom, privateFields: SshWriter.() -> Unit): String {
        val check = random.nextInt()
        val private = SshWriter().apply {
            uint32(check); uint32(check)
            string(keyType); privateFields(); string(comment)
            var pad = 1
            while (out.size() % 8 != 0) out.write(pad++)
        }.out.toByteArray()
        val body = "openssh-key-v1\u0000".toByteArray() + ssh {
            string("none"); string("none"); string(ByteArray(0)); uint32(1); string(publicBlob); string(private)
        }
        private.fill(0)
        val b64 = Base64.getEncoder().encodeToString(body).chunked(70).joinToString("\n")
        return "-----BEGIN OPENSSH PRIVATE KEY-----\n$b64\n-----END OPENSSH PRIVATE KEY-----\n"
    }
}
