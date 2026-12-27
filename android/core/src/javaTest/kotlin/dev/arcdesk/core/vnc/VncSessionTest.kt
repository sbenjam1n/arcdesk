package dev.arcdesk.core.vnc

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VncSessionTest {
    private class Recorder : VncSession.Sink {
        val frames = CopyOnWriteArrayList<Pair<List<Rect>, Boolean>>()
        val pixels = CopyOnWriteArrayList<Int>()
        val sentAtWait = CopyOnWriteArrayList<Int>()
        var transport: ScriptedTransport? = null
        val disconnected = CountDownLatch(1)
        override fun onFrame(fb: Framebuffer, dirty: List<Rect>, layoutChanged: Boolean, cursorChanged: Boolean) {
            frames += dirty to layoutChanged
            pixels += fb.pixel(1, 1)
        }
        override fun awaitCaughtUp(timeoutMs: Long): Boolean {
            transport?.let { sentAtWait += it.sent.size() }
            return true
        }
        override fun onConnection(connected: Boolean) {
            if (!connected) disconnected.countDown()
        }
    }

    private val red = 0xFFFF0000.toInt()

    private fun session(rec: Recorder, scripts: List<ByteArray>, want: List<Pair<Int, Int>> = emptyList(), refuseFirst: Boolean = false): VncSession {
        var n = 0
        return VncSession("test", 5900, rec, wantScreens = want, retryMs = 10, maxRetryMs = 20, connect = { _, _ ->
            if (refuseFirst && n++ == 0) throw IOException("refused")
            val s = scripts.getOrNull(rec.frames.size.coerceAtMost(scripts.size - 1)) ?: throw IOException("no more")
            ScriptedTransport(s).also { rec.transport = it }
        })
    }

    private fun oneRedUpdate() = Srv().handshake38None(64, 48).update(1).rectHeader(0, 0, 4, 2, Encoding.RAW)
        .apply { repeat(8) { pixel4(red) } }.toByteArray()

    @Test fun eachUpdateGoesToTheSinkAndTheNextRequestWaitsForIt() {
        val rec = Recorder()
        val s = session(rec, listOf(oneRedUpdate()))
        s.start()
        assertTrue(rec.disconnected.await(5, TimeUnit.SECONDS))
        s.stop()
        val (dirty, layout) = rec.frames.first()
        assertEquals(listOf(Rect(0, 0, 4, 2)), dirty)
        assertTrue(layout, "the first frame of a connection counts as a new layout")
        assertEquals(red, rec.pixels.first())
        // when the sink was asked to catch up, the last thing sent was the first (full) request;
        // the incremental one followed only after it returned
        val sent = rec.transport!!.sent.toByteArray()
        val atWait = rec.sentAtWait.first()
        assertContentEquals(byteArrayOf(3, 0, 0, 0, 0, 0, 0, 64, 0, 48), sent.copyOfRange(atWait - 10, atWait))
        assertContentEquals(byteArrayOf(3, 1, 0, 0, 0, 0, 0, 64, 0, 48), sent.copyOfRange(atWait, atWait + 10))
        assertEquals(1, s.stats().connects)
        assertTrue(s.stats().lastError!!.contains("RfbException"), s.stats().lastError)
    }

    @Test fun aRefusedConnectionIsRetried() {
        val rec = Recorder()
        val s = session(rec, listOf(oneRedUpdate()), refuseFirst = true)
        s.start()
        assertTrue(rec.disconnected.await(5, TimeUnit.SECONDS))
        s.stop()
        assertEquals(1, s.stats().connects, "the refused attempt doesn't count as a connection")
        assertEquals(red, rec.pixels.first(), "the retry got the update")
    }

    /** A server that sends [script] and then nothing, holding the connection open like a socket. */
    private class OpenTransport(script: ByteArray) : RfbTransport {
        private val input = java.io.ByteArrayInputStream(script)
        val sent = java.io.ByteArrayOutputStream()
        @Volatile var closed = false
        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            val n = input.read(buf, off, len)
            if (n > 0) return n
            while (!closed) Thread.sleep(5)
            return -1
        }
        override fun write(data: ByteArray) = synchronized(sent) { sent.write(data) }
        override fun close() { closed = true }
        fun pointerEvents(): List<Pair<Int, Int>> = synchronized(sent) {
            val b = sent.toByteArray()
            (0..b.size - 6).filter { b[it] == 5.toByte() && b[it + 1] == 0.toByte() && it >= b.size - 6 * 10 }
                .map { ((b[it + 2].toInt() and 0xFF) shl 8 or (b[it + 3].toInt() and 0xFF)) to ((b[it + 4].toInt() and 0xFF) shl 8 or (b[it + 5].toInt() and 0xFF)) }
        }
    }

    @Test fun placingThePointerNudgesItAndThenPutsItExactlyThere() {
        val rec = Recorder()
        val t = OpenTransport(oneRedUpdate())
        val s = VncSession("test", 5900, rec, connect = { _, _ -> t })
        s.start()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (rec.frames.isEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        s.placePointer(40, 20)
        Thread.sleep(VncSession.NUDGE_MS * 4)
        val events = t.pointerEvents()
        s.stop()
        assertEquals(listOf(39 to 20, 40 to 20), events.takeLast(2))
    }

    @Test fun moreMonitorsThanTheServerHasAreAskedForOnce() {
        val rec = Recorder()
        val script = Srv().handshake38None(64, 48).update(1)
            .rectHeader(0, 0, 64, 48, Encoding.EXTENDED_DESKTOP_SIZE).u8(1).pad(3)
            .s32(0).u16(0).u16(0).u16(64).u16(48).s32(0)
            .toByteArray()
        val s = session(rec, listOf(script), want = listOf(32 to 48, 32 to 48, 40 to 40))
        s.start()
        assertTrue(rec.disconnected.await(5, TimeUnit.SECONDS))
        s.stop()
        val sent = rec.transport!!.sent.toByteArray()
        val i = (0 until sent.size - 8).first { sent[it] == 251.toByte() }
        // SetDesktopSize: 104x48, three screens side by side, ids 1-3
        assertContentEquals(byteArrayOf(251.toByte(), 0, 0, 104, 0, 48, 3, 0), sent.copyOfRange(i, i + 8))
        val screens = (0 until 3).map { k ->
            val o = i + 8 + k * 16
            listOf(sent[o + 3].toInt(), sent[o + 5].toInt(), sent[o + 9].toInt(), sent[o + 11].toInt())
        }
        assertEquals(listOf(listOf(1, 0, 32, 48), listOf(2, 32, 32, 48), listOf(3, 64, 40, 40)), screens)
        assertTrue(s.stats().layoutRequested)
    }
}
