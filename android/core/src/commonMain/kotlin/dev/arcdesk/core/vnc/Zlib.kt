// zlib streams for the Zlib (6), ZRLE (16) and Tight (7) encodings. Each encoding keeps its stream
// open for the whole connection: rectangles continue the same deflate stream (with sync flushes).
package dev.arcdesk.core.vnc

/** A persistent inflater (platform zlib on the JVM and Android). */
expect class ZStream() {
    /** Append compressed bytes. */
    fun feed(data: ByteArray)
    /** Inflate into [out]; returns the number of bytes produced, 0 if more input is needed. */
    fun inflate(out: ByteArray, off: Int, len: Int): Int
    fun close()
}

/** Reads decompressed bytes from a [ZStream] on demand; runs out = protocol error. */
class InflateInput(private val z: ZStream, bufferSize: Int = 1 shl 16) : ByteInput {
    private val buf = ByteArray(bufferSize)
    private var pos = 0
    private var end = 0

    private fun fill() {
        val n = z.inflate(buf, 0, buf.size)
        if (n <= 0) throw RfbException("compressed data ended early")
        pos = 0; end = n
    }

    override fun u8(): Int {
        if (pos >= end) fill()
        return buf[pos++].toInt() and 0xFF
    }

    override fun readFully(buf: ByteArray, off: Int, len: Int) {
        var o = off
        var left = len
        while (left > 0) {
            if (pos >= end) fill()
            val k = minOf(left, end - pos)
            this.buf.copyInto(buf, o, pos, pos + k)
            pos += k; o += k; left -= k
        }
    }
}

/** Reads one length-prefixed compressed payload from the socket into [z]. */
internal fun RfbReader.feedCompressed(z: ZStream) {
    val n = u32()
    if (n > RfbLimits.MAX_COMPRESSED) throw RfbException("compressed payload of $n bytes is too large")
    z.feed(bytes(n.toInt()))
}

/** Zlib (6): raw pixels inside the connection's zlib stream. */
class ZlibDecoder {
    private val z = ZStream()
    fun decode(r: RfbReader, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        r.feedCompressed(z)
        RawDecoder.decode(InflateInput(z), fb, rect)
    }
    fun close() = z.close()
}

/** ZRLE (16): TRLE-style 64×64 tiles inside the connection's zlib stream. */
class ZrleDecoder {
    private val z = ZStream()
    private val tiles = TileRleDecoder(64, allowPaletteReuse = false)
    fun decode(r: RfbReader, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        r.feedCompressed(z)
        tiles.decode(InflateInput(z), fb, rect)
    }
    fun close() = z.close()
}
