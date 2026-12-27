package dev.arcdesk.core.ssh

import dev.arcdesk.core.HostLayout
import dev.arcdesk.core.vnc.RfbTransport
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Timer
import kotlin.concurrent.schedule

/**
 * Reads `arcdesk host`'s layout (`GET /api/host`, execution plan 11.2) through an SSH connection to
 * the computer (Mode D, 11.5). The control server listens on the computer's own 127.0.0.1, so a
 * direct-tcpip channel reaches it and nothing on the network does; it checks the Host header, which
 * is "127.0.0.1" here.
 */
object HostApi {
    /** The desktop's control port (`control_port`), where `arcdesk host` serves the layout. */
    const val PORT = 7700
    private const val LIMIT = 1 shl 20

    fun layout(connection: SshConnection, port: Int = PORT, timeoutMs: Long = 15_000): HostLayout {
        val tunnel = try {
            connection.tunnel(port)
        } catch (e: Exception) {
            throw IOException("nothing answers on the computer's port $port: is `arcdesk host` running? (${e.message})", e)
        }
        return HostLayout.fromJson(get(tunnel, "/api/host", timeoutMs))
    }

    /** An HTTP/1.0 GET over [t], closed afterwards; the body of a 200 answer. */
    fun get(t: RfbTransport, path: String, timeoutMs: Long): String {
        val timer = Timer(true).apply { schedule(timeoutMs) { t.close() } }     // a server that never answers
        try {
            t.write("GET $path HTTP/1.0\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray())
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = try { t.read(buf, 0, buf.size) } catch (e: IOException) { if (out.size() == 0) throw e else -1 }
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > LIMIT) throw IOException("the answer is over ${LIMIT shr 10} KiB")
            }
            val text = out.toString(Charsets.UTF_8.name())
            val split = text.indexOf("\r\n\r\n")
            if (!text.startsWith("HTTP/") || split < 0) throw IOException("not an HTTP answer (${out.size()} bytes)")
            val code = text.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull()
            val body = text.substring(split + 4)
            if (code != 200) throw IOException("the computer answered $code: ${body.take(200)}")
            return body
        } finally {
            timer.cancel()
            t.close()
        }
    }
}
