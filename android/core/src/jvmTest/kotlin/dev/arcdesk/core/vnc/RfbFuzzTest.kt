package dev.arcdesk.core.vnc

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/**
 * Mutation fuzzing of the RFB client (execution plan 3.11, index VNC-30): server byte streams are
 * mutated and fed to a client; anything other than RfbException is a bug. Seeds are small synthetic
 * sessions in every encoding (fast, so mutations reach deep) and the recorded server sessions in
 * testdata/rfb (real encoder output). Deterministic: run N uses Random(N).
 *
 * In the normal unit run it does a few thousand runs. For a long run:
 *   ARCDESK_FUZZ_RUNS=1000000 ./gradlew :core:jvmTest --tests '*RfbFuzzTest*' --rerun
 * Inputs that fail are written to android/core/build/fuzz-failures/.
 */
class RfbFuzzTest {
    private val runs = System.getenv("ARCDESK_FUZZ_RUNS")?.toIntOrNull() ?: 4000
    private val maxPixels = 5760L * 1080            // fits the recorded sessions; a forged size cannot cost more

    private class Seed(val name: String, val bytes: ByteArray, val weight: Int)

    private fun synthetic(): List<Seed> {
        val w = 40
        val h = 30
        val out = mutableListOf<Seed>()
        val rects = listOf(Rect(0, 0, w, h), Rect(3, 2, 17, 13), Rect(w - 1, h - 1, 1, 1), Rect(5, 20, 33, 10))
        fun session(name: String, enc: Int, body: (Srv, IntArray, Rect, Random) -> Unit) {
            val rnd = Random(name.hashCode())
            val img = image(w, h, rnd)
            val s = Srv().handshake38None(w, h).update(rects.size)
            for (r in rects) { s.rectHeader(r.x, r.y, r.w, r.h, enc); body(s, img, r, rnd) }
            out += Seed("synthetic-$name", s.toByteArray(), 6)
        }
        session("raw", Encoding.RAW) { s, img, r, _ -> Enc.raw(s, img, w, r) }
        session("hextile", Encoding.HEXTILE) { s, img, r, rnd -> Enc.hextile(s, img, w, r, rnd) }
        session("trle", Encoding.TRLE) { s, img, r, rnd -> Enc.tiles(s, img, w, r, 16, true, rnd) }
        val zr = Deflate()
        session("zrle", Encoding.ZRLE) { s, img, r, rnd -> val i = Srv(); Enc.tiles(i, img, w, r, 64, false, rnd); val z = zr.chunk(i.toByteArray()); s.s32(z.size).bytes(z) }
        val zl = Deflate()
        session("zlib", Encoding.ZLIB) { s, img, r, _ -> val i = Srv(); Enc.raw(i, img, w, r); val z = zl.chunk(i.toByteArray()); s.s32(z.size).bytes(z) }
        val tight = TightEnc(Random(5))
        session("tight", Encoding.TIGHT) { s, img, r, _ -> tight.encode(s, img, w, r) }
        session("copyrect", Encoding.COPY_RECT) { s, _, r, _ -> s.u16(0).u16(0).also { if (r.w > w || r.h > h) Unit } }
        // pseudo-encodings and the other server messages
        val p = Srv().handshake38None(w, h).update(0xFFFF)
            .rectHeader(1, 1, 3, 2, Encoding.CURSOR).also { s -> repeat(6) { s.pixel4(0xFF112233.toInt()) } }.u8(0b10100000).u8(0b01000000)
            .rectHeader(0, 0, 0, 0, Encoding.DESKTOP_NAME).str("name")
            .rectHeader(0, 0, 60, 30, Encoding.EXTENDED_DESKTOP_SIZE).u8(2).pad(3)
            .also { s -> for (i in 0 until 2) s.s32(i + 1).u16(i * 30).u16(0).u16(30).u16(30).s32(0) }
            .rectHeader(0, 0, 0, 0, Encoding.LAST_RECT)
            .update(1).rectHeader(0, 0, 50, 40, Encoding.DESKTOP_SIZE)
            .u8(2).u8(3).pad(3).s32(3).bytes("abc".toByteArray())
            .u8(248).pad(3).s32(0x80000003.toInt()).u8(2).u8(1).u8(2)
            .u8(150).u8(1).pad(1).u16(0).u16(1).pad(6)
        out += Seed("synthetic-pseudo", p.toByteArray(), 6)
        // XCursor, Cursor With Alpha, QEMU keys and the extended clipboard (caps, notify, provide, request, peek)
        val ec = ExtendedClipboard
        fun Srv.clip(flags: Long, body: ByteArray = ByteArray(0)) = u8(3).pad(3).s32(-(4 + body.size)).s32(flags.toInt()).bytes(body)
        val text = ec.wireText("clipboard ✓ text\nline 2")
        val x = Srv().handshake38None(w, h).update(3)
            .rectHeader(2, 2, 10, 3, Encoding.X_CURSOR).bytes(byteArrayOf(1, 2, 3, 4, 5, 6)).bytes(ByteArray(6) { 0x5A }).bytes(ByteArray(6) { -1 })
            .rectHeader(1, 1, 2, 2, Encoding.CURSOR_WITH_ALPHA).s32(Encoding.RAW).bytes(ByteArray(16) { (it * 17).toByte() })
            .rectHeader(0, 0, 0, 0, Encoding.QEMU_EXTENDED_KEY)
            .clip(ec.CAPS or ec.TEXT or ec.REQUEST or ec.PEEK or ec.NOTIFY or ec.PROVIDE, Srv().s32(0).toByteArray())
            .clip(ec.NOTIFY or ec.TEXT)
            .clip(ec.PROVIDE or ec.TEXT, ec.zlibStored(Srv().s32(text.size).bytes(text).toByteArray()))
            .clip(ec.REQUEST or ec.TEXT).clip(ec.PEEK)
            .u8(3).pad(3).s32(5).bytes("plain".toByteArray())
        out += Seed("synthetic-extensions", x.toByteArray(), 6)
        // the other handshakes: 3.3 with VNC authentication, 3.7 with None
        out += Seed("synthetic-rfb33-vncauth", Srv().bytes("RFB 003.003\n".toByteArray()).s32(SecurityType.VNC_AUTH).bytes(ByteArray(16) { it.toByte() })
            .s32(0).serverInit(8, 8).update(1).rectHeader(0, 0, 8, 8, Encoding.RAW).bytes(ByteArray(256)).toByteArray(), 2)
        out += Seed("synthetic-rfb37", Srv().bytes("RFB 003.007\n".toByteArray()).u8(2).u8(SecurityType.VNC_AUTH).u8(SecurityType.NONE)
            .serverInit(8, 8).update(1).rectHeader(0, 0, 8, 8, Encoding.RAW).bytes(ByteArray(256)).toByteArray(), 2)
        return out
    }

