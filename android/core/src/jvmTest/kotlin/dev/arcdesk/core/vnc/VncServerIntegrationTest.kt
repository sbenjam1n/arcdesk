package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Against real VNC servers from android/testinfra/vnc (TigerVNC Xvnc, x11vnc, x0vncserver). Skipped
 * unless ARCDESK_VNC_SERVER=host:port is set; run them with android/testinfra/vnc/run-integration.sh.
 *
 * ARCDESK_VNC_KIND names the server (xvnc, x11vnc, x0vncserver), which decides what is expected of it.
 * ARCDESK_VNC_EXEC is a command prefix that runs a command inside the server's container (where
 * DISPLAY=:1), for example "docker exec NAME"; without it, the tests that look inside are skipped.
 *
 * Rung C-1: the decoded desktop matches the server's own screenshot pixel for pixel.
 * Rung C-2: a three-monitor layout requested with SetDesktopSize comes back as three screens.
 * Task 3.8: pointer, buttons, wheel and typed text arrive in the X server as sent.
 */
class VncServerIntegrationTest {
    private val server = System.getenv("ARCDESK_VNC_SERVER")
    private val password = System.getenv("VNC_PASSWORD")
    private val kind = System.getenv("ARCDESK_VNC_KIND") ?: "xvnc"
    private val exec = System.getenv("ARCDESK_VNC_EXEC")

    /** Encodings each server sends when asked for them alone (the first is the reference). */
    private val serverEncodings = mapOf(
        "xvnc" to listOf(Encoding.ZRLE, Encoding.HEXTILE, Encoding.RAW),
        "x0vncserver" to listOf(Encoding.ZRLE, Encoding.HEXTILE, Encoding.RAW),
        "x11vnc" to listOf(Encoding.ZRLE, Encoding.HEXTILE, Encoding.ZLIB, Encoding.RAW),
    )
    private val canSetLayout = kind == "xvnc"
    /** x11vnc passes X buttons 1–5 only, so there is no horizontal wheel (6, 7) through it. */
    private val wheelButtons = if (kind == "x11vnc") listOf(4, 5) else listOf(4, 5, 6, 7)
    private val detectsWindowCopies = kind == "xvnc"

    // xclock redraws every second and xeyes follows the pointer; the rest of the test desktop is static
    private val dynamic = listOf(Rect(1490, 690, 285, 285), Rect(1590, 90, 230, 175))

    private fun connect(encodings: List<Int>? = null): RfbClient {
        val (host, port) = server!!.split(":")
        val t = SocketTransport(host, port.toInt(), readTimeoutMs = 10_000)
        val c = if (encodings == null) RfbClient(t, password = { password }) else RfbClient(t, password = { password }, preferred = encodings)
        c.handshake()
        // Until the cursor moves to where this client points, TigerVNC draws the pointer into the
        // framebuffer itself, which xwd leaves out; placePointer makes it send a cursor shape instead.
        c.placePointer(1000, 800)
        fullFrame(c)
        // The cursor shape follows once the server has seen the pointer arrive (Xvnc sends an empty
        // shape first). Servers that never send one just take the time limit.
        val end = System.currentTimeMillis() + 2500
        while (c.fb.cursor == null && System.currentTimeMillis() < end) { waitForUpdate(c); c.requestUpdate() }
        if (c.fb.cursor != null) follow(c, 300)
        return c
    }

    /** Request a full frame and wait until image rectangles have covered it (Xvnc sends the layout first). */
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

    /** Keep the framebuffer current for [ms] (xclock guarantees an update at least every second). */
    private fun follow(c: RfbClient, ms: Long) {
        val end = System.nanoTime() + ms * 1_000_000
        c.requestUpdate()
        while (System.nanoTime() < end) { waitForUpdate(c); c.requestUpdate() }
    }

    private fun masked(x: Int, y: Int) = dynamic.any { x >= it.x && x < it.right && y >= it.y && y < it.bottom }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Run [cmd] inside the server's container and return its standard output. */
    private fun inServer(cmd: String): ByteArray {
        val p = ProcessBuilder("sh", "-c", "$exec sh -c ${quote(cmd)}").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.readBytes()
        p.waitFor(30, TimeUnit.SECONDS)
        return out
    }

