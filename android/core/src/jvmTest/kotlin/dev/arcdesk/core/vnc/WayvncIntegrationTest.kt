package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Against wayvnc 0.9 on headless Sway (android/testinfra/vnc/wayvnc), the Wayland server of the
 * matrix (3.1). Skipped unless ARCDESK_VNC_KIND=wayvnc; run with android/testinfra/vnc/run-integration.sh wayvnc.
 *
 * Sway has two outputs, each served by its own wayvnc: HEADLESS-1 (1920x1080) on ARCDESK_VNC_SERVER
 * and HEADLESS-2 (1280x720) on ARCDESK_VNC_SECOND, which is mode B (index 8.4) on Wayland. With a
 * certificate (ARCDESK_VNC_TLS_SHA256) both ask for VeNCrypt X509Plain, user "arcdesk".
 * ARCDESK_VNC_EXEC runs commands inside the container: grim for the compositor's own screenshot,
 * wl-copy and wl-paste for the clipboard, /tmp/wev.log for the input events a window received.
 */
class WayvncIntegrationTest {
    private val kind = System.getenv("ARCDESK_VNC_KIND")
    private val server = System.getenv("ARCDESK_VNC_SERVER")?.takeIf { kind == "wayvnc" }
    private val second = System.getenv("ARCDESK_VNC_SECOND")?.takeIf { it.isNotBlank() }
    private val password = System.getenv("VNC_PASSWORD")
    private val exec = System.getenv("ARCDESK_VNC_EXEC")
    private val tlsSha256 = System.getenv("ARCDESK_VNC_TLS_SHA256")?.takeIf { it.isNotBlank() }

    // where start.sh puts things on HEADLESS-1
    private val terminal = Rect(60, 60, 540, 312)          // foot, writing what is typed to /tmp/typed
    private val wev = Rect(900, 750, 400, 200)             // logs the events it receives to /tmp/wev.log
    private val clock = Rect(1490, 690, 110, 50)           // redraws every second
    private val photo = Rect(1050, 300, 400, 300)
    /** The clock in the terminal on HEADLESS-2, in that output's coordinates. */
    private val secondClock = Rect(95, 120, 120, 30)

    private fun connect(address: String = server!!, encodings: List<Int>? = null, jpegQuality: Int? = null,
                        pass: String? = password, tls: JvmTls? = tlsFor(address)): RfbClient {
        val (host, port) = address.split(":")
        val c = RfbClient(SocketTransport(host, port.toInt(), readTimeoutMs = 10_000), password = { pass },
                          username = { "arcdesk" }, preferred = encodings ?: RfbClient.DEFAULT_ENCODINGS,
                          jpeg = ImageIoJpegDecoder.takeIf { jpegQuality != null }, jpegQuality = jpegQuality,
                          tls = tls, requireEncryption = tls != null)
        c.handshake()
        fullFrame(c)
        return c
    }

    private fun tlsFor(address: String) = tlsSha256?.let { val (h, p) = address.split(":"); JvmTls(h, p.toInt(), pins = listOf(it)) }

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

    /** Keep the framebuffer current for [ms] (the clock changes every second). */
    private fun follow(c: RfbClient, ms: Long) {
        val end = System.nanoTime() + ms * 1_000_000
        c.requestUpdate()
        while (System.nanoTime() < end) { waitForUpdate(c); c.requestUpdate() }
    }

