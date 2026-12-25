package dev.arcdesk.core.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import dev.arcdesk.core.vnc.CopyRectDecoder
import dev.arcdesk.core.vnc.CursorDecoder
import dev.arcdesk.core.vnc.Deflate
import dev.arcdesk.core.vnc.Enc
import dev.arcdesk.core.vnc.Encoding
import dev.arcdesk.core.vnc.Framebuffer
import dev.arcdesk.core.vnc.HextileDecoder
import dev.arcdesk.core.vnc.JpegDecoder
import dev.arcdesk.core.vnc.RawDecoder
import dev.arcdesk.core.vnc.Rect
import dev.arcdesk.core.vnc.ReplayTransport
import dev.arcdesk.core.vnc.RfbException
import dev.arcdesk.core.vnc.RfbReader
import dev.arcdesk.core.vnc.Srv
import dev.arcdesk.core.vnc.TightDecoder
import dev.arcdesk.core.vnc.TightEnc
import dev.arcdesk.core.vnc.TileRleDecoder
import dev.arcdesk.core.vnc.ZlibDecoder
import dev.arcdesk.core.vnc.ZrleDecoder
import dev.arcdesk.core.vnc.image
import org.junit.jupiter.params.provider.MethodSource
import java.util.stream.Stream
import kotlin.random.Random

/**
 * Coverage-guided fuzzing of every VNC decoder (execution plan 3.11, MT-9: no crash in 10⁷ runs
 * each). A decoder may only ever throw RfbException; anything else is a finding. Each input is a
 * rectangle (x, y, w, h: one byte each, against a 64×48 framebuffer, so some fall outside) and then
 * the bytes the server sent for it. Seeds are valid encodings from the test encoders.
 *
 * Where the wire data is zlib-compressed, the fuzzer cannot see inside zlib (it is native code), so
 * those decoders get two targets: the wire bytes as they are, and the fuzzed bytes compressed by the
 * harness, so mutations reach the decompressed tiles.
 *
 * Without JAZZER_FUZZ these replay the seeds and any saved findings (part of `check`). To fuzz one:
 *   JAZZER_FUZZ=1 ./gradlew :core:jvmFuzz --tests 'dev.arcdesk.core.fuzz.DecoderFuzz.hextile'
 */
