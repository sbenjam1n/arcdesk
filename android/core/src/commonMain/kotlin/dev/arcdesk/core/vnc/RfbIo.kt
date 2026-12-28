// Byte-level plumbing for the RFB (VNC) protocol: a blocking transport, big-endian readers and
// writers, and the protocol constants. Every length read from the server is bounds-checked before
// anything is allocated: server data is untrusted (index R§8.10).
package dev.arcdesk.core.vnc

/** A connected byte stream (a TCP socket, an SSH channel, TLS, or a test script). */
interface RfbTransport {
    /** Read up to [len] bytes into [buf]; return the count, or -1 at end of stream. Blocks. */
    fun read(buf: ByteArray, off: Int, len: Int): Int
    fun write(data: ByteArray)
    fun close()
}

open class RfbException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The server's TLS certificate is not trusted: not pinned, and not valid for the system's trust store.
 * The app shows [sha256] (and [subject]) and, if the user accepts it, reconnects with it pinned.
 */
class UntrustedCertificateException(val sha256: String, val subject: String) :
    RfbException("the server's certificate is not trusted (SHA-256 $sha256, $subject)")

/**
 * The server offers TLS only without a certificate (VeNCrypt TLS* subtypes), which cannot prove who
 * it is and which neither the JVM nor Android supports. The app may reconnect without TLS, if the
 * user allows unencrypted connections to this server.
 */
class AnonymousTlsOnlyException(val offered: List<Int>) :
    RfbException("the server offers only anonymous TLS (${offered.joinToString { VeNCrypt.name(it) }}), which cannot prove its identity; give it a certificate (X509 subtypes)")

/** Upgrades a connected transport to TLS, verifying the server (VeNCrypt X509 subtypes, index VNC-04). */
fun interface TlsUpgrade {
    fun upgrade(transport: RfbTransport): RfbTransport
}

/** Serializes writes: the reader thread answers fences while the input thread sends events. */
expect class SendLock() {
    fun <T> locked(block: () -> T): T
}

/** Hard limits on server-controlled sizes. */
object RfbLimits {
    const val MAX_DIMENSION = 16384
    /** Default framebuffer cap: three 4K monitors (about 100 MB of ARGB). Per client: [RfbClient] maxPixels. */
    const val MAX_PIXELS = 3L * 3840 * 2160
    const val MAX_STRING = 1 shl 16           // desktop names, failure reasons
    const val MAX_CUT_TEXT = 16 shl 20         // clipboard
    const val MAX_COMPRESSED = 64 shl 20       // one zlib/ZRLE/Tight payload
}

/** A source of bytes for decoders: the socket itself, or a decompressed buffer (ZRLE, Zlib, Tight). */
interface ByteInput {
    fun readFully(buf: ByteArray, off: Int = 0, len: Int = buf.size)
    fun u8(): Int
}

/** Reads from an in-memory buffer; running past the end is a protocol error, not a crash. */
class ByteArrayInput(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) : ByteInput {
    val remaining get() = end - pos
    override fun readFully(buf: ByteArray, off: Int, len: Int) {
        if (len > end - pos) throw RfbException("compressed data ended early")
        data.copyInto(buf, off, pos, pos + len); pos += len
    }
    override fun u8(): Int {
        if (pos >= end) throw RfbException("compressed data ended early")
        return data[pos++].toInt() and 0xFF
    }
}

class RfbReader(private var t: RfbTransport) : ByteInput {
    /** Continue on another transport (after a TLS upgrade); nothing is buffered, so nothing is lost. */
    internal fun switchTo(transport: RfbTransport) { t = transport }

    var bytesRead = 0L
        private set

    override fun readFully(buf: ByteArray, off: Int, len: Int) {
        var o = off
        var n = len
        while (n > 0) {
            val r = t.read(buf, o, n)
            if (r < 0) throw RfbException("connection closed by the server")
            o += r; n -= r
            bytesRead += r
        }
    }

    fun bytes(n: Int): ByteArray {
        if (n < 0) throw RfbException("negative length $n")
        return ByteArray(n).also { readFully(it) }
    }

    fun skip(n: Int) {
        val chunk = ByteArray(minOf(n, 4096))
        var left = n
        while (left > 0) { val k = minOf(left, chunk.size); readFully(chunk, 0, k); left -= k }
    }

    private val one = ByteArray(4)
    override fun u8(): Int { readFully(one, 0, 1); return one[0].toInt() and 0xFF }
    fun u16(): Int { readFully(one, 0, 2); return ((one[0].toInt() and 0xFF) shl 8) or (one[1].toInt() and 0xFF) }
    fun s32(): Int {
        readFully(one, 0, 4)
        return ((one[0].toInt() and 0xFF) shl 24) or ((one[1].toInt() and 0xFF) shl 16) or
            ((one[2].toInt() and 0xFF) shl 8) or (one[3].toInt() and 0xFF)
    }
    fun u32(): Long = s32().toLong() and 0xFFFFFFFFL

    /** A u32 length followed by that many bytes, decoded as [latin1] or UTF-8, at most [max] bytes. */
    fun string(max: Int = RfbLimits.MAX_STRING, latin1: Boolean = false): String {
        val n = u32()
        if (n > max) throw RfbException("string of $n bytes exceeds the $max-byte limit")
        val b = bytes(n.toInt())
        return if (latin1) CharArray(b.size) { (b[it].toInt() and 0xFF).toChar() }.concatToString() else b.decodeToString()
    }
}

/** Builds one client message. */
class RfbWriter(capacity: Int = 64) {
    private var buf = ByteArray(capacity)
    var size = 0
        private set

