package dev.arcdesk.app

import dev.arcdesk.app.source.VncScreens
import dev.arcdesk.core.vnc.Rect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

class VncScreensTest {
    /** Server-side bytes, as RFB 3.8 sends them (32 bpp little-endian, red at bit 16). */
    private class Out {
        val b = ByteArrayOutputStream()
        fun u8(v: Int) = apply { b.write(v) }
        fun u16(v: Int) = apply { u8(v ushr 8); u8(v) }
        fun s32(v: Int) = apply { for (s in intArrayOf(24, 16, 8, 0)) u8(v ushr s) }
        fun pad(n: Int) = apply { repeat(n) { u8(0) } }
        fun px(argb: Int) = apply { u8(argb); u8(argb ushr 8); u8(argb ushr 16); u8(0) }
        fun rect(x: Int, y: Int, w: Int, h: Int, enc: Int) = apply { u16(x); u16(y); u16(w); u16(h); s32(enc) }
    }

    private val red = 0xFFFF0000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test fun changesAreSplitAcrossMonitorsAndTheCursorShowsOnTheOneUnderThePointer() {
        ServerSocket(0).use { server ->
            val served = thread(isDaemon = true) {
                server.accept().use { c ->
                    val o = Out()
                    o.b.write("RFB 003.008\n".toByteArray())
                    o.u8(1).u8(1).s32(0)                                       // security None, then OK
                    o.u16(96).u16(16).u8(32).u8(24).u8(0).u8(1).u16(255).u16(255).u16(255).u8(16).u8(8).u8(0).pad(3)
                    o.s32(4).also { it.b.write("test".toByteArray()) }
                    o.u8(0).pad(1).u16(3)                                       // an update with three rectangles:
                    o.rect(0, 0, 96, 16, -308).u8(3).pad(3)                     // three 32x16 monitors side by side,
                    for (k in 0 until 3) o.s32(k + 1).u16(k * 32).u16(0).u16(32).u16(16).s32(0)
                    o.rect(16, 4, 32, 8, 0).apply { repeat(32 * 8) { px(red) } } // red across monitors 0 and 1,
                    o.rect(2, 1, 4, 2, -239).apply { repeat(8) { px(white) } }.u8(0xF0).u8(0xF0)  // a 4x2 cursor, hotspot 2,1
                    val bytes = o.b.toByteArray()
                    // the client's ClientInit comes after the version and security messages
                    c.getOutputStream().write(bytes, 0, 12)
                    c.getInputStream().readNBytes(12)
                    c.getOutputStream().write(bytes, 12, 2)
                    c.getInputStream().readNBytes(1)
                    c.getOutputStream().write(bytes, 14, 4)
                    c.getInputStream().readNBytes(1)
                    c.getOutputStream().write(bytes, 18, bytes.size - 18)
                    c.getOutputStream().flush()
                    Thread.sleep(1500)
                }
            }
            val v = VncScreens(
                "test", "127.0.0.1", server.localPort,
                listOf("Left" to 0, "Centre" to 1, "Right" to 2, "Missing" to 3),
            )
            v.start()
            val deadline = System.nanoTime() + 5_000_000_000L
            while (v.monitors[1].source.width == 0 && System.nanoTime() < deadline) Thread.sleep(10)
            Thread.sleep(100)
            v.placePointer(40, 8)                                             // on the centre monitor
            val (left, centre, right, missing) = v.monitors
            assertEquals(Rect(0, 0, 32, 16), left.rect)
            assertEquals(Rect(32, 0, 32, 16), centre.rect)
            assertEquals(Rect(64, 0, 32, 16), right.rect)
            assertNull("the server has three monitors", missing.rect)
            assertEquals(0, missing.source.width)
            val l = left.source.edit { pixels.copyOf() }
            val c = centre.source.edit { pixels.copyOf() }
            val r = right.source.edit { pixels.copyOf() }
            assertEquals(red, l[4 * 32 + 16])
            assertEquals(red, l[11 * 32 + 31])
            assertTrue(l[3 * 32 + 16] != red && l[4 * 32 + 15] != red)
            assertEquals(red, c[4 * 32 + 0])
            assertEquals(red, c[11 * 32 + 15])
            assertTrue(c[4 * 32 + 16] != red)
            assertTrue(r.none { it == red })
            assertArrayEquals(floatArrayOf(40f - 32 - 2, 8f - 1, 4f, 2f), centre.cursor.rect, 0f)
            assertNull(left.cursor.rect)
            assertNull(right.cursor.rect)
            v.close()
            served.join(3000)
        }
    }
}
