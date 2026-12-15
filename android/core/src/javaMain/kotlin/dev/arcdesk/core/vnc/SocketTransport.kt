package dev.arcdesk.core.vnc

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** RFB over a plain TCP socket (JVM and Android). Use it inside an SSH tunnel or TLS (index R§8.10). */
class SocketTransport(host: String, port: Int, connectTimeoutMs: Int = 5000, readTimeoutMs: Int = 0) : RfbTransport {
    private val socket = Socket().apply {
        tcpNoDelay = true
        soTimeout = readTimeoutMs                     // 0 = block forever; tests set a limit
        connect(InetSocketAddress(host, port), connectTimeoutMs)
    }
    private val input = BufferedInputStream(socket.getInputStream(), 1 shl 16)
    private val output = BufferedOutputStream(socket.getOutputStream())

    override fun read(buf: ByteArray, off: Int, len: Int): Int = input.read(buf, off, len)
    override fun write(data: ByteArray) { output.write(data); output.flush() }
    override fun close() = socket.close()
}
