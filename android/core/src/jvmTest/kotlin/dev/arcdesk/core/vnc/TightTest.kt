package dev.arcdesk.core.vnc

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A test-side Tight encoder, written from the spec independently of the decoder. */
internal class TightEnc(private val rnd: Random) {
    private val streams = arrayOfNulls<Deflater>(4)
    val used = mutableMapOf<String, Int>()
    private fun use(k: String) { used[k] = (used[k] ?: 0) + 1 }

    fun tpixel(s: Srv, argb: Int) { s.u8((argb ushr 16) and 0xFF).u8((argb ushr 8) and 0xFF).u8(argb and 0xFF) }

    fun compactLength(s: Srv, n: Int) {
        when {
            n < 0x80 -> s.u8(n)
            n < 0x4000 -> s.u8((n and 0x7F) or 0x80).u8(n ushr 7)
            else -> s.u8((n and 0x7F) or 0x80).u8(((n ushr 7) and 0x7F) or 0x80).u8(n ushr 14)
        }
    }

    private fun deflate(i: Int, data: ByteArray): ByteArray {
        val d = streams[i] ?: Deflater().also { streams[i] = it }
        d.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) { val n = d.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH); out.write(buf, 0, n); if (n < buf.size) break }
        return out.toByteArray()
    }

    fun encode(s: Srv, img: IntArray, iw: Int, r: Rect) {
        val px = IntArray(r.w * r.h) { img[(r.y + it / r.w) * iw + r.x + it % r.w] }
        val pal = px.distinct()
        var reset = 0
        for (i in 0..3) if (rnd.nextInt(6) == 0) { reset = reset or (1 shl i); streams[i]?.end(); streams[i] = null }
        if (pal.size == 1 && rnd.nextInt(3) > 0) { s.u8(reset or 0x80); tpixel(s, pal[0]); use("fill"); return }
        val stream = rnd.nextInt(4)
        val filter: Int
        val data: ByteArray
        when {
            pal.size <= 256 && rnd.nextBoolean() -> {
                filter = 1
                data = if (pal.size == 2) {
                    val rowBytes = (r.w + 7) / 8
                    ByteArray(rowBytes * r.h).also { b ->
                        for (y in 0 until r.h) for (x in 0 until r.w)
                            if (pal.indexOf(px[y * r.w + x]) == 1) b[y * rowBytes + x / 8] = (b[y * rowBytes + x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
                    }
                } else ByteArray(px.size) { pal.indexOf(px[it]).toByte() }
                use(if (pal.size == 2) "palette2" else "palette")
            }
            rnd.nextBoolean() -> {
                filter = 2
                data = ByteArray(px.size * 3)
                fun c(x: Int, y: Int, ch: Int) = if (x < 0 || y < 0) 0 else (px[y * r.w + x] ushr (16 - 8 * ch)) and 0xFF
                for (y in 0 until r.h) for (x in 0 until r.w) for (ch in 0..2) {
                    val est = (c(x - 1, y, ch) + c(x, y - 1, ch) - c(x - 1, y - 1, ch)).coerceIn(0, 255)
                    data[(y * r.w + x) * 3 + ch] = (c(x, y, ch) - est).toByte()
                }
                use("gradient")
            }
            else -> {
                filter = 0
                data = ByteArray(px.size * 3) { i -> (px[i / 3] ushr (16 - 8 * (i % 3))).toByte() }
                use("copy")
            }
        }
        val explicit = filter != 0 || rnd.nextBoolean()
        s.u8(reset or (stream shl 4) or (if (explicit) 0x40 else 0))
        if (explicit) s.u8(filter)
        if (filter == 1) { s.u8(pal.size - 1); pal.forEach { tpixel(s, it) } }
        if (data.size < 12) { s.bytes(data); use("uncompressed") } else { val z = deflate(stream, data); compactLength(s, z.size); s.bytes(z) }
    }
}

private fun jpegBytes(img: IntArray, iw: Int, r: Rect, quality: Float = 0.9f): ByteArray {
    val bi = BufferedImage(r.w, r.h, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until r.h) bi.setRGB(0, y, r.w, 1, img, (r.y + y) * iw + r.x, iw)
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    writer.output = ImageIO.createImageOutputStream(out)
    writer.write(null, IIOImage(bi, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality })
    writer.dispose()
    return out.toByteArray()
}

class TightTest {
    private val W = 150
    private val H = 90

    private fun handshake(srv: Srv) = srv.bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.NONE).s32(0).serverInit(W, H)

    /** Images with few colours in runs (palettes, fills) plus smooth gradients (the gradient filter). */
    private fun image(rnd: Random): IntArray {
        val pal = IntArray(rnd.nextInt(1, 9)) { 0xFF000000.toInt() or rnd.nextInt(0x1000000) }
        return IntArray(W * H) { i ->
            val x = i % W; val y = i / W
            if (x > 100) 0xFF000000.toInt() or ((x * 2) shl 16) or ((y * 2) shl 8) or ((x + y) and 0xFF)
            else pal[(x / (1 + rnd.nextInt(6)) + y / 7) % pal.size]
        }
    }

    @Test fun losslessMethodsRoundTrip() {
        val total = mutableMapOf<String, Int>()
        repeat(12) { seed ->
            val rnd = Random(seed)
            val img = image(rnd)
            val enc = TightEnc(rnd)
            val rects = listOf(Rect(0, 0, W, H), Rect(3, 5, 17, 33), Rect(W - 1, H - 1, 1, 1), Rect(0, 0, 2, 2),
                               Rect(101, 0, 49, 90), Rect(10, 70, 129, 20), Rect(20, 20, 9, 1))
            val srv = handshake(Srv())
            srv.update(rects.size)
            for (r in rects) { srv.rectHeader(r.x, r.y, r.w, r.h, Encoding.TIGHT); enc.encode(srv, img, W, r) }
            val t = ScriptedTransport(srv.toByteArray())
            val c = RfbClient(t).also { it.handshake() }
            c.readMessage()
            for (i in img.indices) if (c.fb.pixels[i] != img[i]) throw AssertionError("seed $seed: pixel ${i % W},${i / W} differs (${enc.used})")
            assertTrue(t.consumedAll)
            enc.used.forEach { (k, v) -> total[k] = (total[k] ?: 0) + v }
            c.close()
        }
        for (k in listOf("fill", "copy", "palette", "palette2", "gradient", "uncompressed")) assertTrue((total[k] ?: 0) > 0, "method $k never exercised: $total")
    }

    @Test fun jpegGoesThroughTheJpegDecoder() {
        val rnd = Random(7)
        val img = image(rnd)
        val r = Rect(30, 10, 100, 64)
        val jpg = jpegBytes(img, W, r)
        val enc = TightEnc(rnd)
        val srv = handshake(Srv()).update(1).rectHeader(r.x, r.y, r.w, r.h, Encoding.TIGHT).u8(0x90)
        enc.compactLength(srv, jpg.size); srv.bytes(jpg)
        val c = RfbClient(ScriptedTransport(srv.toByteArray()), jpeg = ImageIoJpegDecoder, jpegQuality = 8).also { it.handshake() }
        c.readMessage()
        val want = ImageIO.read(ByteArrayInputStream(jpg))
        for (y in 0 until r.h) for (x in 0 until r.w)
            assertEquals(want.getRGB(x, y) or (0xFF shl 24), c.fb.pixel(r.x + x, r.y + y), "pixel $x,$y")
        assertEquals(1L, c.tightStats["jpeg"])
        // without a JPEG decoder the client never offers a quality level, so JPEG is a protocol error
        val noJpeg = RfbClient(ScriptedTransport(srv.toByteArray())).also { it.handshake() }
        assertTrue("JPEG" in assertFailsWith<RfbException> { noJpeg.readMessage() }.message!!)
    }

    @Test fun offeredEncodingsFollowTheSettings() {
        fun offered(c: RfbClient, t: ScriptedTransport): List<Int> {
            val b = t.sent.toByteArray()
            val at = 12 + 1 + 1 + 20                                 // version, security, ClientInit, SetPixelFormat
            val n = ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
            return (0 until n).map { i -> java.nio.ByteBuffer.wrap(b, at + 4 + 4 * i, 4).int }
        }
        val t1 = ScriptedTransport(handshake(Srv()).toByteArray())
        val c1 = RfbClient(t1, jpegQuality = 5).also { it.handshake() }               // no decoder: no quality level
        val o1 = offered(c1, t1)
        assertTrue(Encoding.TIGHT in o1 && Encoding.FENCE in o1 && Encoding.CONTINUOUS_UPDATES in o1)
        assertTrue(o1.none { it in Encoding.QUALITY_LEVEL_0..Encoding.QUALITY_LEVEL_0 + 9 })
        val t2 = ScriptedTransport(handshake(Srv()).toByteArray())
        val c2 = RfbClient(t2, preferred = listOf(Encoding.TIGHT), jpeg = ImageIoJpegDecoder, jpegQuality = 5, compressLevel = 9, offerContinuousUpdates = false).also { it.handshake() }
        val o2 = offered(c2, t2)
        assertEquals(Encoding.TIGHT, o2.first())
        assertTrue(Encoding.QUALITY_LEVEL_0 + 5 in o2 && Encoding.COMPRESS_LEVEL_0 + 9 in o2 && Encoding.FENCE !in o2)
        t2.sent.reset()
        c2.configureEncodings(jpegQuality = 2)
        val b = t2.sent.toByteArray()
        assertEquals(2, b[0].toInt())
        assertTrue(java.nio.ByteBuffer.wrap(b, 4, b.size - 4).let { bb -> (0 until (b.size - 4) / 4).map { bb.int } }.contains(Encoding.QUALITY_LEVEL_0 + 2))
    }

    @Test fun hostileTightData() {
        fun bad(build: Srv.() -> Unit) {
            val srv = handshake(Srv()).update(1).apply(build)
            val c = RfbClient(ScriptedTransport(srv.toByteArray()), jpeg = ImageIoJpegDecoder, jpegQuality = 5).also { it.handshake() }
            assertFailsWith<RfbException> { c.readMessage() }
        }
        bad { rectHeader(0, 0, 4, 1, Encoding.TIGHT).u8(0x40).u8(1).u8(2).bytes(ByteArray(9)).bytes(byteArrayOf(0, 1, 2, 9)) }   // index 9 of 3
        bad { rectHeader(0, 0, 4, 4, Encoding.TIGHT).u8(0x40).u8(7) }                                                       // unknown filter
        bad { rectHeader(0, 0, 4, 4, Encoding.TIGHT).u8(0xA0) }                                                             // PNG
        bad { rectHeader(0, 0, 4, 4, Encoding.TIGHT).u8(0xB0) }                                                             // invalid type
        bad { rectHeader(0, 0, 4, 4, Encoding.TIGHT).u8(0x90).u8(3).bytes(byteArrayOf(1, 2, 3)) }                           // not a JPEG
        bad { rectHeader(0, 0, 8, 8, Encoding.TIGHT).u8(0x00).u8(10).bytes(ByteArray(10) { 7 }) }                           // not zlib
        bad { rectHeader(0, 0, 8, 8, Encoding.TIGHT).u8(0x90).also { s -> TightEnc(Random(1)).compactLength(s, 100) } }      // truncated
        bad { rectHeader(140, 0, 20, 4, Encoding.TIGHT).u8(0x80).u8(1).u8(2).u8(3) }                                        // outside
    }

    @Test fun fencesAreAnsweredAndPingsTimed() {
        val ping = "ADpg".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1)
        val srv = handshake(Srv())
            .u8(150)                                                               // continuous updates supported
            .u8(248).pad(3).s32(0x80000003.toInt()).u8(3).bytes(byteArrayOf(9, 8, 7))   // request + BlockBefore + BlockAfter
            .u8(248).pad(3).s32(0x80000004.toInt()).u8(0)                          // request + SyncNext (cleared in the answer)
            .u8(248).pad(3).s32(0).u8(ping.size).bytes(ping)                       // echo of our ping
            .u8(150)                                                               // continuous updates stopped
        val t = ScriptedTransport(srv.toByteArray())
        val c = RfbClient(t).also { it.handshake() }
        assertEquals(ServerEvent.EndOfContinuousUpdates, c.readMessage())
        assertTrue(c.continuousUpdatesSupported)
        t.sent.reset()
        c.enableContinuousUpdates()
        assertTrue(c.continuousUpdatesActive)
        c.pingFence()
        c.readMessage(); c.readMessage()
        val sent = t.sent.toByteArray().map { it.toInt() and 0xFF }
        assertEquals(listOf(150, 1, 0, 0, 0, 0, 0, W, 0, H), sent.subList(0, 10))
        assertEquals(listOf(248, 0, 0, 0, 0x80, 0, 0, 0, 12) + ping.map { it.toInt() and 0xFF }, sent.subList(10, 31))
        assertEquals(listOf(248, 0, 0, 0, 0, 0, 0, 3, 3, 9, 8, 7), sent.subList(31, 43))
        assertEquals(listOf(248, 0, 0, 0, 0, 0, 0, 0, 0), sent.subList(43, 52))
        assertEquals(2L, c.fencesAnswered)
        assertEquals(null, c.lastRttMs)
        c.readMessage()
        assertTrue(c.lastRttMs != null && c.lastRttMs!! >= 0.0)
        assertEquals(ServerEvent.EndOfContinuousUpdates, c.readMessage())
        assertTrue(!c.continuousUpdatesActive)
        assertTrue(t.consumedAll)
    }
}
