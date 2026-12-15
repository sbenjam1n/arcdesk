// Tight encoding (7), index VNC-11: per-rectangle fill, JPEG, or "basic" compression (copy, palette
// or gradient filter, then one of four persistent zlib streams). A Tight pixel ("TPIXEL") is 3 bytes
// in the order red, green, blue for the 32-bit depth-24 format ArcDesk requests. Note the order
// differs from ZRLE's CPIXEL, which follows the pixel format's byte order (blue first here).
package dev.arcdesk.core.vnc

/** Decodes a baseline JPEG into opaque ARGB pixels: ImageIO on the JVM, BitmapFactory on Android. */
fun interface JpegDecoder {
    /** Decode [data] into exactly [w]×[h] pixels, row-major, in [out]. Throws if the image is not w×h. */
    fun decode(data: ByteArray, w: Int, h: Int, out: IntArray)
}

internal fun rgb3(b: ByteArray, o: Int): Int =
    (0xFF shl 24) or ((b[o].toInt() and 0xFF) shl 16) or ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o + 2].toInt() and 0xFF)

class TightDecoder(private val jpeg: JpegDecoder?) {
    private val streams = arrayOfNulls<ZStream>(4)
    private val tmp = ByteArray(3)

    /** Rectangles decoded per Tight method, for diagnostics and adaptive quality (3.10). */
    val stats = mutableMapOf<String, Long>()
    private fun count(k: String) { stats[k] = (stats[k] ?: 0L) + 1 }

    fun decode(r: RfbReader, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        val ctl = r.u8()
        for (i in 0..3) if (ctl and (1 shl i) != 0) { streams[i]?.close(); streams[i] = null }
        val type = ctl ushr 4
        when {
            type == 8 -> {                                             // fill
                r.readFully(tmp, 0, 3)
                fb.fill(rect, rgb3(tmp, 0)); count("fill")
            }
            type == 9 -> {                                             // JPEG
                val dec = jpeg ?: throw RfbException("server sent Tight JPEG without a JPEG quality level being offered")
                val n = compactLength(r)
                val data = r.bytes(n)
                if (rect.area == 0L) return
                val out = IntArray(rect.w * rect.h)
                try { dec.decode(data, rect.w, rect.h, out) } catch (e: RfbException) { throw e } catch (e: Exception) {
                    throw RfbException("bad Tight JPEG for $rect: ${e.message}")
                }
                for (y in 0 until rect.h) out.copyInto(fb.pixels, (rect.y + y) * fb.width + rect.x, y * rect.w, (y + 1) * rect.w)
                count("jpeg")
            }
            type and 8 == 0 -> basic(r, fb, rect, stream = type and 3, readFilter = type and 4 != 0)
            else -> throw RfbException("Tight compression type $type is not supported (TightPNG is not offered)")
        }
    }

    private fun basic(r: RfbReader, fb: Framebuffer, rect: Rect, stream: Int, readFilter: Boolean) {
        val filter = if (readFilter) r.u8() else COPY
        val w = rect.w
        val h = rect.h
        var palette: IntArray? = null
        val size: Long = when (filter) {
            COPY, GRADIENT -> 3L * w * h
            PALETTE -> {
                val n = r.u8() + 1
                palette = IntArray(n) { r.readFully(tmp, 0, 3); rgb3(tmp, 0) }
                if (n == 2) ((w + 7) / 8).toLong() * h else w.toLong() * h
            }
            else -> throw RfbException("unknown Tight filter $filter")
        }
        if (size > RfbLimits.MAX_COMPRESSED) throw RfbException("Tight rectangle $rect is too large")
        val data = ByteArray(size.toInt())
        if (size < MIN_TO_COMPRESS) {
            r.readFully(data, 0, data.size)                            // small data is sent uncompressed
        } else {
            val n = compactLength(r)
            val z = streams[stream] ?: ZStream().also { streams[stream] = it }
            z.feed(r.bytes(n))
            InflateInput(z, bufferSize = minOf(data.size, 1 shl 16)).readFully(data, 0, data.size)
        }
        when (filter) {
            COPY -> {
                for (y in 0 until h) {
                    val base = (rect.y + y) * fb.width + rect.x
                    for (x in 0 until w) fb.pixels[base + x] = rgb3(data, (y * w + x) * 3)
                }
                count("copy")
            }
            PALETTE -> {
                val pal = palette!!
                if (pal.size == 2) {
                    val rowBytes = (w + 7) / 8
                    for (y in 0 until h) {
                        val base = (rect.y + y) * fb.width + rect.x
                        for (x in 0 until w) {
                            val bit = (data[y * rowBytes + x / 8].toInt() ushr (7 - x % 8)) and 1
                            fb.pixels[base + x] = pal[bit]
                        }
                    }
                } else {
                    for (y in 0 until h) {
                        val base = (rect.y + y) * fb.width + rect.x
                        for (x in 0 until w) {
                            val i = data[y * w + x].toInt() and 0xFF
                            if (i >= pal.size) throw RfbException("Tight palette index $i of ${pal.size}")
                            fb.pixels[base + x] = pal[i]
                        }
                    }
                }
                count("palette")
            }
            GRADIENT -> { gradient(data, fb, rect); count("gradient") }
        }
    }

    /** Gradient filter: each component is predicted as left + above − above-left, clamped to 0..255. */
    private fun gradient(data: ByteArray, fb: Framebuffer, rect: Rect) {
        val w = rect.w
        var prev = IntArray(w * 3)
        var cur = IntArray(w * 3)
        for (y in 0 until rect.h) {
            val base = (rect.y + y) * fb.width + rect.x
            for (x in 0 until w) {
                for (c in 0..2) {
                    val est = if (x == 0) prev[c] else (prev[x * 3 + c] + cur[(x - 1) * 3 + c] - prev[(x - 1) * 3 + c]).coerceIn(0, 255)
                    cur[x * 3 + c] = (data[(y * w + x) * 3 + c].toInt() + est) and 0xFF
                }
                fb.pixels[base + x] = (0xFF shl 24) or (cur[x * 3] shl 16) or (cur[x * 3 + 1] shl 8) or cur[x * 3 + 2]
            }
            val t = prev; prev = cur; cur = t
        }
    }

    fun close() { for (i in 0..3) { streams[i]?.close(); streams[i] = null } }

    companion object {
        const val COPY = 0
        const val PALETTE = 1
        const val GRADIENT = 2
        /** Data shorter than this is sent without zlib. */
        const val MIN_TO_COMPRESS = 12

        /** Tight's 1–3 byte length: 7 bits, 7 bits, then 8 bits. */
        fun compactLength(r: ByteInput): Int {
            var b = r.u8()
            var len = b and 0x7F
            if (b and 0x80 != 0) {
                b = r.u8()
                len = len or ((b and 0x7F) shl 7)
                if (b and 0x80 != 0) len = len or (r.u8() shl 14)
            }
            return len
        }
    }
}
