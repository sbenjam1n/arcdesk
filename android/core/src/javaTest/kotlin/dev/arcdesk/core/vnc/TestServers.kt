package dev.arcdesk.core.vnc

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.random.Random

// Test-side servers and encoders, shared by the JVM tests and the Android host tests.

/** Plays a fixed server byte stream and records what the client sends. */
class ScriptedTransport(server: ByteArray) : RfbTransport {
    private val input = server
    private var pos = 0
    val sent = ByteArrayOutputStream()
    var closed = false
    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= input.size) return -1
        val n = minOf(len, input.size - pos, 7)        // short reads on purpose
        input.copyInto(buf, off, pos, pos + n); pos += n
        return n
    }
    override fun write(data: ByteArray) { sent.write(data) }
    override fun close() { closed = true }
    val consumedAll get() = pos == input.size
}

/** Server-side byte builder. */
class Srv {
    val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = apply { out.write(v ushr 8); out.write(v) }
    fun s32(v: Int) = apply { for (s in intArrayOf(24, 16, 8, 0)) out.write(v ushr s) }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun str(s: String) = apply { val b = s.encodeToByteArray(); s32(b.size); bytes(b) }
    fun pad(n: Int) = apply { repeat(n) { out.write(0) } }
    fun pixel4(argb: Int) = apply { u8(argb and 0xFF); u8((argb ushr 8) and 0xFF); u8((argb ushr 16) and 0xFF); u8(0) }
    fun cpixel(argb: Int) = apply { u8(argb and 0xFF); u8((argb ushr 8) and 0xFF); u8((argb ushr 16) and 0xFF) }
    fun rectHeader(x: Int, y: Int, w: Int, h: Int, enc: Int) = apply { u16(x); u16(y); u16(w); u16(h); s32(enc) }
    fun serverInit(w: Int, h: Int, name: String = "test desktop") = apply {
        u16(w); u16(h)
        u8(32); u8(24); u8(0); u8(1); u16(255); u16(255); u16(255); u8(16); u8(8); u8(0); pad(3)
        str(name)
    }
    fun update(n: Int) = apply { u8(0); pad(1); u16(n) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun Srv.handshake38None(w: Int = 64, h: Int = 48) =
    bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.NONE).s32(0).serverInit(w, h)


/** Random image with few colours, so palettes and runs get exercised. */
internal fun image(w: Int, h: Int, rnd: Random, colours: Int = 6): IntArray {
    val pal = IntArray(colours) { 0xFF000000.toInt() or rnd.nextInt(0x1000000) }
    val img = IntArray(w * h)
    var i = 0
    while (i < img.size) {                                   // runs of one colour, like UI pixels
        val c = pal[rnd.nextInt(colours)]
        val len = 1 + rnd.nextInt(if (rnd.nextInt(4) == 0) 40 else 3)
        for (k in 0 until len) if (i < img.size) img[i++] = c
    }
    return img
}

/** Test-side encoders (independent of the decoders under test). */
internal object Enc {
    fun raw(s: Srv, img: IntArray, iw: Int, r: Rect) {
        for (y in r.y until r.bottom) for (x in r.x until r.right) s.pixel4(img[y * iw + x])
    }

    fun hextile(s: Srv, img: IntArray, iw: Int, r: Rect, rnd: Random) {
        var prevBg: Int? = null
        for (ty in r.y until r.bottom step 16) for (tx in r.x until r.right step 16) {
            val tw = minOf(16, r.right - tx)
            val th = minOf(16, r.bottom - ty)
            val px = (0 until th).flatMap { y -> (0 until tw).map { x -> img[(ty + y) * iw + tx + x] } }
            val bg = px.groupingBy { it }.eachCount().maxBy { it.value }.key
            val others = px.withIndex().filter { it.value != bg }
            val colours = others.map { it.value }.toSet()
            if (others.size > 200 || rnd.nextInt(5) == 0) {
                s.u8(1); raw(s, img, iw, Rect(tx, ty, tw, th)); prevBg = null; continue
            }
            var mask = 0
            val sendBg = prevBg != bg
            if (sendBg) mask = mask or 2
            val mono = colours.size == 1
            if (others.isNotEmpty()) mask = mask or 8 or if (mono) 4 else 16
            s.u8(mask)
            if (sendBg) s.pixel4(bg)
            if (others.isNotEmpty() && mono) s.pixel4(colours.first())
            if (others.isNotEmpty()) {
                s.u8(others.size)
                for ((i, c) in others) {
                    if (!mono) s.pixel4(c)
                    s.u8(((i % tw) shl 4) or (i / tw)); s.u8(0)         // 1x1 sub-rectangles
                }
            }
            prevBg = bg
        }
    }