    private fun eventually(c: RfbClient, what: String, timeoutMs: Long = 5000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > end) fail("wayvnc: timed out waiting for $what")
            c.requestUpdate(); waitForUpdate(c)
        }
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun inServer(cmd: String): ByteArray {
        val p = ProcessBuilder("sh", "-c", "$exec in-sway sh -c ${quote(cmd)}").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.readBytes()
        p.waitFor(30, TimeUnit.SECONDS)
        return out
    }

    private fun grim(output: String) = ImageIO.read(ByteArrayInputStream(inServer("grim -o $output -t png -")))
        ?: error("grim produced no image of $output")

    private fun assertMatchesGrim(c: RfbClient, output: String, masked: List<Rect> = listOf(clock)) {
        val img = grim(output)
        assertEquals(img.width to img.height, c.fb.width to c.fb.height, "wayvnc: framebuffer size against $output")
        var diff = 0
        var box: Rect? = null
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (masked.any { x >= it.x && x < it.right && y >= it.y && y < it.bottom }) continue
            if ((img.getRGB(x, y) and 0xFFFFFF) != (c.fb.pixel(x, y) and 0xFFFFFF)) {
                diff++
                box = box?.union(Rect(x, y, 1, 1)) ?: Rect(x, y, 1, 1)
                if (diff <= 5) println("wayvnc: diff at $x,$y: grim ${"%06x".format(img.getRGB(x, y) and 0xFFFFFF)} client ${"%06x".format(c.fb.pixel(x, y) and 0xFFFFFF)}")
            }
        }
        assertEquals(0, diff, "wayvnc: pixels differing from grim's screenshot of $output, within $box")
    }

    @Test fun passwordOverVeNCryptAndTheCertificateIsChecked() {
        if (server == null || tlsSha256 == null) return
        val (host, port) = server.split(":")
        val unpinned = assertFailsWith<UntrustedCertificateException> { connect(tls = JvmTls(host, port.toInt())) }
        assertEquals(JvmTls.normalize(tlsSha256), JvmTls.normalize(unpinned.sha256))
        assertFailsWith<RfbException> { connect(pass = "wrong password") }
        val tls = tlsFor(server)!!
        val c = connect(tls = tls)
        assertTrue(c.encrypted)
        assertEquals(VeNCrypt.X509_PLAIN, c.vencryptSubtype, "wayvnc: VeNCrypt subtype")
        println("wayvnc: RFB 3.${c.minor}, VeNCrypt ${VeNCrypt.name(c.vencryptSubtype ?: 0)} over ${tls.protocol} ${tls.cipherSuite}, desktop \"${c.desktopName}\" " +
                "${c.fb.width}x${c.fb.height}; server supports ${c.serverSupports.map { Encoding.name(it) }}")
        c.close()
    }

    /** Rung C-1 on Wayland: the decoded desktop is the compositor's own screenshot, pixel for pixel. */
    @Test fun matchesTheCompositorsScreenshot() {
        if (server == null || exec == null) return
        val c = connect()
        assertEquals(1920 to 1080, c.fb.width to c.fb.height)
        println("wayvnc: cursor ${c.fb.cursor?.let { "${it.w}x${it.h}" }}; encodings ${c.encodingsSeen.mapKeys { Encoding.name(it.key) }}; " +
                "continuous updates ${c.continuousUpdatesSupported}; QEMU keys ${c.qemuKeysSupported}; extended clipboard ${c.clipboardCaps?.toString(16)}")
        assertTrue((c.encodingsSeen[Encoding.ZRLE] ?: 0) > 0, "wayvnc: expected ZRLE, saw ${c.encodingsSeen}")
        follow(c, 500)
        assertMatchesGrim(c, "HEADLESS-1")
        c.close()
    }

    /** Mode B: the second output is a second server, on its own port, with its own size. */
    @Test fun secondOutputOnItsOwnPort() {
        if (server == null || second == null || exec == null) return
        val a = connect()
        val b = connect(second)
        assertEquals(1280 to 720, b.fb.width to b.fb.height)
        follow(b, 300)        // the first client after wayvnc starts gets a grey frame before the first capture
        assertMatchesGrim(b, "HEADLESS-2", masked = listOf(secondClock))
        // both at once, each still current
        follow(a, 500); assertMatchesGrim(a, "HEADLESS-1")
        a.close(); b.close()
    }

    /** Encodings wayvnc sends when asked for them alone; anything else falls back to Raw. */
    private val encodings = listOf(Encoding.ZRLE, Encoding.TIGHT, Encoding.RAW)

    @Test fun everyEncodingTheServerOffersDecodesTheSamePixels() {
        if (server == null || exec == null) return
        for (enc in encodings) {
            val c = connect(encodings = listOf(enc))
            assertTrue((c.encodingsSeen[enc] ?: 0) > 0, "wayvnc didn't use ${Encoding.name(enc)}: ${c.encodingsSeen}")
            if (enc == Encoding.TIGHT) println("wayvnc: lossless Tight methods ${c.tightStats}")
            follow(c, 300)
            assertMatchesGrim(c, "HEADLESS-1")
            c.close()
        }
        // offered something it does not have, it sends Raw
        for (enc in listOf(Encoding.HEXTILE, Encoding.ZLIB, Encoding.TRLE)) {
            val c = connect(encodings = listOf(enc))
            println("wayvnc: offered only ${Encoding.name(enc)}: sent ${c.encodingsSeen.mapKeys { Encoding.name(it.key) }}")
            c.close()
        }
    }

    @Test fun tightJpegIsCloseToTheCompositorsScreenshot() {
        if (server == null || exec == null) return
        val c = connect(encodings = listOf(Encoding.TIGHT), jpegQuality = 6)
        follow(c, 300)
        println("wayvnc: Tight q6 methods ${c.tightStats}; ${c.bytesReceived} bytes")
        assertTrue((c.tightStats["jpeg"] ?: 0) > 0, "wayvnc sent no JPEG: ${c.tightStats}")
        val img = grim("HEADLESS-1")
        var sumIn = 0L; var nIn = 0L; var sumOut = 0L; var nOut = 0L
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (x >= clock.x && x < clock.right && y >= clock.y && y < clock.bottom) continue
            val a = img.getRGB(x, y); val b = c.fb.pixel(x, y)
            val e = (0..2).sumOf { kotlin.math.abs(((a ushr (8 * it)) and 0xFF) - ((b ushr (8 * it)) and 0xFF)) }
            if (x >= photo.x && x < photo.right && y >= photo.y && y < photo.bottom) { sumIn += e; nIn++ } else { sumOut += e; nOut++ }
        }
        println("wayvnc: JPEG error per channel: photo mean %.2f; elsewhere mean %.4f".format(sumIn / 3.0 / nIn, sumOut / 3.0 / nOut))
        assertTrue(sumIn / 3.0 / nIn < 6.0, "wayvnc: photo too far from the compositor's pixels")
        assertTrue(sumOut / 3.0 / nOut < 2.0, "wayvnc: too far from the compositor's pixels outside the photo")
        c.close()
    }

    /** The log of what wev's window received since [from] (bytes). */
    private fun wevLog(from: Int) = String(inServer("tail -c +${from + 1} /tmp/wev.log"))
    private fun wevSize() = String(inServer("stat -c %s /tmp/wev.log")).trim().toInt()

    /** Pointer, buttons, wheel and keys as a Wayland client receives them (wev), and typed text in the terminal. */
    @Test fun inputArrivesAsSent() {
        if (server == null || exec == null) return
        val c = connect()
        // into wev's window: it gets keyboard focus with the pointer (focus follows the mouse)
        val start = wevSize()
        c.pointer(wev.x + 100, wev.y + 50, 0)
        c.pointer(wev.x + 120, wev.y + 60, 0)
        eventually(c, "the pointer in wev's window") { "motion" in wevLog(start) }
        c.pointer(wev.x + 120, wev.y + 60, 1); c.pointer(wev.x + 120, wev.y + 60, 0)
        c.scroll(wev.x + 120, wev.y + 60, dy = 1)
        c.scroll(wev.x + 120, wev.y + 60, dy = -1)
        c.scroll(wev.x + 120, wev.y + 60, dy = 0, dx = -1)
        c.scroll(wev.x + 120, wev.y + 60, dy = 0, dx = 1)
        follow(c, 700)
        val log = wevLog(start)
        val motion = Regex("""motion: time: \d+; x, y: ([\d.]+), ([\d.]+)""").findAll(log).map { it.groupValues[1].toDouble().toInt() to it.groupValues[2].toDouble().toInt() }.toList()
        assertEquals(120 to 60, motion.lastOrNull(), "wayvnc: last pointer position in wev's window:\n$log")
        val buttons = Regex("""button: (\d+) \(\w+\), state: (\d)""").findAll(log).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        assertEquals(listOf(272 to 1, 272 to 0), buttons, "wayvnc: left button press and release (BTN_LEFT 272)")
        val axes = Regex("""axis: time: \d+; axis: (\d) \(\w+ ?\w*\), value: (-?[\d.]+)""").findAll(log).map { it.groupValues[1].toInt() to it.groupValues[2].toDouble() }.toList()
        val signs = axes.map { (axis, v) -> axis to kotlin.math.sign(v).toInt() }.fold(listOf<Pair<Int, Int>>()) { acc, p -> if (acc.lastOrNull() == p) acc else acc + p }
        println("wayvnc: wheel as axis events (axis, value): $axes")
        // VNC buttons 4, 5, 6, 7: up, down, left, right; Wayland axis 0 is vertical, 1 horizontal, negative is up or left
        assertEquals(listOf(0 to -1, 0 to 1, 1 to -1, 1 to 1), signs, "wayvnc: wheel directions:\n$log")

        // keys: scancodes if wayvnc takes QEMU extended key events, then keysyms
        if (c.qemuKeysSupported) {
            val from = wevSize()
            val codes = listOf(30, 48, 46, 2, 57, 28, 103, 108, 125)       // a b c 1 space enter up down super
            for (ev in codes) { val xt = XtScancode.fromEvdev(ev); c.keyScancode(0, xt, true); c.keyScancode(0, xt, false) }
            follow(c, 500)
            // wev binds the keyboard once per virtual keyboard (one per wayvnc), so each event shows up once per binding
            val pressed = Regex("""key: serial: (\d+); time: \d+; key: (\d+); state: 1""").findAll(wevLog(from))
                .map { it.groupValues[1] to it.groupValues[2].toInt() }.distinct().map { it.second - 8 }.toList()   // xkb keycode = evdev + 8
            println("wayvnc: ${codes.size} scancodes arrived as the evdev keys $pressed")
            assertEquals(codes, pressed, "wayvnc: evdev codes of the keys wev saw")
        }
        val keysFrom = wevSize()
        c.typeText("aB1")
        follow(c, 500)
        val syms = Regex("""sym: (\S+)""").findAll(wevLog(keysFrom)).map { it.groupValues[1] }.toList()
        println("wayvnc: typing aB1 gave key events with syms $syms")
        assertTrue(listOf("a", "B", "1").all { it in syms }, "wayvnc: typed keysyms in wev: $syms")

        // typed text in the terminal under the pointer
        c.pointer(terminal.x + 200, terminal.y + 150, 0)
        follow(c, 300)
        val text = "Hello, ArcDesk ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
        assertEquals(text.length + 1, c.typeText(text + "\n"))
        eventually(c, "typed text in the terminal") { text in String(inServer("cat /tmp/typed")) }
        val bare = "Bare Keysyms ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
        c.typeText(bare + "\n", shiftHint = false)
        eventually(c, "bare-keysym text in the terminal") { bare in String(inServer("cat /tmp/typed")) }
        c.close()
    }

    /** The clipboard both ways, through Sway's data-control protocol (wl-copy, wl-paste). */
    @Test fun clipboardBothWays() {
        if (server == null || exec == null) return
        val c = connect()
        println("wayvnc: extended clipboard caps ${c.clipboardCaps?.toString(16)}, max text ${c.clipboardMaxText}")
        val events = LinkedBlockingQueue<ServerEvent>()
        val reader = thread(isDaemon = true) { try { while (true) events.add(c.readMessage()) } catch (_: Exception) {} }
        val n = Random.nextInt(1000, 9999)
        val toServer = "ArcDesk café ✓ 世界 $n\nsecond line"
        c.cutText(toServer)
        val end = System.currentTimeMillis() + 5000
        var pasted = ""
        while (pasted != toServer && System.currentTimeMillis() < end) { Thread.sleep(200); pasted = String(inServer("timeout 2 wl-paste -n"), Charsets.UTF_8) }
        println("wayvnc: client to server: ${if (pasted == toServer) "exact" else "got \"$pasted\""}")
        val toClient = "from the server ✓ 漢字 $n\nok"
        inServer("printf '%s' ${quote(toClient)} | wl-copy")
        var received: String? = null
        val end2 = System.currentTimeMillis() + 5000
        while (received == null && System.currentTimeMillis() < end2) {
            val e = events.poll(200, TimeUnit.MILLISECONDS)
            if (e is ServerEvent.CutText && "server" in e.text) received = e.text
        }
        println("wayvnc: server to client: ${if (received == toClient) "exact" else "got \"$received\""}")
        c.close(); reader.join(2000)
        assertEquals(toServer, pasted, "wayvnc: client to server")
        assertEquals(toClient, received, "wayvnc: server to client")
    }

    /** Mode C on Wayland: a client-requested size changes the headless output; a multi-screen layout does not. */
    @Test fun desktopSizeOnRequest() {
        if (server == null || exec == null) return
        val c = connect()
        if (Encoding.EXTENDED_DESKTOP_SIZE !in c.serverSupports) { println("wayvnc: no ExtendedDesktopSize"); c.close(); return }
        try {
            c.setDesktopSize(2560, 1440, listOf(RemoteScreen(1, 0, 0, 2560, 1440)))
            while (c.lastResizeStatus == null) { waitForUpdate(c); c.requestUpdate() }
            println("wayvnc: SetDesktopSize 2560x1440: ${c.lastResizeStatus}, framebuffer ${c.fb.width}x${c.fb.height}, screens ${c.fb.screens}")
            assertTrue(c.lastResizeStatus in listOf(DesktopSizeStatus.OK, DesktopSizeStatus.FORWARDED), "wayvnc: SetDesktopSize ${c.lastResizeStatus}")
            run {
                val end = System.currentTimeMillis() + 5000
                while (c.fb.width != 2560 && System.currentTimeMillis() < end) { waitForUpdate(c); c.requestUpdate() }
                println("wayvnc: then the framebuffer is ${c.fb.width}x${c.fb.height}, screens ${c.fb.screens}")
                assertEquals(2560 to 1440, c.fb.width to c.fb.height, "wayvnc: framebuffer after the forwarded request")
                eventually(c, "Sway's output at 2560x1440") { "2560x1440" in String(inServer("swaymsg -t get_outputs -r | jq -r '.[] | select(.name==\"HEADLESS-1\") | \"\\(.rect.width)x\\(.rect.height)\"'")) }
            }
            val two = connect()                         // a fresh client, so its first result is this one
            two.setDesktopSize(3840, 1080, listOf(RemoteScreen(1, 0, 0, 1920, 1080), RemoteScreen(2, 1920, 0, 1920, 1080)))
            val end = System.currentTimeMillis() + 5000
            while (two.lastResizeStatus == null && System.currentTimeMillis() < end) { waitForUpdate(two); two.requestUpdate() }
            println("wayvnc: SetDesktopSize with two screens: ${two.lastResizeStatus}, framebuffer ${two.fb.width}x${two.fb.height}, screens ${two.fb.screens}")
            two.close()
        } finally {
            c.setDesktopSize(1920, 1080, listOf(RemoteScreen(1, 0, 0, 1920, 1080)))
            val end = System.currentTimeMillis() + 5000
            while (c.fb.width != 1920 && System.currentTimeMillis() < end) { waitForUpdate(c); c.requestUpdate() }
            c.close()
        }
    }
}
