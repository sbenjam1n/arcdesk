package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Against a real VNC server (TigerVNC Xvnc from android/testinfra/vnc). Skipped unless
 * ARCDESK_VNC_SERVER=host:port is set; run it with android/testinfra/vnc/run-integration.sh.
 *
 * Rung C-1: the decoded desktop matches the server's own screenshot pixel for pixel.
 * Rung C-2: a three-monitor layout requested with SetDesktopSize comes back as three screens.
 */
class VncServerIntegrationTest {
    private val server = System.getenv("ARCDESK_VNC_SERVER")
    private val password = System.getenv("VNC_PASSWORD")
    private val screenshotCmd = System.getenv("ARCDESK_VNC_SCREENSHOT")

    // xclock redraws every second and xeyes follows the pointer; the rest of the test desktop is static
    private val dynamic = listOf(Rect(1490, 690, 285, 285), Rect(1590, 90, 230, 175))

    private fun connect(encodings: List<Int>? = null): RfbClient {
        val (host, port) = server!!.split(":")
        val t = SocketTransport(host, port.toInt(), readTimeoutMs = 10_000)
        val c = if (encodings == null) RfbClient(t, password = { password }) else RfbClient(t, password = { password }, preferred = encodings)
        c.handshake()
        fullFrame(c)
        return c
    }

    /** Xvnc answers the first request with the layout (ExtendedDesktopSize) and sends pixels after;
     *  wait until image rectangles have covered the whole framebuffer. */
    private fun fullFrame(c: RfbClient) {
        var covered = 0L
        c.requestUpdate(incremental = false)
        while (covered < c.fb.width.toLong() * c.fb.height) {
            covered += waitForUpdate(c).changedArea
            c.requestUpdate(incremental = true)
        }
    }

    private fun waitForUpdate(c: RfbClient): ServerEvent.Update {
        while (true) { val e = c.readMessage(); if (e is ServerEvent.Update) return e }
    }

    private fun masked(px: IntArray, w: Int, x: Int, y: Int) = dynamic.any { x >= it.x && x < it.right && y >= it.y && y < it.bottom }

    @Test fun matchesServerScreenshotPixelForPixel() {
        if (server == null) return
        val c = connect()
        assertEquals(1920, c.fb.width)
        assertTrue((c.encodingsSeen[Encoding.ZRLE] ?: 0) > 0, "expected ZRLE from Xvnc, saw ${c.encodingsSeen}")
        // Until this client moves the pointer, TigerVNC draws the pointer into the framebuffer itself
        // (its server-side cursor fallback), which xwd leaves out. Move it: the server then sends the
        // pointer as a cursor shape for the client to draw, and the framebuffer is the bare desktop.
        c.pointer(1000, 800, 0)
        var rounds = 0
        while (c.fb.cursor == null && rounds++ < 20) { waitForUpdate(c); c.requestUpdate() }
        val cur = c.fb.cursor
        assertTrue(cur != null && cur.w in 1..64 && cur.h in 1..64, "expected a cursor shape from the server, got $cur")
        fullFrame(c)
        if (screenshotCmd != null) {
            val p = ProcessBuilder("sh", "-c", screenshotCmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val png = p.inputStream.readBytes()
            p.waitFor(20, TimeUnit.SECONDS)
            val img = ImageIO.read(ByteArrayInputStream(png)) ?: error("server screenshot command produced no image")
            assertEquals(c.fb.width, img.width); assertEquals(c.fb.height, img.height)
            var diff = 0
            var box: Rect? = null
            for (y in 0 until img.height) for (x in 0 until img.width) {
                if (masked(c.fb.pixels, c.fb.width, x, y)) continue
                if ((img.getRGB(x, y) and 0xFFFFFF) != (c.fb.pixel(x, y) and 0xFFFFFF)) {
                    diff++
                    box = box?.union(Rect(x, y, 1, 1)) ?: Rect(x, y, 1, 1)
                    if (diff <= 5) println("diff at $x,$y: server ${"%06x".format(img.getRGB(x, y) and 0xFFFFFF)} client ${"%06x".format(c.fb.pixel(x, y) and 0xFFFFFF)}")
                }
            }
            assertEquals(0, diff, "pixels differing from the server's own screenshot, within $box")
        }
        c.close()
    }

    @Test fun everyEncodingTheServerOffersDecodesTheSamePixels() {
        if (server == null) return
        val ref = connect(listOf(Encoding.ZRLE))
        for (enc in listOf(Encoding.HEXTILE, Encoding.RAW)) {
            val c = connect(listOf(enc))
            assertTrue((c.encodingsSeen[enc] ?: 0) > 0, "server didn't use ${Encoding.name(enc)}: ${c.encodingsSeen}")
            var diff = 0
            for (y in 0 until ref.fb.height) for (x in 0 until ref.fb.width)
                if (!masked(ref.fb.pixels, ref.fb.width, x, y) && ref.fb.pixel(x, y) != c.fb.pixel(x, y)) diff++
            assertEquals(0, diff, "${Encoding.name(enc)} differs from ZRLE")
            c.close()
        }
        ref.close()
    }

    @Test fun threeMonitorLayoutOnRequest() {
        if (server == null) return
        val c = connect()
        assertTrue(Encoding.EXTENDED_DESKTOP_SIZE in c.serverSupports)
        c.setDesktopSize(5760, 1080, (0 until 3).map { RemoteScreen(it + 1L, it * 1920, 0, 1920, 1080) })
        while (c.lastResizeStatus == null) { waitForUpdate(c); c.requestUpdate() }
        assertEquals(DesktopSizeStatus.OK, c.lastResizeStatus)
        assertEquals(5760, c.fb.width)
        assertEquals(listOf(0, 1920, 3840), c.fb.screens.map { it.x })
        assertTrue(c.fb.screens.all { it.w == 1920 && it.h == 1080 })
        // put the server back to one monitor so the other tests see the original desktop
        c.setDesktopSize(1920, 1080, listOf(RemoteScreen(1, 0, 0, 1920, 1080)))
        c.requestUpdate()
        var rounds = 0
        while (c.fb.width != 1920) {
            val u = waitForUpdate(c)
            println("restore round ${rounds++}: $u status=${c.lastResizeStatus} fb=${c.fb.width}x${c.fb.height}")
            c.requestUpdate()
        }
        assertEquals(DesktopSizeStatus.OK, c.lastResizeStatus)
        c.close()
    }
}
