package dev.arcdesk.core.vnc

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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

private fun connected(srv: Srv): Pair<RfbClient, ScriptedTransport> {
    val t = ScriptedTransport(srv.toByteArray())
    val c = RfbClient(t)
    c.handshake()
    return c to t
}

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

class DesTest {
    @Test fun textbookVector() {
        val ct = Des.encryptBlock(hex("133457799BBCDFF1"), hex("0123456789ABCDEF"))
        assertContentEquals(hex("85E813540F0AB405"), ct)
    }

    @Test fun matchesJavaxCrypto() {
        val rnd = Random(3)
        repeat(500) {
            val key = rnd.nextBytes(8)
            val block = rnd.nextBytes(8)
            val c = Cipher.getInstance("DES/ECB/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "DES"))
            assertContentEquals(c.doFinal(block), Des.encryptBlock(key, block))
        }
    }

    @Test fun vncResponseUsesBitReversedPasswordBytes() {
        val challenge = Random(9).nextBytes(16)
        val key = "secret12".toByteArray().map { b -> Integer.reverse(b.toInt() and 0xFF).ushr(24).toByte() }.toByteArray()
        val c = Cipher.getInstance("DES/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "DES"))
        assertContentEquals(c.doFinal(challenge), Des.vncResponse("secret123456", challenge))   // truncated to 8
        assertEquals(16, Des.vncResponse("", challenge).size)
    }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

class HandshakeTest {
    @Test fun rfb38NoneAndInitialMessages() {
        val (c, t) = connected(Srv().handshake38None(640, 480))
        assertEquals(8, c.minor)
        assertEquals(SecurityType.NONE, c.securityType)
        assertEquals("test desktop", c.desktopName)
        assertEquals(640, c.fb.width)
        assertEquals(listOf(RemoteScreen(0, 0, 0, 640, 480)), c.fb.screens)
        val sent = t.sent.toByteArray()
        assertEquals("RFB 003.008\n", String(sent, 0, 12))
        assertEquals(SecurityType.NONE.toByte(), sent[12])
        assertEquals(1.toByte(), sent[13])                                     // shared
        assertEquals(0.toByte(), sent[14])                                     // SetPixelFormat
        assertEquals(32.toByte(), sent[18])                                    // 32 bpp
        assertEquals(2.toByte(), sent[34])                                     // SetEncodings
        assertTrue(t.consumedAll)
    }

    @Test fun rfb33VncAuthentication() {
        val challenge = Random(1).nextBytes(16)
        val srv = Srv().bytes("RFB 003.003\n".toByteArray()).s32(SecurityType.VNC_AUTH).bytes(challenge).s32(0).serverInit(8, 8)
        val t = ScriptedTransport(srv.toByteArray())
        val c = RfbClient(t, password = { "hunter2" })
        c.handshake()
        assertEquals(3, c.minor)
        val sent = t.sent.toByteArray()
        assertEquals("RFB 003.003\n", String(sent, 0, 12))
        assertContentEquals(Des.vncResponse("hunter2", challenge), sent.copyOfRange(12, 28))
    }

    @Test fun failuresCarryTheServersReason() {
        val bad = Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.VNC_AUTH).bytes(ByteArray(16)).s32(1).str("wrong password")
        val e = assertFailsWith<RfbException> { RfbClient(ScriptedTransport(bad.toByteArray()), password = { "x" }).handshake() }
        assertTrue("wrong password" in e.message!!, e.message)
        val refused = Srv().bytes("RFB 003.007\n".toByteArray()).u8(0).str("too many connections")
        assertTrue("too many connections" in assertFailsWith<RfbException> { RfbClient(ScriptedTransport(refused.toByteArray())).handshake() }.message!!)
        val noPw = Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.VNC_AUTH).bytes(ByteArray(16))
        assertTrue("password" in assertFailsWith<RfbException> { RfbClient(ScriptedTransport(noPw.toByteArray())).handshake() }.message!!)
        val onlyArd = Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.ARD)
        assertTrue("no supported security type" in assertFailsWith<RfbException> { RfbClient(ScriptedTransport(onlyArd.toByteArray())).handshake() }.message!!)
        assertFailsWith<RfbException> { RfbClient(ScriptedTransport("HTTP/1.1 200\n".toByteArray())).handshake() }
    }

    @Test fun versionMapping() {
        for ((v, want) in listOf("003.889" to 8, "004.001" to 8, "003.007" to 7, "003.005" to 3, "003.003" to 3)) {
            val srv = Srv().bytes("RFB $v\n".toByteArray())
            if (want == 3) srv.s32(SecurityType.NONE) else srv.u8(1).u8(SecurityType.NONE)
            if (want == 8) srv.s32(0)
            srv.serverInit(4, 4)
            val t = ScriptedTransport(srv.toByteArray())
            val c = RfbClient(t).also { it.handshake() }
            assertEquals(want, c.minor, v)
            assertEquals("RFB 003.00$want\n", String(t.sent.toByteArray(), 0, 12))
        }
    }
}

class DecoderTest {
    private val W = 150
    private val H = 90

