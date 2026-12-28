package dev.arcdesk.core.vnc

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Logs in to this Mac's own Screen Sharing with the macOS account (Apple Remote Desktop, execution
 * plan 3.9) and reports what it serves (plan 2.4). Manual, on the Mac: it runs only with
 * ARCDESK_MAC_LOGIN set to the login-Keychain service holding this user's password, which it reads
 * with `security` and never prints. It prints the framebuffer's size and how much of a full frame is
 * not black, never the pixels.
 *
 *   security add-generic-password -a "$USER" -s arcdesk-test-ard -w
 *   ARCDESK_MAC_LOGIN=arcdesk-test-ard ./gradlew :core:jvmTest --tests '*MacScreenSharingLoginTest'
 */
class MacScreenSharingLoginTest {
    private val service = System.getenv("ARCDESK_MAC_LOGIN")?.takeIf { it.isNotBlank() }
    private val user = System.getProperty("user.name")

    private fun password(): String {
        val p = ProcessBuilder("security", "find-generic-password", "-s", service, "-a", user, "-w")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.readBytes().decodeToString().removeSuffix("\n")
        check(p.waitFor() == 0) { "no login-Keychain item $service for this user" }
        return out
    }

    @Test
    fun logsInWithTheMacAccount() {
        if (service == null) return
        val t = SocketTransport("127.0.0.1", 5900, readTimeoutMs = 60_000)
        val c = RfbClient(t, password = { password() }, username = { user }, ard = JvmArd, requiredSecurity = SecurityType.ARD)
        try {
            c.handshake()
            assertEquals(SecurityType.ARD, c.securityType)
            println("mac-login: logged in with the macOS account; ${c.serverVersion}, framebuffer ${c.fb.width}x${c.fb.height}, " +
                "screens ${c.fb.screens.size}")
            val area = c.fb.width.toLong() * c.fb.height
            var covered = 0L
            var bytes = 0L
            val start = System.nanoTime()
            c.requestUpdate(incremental = false)
            while (covered < area) {
                val e = c.readMessage()
                if (e is ServerEvent.Update) { covered += e.changedArea; bytes += e.bytes; c.requestUpdate(incremental = true) }
            }
            val ms = (System.nanoTime() - start) / 1_000_000
            val lit = c.fb.pixels.count { it and 0xFFFFFF != 0 }
            println("mac-login: full frame in $ms ms, ${bytes / 1024} KiB on the wire (raw would be ${area * 4 / 1024} KiB); " +
                "not black: $lit of $area pixels (${"%.1f".format(100.0 * lit / area)}%); pseudo-encodings used: " +
                c.serverSupports.sorted().joinToString { Encoding.name(it) })
        } finally {
            t.close()
        }
    }
}
