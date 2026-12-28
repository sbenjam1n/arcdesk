package dev.arcdesk.app

import dev.arcdesk.app.source.VncHub
import dev.arcdesk.core.Config
import dev.arcdesk.core.Host
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.vnc.RfbTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * A VNC host's `security` and `user` reach the client (3.9): with a user name a Mac logs in as that
 * user (Apple Remote Desktop), with "vnc" or no user name it uses its VNC password, and an unknown
 * setting is a clear error.
 */
class VncSecurityTest {
    /** Plays the greeting and security types of this Mac's Screen Sharing (2.4), then ends; keeps what the client sends. */
    private class MacGreeting : RfbTransport {
        private val script = "RFB 003.889\n".toByteArray() + byteArrayOf(5, 30, 33, 36, 2, 35)
        private var pos = 0
        private val sent = ByteArrayOutputStream()
        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            if (pos >= script.size) return -1
            val n = minOf(len, script.size - pos)
            script.copyInto(buf, off, pos, pos + n)
            pos += n
            return n
        }
        override fun write(data: ByteArray) { synchronized(sent) { sent.write(data) } }
        override fun close() {}
        /** The security type the client chose: the byte after its 12-byte version. */
        fun chosen(): Int? = synchronized(sent) { sent.toByteArray().getOrNull(12)?.toInt() }
    }

    /** Connects a host with [security] and [user] to the scripted Mac; the type chosen and the session's error. */
    private fun connect(security: String, user: String): Pair<Int?, String> {
        val t = MacGreeting()
        val mac = Host("mac", "vnc", "127.0.0.1", user = user, security = security, viaSsh = "tunnel")
        val config = Config(hosts = listOf(mac, Host("tunnel", "ssh", "10.0.2.2")), screens = listOf(ScreenConfig("Mac", "vnc:mac")))
        val hub = VncHub(config, password = { "pw" }, viaSsh = { _, _, _ -> t })
        hub.start()
        val session = hub.hosts.single().session
        val end = System.currentTimeMillis() + 5_000
        while (session.stats().lastError == null && System.currentTimeMillis() < end) Thread.sleep(10)
        hub.close()
        return t.chosen() to (session.stats().lastError ?: "")
    }

    @Test fun withAUserNameAMacLogsInAsThatUser() {
        assertEquals(30, connect("auto", "alice").first)
        assertEquals(30, connect("ard", "alice").first)
    }

    @Test fun withoutOneOrWithVncItUsesTheVncPassword() {
        assertEquals(2, connect("auto", "").first)
        assertEquals(2, connect("vnc", "alice").first)
    }

    @Test fun anUnknownSettingSaysWhichOnesExist() {
        val (chosen, error) = connect("kerberos", "alice")
        assertNull(chosen)
        assertTrue(error, "unknown security \"kerberos\" (auto, none, vnc, ard or vencrypt)" in error)
    }
}
