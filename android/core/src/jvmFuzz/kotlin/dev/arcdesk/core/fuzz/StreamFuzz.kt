package dev.arcdesk.core.fuzz

import com.code_intelligence.jazzer.junit.FuzzTest
import dev.arcdesk.core.term.TermFixtures
import dev.arcdesk.core.term.TermLayout
import dev.arcdesk.core.term.TermSizing
import dev.arcdesk.core.term.TermView
import dev.arcdesk.core.term.Terminal
import dev.arcdesk.core.vnc.Deflate
import dev.arcdesk.core.vnc.Enc
import dev.arcdesk.core.vnc.Encoding
import dev.arcdesk.core.vnc.ExtendedClipboard
import dev.arcdesk.core.vnc.Rect
import dev.arcdesk.core.vnc.ReplayTransport
import dev.arcdesk.core.vnc.RfbClient
import dev.arcdesk.core.vnc.RfbException
import dev.arcdesk.core.vnc.SecurityType
import dev.arcdesk.core.vnc.Srv
import dev.arcdesk.core.vnc.TightEnc
import dev.arcdesk.core.vnc.handshake38None
import dev.arcdesk.core.vnc.image
import org.junit.jupiter.params.provider.MethodSource
import java.util.stream.Stream
import kotlin.random.Random

/**
 * Coverage-guided fuzzing of the RFB message parser and the terminal (execution plan 3.11). Both
 * read bytes from a remote machine that is not trusted: the client may only ever throw RfbException,
 * and the terminal must never throw at all.
 */
class StreamFuzz {
    /** Server messages after a fixed handshake (RFB 3.8, no security, 64×48): updates in every encoding, cut text, bells, colour maps, clipboard. */
    @MethodSource("messageSeeds") @FuzzTest(maxDuration = DecoderFuzz.MAX_DURATION, maxExecutions = DecoderFuzz.RUNS)
    fun messages(input: ByteArray) = session(HANDSHAKE + input)

    /** The whole session from the first byte: version, security types, VNC authentication, ServerInit. */
    @MethodSource("handshakeSeeds") @FuzzTest(maxDuration = DecoderFuzz.MAX_DURATION, maxExecutions = DecoderFuzz.RUNS)
    fun handshake(input: ByteArray) = session(input)

    /**
     * The terminal: the first two bytes are the size, then the stream, in which 0xFF (never valid
     * UTF-8, so never in real output) followed by two bytes resizes, up to 16 times. After every
     * piece the cursor and lines must be in bounds; at the end the screen is laid out for the glasses.
     */
    @MethodSource("terminalSeeds") @FuzzTest(maxDuration = DecoderFuzz.MAX_DURATION, maxExecutions = DecoderFuzz.RUNS)
    fun terminal(input: ByteArray) {
        if (input.size < 2) return
        val t = Terminal(1 + input[0].u % 120, 1 + input[1].u % 50, scrollbackLimit = 200)
        var start = 2
        var i = 2
        var resizes = 0
        fun piece(end: Int) {
            t.feed(input, start, end - start)
            check(t.cursorX in 0 until t.cols && t.cursorY in 0 until t.rows) { "cursor ${t.cursorX},${t.cursorY} outside ${t.cols}x${t.rows}" }
            for (y in 0 until t.rows) check(t.line(y).cols == t.cols) { "row $y is ${t.line(y).cols} wide, not ${t.cols}" }
        }
        while (i < input.size) {
            if (input[i] == 0xFF.toByte() && i + 2 < input.size && resizes < 16) {
                piece(i)
                t.resize(1 + input[i + 1].u % 120, 1 + input[i + 2].u % 50)
                resizes++
                i += 3; start = i
            } else i++
        }
        piece(input.size)
        val layout = TermLayout(GRID).also { it.layout(t, TermView(scrollOffset = input.size % 7)) }
        for (list in listOf(layout.backgrounds, layout.shapes, layout.overlay)) for (k in 0 until list.size) {
            check(list.x[k] >= 0 && list.y[k] >= 0 && list.x[k] + list.w[k] <= GRID.textureW && list.y[k] + list.h[k] <= GRID.textureH) { "rectangle outside the texture" }
        }
    }

    private fun session(input: ByteArray) {
        val c = RfbClient(ReplayTransport(input), password = { "secret" }, jpeg = null, maxPixels = 512L * 512)
        try {
            c.handshake()
            repeat(10_000) { c.readMessage() }
        } catch (_: RfbException) {
        } finally {
            c.close()
        }
    }