    /** Draws [img] into a fresh client using [encode] for a set of awkward rectangles; checks every pixel. */
    private fun roundTrip(enc: Int, seed: Int, encode: (Srv, IntArray, Rect, Random) -> Unit) {
        val rnd = Random(seed)
        val img = image(W, H, rnd)
        val rects = listOf(Rect(0, 0, W, H), Rect(3, 5, 17, 33), Rect(W - 1, H - 1, 1, 1), Rect(40, 10, 64, 64), Rect(10, 70, 129, 20))
        val srv = Srv().handshake38None(W, H)
        for (r in rects) { srv.update(1).rectHeader(r.x, r.y, r.w, r.h, enc); encode(srv, img, r, rnd) }
        val (c, t) = connected(srv)
        for (r in rects) assertEquals(ServerEvent.Update(1, false, false, r.area), c.readMessage())
        for (i in img.indices) if (c.fb.pixels[i] != img[i]) throw AssertionError("${Encoding.name(enc)} seed $seed: pixel ${i % W},${i / W} differs")
        assertTrue(t.consumedAll)
        assertEquals(Rect(0, 0, W, H), c.fb.takeDirty().reduce { a, b -> a.union(b) })
    }

    @Test fun raw() = roundTrip(Encoding.RAW, 1) { s, img, r, _ -> Enc.raw(s, img, W, r) }

    @Test fun hextile() = repeat(5) { seed -> roundTrip(Encoding.HEXTILE, seed) { s, img, r, rnd -> Enc.hextile(s, img, W, r, rnd) } }

    @Test fun trle() = repeat(5) { seed -> roundTrip(Encoding.TRLE, seed) { s, img, r, rnd -> Enc.tiles(s, img, W, r, 16, true, rnd) } }

    @Test fun zrleKeepsOneZlibStreamAcrossRectangles() {
        repeat(5) { seed ->
            val z = Deflate()
            roundTrip(Encoding.ZRLE, seed) { s, img, r, rnd ->
                val inner = Srv(); Enc.tiles(inner, img, W, r, 64, false, rnd)
                val comp = z.chunk(inner.toByteArray())
                s.s32(comp.size).bytes(comp)
            }
        }
    }

    @Test fun zlib() {
        val z = Deflate()
        roundTrip(Encoding.ZLIB, 4) { s, img, r, _ ->
            val inner = Srv(); Enc.raw(inner, img, W, r)
            val comp = z.chunk(inner.toByteArray())
            s.s32(comp.size).bytes(comp)
        }
    }

    @Test fun copyRectHandlesOverlap() {
        val rnd = Random(5)
        val img = image(W, H, rnd)
        val srv = Srv().handshake38None(W, H)
        srv.update(3)
            .rectHeader(0, 0, W, H, Encoding.RAW).also { Enc.raw(it, img, W, Rect(0, 0, W, H)) }
            .rectHeader(10, 12, 50, 40, Encoding.COPY_RECT).u16(5).u16(4)      // overlapping, down and right
            .rectHeader(0, 0, 30, 30, Encoding.COPY_RECT).u16(3).u16(2)        // overlapping, up and left
        val (c, _) = connected(srv)
        c.readMessage()
        val want = img.copyOf()
        fun copy(sx: Int, sy: Int, d: Rect) {
            val src = (0 until d.h).map { y -> (0 until d.w).map { x -> want[(sy + y) * W + sx + x] } }
            for (y in 0 until d.h) for (x in 0 until d.w) want[(d.y + y) * W + d.x + x] = src[y][x]
        }
        copy(5, 4, Rect(10, 12, 50, 40)); copy(3, 2, Rect(0, 0, 30, 30))
        assertContentEquals(want, c.fb.pixels)
    }

    @Test fun pseudoEncodings() {
        val srv = Srv().handshake38None(100, 50)
        // cursor 3x2 with hotspot (1,1): mask 101 / 010
        srv.update(0xFFFF)
            .rectHeader(1, 1, 3, 2, Encoding.CURSOR).also { s -> repeat(6) { s.pixel4(0xFF112233.toInt()) } }.u8(0b10100000).u8(0b01000000)
            .rectHeader(0, 0, 0, 0, Encoding.DESKTOP_NAME).str("renamed")
            .rectHeader(0, 0, 5760, 1080, Encoding.EXTENDED_DESKTOP_SIZE).u8(3).pad(3)
            .also { s -> for (i in 0 until 3) s.s32(i + 1).u16(i * 1920).u16(0).u16(1920).u16(1080).s32(0) }
            .rectHeader(0, 0, 0, 0, Encoding.LAST_RECT)
        srv.update(1).rectHeader(0, 0, 800, 600, Encoding.DESKTOP_SIZE)
        // a refused SetDesktopSize (reason 1 = this client, status 3 = invalid layout)
        srv.update(1).rectHeader(1, 3, 800, 600, Encoding.EXTENDED_DESKTOP_SIZE).u8(1).pad(3).s32(1).u16(0).u16(0).u16(800).u16(600).s32(0)
        val (c, t) = connected(srv)
        val e1 = c.readMessage() as ServerEvent.Update
        assertTrue(e1.resized && e1.cursorChanged)
        assertEquals("renamed", c.desktopName)
        assertEquals(5760, c.fb.width)
        assertEquals(listOf(0, 1920, 3840), c.fb.screens.map { it.x })
        val cur = c.fb.cursor!!
        assertEquals(listOf(0xFF112233.toInt(), 0, 0xFF112233.toInt(), 0, 0xFF112233.toInt(), 0), cur.argb.toList())
        assertEquals(1, cur.hotX)
        assertTrue((c.readMessage() as ServerEvent.Update).resized)
        assertEquals(listOf(RemoteScreen(0, 0, 0, 800, 600)), c.fb.screens)
        assertEquals(false, (c.readMessage() as ServerEvent.Update).resized)
        assertEquals(DesktopSizeStatus.INVALID_LAYOUT, c.lastResizeStatus)
        assertTrue(Encoding.EXTENDED_DESKTOP_SIZE in c.serverSupports)
        assertTrue(t.consumedAll)
    }