    /** TRLE/ZRLE tiles; [reuse] allows sub-encodings 127/129 (TRLE only). */
    fun tiles(s: Srv, img: IntArray, iw: Int, r: Rect, size: Int, reuse: Boolean, rnd: Random) {
        var prevPal: List<Int>? = null
        for (ty in r.y until r.bottom step size) for (tx in r.x until r.right step size) {
            val tw = minOf(size, r.right - tx)
            val th = minOf(size, r.bottom - ty)
            val px = (0 until th).flatMap { y -> (0 until tw).map { x -> img[(ty + y) * iw + tx + x] } }
            val pal = px.distinct()
            when {
                pal.size == 1 -> { s.u8(1); s.cpixel(pal[0]); prevPal = null }
                pal.size <= 16 && reuse && pal == prevPal && rnd.nextBoolean() -> {
                    if (rnd.nextBoolean()) { s.u8(127); packed(s, px, tw, th, pal) } else { s.u8(129); paletteRle(s, px, pal) }
                }
                pal.size <= 16 && rnd.nextBoolean() -> {
                    s.u8(pal.size); pal.forEach { s.cpixel(it) }; packed(s, px, tw, th, pal); prevPal = pal
                }
                pal.size <= 127 && rnd.nextBoolean() -> {
                    s.u8(128 + pal.size); pal.forEach { s.cpixel(it) }; paletteRle(s, px, pal); prevPal = pal
                }
                rnd.nextBoolean() -> { s.u8(0); px.forEach { s.cpixel(it) } }
                else -> { s.u8(128); runs(px) { c, n -> s.cpixel(c); runLength(s, n) } }
            }
        }
    }

    private fun packed(s: Srv, px: List<Int>, tw: Int, th: Int, pal: List<Int>) {
        val bits = when { pal.size <= 2 -> 1; pal.size <= 4 -> 2; else -> 4 }
        for (y in 0 until th) {
            var acc = 0; var nb = 0
            for (x in 0 until tw) {
                acc = (acc shl bits) or pal.indexOf(px[y * tw + x]); nb += bits
                if (nb == 8) { s.u8(acc); acc = 0; nb = 0 }
            }
            if (nb > 0) s.u8(acc shl (8 - nb))
        }
    }

    private fun paletteRle(s: Srv, px: List<Int>, pal: List<Int>) = runs(px) { c, n ->
        val i = pal.indexOf(c)
        if (n == 1) s.u8(i) else { s.u8(i or 0x80); runLength(s, n) }
    }

    private fun runs(px: List<Int>, emit: (Int, Int) -> Unit) {
        var i = 0
        while (i < px.size) { var j = i; while (j < px.size && px[j] == px[i]) j++; emit(px[i], j - i); i = j }
    }

    private fun runLength(s: Srv, n: Int) { var left = n - 1; while (left >= 255) { s.u8(255); left -= 255 }; s.u8(left) }
}

/** A persistent deflate stream, flushed per rectangle like a real server. */
internal class Deflate {
    val d = Deflater()
    fun chunk(data: ByteArray): ByteArray {
        d.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) { val n = d.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH); out.write(buf, 0, n); if (n < buf.size) break }
        return out.toByteArray()
    }
}