class DecoderFuzz {
    @MethodSource("rawSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun raw(input: ByteArray) = decode(input) { r, fb, rect -> RawDecoder.decode(r, fb, rect) }

    @MethodSource("copyRectSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun copyRect(input: ByteArray) = decode(input) { r, fb, rect -> CopyRectDecoder.decode(r, fb, rect) }

    @MethodSource("hextileSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun hextile(input: ByteArray) = decode(input) { r, fb, rect -> HextileDecoder.decode(r, fb, rect) }

    @MethodSource("trleSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun trle(input: ByteArray) = decode(input) { r, fb, rect -> TileRleDecoder(16, true).decode(r, fb, rect) }

    /** ZRLE's tiles, compressed by the harness. */
    @MethodSource("zrleTileSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun zrle(input: ByteArray) = decode(input, compress = true) { r, fb, rect -> ZrleDecoder().let { d -> try { d.decode(r, fb, rect) } finally { d.close() } } }

    /** ZRLE as sent: the length and the zlib stream themselves fuzzed. */
    @MethodSource("zrleWireSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun zrleWire(input: ByteArray) = decode(input) { r, fb, rect -> ZrleDecoder().let { d -> try { d.decode(r, fb, rect) } finally { d.close() } } }

    @MethodSource("zlibRawSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun zlib(input: ByteArray) = decode(input, compress = true) { r, fb, rect -> ZlibDecoder().let { d -> try { d.decode(r, fb, rect) } finally { d.close() } } }

    /** Tight as sent. Data under 12 bytes is not compressed, so small rectangles reach every filter. */
    @MethodSource("tightSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun tight(input: ByteArray) = decode(input) { r, fb, rect -> TightDecoder(StubJpeg).let { d -> try { d.decode(r, fb, rect) } finally { d.close() } } }

    /**
     * Tight with the harness doing the compression: the fuzzer picks the control byte, filter,
     * palette and the pixel data, and the harness wraps the data as a real server would (plain under
     * 12 bytes, otherwise compact length and zlib on the chosen stream). Several rectangles in a row,
     * so stream resets and reuse are covered.
     */
    @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun tightStructured(data: FuzzedDataProvider) {
        val fb = Framebuffer(W, H)
        val wire = Srv()
        val streams = Array(4) { Deflate() }
        val rects = mutableListOf<Rect>()
        repeat(data.consumeInt(1, 4)) {
            rects += Rect(data.consumeInt(0, W), data.consumeInt(0, H), data.consumeInt(0, W), data.consumeInt(0, H))
            val ctl = data.consumeInt(0, 255)
            wire.u8(ctl)
            val type = ctl ushr 4
            when {
                type == 8 -> wire.bytes(data.consumeBytes(3))
                type == 9 -> data.consumeBytes(data.consumeInt(0, 64)).let { compact(wire, it.size); wire.bytes(it) }
                type and 8 == 0 -> {
                    if (type and 4 != 0) {
                        val filter = data.consumeInt(0, 3)
                        wire.u8(filter)
                        if (filter == 1) { val n = data.consumeInt(0, 255); wire.u8(n); wire.bytes(data.consumeBytes(3 * (n + 1))) }
                    }
                    val payload = data.consumeBytes(data.consumeInt(0, 4096))
                    if (payload.size < 12) wire.bytes(payload) else streams[type and 3].chunk(payload).let { compact(wire, it.size); wire.bytes(it) }
                }
            }
        }
        val r = RfbReader(ReplayTransport(wire.toByteArray()))
        val d = TightDecoder(StubJpeg)
        try { for (rect in rects) d.decode(r, fb, rect) } catch (_: RfbException) {} finally { d.close(); streams.forEach { it.d.end() } }
    }

    @MethodSource("cursorSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun cursor(input: ByteArray) = cursorDecode(input) { r, rect -> CursorDecoder.decode(r, rect.x, rect.y, rect.w, rect.h) }

    @MethodSource("xCursorSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun xCursor(input: ByteArray) = cursorDecode(input) { r, rect -> CursorDecoder.decodeX(r, rect.x, rect.y, rect.w, rect.h) }

    @MethodSource("alphaCursorSeeds") @FuzzTest(maxDuration = MAX_DURATION, maxExecutions = RUNS)
    fun alphaCursor(input: ByteArray) = cursorDecode(input) { r, rect -> CursorDecoder.decodeAlpha(r, rect.x, rect.y, rect.w, rect.h) }

    private fun decode(input: ByteArray, compress: Boolean = false, block: (RfbReader, Framebuffer, Rect) -> Unit) {
        if (input.size < 4) return
        val rect = Rect(input[0].u, input[1].u, input[2].u, input[3].u)
        var body = input.copyOfRange(4, input.size)
        if (compress) body = Deflate().let { z -> try { z.chunk(body) } finally { z.d.end() } }.let { Srv().s32(it.size).bytes(it).toByteArray() }
        try { block(RfbReader(ReplayTransport(body)), Framebuffer(W, H), rect) } catch (_: RfbException) {}
    }

    private fun cursorDecode(input: ByteArray, block: (RfbReader, Rect) -> Unit) {
        if (input.size < 4) return
        try { block(RfbReader(ReplayTransport(input.copyOfRange(4, input.size))), Rect(input[0].u, input[1].u, input[2].u, input[3].u)) } catch (_: RfbException) {}
    }

    /** Checks what a real decoder would and fills the rectangle: the JPEG library itself is not ours to fuzz. */
    private object StubJpeg : JpegDecoder {
        override fun decode(data: ByteArray, w: Int, h: Int, out: IntArray) {
            if (data.size < 4 || data[0] != 0xFF.toByte() || data[1] != 0xD8.toByte()) throw RfbException("not a JPEG")
            out.fill(data[2].toInt())
        }
    }

    companion object {
        const val RUNS = 10_000_000L
        const val MAX_DURATION = "3h"
        const val W = 64
        const val H = 48
        private val Byte.u get() = toInt() and 0xFF
        private fun compact(s: Srv, n: Int) {
            s.u8((n and 0x7F) or (if (n > 0x7F) 0x80 else 0))
            if (n > 0x7F) { s.u8(((n ushr 7) and 0x7F) or (if (n > 0x3FFF) 0x80 else 0)); if (n > 0x3FFF) s.u8(n ushr 14) }
        }

        private val rects = listOf(Rect(0, 0, W, H), Rect(3, 2, 17, 13), Rect(W - 1, H - 1, 1, 1), Rect(5, 20, 33, 10), Rect(0, 0, 4, 3))
        private val img = image(W, H, Random(1))

        /** For each sample rectangle: the rectangle, then what the encoder writes for it (before compression, for the targets that compress). */
        private fun seeds(body: (Srv, Rect, Random) -> Unit): Stream<ByteArray> = rects.mapIndexed { i, r ->
            val s = Srv().u8(r.x).u8(r.y).u8(r.w).u8(r.h)
            body(s, r, Random(i))
            s.toByteArray()
        }.stream()

        @JvmStatic fun rawSeeds() = seeds { s, r, _ -> Enc.raw(s, img, W, r) }
        @JvmStatic fun copyRectSeeds() = seeds { s, r, _ -> s.u16(r.w / 2).u16(r.h / 3) }
        @JvmStatic fun hextileSeeds() = seeds { s, r, rnd -> Enc.hextile(s, img, W, r, rnd) }
        @JvmStatic fun trleSeeds() = seeds { s, r, rnd -> Enc.tiles(s, img, W, r, 16, true, rnd) }
        @JvmStatic fun zrleTileSeeds() = seeds { s, r, rnd -> Enc.tiles(s, img, W, r, 64, false, rnd) }
        @JvmStatic fun zrleWireSeeds() = seeds { s, r, rnd ->
            val tiles = Srv().also { Enc.tiles(it, img, W, r, 64, false, rnd) }.toByteArray()
            val z = Deflate().chunk(tiles); s.s32(z.size).bytes(z)
        }
        @JvmStatic fun zlibRawSeeds() = seeds { s, r, _ -> Enc.raw(s, img, W, r) }
        @JvmStatic fun tightSeeds() = seeds { s, r, rnd -> TightEnc(rnd).encode(s, img, W, r) }
        @JvmStatic fun cursorSeeds() = seeds { s, r, _ ->
            repeat(r.w * r.h) { s.pixel4(img[it % img.size]) }
            s.bytes(ByteArray((r.w + 7) / 8 * r.h) { 0x5A })
        }
        @JvmStatic fun xCursorSeeds() = seeds { s, r, _ -> s.bytes(byteArrayOf(1, 2, 3, 4, 5, 6)); repeat(2) { s.bytes(ByteArray((r.w + 7) / 8 * r.h) { 0x33 }) } }
        @JvmStatic fun alphaCursorSeeds() = seeds { s, r, _ -> s.s32(Encoding.RAW); repeat(r.w * r.h) { s.s32(img[it % img.size]) } }
    }
}
