package dev.arcdesk.app.term

import dev.arcdesk.core.ssh.HostKey
import dev.arcdesk.core.ssh.KnownHosts
import dev.arcdesk.core.ssh.SshKeyInfo
import dev.arcdesk.core.ssh.SshKeyStorage
import java.io.File
import java.util.Properties

/**
 * SSH keys in the app's private files (execution plan 5.7), one pair of files per key: the public
 * side as properties and the private key as written. Only this app can read them, but they are not
 * encrypted yet: Keystore-backed storage replaces this in 5.10 (index SSH-06).
 */
class FileSshKeyStorage(private val dir: File) : SshKeyStorage {
    init { dir.mkdirs() }

    private fun name(id: String) = id.toByteArray().joinToString("") { "%02x".format(it) }.take(64)

    @Synchronized override fun put(info: SshKeyInfo, privateKey: ByteArray) {
        val n = name(info.id)
        File(dir, "$n.key").writeBytes(privateKey)
        val p = Properties()
        p["id"] = info.id; p["type"] = info.type; p["fingerprint"] = info.fingerprint
        p["publicKey"] = info.publicKey; p["comment"] = info.comment; p["encrypted"] = info.encrypted.toString()
        File(dir, "$n.properties").outputStream().use { p.store(it, null) }
    }

    @Synchronized override fun privateKey(id: String): ByteArray? = File(dir, "${name(id)}.key").takeIf { it.exists() }?.readBytes()

    @Synchronized override fun list(): List<SshKeyInfo> = dir.listFiles { f -> f.name.endsWith(".properties") }.orEmpty().sortedBy { it.name }.map { f ->
        val p = Properties().apply { f.inputStream().use { load(it) } }
        SshKeyInfo(p.getProperty("id"), p.getProperty("type"), p.getProperty("fingerprint"), p.getProperty("publicKey"),
                   p.getProperty("comment"), p.getProperty("encrypted").toBoolean())
    }

    @Synchronized override fun delete(id: String) {
        val n = name(id)
        File(dir, "$n.key").delete()
        File(dir, "$n.properties").delete()
    }
}

/** Accepted host keys, one per line: host, port, type and fingerprint (index SSH-07). */
class FileKnownHosts(private val file: File) : KnownHosts {
    @Synchronized override fun keys(host: String, port: Int): List<HostKey> = read()
        .filter { it[0] == host.lowercase() && it[1] == port.toString() }.map { HostKey(it[2], it[3]) }

    @Synchronized override fun add(host: String, port: Int, key: HostKey) {
        if (keys(host, port).contains(key)) return
        file.parentFile?.mkdirs()
        file.appendText("${host.lowercase()} $port ${key.type} ${key.fingerprint}\n")
    }

    private fun read(): List<List<String>> =
        if (!file.exists()) emptyList() else file.readLines().map { it.trim().split(' ') }.filter { it.size == 4 }
}