    private fun room(n: Int) { if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n)) }
    fun u8(v: Int) = apply { room(1); buf[size++] = v.toByte() }
    fun u16(v: Int) = apply { room(2); buf[size++] = (v ushr 8).toByte(); buf[size++] = v.toByte() }
    fun s32(v: Int) = apply { room(4); for (s in intArrayOf(24, 16, 8, 0)) buf[size++] = (v ushr s).toByte() }
    fun bytes(b: ByteArray) = apply { room(b.size); b.copyInto(buf, size); size += b.size }
    fun pad(n: Int) = apply { room(n); size += n }
    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/** Encoding and pseudo-encoding numbers (rfbproto). */
object Encoding {
    const val RAW = 0
    const val COPY_RECT = 1
    const val RRE = 2
    const val HEXTILE = 5
    const val ZLIB = 6
    const val TIGHT = 7
    const val TRLE = 15
    const val ZRLE = 16
    const val CURSOR = -239
    const val X_CURSOR = -240
    const val DESKTOP_SIZE = -223
    const val LAST_RECT = -224
    const val DESKTOP_NAME = -307
    const val EXTENDED_DESKTOP_SIZE = -308
    const val FENCE = -312
    const val CONTINUOUS_UPDATES = -313
    const val QEMU_EXTENDED_KEY = -258
    const val CURSOR_WITH_ALPHA = -314
    const val EXTENDED_CLIPBOARD = 0xC0A1E5CE.toInt()   // -1063131698
    const val COMPRESS_LEVEL_0 = -256        // -256 .. -247
    const val QUALITY_LEVEL_0 = -32          // -32 .. -23

    fun name(e: Int): String = when (e) {
        RAW -> "Raw"; COPY_RECT -> "CopyRect"; RRE -> "RRE"; HEXTILE -> "Hextile"; ZLIB -> "Zlib"
        TIGHT -> "Tight"; TRLE -> "TRLE"; ZRLE -> "ZRLE"; CURSOR -> "Cursor"; X_CURSOR -> "XCursor"
        DESKTOP_SIZE -> "DesktopSize"; LAST_RECT -> "LastRect"; DESKTOP_NAME -> "DesktopName"
        EXTENDED_DESKTOP_SIZE -> "ExtendedDesktopSize"; FENCE -> "Fence"; CONTINUOUS_UPDATES -> "ContinuousUpdates"
        QEMU_EXTENDED_KEY -> "QEMUExtendedKeyEvent"; CURSOR_WITH_ALPHA -> "CursorWithAlpha"; EXTENDED_CLIPBOARD -> "ExtendedClipboard"
        else -> "encoding $e"
    }
}

object SecurityType {
    const val INVALID = 0
    const val NONE = 1
    const val VNC_AUTH = 2
    const val TIGHT = 16
    const val VENCRYPT = 19
    const val ARD = 30

    fun name(t: Int) = when (t) {
        INVALID -> "Invalid"; NONE -> "None"; VNC_AUTH -> "VNC password"; TIGHT -> "Tight"; VENCRYPT -> "VeNCrypt"
        ARD -> "macOS login (ARD)"; 33, 35, 36 -> "Apple type $t"; else -> "type $t"
    }

    /** A host's `security` setting as the type to require; null for "auto". */
    fun forHost(security: String): Int? = when (security.trim().lowercase()) {
        "", "auto" -> null
        "none" -> NONE
        "vnc" -> VNC_AUTH
        "ard" -> ARD
        "vencrypt" -> VENCRYPT
        else -> throw RfbException("unknown security \"$security\" (auto, none, vnc, ard or vencrypt)")
    }
}

/** VeNCrypt subtypes. TLS* use anonymous TLS (no server authentication); X509* use certificates. */
object VeNCrypt {
    const val PLAIN = 256
    const val TLS_NONE = 257
    const val TLS_VNC = 258
    const val TLS_PLAIN = 259
    const val X509_NONE = 260
    const val X509_VNC = 261
    const val X509_PLAIN = 262

    fun name(t: Int) = when (t) {
        PLAIN -> "Plain"; TLS_NONE -> "TLSNone"; TLS_VNC -> "TLSVnc"; TLS_PLAIN -> "TLSPlain"
        X509_NONE -> "X509None"; X509_VNC -> "X509Vnc"; X509_PLAIN -> "X509Plain"; else -> "subtype $t"
    }
}

/** RFB pixel format (16 bytes on the wire). */
data class PixelFormat(
    val bitsPerPixel: Int, val depth: Int, val bigEndian: Boolean, val trueColour: Boolean,
    val redMax: Int, val greenMax: Int, val blueMax: Int, val redShift: Int, val greenShift: Int, val blueShift: Int,
) {
    val bytesPerPixel get() = bitsPerPixel / 8

    fun write(w: RfbWriter) {
        w.u8(bitsPerPixel).u8(depth).u8(if (bigEndian) 1 else 0).u8(if (trueColour) 1 else 0)
            .u16(redMax).u16(greenMax).u16(blueMax).u8(redShift).u8(greenShift).u8(blueShift).pad(3)
    }

    companion object {
        /** What ArcDesk asks for: 32-bit little-endian 0x00RRGGBB, so pixels map straight to ARGB ints. */
        val ARGB32 = PixelFormat(32, 24, false, true, 255, 255, 255, 16, 8, 0)

        fun read(r: RfbReader): PixelFormat {
            val pf = PixelFormat(r.u8(), r.u8(), r.u8() != 0, r.u8() != 0, r.u16(), r.u16(), r.u16(), r.u8(), r.u8(), r.u8())
            r.skip(3)
            return pf
        }
    }
}