    companion object {
        private val Byte.u get() = toInt() and 0xFF
        private val HANDSHAKE = Srv().handshake38None(DecoderFuzz.W, DecoderFuzz.H).toByteArray()
        private val GRID = TermSizing.byLineHeight(0.5, 1.6, 16.0 / 9, lineDeg = 0.6)

        @JvmStatic fun messageSeeds(): Stream<ByteArray> {
            val w = DecoderFuzz.W; val h = DecoderFuzz.H
            val img = image(w, h, Random(2))
            val r = Rect(2, 3, 30, 20)
            val out = mutableListOf<ByteArray>()
            fun update(enc: Int, body: (Srv) -> Unit) { val s = Srv().update(1).rectHeader(r.x, r.y, r.w, r.h, enc); body(s); out += s.toByteArray() }
            update(Encoding.RAW) { Enc.raw(it, img, w, r) }
            update(Encoding.HEXTILE) { Enc.hextile(it, img, w, r, Random(3)) }
            update(Encoding.TRLE) { Enc.tiles(it, img, w, r, 16, true, Random(4)) }
            update(Encoding.ZRLE) { s -> val z = Deflate().chunk(Srv().also { Enc.tiles(it, img, w, r, 64, false, Random(5)) }.toByteArray()); s.s32(z.size).bytes(z) }
            update(Encoding.ZLIB) { s -> val z = Deflate().chunk(Srv().also { Enc.raw(it, img, w, r) }.toByteArray()); s.s32(z.size).bytes(z) }
            update(Encoding.TIGHT) { TightEnc(Random(6)).encode(it, img, w, r) }
            update(Encoding.COPY_RECT) { it.u16(0).u16(0) }
            out += Srv().update(1).rectHeader(0, 0, 80, 40, Encoding.DESKTOP_SIZE).toByteArray()
            out += Srv().update(1).rectHeader(0, 0, 60, 30, Encoding.EXTENDED_DESKTOP_SIZE).u8(2).pad(3)
                .also { s -> for (i in 0 until 2) s.s32(i + 1).u16(i * 30).u16(0).u16(30).u16(30).s32(0) }.toByteArray()
            out += Srv().update(0xFFFF).rectHeader(1, 1, 2, 2, Encoding.CURSOR).also { s -> repeat(4) { s.pixel4(-1) } }.u8(0xC0).u8(0x40)
                .rectHeader(0, 0, 0, 0, Encoding.DESKTOP_NAME).str("name").rectHeader(0, 0, 0, 0, Encoding.LAST_RECT).toByteArray()
            out += Srv().u8(1).pad(1).u16(0).u16(2).u16(0xFFFF).u16(0).u16(0).u16(0).u16(0xFFFF).u16(0).toByteArray()      // colour map
            out += Srv().u8(2).toByteArray()                                                                                  // bell
            out += Srv().u8(3).pad(3).s32(5).bytes("hello".toByteArray()).toByteArray()                                     // cut text
            val ec = ExtendedClipboard
            val text = ec.wireText("clipboard text")
            out += Srv().u8(3).pad(3).s32(-8).s32((ec.CAPS or ec.TEXT or ec.PROVIDE or ec.NOTIFY).toInt()).s32(0)
                .u8(3).pad(3).let { s -> val body = ec.zlibStored(Srv().s32(text.size).bytes(text).toByteArray()); s.s32(-(4 + body.size)).s32((ec.PROVIDE or ec.TEXT).toInt()).bytes(body) }.toByteArray()
            out += Srv().u8(248).pad(3).s32(0x80000003.toInt()).u8(2).u8(1).u8(2).toByteArray()                            // fence
            out += Srv().u8(150).toByteArray()                                                                                // end of continuous updates
            return out.stream()
        }

        @JvmStatic fun handshakeSeeds(): Stream<ByteArray> = Stream.of(
            HANDSHAKE,
            Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.VNC_AUTH).bytes(ByteArray(16) { it.toByte() }).s32(0).serverInit(8, 8).toByteArray(),
            Srv().bytes("RFB 003.003\n".toByteArray()).s32(SecurityType.VNC_AUTH).bytes(ByteArray(16)).s32(0).serverInit(8, 8).toByteArray(),
            Srv().bytes("RFB 003.007\n".toByteArray()).u8(2).u8(SecurityType.VNC_AUTH).u8(SecurityType.NONE).serverInit(8, 8).toByteArray(),
            Srv().bytes("RFB 003.008\n".toByteArray()).u8(0).str("no thanks").toByteArray(),
            Srv().bytes("RFB 003.008\n".toByteArray()).u8(1).u8(SecurityType.NONE).s32(1).str("failed").toByteArray(),
        )

        @JvmStatic fun terminalSeeds(): Stream<ByteArray> {
            val synthetic = listOf(
                "\u001b[1;31mred\u001b[0m 日本 é \u001b(0lqk\u001b(B \u001b[?1049h\u001b[2J\u001b[5;10r\u001b[10;1H\n\n\u001b[?1049l",
                "\u001b]0;title\u0007\u001b]52;c;aGk=\u001b\\\u001bP\$qm\u001b\\\u001b[6n\u001b[c\u001b[>c\u001b[?2004h\u001b[4:3m~\u001b[38:2::1:2:3m#",
                "┌──┐\r\n│▀▄│\r\n└──┘\u001b[3;1H\u001b[2@\u001b[P\u001b[L\u001b[M\u001b[9b",
            ).map { byteArrayOf(40, 10) + it.encodeToByteArray() } +
                listOf(byteArrayOf(20, 5) + "0123456789abcdefghijklmnop".encodeToByteArray() + byteArrayOf(-1, 10, 3) + "\u001b[Hafter".encodeToByteArray())
            val recorded = TermFixtures.list().map { f -> byteArrayOf(f.cols.toByte(), f.rows.toByte()) + TermFixtures.raw(f).let { it.copyOf(minOf(it.size, 2500)) } }
            return (synthetic + recorded).stream()
        }
    }
}