    private fun recorded(): List<Seed> = RfbFixtures.list().map { Seed("recorded-${it.name}", RfbFixtures.serverBytes(it), 1) }

    private val interesting8 = intArrayOf(0, 1, 0x7F, 0x80, 0xFF, 0x10, 0x40)
    private val interesting16 = intArrayOf(0, 1, 0x7FFF, 0x8000, 0xFFFF, 0x0100, 0x4000)
    private val interesting32 = intArrayOf(0, 1, -1, Int.MAX_VALUE, Int.MIN_VALUE, 0x10000, 0x7FFFFFF)

    private fun mutate(src: ByteArray, rnd: Random, others: List<Seed>): ByteArray {
        var b = src.copyOf()
        repeat(1 + rnd.nextInt(if (rnd.nextInt(4) == 0) 16 else 4)) {
            if (b.isEmpty()) return b
            val at = rnd.nextInt(b.size)
            b = when (rnd.nextInt(9)) {
                0 -> b.also { it[at] = (it[at].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
                1 -> b.also { it[at] = interesting8[rnd.nextInt(interesting8.size)].toByte() }
                2 -> b.also { if (at + 1 < it.size) { val v = interesting16[rnd.nextInt(interesting16.size)]; it[at] = (v ushr 8).toByte(); it[at + 1] = v.toByte() } }
                3 -> b.also { if (at + 3 < it.size) { val v = interesting32[rnd.nextInt(interesting32.size)]; for (k in 0..3) it[at + k] = (v ushr (24 - 8 * k)).toByte() } }
                4 -> b.copyOfRange(0, at) + rnd.nextBytes(1 + rnd.nextInt(16)) + b.copyOfRange(at, b.size)
                5 -> b.copyOfRange(0, at) + b.copyOfRange(minOf(b.size, at + 1 + rnd.nextInt(64)), b.size)
                6 -> { val len = minOf(b.size - at, 1 + rnd.nextInt(256)); val to = rnd.nextInt(b.size); b.copyOfRange(0, to) + b.copyOfRange(at, at + len) + b.copyOfRange(to, b.size) }
                7 -> b.copyOfRange(0, at)
                else -> { val o = others[rnd.nextInt(others.size)].bytes; if (o.isEmpty()) b else b.copyOfRange(0, at) + o.copyOfRange(rnd.nextInt(o.size), o.size) }
            }
        }
        return b
    }

    /** Feeds [input] to a client; returns the unexpected throwable, if any. */
    private fun runOne(input: ByteArray): Throwable? {
        val c = RfbClient(ReplayTransport(input), password = { "x" }, jpeg = ImageIoJpegDecoder, jpegQuality = 6, maxPixels = maxPixels)
        return try {
            c.handshake()
            repeat(5000) { c.readMessage() }
            null
        } catch (e: RfbException) {
            null
        } catch (e: Throwable) {
            e
        } finally {
            c.close()
        }
    }

    /** Every seed must parse to its end unmutated, or the fuzzing stays shallow without anyone noticing. */
    @Test fun seedsParseCompletely() {
        for (s in synthetic() + recorded()) {
            val t = ReplayTransport(s.bytes)
            val c = RfbClient(t, password = { "x" }, jpeg = ImageIoJpegDecoder, jpegQuality = 6, maxPixels = maxPixels)
            c.handshake()
            val e = runCatching { while (true) c.readMessage() }.exceptionOrNull()
            if (e !is RfbException || !t.consumedAll) fail("seed ${s.name} stopped at ${t.position} of ${s.bytes.size} bytes: $e")
            if (c.messages == 0L) fail("seed ${s.name} has no messages")
        }
    }

    @Test fun mutatedServerStreamsOnlyEverRaiseRfbException() {
        val seeds = synthetic() + recorded()
        val pool = seeds.flatMap { s -> List(s.weight) { s } }
        val failures = mutableListOf<String>()
        val dir = File("build/fuzz-failures")
        var slowest = 0L to ""
        val t0 = System.nanoTime()
        for (n in 0 until runs) {
            val rnd = Random(n)
            val seed = pool[rnd.nextInt(pool.size)]
            val input = mutate(seed.bytes, rnd, seeds)
            val start = System.nanoTime()
            val err = runOne(input)
            val ms = (System.nanoTime() - start) / 1_000_000
            if (ms > slowest.first) slowest = ms to "run $n (${seed.name})"
            if (err != null) {
                dir.mkdirs()
                File(dir, "run-$n-${seed.name}.bin").writeBytes(input)
                val where = err.stackTrace.firstOrNull { it.className.startsWith("dev.arcdesk") }
                failures += "run $n (${seed.name}): ${err::class.simpleName}: ${err.message?.take(120)} at $where"
                if (failures.size >= 20) break
            }
        }
        val secs = (System.nanoTime() - t0) / 1e9
        println("fuzz: $runs runs over ${seeds.size} seeds in %.1f s (%.0f/s); slowest %d ms at %s; %d failures".format(secs, runs / secs, slowest.first, slowest.second, failures.size))
        if (failures.isNotEmpty()) fail("${failures.size} inputs raised something other than RfbException (saved in ${dir.absolutePath}):\n" + failures.joinToString("\n"))
        if (slowest.first > 5000) fail("an input took ${slowest.first} ms (${slowest.second}): amplification")
    }
}
