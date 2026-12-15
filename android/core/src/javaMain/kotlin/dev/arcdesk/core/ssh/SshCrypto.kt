package dev.arcdesk.core.ssh

import net.schmizz.sshj.common.SecurityUtils
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

/**
 * Makes the bundled BouncyCastle the "BC" provider sshj uses (decision D4). Android registers its own
 * cut-down provider under that name, without Ed25519 and other algorithms sshj needs. sshj's own
 * registration then fails quietly and would use the cut-down one, so it is replaced, in this process
 * only. BouncyCastle is added last, so the platform's providers stay first for everything else (TLS
 * included); sshj asks for "BC" by name.
 */
object SshCrypto {
    @Volatile private var installed = false

    fun install() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            ensureBouncyCastle()
            SecurityUtils.setRegisterBouncyCastle(false)          // already done, and done right
            SecurityUtils.setSecurityProvider(BouncyCastleProvider.PROVIDER_NAME)
            installed = true
        }
    }

    /** Puts the bundled BouncyCastle under "BC", removing a different provider of that name. Returns true if it replaced one. */
    internal fun ensureBouncyCastle(): Boolean = synchronized(this) {
        val existing = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        val replace = existing != null && existing.javaClass != BouncyCastleProvider::class.java
        if (replace) Security.removeProvider(existing.name)
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) Security.addProvider(BouncyCastleProvider())
        replace
    }

    /** The provider sshj will use, for tests and diagnostics. */
    val provider: String? get() = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)?.let { "${it.name}: ${it.info} (${it.javaClass.name})" }
}
