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

private fun connected(srv: Srv): Pair<RfbClient, ScriptedTransport> {
    val t = ScriptedTransport(srv.toByteArray())
    val c = RfbClient(t)
    c.handshake()
    return c to t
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

    /** Found by fuzzing (3.11): an RFB 3.3 server that picks VeNCrypt, or any type 3.3 lacks, crashed the client with an NPE. */
    @Test fun rfb33ServerPickingATypeItDoesNotHaveIsRefused() {
        for (type in listOf(SecurityType.VENCRYPT, 5, 16, 0x7FFFFFFF)) {
            val srv = Srv().bytes("RFB 003.003\n".toByteArray()).s32(type).bytes(ByteArray(64))
            val e = assertFailsWith<RfbException> { RfbClient(ScriptedTransport(srv.toByteArray()), password = { "x" }).handshake() }
            assertTrue("security type $type" in e.message!!, e.message)
        }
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
        val sizes = mutableListOf<Int>()
        for (r in rects) {
            val before = srv.out.size()
            srv.update(1).rectHeader(r.x, r.y, r.w, r.h, enc); encode(srv, img, r, rnd)
            sizes += srv.out.size() - before
        }
        val (c, t) = connected(srv)
        for ((i, r) in rects.withIndex()) {
            val u = c.readMessage() as ServerEvent.Update
            assertEquals(ServerEvent.Update(1, false, false, r.area), u.copy(bytes = 0, wireNanos = 0))
            assertEquals(sizes[i].toLong(), u.bytes, "message size on the wire")
            assertTrue(u.wireNanos > 0)
        }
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
        // forwarded (status 4, wayvnc), then the server's own change (reason 0) when the compositor grants it
        srv.update(1).rectHeader(1, 4, 800, 600, Encoding.EXTENDED_DESKTOP_SIZE).u8(1).pad(3).s32(1).u16(0).u16(0).u16(800).u16(600).s32(0)
        srv.update(1).rectHeader(0, 0, 1024, 768, Encoding.EXTENDED_DESKTOP_SIZE).u8(1).pad(3).s32(1).u16(0).u16(0).u16(1024).u16(768).s32(0)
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
        assertEquals(false, (c.readMessage() as ServerEvent.Update).resized)
        assertEquals(DesktopSizeStatus.FORWARDED, c.lastResizeStatus)
        assertTrue((c.readMessage() as ServerEvent.Update).resized)
        assertEquals(1024 to 768, c.fb.width to c.fb.height)
        assertEquals(DesktopSizeStatus.FORWARDED, c.lastResizeStatus)          // a server change is not an answer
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
