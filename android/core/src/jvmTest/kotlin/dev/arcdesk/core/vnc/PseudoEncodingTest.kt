package dev.arcdesk.core.vnc

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** XCursor, Cursor With Alpha, QEMU extended key events and the extended clipboard (plan 3.6, 3.8). */
class PseudoEncodingTest {
    private val ec = ExtendedClipboard

    /** A client after the handshake; [after] is what the server sends next. */
    private fun session(after: Srv.() -> Unit): Pair<RfbClient, ScriptedTransport> {
        val t = ScriptedTransport(Srv().handshake38None(16, 16).apply(after).toByteArray())
        val c = RfbClient(t)
        c.handshake()
        t.sent.reset()
        return c to t
    }

    private fun Srv.clip(flags: Long, body: ByteArray = ByteArray(0)) = u8(3).pad(3).s32(-(4 + body.size)).s32(flags.toInt()).bytes(body)

    /** The server's provide, as TigerVNC writes it: a zlib stream that is sync-flushed, not finished. */
    private fun tigerProvide(text: String): ByteArray {
        val utf8 = ec.wireText(text)
        val raw = Srv().s32(utf8.size).bytes(utf8).toByteArray()
        val d = Deflater()
        d.setInput(raw)
        val out = ByteArray(raw.size + 64)
        val n = d.deflate(out, 0, out.size, Deflater.SYNC_FLUSH)
        d.end()
        return out.copyOf(n)
    }

    /** Text in one of the client's provide messages ([m] starts at the message type). */
    private fun clientProvideText(m: ByteArray): String? {
        val i = DataInputStream(m.inputStream())
        assertEquals(6, i.read())
        i.skip(3)
        val len = -i.readInt()
        val flags = i.readInt().toLong() and 0xFFFFFFFFL
        assertEquals(ec.PROVIDE, flags and 0xFF000000L)
        if (flags and ec.TEXT == 0L) return null
        val inf = Inflater()
        inf.setInput(m, 12, len - 4)
        val out = ByteArray(1 shl 20)
        val n = inf.inflate(out)
        assertTrue(inf.finished(), "the client's zlib stream is finished")
        inf.end()
        val d = DataInputStream(out.inputStream(0, n))
        val size = d.readInt()
        val b = ByteArray(size).also { d.readFully(it) }
        assertEquals(0, b.last().toInt(), "terminating NUL")
        return ec.textFromWire(b)
    }

    @Test fun xCursorUsesTheBitmapForColourAndTheMaskForShape() {
        // 10x2: rows are 2 bytes; pixel 0 primary, pixel 1 secondary, pixel 9 primary, everything else masked out
        val (c, _) = session {
            update(2).rectHeader(1, 1, 10, 2, Encoding.X_CURSOR)
                .u8(0x11).u8(0x22).u8(0x33).u8(0x44).u8(0x55).u8(0x66)
                .u8(0b10000000).u8(0b01000000).u8(0).u8(0)          // bitmap
                .u8(0b11000000).u8(0b01000000).u8(0).u8(0)          // mask
                .rectHeader(0, 0, 0, 0, Encoding.X_CURSOR)          // an empty cursor has no data at all
        }
        c.readMessage()
        assertNull(c.fb.cursor)
        val (c2, _) = session {
            update(1).rectHeader(1, 1, 10, 2, Encoding.X_CURSOR)
                .u8(0x11).u8(0x22).u8(0x33).u8(0x44).u8(0x55).u8(0x66)
                .u8(0b10000000).u8(0b01000000).u8(0).u8(0)
                .u8(0b11000000).u8(0b01000000).u8(0).u8(0)
        }
        c2.readMessage()
        val s = c2.fb.cursor!!
        assertEquals(listOf(10, 2, 1, 1), listOf(s.w, s.h, s.hotX, s.hotY))
        val want = IntArray(20)
        want[0] = 0xFF112233.toInt(); want[1] = 0xFF445566.toInt(); want[9] = 0xFF112233.toInt()
        assertContentEquals(want, s.argb)
    }

