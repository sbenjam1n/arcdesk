// Recorded RFB sessions (index VNC-32): every byte the client read from the server and wrote to it,
// in order. Used for server-free regression tests and fuzzing seeds, and for bug reports from the app.
package dev.arcdesk.core.vnc

class RfbRecording {
    class Chunk(val fromServer: Boolean, val data: ByteArray)
    val chunks = mutableListOf<Chunk>()

    fun add(fromServer: Boolean, data: ByteArray) {
        if (data.isEmpty()) return
        val last = chunks.lastOrNull()
        if (last != null && last.fromServer == fromServer) chunks[chunks.size - 1] = Chunk(fromServer, last.data + data)
        else chunks += Chunk(fromServer, data)
    }

    fun serverBytes(): ByteArray = join(true)
    fun clientBytes(): ByteArray = join(false)
    private fun join(fromServer: Boolean): ByteArray {
        val parts = chunks.filter { it.fromServer == fromServer }
        val out = ByteArray(parts.sumOf { it.data.size })
        var o = 0
        for (p in parts) { p.data.copyInto(out, o); o += p.data.size }
        return out
    }

    /** "ADRFB1\n", then per chunk: 1 byte direction (0 server, 1 client), 4-byte big-endian length, data. */
    fun encode(): ByteArray {
        val w = RfbWriter().bytes(MAGIC)
        for (c in chunks) w.u8(if (c.fromServer) 0 else 1).s32(c.data.size).bytes(c.data)
        return w.toByteArray()
    }

    companion object {
        private val MAGIC = "ADRFB1\n".encodeToByteArray()

        fun decode(b: ByteArray): RfbRecording {
            if (b.size < MAGIC.size || !b.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw RfbException("not an RFB recording")
            val rec = RfbRecording()
            val r = ByteArrayInput(b, MAGIC.size)
            while (r.remaining > 0) {
                val dir = r.u8()
                val len = (0 until 4).fold(0L) { acc, _ -> (acc shl 8) or r.u8().toLong() }
                if (dir > 1 || len > r.remaining) throw RfbException("corrupt RFB recording")
                rec.chunks += Chunk(dir == 0, ByteArray(len.toInt()).also { r.readFully(it, 0, it.size) })
            }
            return rec
        }
    }
}

/** Wraps a transport and records both directions into [recording]. */
class RecordingTransport(private val inner: RfbTransport, val recording: RfbRecording = RfbRecording()) : RfbTransport {
    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        val n = inner.read(buf, off, len)
        if (n > 0) recording.add(true, buf.copyOfRange(off, off + n))
        return n
    }
    override fun write(data: ByteArray) { inner.write(data); recording.add(false, data.copyOf()) }
    override fun close() = inner.close()
}

/** Plays back server bytes; what the client writes is kept in [written] but not checked. */
class ReplayTransport(private val server: ByteArray) : RfbTransport {
    private var pos = 0
    var written = 0L
        private set
    val consumedAll get() = pos == server.size
    val position get() = pos
    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= server.size) return -1
        val n = minOf(len, server.size - pos)
        server.copyInto(buf, off, pos, pos + n); pos += n
        return n
    }
    override fun write(data: ByteArray) { written += data.size }
    override fun close() {}
}
