package dev.arcdesk.app.term

import dev.arcdesk.core.ssh.HostKey
import dev.arcdesk.core.ssh.KnownHosts
import java.io.File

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