    @Test fun cursorWithAlphaIsUnPremultiplied() {
        val (c, _) = session {
            update(1).rectHeader(0, 0, 3, 1, Encoding.CURSOR_WITH_ALPHA).s32(Encoding.RAW)
                .u8(128).u8(64).u8(0).u8(128)        // half transparent orange, pre-multiplied
                .u8(0).u8(0).u8(0).u8(0)             // transparent
                .u8(10).u8(20).u8(30).u8(255)        // opaque
        }
        c.readMessage()
        assertContentEquals(intArrayOf(0x80FF8000.toInt(), 0, 0xFF0A141E.toInt()), c.fb.cursor!!.argb)
        val (bad, _) = session { update(1).rectHeader(0, 0, 1, 1, Encoding.CURSOR_WITH_ALPHA).s32(Encoding.ZRLE).s32(0) }
        assertFailsWith<RfbException> { bad.readMessage() }
    }

    @Test fun scancodesOnlyAfterTheServerConfirmsThem() {
        val (c, t) = session { update(1).rectHeader(0, 0, 0, 0, Encoding.QEMU_EXTENDED_KEY) }
        c.keyScancode(0x61, 0x1e, true)                                  // not yet confirmed: a KeyEvent
        assertContentEquals(byteArrayOf(4, 1, 0, 0, 0, 0, 0, 0x61), t.sent.toByteArray())
        c.readMessage()
        assertTrue(c.qemuKeysSupported)
        t.sent.reset()
        c.keyScancode(0xff53, 0xcd, false)                               // Right arrow released (the spec's example)
        assertContentEquals(byteArrayOf(-1, 0, 0, 0, 0, 0, -1, 0x53, 0, 0, 0, -0x33), t.sent.toByteArray())
        t.sent.reset()
        c.keyScancode(0x61, 0, true)                                     // unknown scancode: a KeyEvent
        assertEquals(4, t.sent.toByteArray()[0].toInt())
    }

    @Test fun xtScancodeTable() {
        assertEquals(0x1e, XtScancode.fromEvdev(30))       // A
        assertEquals(0xcd, XtScancode.fromEvdev(106))      // Right: 0xE0 0x4D
        assertEquals(0x54, XtScancode.fromEvdev(99))       // Print Screen, as the spec asks
        assertEquals(0xc6, XtScancode.fromEvdev(119))      // Pause, as the spec asks
        assertEquals(0, XtScancode.fromEvdev(0))
        assertEquals(0, XtScancode.fromEvdev(240))         // KEY_UNKNOWN
        val xt = XtScancode.knownEvdev.map { XtScancode.fromEvdev(it) }
        assertEquals(xt.size, xt.toSet().size, "two evdev codes share a scancode")
        assertTrue(xt.all { it in 1..0xff })
    }

    @Test fun extendedClipboardConversation() {
        val serverCaps = ec.CAPS or ec.TEXT or ec.REQUEST or ec.PEEK or ec.NOTIFY or ec.PROVIDE
        val (c, t) = session {
            clip(serverCaps, Srv().s32(0).toByteArray())                     // TigerVNC: everything goes by notify
            clip(ec.NOTIFY or ec.TEXT)                                       // the server's clipboard changed
            clip(ec.PROVIDE or ec.TEXT, tigerProvide("héllo ✓ 🎉\nworld"))   // the text it was asked for
            clip(ec.REQUEST or ec.TEXT)                                      // the server wants ours
            clip(ec.PEEK)
        }
        // caps: the client answers with its own
        assertEquals(ServerEvent.ClipboardAction(serverCaps), c.readMessage())
        assertContentEquals(ec.capsMessage(), t.sent.toByteArray()); t.sent.reset()
        assertEquals(0L, c.clipboardMaxText)
        // notify: the client asks for the text
        c.readMessage()
        assertContentEquals(ec.actionMessage(ec.REQUEST or ec.TEXT), t.sent.toByteArray()); t.sent.reset()
        // provide: UTF-8 with CR LF and a NUL becomes a plain string
        assertEquals(ServerEvent.CutText("héllo ✓ 🎉\nworld"), c.readMessage())
        // the app sets the clipboard: the server takes nothing unsolicited, so only notify goes out
        c.cutText("from the phone ✓\nline 2")
        assertContentEquals(ec.actionMessage(ec.NOTIFY or ec.TEXT), t.sent.toByteArray()); t.sent.reset()
        // request: the client provides it
        c.readMessage()
        assertEquals("from the phone ✓\nline 2", clientProvideText(t.sent.toByteArray())); t.sent.reset()
        // peek: the client says it has text
        c.readMessage()
        assertContentEquals(ec.actionMessage(ec.NOTIFY or ec.TEXT), t.sent.toByteArray())
    }

