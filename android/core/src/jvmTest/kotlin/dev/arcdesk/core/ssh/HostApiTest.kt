package dev.arcdesk.core.ssh

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Mode D (11.5): the layout read through the SSH connection, from a stand-in for `arcdesk host`'s API. */
class HostApiTest {
    private val ssh = TestSshServer()
    private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val hosts = mutableListOf<String>()
    private val connection = SshConnection("127.0.0.1", ssh.port, SshAuth.Password("arcdesk") { "arcdesk1".toCharArray() },
        InMemoryKnownHosts(), { _, _, _, _ -> true }, keepAliveSeconds = 0)

    @AfterTest fun cleanup() {
        runCatching { connection.close() }
        http.stop(0)
        ssh.close()
    }

    private fun serve(code: Int, body: String) {
        http.createContext("/") { ex ->
            hosts += ex.requestHeaders.getFirst("Host") ?: "-"
            val b = body.toByteArray()
            ex.sendResponseHeaders(code, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        http.start()
    }

    @Test fun theLayoutComesThroughTheTunnel() {
        serve(200, """{"platform": "x11", "vnc_host": "127.0.0.1", "displays": [
            {"name": "Center", "width_px": 1920, "height_px": 1080, "yaw": 0, "vnc_port": 5902, "x": 3840, "display": "ArcDesk-2"}]}""")
        connection.connect()
        val layout = HostApi.layout(connection, http.address.port)
        assertEquals("x11", layout.platform)
        assertEquals(listOf("Center" to 5902), layout.displays.map { it.name to it.vncPort })
        assertEquals(listOf("127.0.0.1"), hosts)            // passes the control server's Host check
    }

    @Test fun notHostingAndNothingListeningAreClear() {
        serve(404, """{"error": "not hosting"}""")
        connection.connect()
        val e = assertFailsWith<IOException> { HostApi.layout(connection, http.address.port) }
        assertTrue("404" in e.message!! && "not hosting" in e.message!!, e.message)
        val free = java.net.ServerSocket(0).use { it.localPort }
        val e2 = assertFailsWith<IOException> { HostApi.layout(connection, free) }
        assertTrue("arcdesk host" in e2.message!!, e2.message)
    }
}