    @Test fun otherServerMessages() {
        val srv = Srv().handshake38None()
            .u8(2)                                                         // bell
            .u8(3).pad(3).s32(5).bytes(byteArrayOf(0x68, 0x69, 0x20, 0xE9.toByte(), 0x21))   // "hi é!" in Latin-1
            .u8(248).pad(3).s32(1).u8(2).u8(7).u8(9)                      // fence
            .u8(150)                                                       // end of continuous updates
            .u8(1).pad(1).u16(0).u16(2).pad(12)                            // colour map entries
        val (c, _) = connected(srv)
        assertEquals(ServerEvent.Bell, c.readMessage())
        assertEquals(ServerEvent.CutText("hi é!"), c.readMessage())
        val f = c.readMessage() as ServerEvent.Fence
        assertEquals(1L, f.flags); assertContentEquals(byteArrayOf(7, 9), f.payload)
        assertEquals(ServerEvent.EndOfContinuousUpdates, c.readMessage())
        assertEquals(ServerEvent.ColourMap, c.readMessage())
    }

    @Test fun hostileDataIsRejectedNotCrashing() {
        fun bad(build: Srv.() -> Unit): RfbException {
            val srv = Srv().handshake38None(64, 48).apply(build)
            val (c, _) = connected(srv)
            return assertFailsWith<RfbException> { c.readMessage() }
        }
        bad { update(1).rectHeader(60, 0, 10, 10, Encoding.RAW) }                                          // outside
        bad { update(1).rectHeader(0, 0, 16, 16, Encoding.HEXTILE).u8(2 or 8).pixel4(0).u8(1).u8(0xF0).u8(0x10) }  // subrect past tile
        bad { update(1).rectHeader(0, 0, 16, 16, Encoding.HEXTILE).u8(8).u8(0) }                           // no background yet
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.TRLE).u8(130).cpixel(0).cpixel(1).u8(5) }        // palette index 5 of 2
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.TRLE).u8(128).cpixel(0).u8(255).u8(255).u8(0) }   // run past tile
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.TRLE).u8(127) }                                    // reuse with no palette
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.TRLE).u8(50) }                                     // unused sub-encoding
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.ZRLE).s32(Int.MAX_VALUE) }                         // absurd length
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.ZRLE).s32(4).bytes(byteArrayOf(1, 2, 3, 4)) }      // not zlib
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.TIGHT) }                                           // not offered
        bad { update(1).rectHeader(0, 0, 60000, 60000, Encoding.DESKTOP_SIZE) }                            // huge
        bad { update(1).rectHeader(0, 0, 4, 4, Encoding.CURSOR) }                                          // truncated
        bad { u8(99) }                                                                                     // unknown message
    }

    @Test fun clientMessages() {
        val (c, t) = connected(Srv().handshake38None(100, 100))
        t.sent.reset()
        c.pointer(250, -3, 0b101)
        c.key(0xFF0D, true)
        c.cutText("héllo €")
        c.setDesktopSize(3840, 1080, listOf(RemoteScreen(1, 0, 0, 1920, 1080), RemoteScreen(2, 1920, 0, 1920, 1080)))
        c.requestUpdate(incremental = false)
        val b = t.sent.toByteArray().map { it.toInt() and 0xFF }
        assertEquals(listOf(5, 5, 0, 99, 0, 0), b.subList(0, 6))                         // clamped to 99,0
        assertEquals(listOf(4, 1, 0, 0, 0, 0, 0xFF, 0x0D), b.subList(6, 14))
        assertEquals(listOf(6, 0, 0, 0, 0, 0, 0, 7, 'h'.code, 0xE9, 'l'.code, 'l'.code, 'o'.code, ' '.code, '?'.code), b.subList(14, 29))
        assertEquals(listOf(251, 0, 0x0F, 0x00, 0x04, 0x38, 2, 0), b.subList(29, 37))
        assertEquals(37 + 2 * 16, b.size - 10)
        assertEquals(listOf(3, 0, 0, 0, 0, 0, 0, 100, 0, 100), b.takeLast(10))
    }
}