    @Test fun clipboardTextGoesTheWayEachServerTakesIt() {
        fun sentBy(caps: Long?, maxText: Int): ByteArray {
            val (c, t) = session { if (caps != null) clip(caps, Srv().s32(maxText).toByteArray()) }
            if (caps != null) { c.readMessage(); t.sent.reset() }
            c.cutText("café ✓")
            return t.sent.toByteArray()
        }
        val legacy = Srv().u8(6).pad(3).s32(6).bytes("café ?".toByteArray(Charsets.ISO_8859_1)).toByteArray()
        // no extended clipboard: Latin-1, with ? for the rest
        assertContentEquals(legacy, sentBy(null, 0))
        // TigerVNC (notify, nothing unsolicited): notify only
        val tiger = ec.CAPS or ec.TEXT or ec.REQUEST or ec.PEEK or ec.NOTIFY or ec.PROVIDE
        assertContentEquals(ec.actionMessage(ec.NOTIFY or ec.TEXT), sentBy(tiger, 0))
        // a server that takes text unsolicited: provide only
        assertEquals("café ✓", clientProvideText(sentBy(tiger, 1 shl 20)))
        // libvncserver (no notify, 1 MiB): legacy first, then provide
        val libvnc = ec.CAPS or ec.TEXT or ec.REQUEST or ec.PEEK or ec.PROVIDE
        val both = sentBy(libvnc, 1 shl 20)
        assertContentEquals(legacy, both.copyOf(legacy.size))
        assertEquals("café ✓", clientProvideText(both.copyOfRange(legacy.size, both.size)))
    }

    @Test fun oversizedOrTruncatedClipboardDataIsAProtocolError() {
        val caps = Srv().clip(ec.CAPS or ec.TEXT or ec.NOTIFY or ec.PROVIDE, Srv().s32(0).toByteArray())
        // a size field larger than the limit (the data never has to exist)
        val huge = Srv().s32(RfbLimits.MAX_CUT_TEXT + 1).toByteArray()
        val (c1, _) = session { bytes(caps.toByteArray()); clip(ec.PROVIDE or ec.TEXT, ec.zlibStored(huge)) }
        c1.readMessage()
        assertFailsWith<RfbException> { c1.readMessage() }
        // a size field promising more than the stream holds
        val short = Srv().s32(100).bytes("abc".toByteArray()).toByteArray()
        val (c2, _) = session { bytes(caps.toByteArray()); clip(ec.PROVIDE or ec.TEXT, ec.zlibStored(short)) }
        c2.readMessage()
        assertFailsWith<RfbException> { c2.readMessage() }
        // caps without its size array
        val (c3, _) = session { clip(ec.CAPS or ec.TEXT or ec.RTF) }
        assertFailsWith<RfbException> { c3.readMessage() }
    }

    @Test fun storedZlibStreamsInflateExactly() {
        for (size in listOf(0, 1, 65535, 65536, 200_001)) {
            val data = Random(size).nextBytes(size)
            val z = ec.zlibStored(data)
            val inf = Inflater()
            inf.setInput(z)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(65536)
            while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && inf.needsInput()) break; out.write(buf, 0, n) }
            assertTrue(inf.finished(), "size $size: stream not finished")
            assertEquals(0, inf.remaining, "size $size: trailing bytes")
            inf.end()
            assertContentEquals(data, out.toByteArray(), "size $size")
        }
    }
}
