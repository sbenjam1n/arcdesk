package dev.arcdesk.core.ssh

import kotlin.jvm.Synchronized

/**
 * A server's host key as OpenSSH shows it: the key type (`ssh-ed25519`, `ecdsa-sha2-nistp256`,
 * `ssh-rsa`) and its fingerprint (`SHA256:` and the base64 of the key blob's SHA-256, unpadded).
 */
data class HostKey(val type: String, val fingerprint: String) {
    init { require(fingerprint.startsWith("SHA256:")) { "fingerprint must be SHA256:..." } }
}

/** The host keys the user has accepted, per host and port (index SSH-07). */
interface KnownHosts {
    fun keys(host: String, port: Int): List<HostKey>
    fun add(host: String, port: Int, key: HostKey)
}

class InMemoryKnownHosts : KnownHosts {
    private val map = mutableMapOf<Pair<String, Int>, MutableList<HostKey>>()
    @Synchronized override fun keys(host: String, port: Int): List<HostKey> = map[host.lowercase() to port]?.toList() ?: emptyList()
    @Synchronized override fun add(host: String, port: Int, key: HostKey) {
        val l = map.getOrPut(host.lowercase() to port) { mutableListOf() }
        if (key !in l) l += key
    }
}

sealed interface HostKeyDecision {
    /** The key is one the user accepted before. */
    data object Trusted : HostKeyDecision
    /**
     * No key of this type is known: ask the user, showing the fingerprint. [alsoKnown] lists keys of
     * other types already accepted for this host. It is usually a server that added a key type, but
     * the prompt should say so.
     */
    data class FirstUse(val key: HostKey, val alsoKnown: List<HostKey>) : HostKeyDecision
    /** A different key of a type the user accepted before: a hard block, never a prompt. */
    data class Changed(val known: HostKey, val presented: HostKey) : HostKeyDecision
}

/** Trust on first use (index SSH-07): a match connects, a new host asks, a changed key blocks. */
object HostKeyCheck {
    fun decide(known: List<HostKey>, presented: HostKey): HostKeyDecision {
        if (presented in known) return HostKeyDecision.Trusted
        known.firstOrNull { it.type == presented.type }?.let { return HostKeyDecision.Changed(it, presented) }
        return HostKeyDecision.FirstUse(presented, known)
    }
}

/** Asks the user whether to trust a host key seen for the first time. Called on the connecting thread, which waits for the answer. */
fun interface HostKeyPrompt {
    fun trustFirstUse(host: String, port: Int, key: HostKey, alsoKnown: List<HostKey>): Boolean
}