    private fun eventually(what: String, timeoutMs: Long = 4000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) { if (System.currentTimeMillis() > end) fail("timed out waiting for $what"); Thread.sleep(100) }
    }

    private fun assertMatchesServerScreenshot(c: RfbClient) {
        val img = ImageIO.read(ByteArrayInputStream(inServer("xwd -root -silent | xwdtopnm 2>/dev/null | pnmtopng")))
            ?: error("server screenshot produced no image")
        assertEquals(c.fb.width, img.width); assertEquals(c.fb.height, img.height)
        var diff = 0
        var box: Rect? = null
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (masked(x, y)) continue
            if ((img.getRGB(x, y) and 0xFFFFFF) != (c.fb.pixel(x, y) and 0xFFFFFF)) {
                diff++
                box = box?.union(Rect(x, y, 1, 1)) ?: Rect(x, y, 1, 1)
                if (diff <= 5) println("$kind: diff at $x,$y: server ${"%06x".format(img.getRGB(x, y) and 0xFFFFFF)} client ${"%06x".format(c.fb.pixel(x, y) and 0xFFFFFF)}")
            }
        }
        assertEquals(0, diff, "$kind: pixels differing from the server's own screenshot, within $box")
    }

    @Test fun matchesServerScreenshotPixelForPixel() {
        if (server == null) return
        val c = connect()
        assertEquals(1920, c.fb.width)
        assertTrue((c.encodingsSeen[Encoding.ZRLE] ?: 0) > 0, "$kind: expected ZRLE, saw ${c.encodingsSeen}")
        if (kind == "xvnc") {
            val cur = c.fb.cursor
            assertTrue(cur != null && cur.w in 1..64 && cur.h in 1..64, "expected a cursor shape from Xvnc, got $cur")
        }
        println("$kind: cursor ${c.fb.cursor?.let { "${it.w}x${it.h} hotspot ${it.hotX},${it.hotY}" }}; encodings ${c.encodingsSeen.mapKeys { Encoding.name(it.key) }}")
        if (exec != null) assertMatchesServerScreenshot(c)
        c.close()
    }

    @Test fun everyEncodingTheServerOffersDecodesTheSamePixels() {
        if (server == null) return
        val encodings = serverEncodings.getValue(kind)
        val ref = connect(listOf(encodings[0]))
        for (enc in encodings.drop(1)) {
            val c = connect(listOf(enc))
            assertTrue((c.encodingsSeen[enc] ?: 0) > 0, "$kind didn't use ${Encoding.name(enc)}: ${c.encodingsSeen}")
            var diff = 0
            for (y in 0 until ref.fb.height) for (x in 0 until ref.fb.width)
                if (!masked(x, y) && ref.fb.pixel(x, y) != c.fb.pixel(x, y)) diff++
            assertEquals(0, diff, "$kind: ${Encoding.name(enc)} differs from ${Encoding.name(encodings[0])}")
            c.close()
        }
        ref.close()
    }

    @Test fun threeMonitorLayoutOnRequest() {
        if (server == null || !canSetLayout) return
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
        while (c.fb.width != 1920) { waitForUpdate(c); c.requestUpdate() }
        assertEquals(DesktopSizeStatus.OK, c.lastResizeStatus)
        c.close()
    }

    /** Moving a window makes Xvnc send CopyRect; the result must still equal the server's screenshot. */
    @Test fun copyRectFromAMovedWindow() {
        if (server == null || exec == null || !detectsWindowCopies) return
        val c = connect()
        val before = c.encodingsSeen[Encoding.COPY_RECT] ?: 0
        try {
            inServer("xdotool search --class xterm windowmove 200 140")
            val end = System.currentTimeMillis() + 8000
            c.requestUpdate()
            while ((c.encodingsSeen[Encoding.COPY_RECT] ?: 0) == before) {
                if (System.currentTimeMillis() > end) fail("no CopyRect within 8 s of moving a window: ${c.encodingsSeen}")
                waitForUpdate(c); c.requestUpdate()
            }
            follow(c, 1500)
            assertMatchesServerScreenshot(c)
        } finally {
            inServer("xdotool search --class xterm windowmove 60 60")
        }
        c.close()
    }

    /** Pointer, buttons, wheel and typed text, as the X server sees them (xdotool, xinput, the xterm's output file). */
    @Test fun inputArrivesAsSent() {
        if (server == null || exec == null) return
        val c = connect()

        // buttons and wheel over the bare root window: XI2 raw events record the button numbers
        val xi = ProcessBuilder("sh", "-c", "$exec sh -c ${quote("timeout 5 stdbuf -oL xinput test-xi2 --root")}")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        Thread.sleep(1500)
        c.pointer(1000, 800, 1); c.pointer(1000, 800, 0)     // left click
        c.scroll(1000, 800, dy = 1)                           // button 4
        c.scroll(1000, 800, dy = -1)                          // button 5
        c.scroll(1000, 800, dy = 0, dx = -1)                  // button 6
        c.scroll(1000, 800, dy = 0, dx = 1)                   // button 7
        val log = xi.inputStream.bufferedReader().readText()
        xi.waitFor(10, TimeUnit.SECONDS)
        val pressed = Regex("""\(RawButtonPress\)\s+device: \d+ \(\d+\)\s+detail: (\d+)""").findAll(log).map { it.groupValues[1].toInt() }.toList()
        val collapsed = pressed.fold(listOf<Int>()) { acc, b -> if (acc.lastOrNull() == b) acc else acc + b }
        assertEquals(listOf(1) + wheelButtons, collapsed, "$kind: raw button presses seen by the X server")

        // pointer position
        c.pointer(480, 400, 0)
        eventually("pointer at 480,400") { String(inServer("xdotool getmouselocation")).startsWith("x:480 y:400") }

        // typed text reaches the xterm under the pointer, which writes it to /tmp/typed
        val text = "Hello, ArcDesk ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
        assertEquals(text.length + 1, c.typeText(text + "\n"))
        eventually("typed text in the xterm") { text in String(inServer("cat /tmp/typed")) }
        // bare keysyms, with the server adding Shift itself (x0vncserver 1.12 drops characters instead)
        if (kind != "x0vncserver") {
            val bare = "Bare Keysyms ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
            c.typeText(bare + "\n", shiftHint = false)
            eventually("bare-keysym text in the xterm") { bare in String(inServer("cat /tmp/typed")) }
        }
        c.close()
    }
}
