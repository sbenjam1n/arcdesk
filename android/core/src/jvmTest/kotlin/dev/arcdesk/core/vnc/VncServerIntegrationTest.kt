package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Against real VNC servers from android/testinfra/vnc (TigerVNC Xvnc, x11vnc, x0vncserver). Skipped
 * unless ARCDESK_VNC_SERVER=host:port is set; run them with android/testinfra/vnc/run-integration.sh.
 * wayvnc has its own tests ([WayvncIntegrationTest]).
 *
 * ARCDESK_VNC_KIND names the server (xvnc, x11vnc, x11vnc-clip, x0vncserver), which decides what is
 * expected of it. x11vnc-clip is x11vnc exporting one monitor of a wider X screen: the framebuffer's
 * origin is at ARCDESK_VNC_ORIGIN ("x,y") in the X screen, where the X tools work.
 * ARCDESK_VNC_EXEC is a command prefix that runs a command inside the server's container (where
 * DISPLAY=:1), for example "docker exec NAME"; without it, the tests that look inside are skipped.
 *
 * Rung C-1: the decoded desktop matches the server's own screenshot pixel for pixel.
 * Rung C-2: a three-monitor layout requested with SetDesktopSize comes back as three screens.
 * Task 3.8: pointer, buttons, wheel and typed text arrive in the X server as sent.
 */
class VncServerIntegrationTest {
    private val server = System.getenv("ARCDESK_VNC_SERVER")?.takeIf { System.getenv("ARCDESK_VNC_KIND") != "wayvnc" }
    private val password = System.getenv("VNC_PASSWORD")
    private val kind = System.getenv("ARCDESK_VNC_KIND") ?: "xvnc"
    /** The server the expectations come from: a clipped x11vnc is still x11vnc. */
    private val base = kind.removeSuffix("-clip")
    private val exec = System.getenv("ARCDESK_VNC_EXEC")
    /** Where the framebuffer's (0, 0) is in the X screen. */
    private val ox: Int
    private val oy: Int
    init {
        val o = System.getenv("ARCDESK_VNC_ORIGIN")?.takeIf { it.isNotBlank() }?.split(",")?.map { it.trim().toInt() } ?: listOf(0, 0)
        ox = o[0]; oy = o[1]
    }
    /** An X screen position for a framebuffer position, as xdotool takes it: "x y". */
    private fun xy(x: Int, y: Int) = "${x + ox} ${y + oy}"

    /** Encodings each server sends when asked for them alone (the first is the reference). */
    private val serverEncodings = mapOf(
        "xvnc" to listOf(Encoding.ZRLE, Encoding.TIGHT, Encoding.HEXTILE, Encoding.RAW),
        "x0vncserver" to listOf(Encoding.ZRLE, Encoding.TIGHT, Encoding.HEXTILE, Encoding.RAW),
        "x11vnc" to listOf(Encoding.ZRLE, Encoding.TIGHT, Encoding.HEXTILE, Encoding.ZLIB, Encoding.RAW),
    )
    private val canSetLayout = base == "xvnc"
    /** x11vnc passes X buttons 1–5 only, so there is no horizontal wheel (6, 7) through it. */
    private val wheelButtons = if (base == "x11vnc") listOf(4, 5) else listOf(4, 5, 6, 7)
    private val detectsWindowCopies = base == "xvnc"
    /** TigerVNC uses JPEG only for photo-like areas; x11vnc also uses it for anti-aliased text. */
    private val jpegOnlyForPhotos = base != "x11vnc"

    // xclock redraws every second and xeyes follows the pointer; the rest of the test desktop is static
    private val dynamic = listOf(Rect(1490, 690, 285, 285), Rect(1590, 90, 230, 175))
    /** The photo-like window (fractal clouds times a rainbow), where servers choose JPEG or the gradient filter. */
    private val photo = Rect(1050, 300, 400, 300)

    /** VeNCrypt: where the server offers it (x11vnc needs a second instance), and the test certificate. */
    private val tlsServer = System.getenv("ARCDESK_VNC_TLS_SERVER")?.takeIf { it.isNotBlank() }
    private val tlsCa = System.getenv("ARCDESK_VNC_TLS_CA")?.takeIf { it.isNotBlank() }
    private val tlsSha256 = System.getenv("ARCDESK_VNC_TLS_SHA256")?.takeIf { it.isNotBlank() }

    private fun connect(encodings: List<Int>? = null, jpegQuality: Int? = null, compressLevel: Int? = null,
                        address: String = server!!, tls: JvmTls? = null,
                        cursorEncodings: List<Int> = listOf(Encoding.CURSOR_WITH_ALPHA, Encoding.CURSOR, Encoding.X_CURSOR),
                        extendedClipboard: Boolean = true): RfbClient {
        val (host, port) = address.split(":")
        val t = SocketTransport(host, port.toInt(), readTimeoutMs = 10_000)
        val c = RfbClient(t, password = { password }, preferred = encodings ?: RfbClient.DEFAULT_ENCODINGS,
                          jpeg = ImageIoJpegDecoder.takeIf { jpegQuality != null }, jpegQuality = jpegQuality, compressLevel = compressLevel,
                          tls = tls, requireEncryption = tls != null, cursorEncodings = cursorEncodings, offerExtendedClipboard = extendedClipboard)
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

    /** Wait for [check], keeping [c] serviced meanwhile (an update request and its answer per round), as a live client would. */
    private fun eventually(c: RfbClient, what: String, timeoutMs: Long = 5000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > end) fail("$kind: timed out waiting for $what")
            c.requestUpdate(); waitForUpdate(c)
        }
    }

    /** The X screen's own picture, from the framebuffer's origin on. */
    private fun serverScreenshot() = (ImageIO.read(ByteArrayInputStream(inServer("xwd -root -silent | xwdtopnm 2>/dev/null | pnmtopng")))
        ?: error("server screenshot produced no image")).let { if (ox == 0 && oy == 0) it else it.getSubimage(ox, oy, it.width - ox, it.height - oy) }

    private fun assertMatchesServerScreenshot(c: RfbClient) {
        val img = serverScreenshot()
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
        if (base == "xvnc") {
            val cur = c.fb.cursor
            assertTrue(cur != null && cur.w in 1..64 && cur.h in 1..64, "expected a cursor shape from Xvnc, got $cur")
        }
        println("$kind: cursor ${c.fb.cursor?.let { "${it.w}x${it.h} hotspot ${it.hotX},${it.hotY}" }}; encodings ${c.encodingsSeen.mapKeys { Encoding.name(it.key) }}")
        if (exec != null) assertMatchesServerScreenshot(c)
        c.close()
    }

    /** Pixels that differ between two framebuffers outside the masked areas, and their bounding box. */
    private fun difference(a: RfbClient, b: RfbClient): Pair<Int, Rect?> {
        var n = 0
        var box: Rect? = null
        for (y in 0 until a.fb.height) for (x in 0 until a.fb.width)
            if (!masked(x, y) && a.fb.pixel(x, y) != b.fb.pixel(x, y)) { n++; box = box?.union(Rect(x, y, 1, 1)) ?: Rect(x, y, 1, 1) }
        return n to box
    }

    /** Cursor shape encodings each server uses when offered alone. */
    private val cursorEncodingsUsed = mapOf(
        "xvnc" to listOf(Encoding.CURSOR, Encoding.X_CURSOR, Encoding.CURSOR_WITH_ALPHA),
        "x11vnc" to listOf(Encoding.CURSOR, Encoding.X_CURSOR),
        "x0vncserver" to listOf(Encoding.CURSOR, Encoding.X_CURSOR, Encoding.CURSOR_WITH_ALPHA),
    )

    @Test fun cursorShapeEncodingsAgree() {
        if (server == null || exec == null) return
        val shapes = mutableMapOf<Int, CursorShape>()
        for (enc in listOf(Encoding.CURSOR, Encoding.X_CURSOR, Encoding.CURSOR_WITH_ALPHA)) {
            val c = connect(cursorEncodings = listOf(enc))
            // x0vncserver sends a shape only when the cursor changes while a client is connected: pass over the xterm and back
            inServer("xdotool mousemove ${xy(480, 400)}; sleep 0.3; xdotool mousemove ${xy(1000, 800)}")
            follow(c, 1000)
            val shape = c.fb.cursor
            if ((c.encodingsSeen[enc] ?: 0) > 0 && shape != null) shapes[enc] = shape
            println("$kind: offered only ${Encoding.name(enc)}: shape ${shape?.let { "${it.w}x${it.h} hotspot ${it.hotX},${it.hotY}" }}")
            c.close()
        }
        assertEquals(cursorEncodingsUsed.getValue(base).toSet(), shapes.keys, "$kind: cursor encodings that delivered a shape")
        val rich = shapes[Encoding.CURSOR] ?: return
        for ((enc, s) in shapes) {
            // the pointer rests on the root window, whose cursor is two-coloured, so all three must agree exactly
            assertEquals(listOf(rich.w, rich.h, rich.hotX, rich.hotY), listOf(s.w, s.h, s.hotX, s.hotY), "$kind: ${Encoding.name(enc)} size and hotspot")
            assertContentEquals(rich.argb, s.argb, "$kind: ${Encoding.name(enc)} pixels differ from Cursor")
        }
    }

    /** Servers that confirm QEMU extended key events (x11vnc 0.9.16 does not). */
    private val qemuKeys = mapOf("xvnc" to true, "x11vnc" to false, "x0vncserver" to true)

    /**
     * Every scancode in [XtScancode] reaches the X server as the key with that evdev code (X keycode =
     * evdev + 8): checks the table against TigerVNC's own. The test servers run with RawKeyboard=1;
     * by default TigerVNC servers use the keysym and ignore the scancode.
     */
    @Test fun scancodesArriveAsTheSameKeys() {
        if (server == null || exec == null) return
        val c = connect()
        assertEquals(qemuKeys.getValue(base), c.qemuKeysSupported, "$kind: QEMU extended key events")
        if (!c.qemuKeysSupported) { c.close(); return }
        c.pointer(1000, 800, 0)                               // over the bare root window: the keys reach no client
        val xi = ProcessBuilder("sh", "-c", "$exec sh -c ${quote("timeout 6 stdbuf -oL xinput test-xi2 --root")}")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        Thread.sleep(1500)
        // lock keys twice, so Caps Lock and the others end as they started (the input test types afterwards)
        val codes = XtScancode.knownEvdev.flatMap { if (it in listOf(58, 69, 70)) listOf(it, it) else listOf(it) }
        for (ev in codes) { val xt = XtScancode.fromEvdev(ev); c.keyScancode(0, xt, true); c.keyScancode(0, xt, false) }
        val log = xi.inputStream.bufferedReader().readText()
        xi.waitFor(10, TimeUnit.SECONDS)
        val pressed = Regex("""\(RawKeyPress\)\s+device: \d+ \(\d+\)\s+detail: (\d+)""").findAll(log).map { it.groupValues[1].toInt() - 8 }.toList()
        assertEquals(codes, pressed, "$kind: evdev codes of the keys the X server saw")
        println("$kind: ${codes.toSet().size} scancodes arrived as the same keys")
        c.close()
    }

    /**
     * Clipboard both ways. Xvnc: the extended clipboard, in full Unicode. x11vnc 0.9.16: Latin-1 into
     * CUT_BUFFER0 only (it serves neither PRIMARY nor CLIPBOARD from client text, and sends no X
     * selection changes). x0vncserver 1.12: advertises the extended clipboard but has no clipboard.
     */
    @Test fun clipboardBothWays() {
        if (server == null || exec == null) return
        val c = connect()
        assertTrue(c.clipboardCaps != null, "$kind: extended clipboard capabilities")
        println("$kind: extended clipboard caps 0x${c.clipboardCaps!!.toString(16)}, max text ${c.clipboardMaxText}")
        val events = LinkedBlockingQueue<ServerEvent>()
        val reader = thread(isDaemon = true) { try { while (true) events.add(c.readMessage()) } catch (_: Exception) {} }
        val n = Random.nextInt(1000, 9999)
        when (base) {
            "xvnc" -> {
                val toServer = "ArcDesk ✓ 世界 🎉 $n\nsecond line"
                c.cutText(toServer)                       // notify; Xvnc asks for the text when xclip reads it
                assertEquals(toServer, String(inServer("timeout 5 xclip -o -selection clipboard"), Charsets.UTF_8), "$kind: client to server")
                val toClient = "from the server ✓ 漢字 $n\nok"
                inServer("printf '%s' ${quote(toClient)} > /tmp/clip; xclip -selection clipboard -i /tmp/clip >/dev/null 2>&1 &")
                val end = System.currentTimeMillis() + 5000
                var received: String? = null
                while (received == null && System.currentTimeMillis() < end) {
                    val e = events.poll(200, TimeUnit.MILLISECONDS)
                    if (e is ServerEvent.CutText && "server" in e.text) received = e.text
                }
                assertEquals(toClient, received, "$kind: server to client")
            }
            "x11vnc" -> {
                val toServer = "ArcDesk café ½ $n\nsecond line"
                c.cutText(toServer)                       // legacy Latin-1 first (see cutText), then UTF-8, which x11vnc drops
                Thread.sleep(500)
                assertEquals(toServer, String(inServer("xclip -o -selection buffer-cut"), Charsets.ISO_8859_1), "$kind: CUT_BUFFER0")
            }
        }
        c.close(); reader.join(2000)
    }

    @Test fun veNCryptChecksTheCertificate() {
        if (server == null || tlsServer == null || tlsSha256 == null || tlsCa == null) return
        val (host, portText) = tlsServer.split(":")
        val port = portText.toInt()
        fun handshake(tls: JvmTls) = RfbClient(SocketTransport(host, port, readTimeoutMs = 10_000), password = { password },
                                              tls = tls, requireEncryption = true).apply { handshake() }
        // an unknown certificate is refused, and the app is told its fingerprint (as openssl computes it)
        val e = assertFailsWith<UntrustedCertificateException> { handshake(JvmTls(host, port)) }
        assertEquals(JvmTls.normalize(tlsSha256), JvmTls.normalize(e.sha256))
        // pinned: a whole session, compared pixel for pixel with the server's screenshot
        val tls = JvmTls(host, port, pins = listOf(tlsSha256))
        val c = connect(address = tlsServer, tls = tls)
        assertTrue(c.encrypted)
        println("$kind: VeNCrypt ${VeNCrypt.name(c.vencryptSubtype ?: 0)} over ${tls.protocol} ${tls.cipherSuite}; ${c.bytesReceived} bytes")
        assertMatchesServerScreenshot(c)
        c.close()
        // a private CA: the chain is checked, and so is the host name
        val ca = CertificateFactory.getInstance("X.509").generateCertificate(File(tlsCa).inputStream()) as X509Certificate
        handshake(JvmTls(host, port, trustedCas = listOf(ca), systemTrust = false)).close()
        assertFailsWith<UntrustedCertificateException> { handshake(JvmTls("vnc.example.invalid", port, trustedCas = listOf(ca), systemTrust = false)) }
    }

    @Test fun everyEncodingTheServerOffersDecodesTheSamePixels() {
        if (server == null) return
        val encodings = serverEncodings.getValue(base)
        // Tight twice: default effort, then compression level 9 (which changes the methods some servers pick)
        for ((enc, level) in encodings.drop(1).map { it to null } + (Encoding.TIGHT to 9)) {
            // A decoding error shows up every time; something on screen changing between the two
            // connections does not. So a difference is reported, and the pair is connected once more.
            var result: Pair<Int, Rect?> = 0 to null
            for (attempt in 1..2) {
                val ref = connect(listOf(encodings[0]))
                val c = connect(listOf(enc), compressLevel = level)
                assertTrue((c.encodingsSeen[enc] ?: 0) > 0, "$kind didn't use ${Encoding.name(enc)}: ${c.encodingsSeen}")
                result = difference(ref, c)
                if (enc == Encoding.TIGHT && attempt == 1) println("$kind: lossless Tight (compress level ${level ?: "default"}) methods ${c.tightStats}")
                if (result.first > 0) println("$kind: attempt $attempt: ${Encoding.name(enc)} differs from ${Encoding.name(encodings[0])} in ${result.first} pixels within ${result.second}; cursors ${ref.fb.cursor?.w}/${c.fb.cursor?.w}")
                ref.close(); c.close()
                if (result.first == 0) break
            }
            assertEquals(0, result.first, "$kind: ${Encoding.name(enc)} differs from ${Encoding.name(encodings[0])} twice, within ${result.second}")
        }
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

    /** Tight with JPEG: the photo arrives as JPEG, close to the server's own screenshot, in far fewer bytes. */
    @Test fun tightJpegIsCloseToTheServerScreenshot() {
        if (server == null || exec == null) return
        val lossless = connect(listOf(Encoding.ZRLE))
        val losslessBytes = lossless.bytesReceived
        lossless.close()
        val c = connect(listOf(Encoding.TIGHT), jpegQuality = 6)
        val jpegs = c.tightStats["jpeg"] ?: 0
        // (byte counts include TigerVNC's later lossless refresh of JPEG areas, so they are not a bandwidth comparison)
        println("$kind: Tight q6 methods ${c.tightStats}; ${c.bytesReceived} bytes; ZRLE connection $losslessBytes bytes")
        assertTrue(jpegs > 0, "$kind sent no JPEG for the photo: ${c.tightStats}")
        val img = serverScreenshot()
        var sumIn = 0L; var nIn = 0L; var sumOut = 0L; var nOut = 0L; var maxOut = 0
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (masked(x, y)) continue
            val a = img.getRGB(x, y); val b = c.fb.pixel(x, y)
            val e = (0..2).sumOf { kotlin.math.abs(((a ushr (8 * it)) and 0xFF) - ((b ushr (8 * it)) and 0xFF)) }
            if (x >= photo.x && x < photo.right && y >= photo.y && y < photo.bottom) { sumIn += e; nIn++ }
            else { sumOut += e; nOut++; maxOut = maxOf(maxOut, e) }
        }
        val meanIn = sumIn / 3.0 / nIn
        val meanOut = sumOut / 3.0 / nOut
        println("$kind: JPEG error per channel: photo mean %.2f; elsewhere mean %.4f, max %d".format(meanIn, meanOut, maxOut))
        assertTrue(meanIn < 6.0, "$kind: photo too far from the server's pixels (mean $meanIn per channel)")
        if (jpegOnlyForPhotos) assertTrue(meanOut < 0.05, "$kind: lossy outside the photo (mean $meanOut per channel)")
        else assertTrue(meanOut < 2.0, "$kind: too far from the server's pixels outside the photo (mean $meanOut per channel)")
        c.close()
    }

    /** Continuous updates: changes arrive with no update requests; fences are answered; a ping measures RTT. */
    @Test fun continuousUpdatesWithoutRequests() {
        if (server == null) return
        val c = connect()
        if (base == "x11vnc") { println("$kind: continuous updates supported = ${c.continuousUpdatesSupported}"); c.close(); return }
        assertTrue(c.continuousUpdatesSupported, "$kind did not offer continuous updates")
        c.enableContinuousUpdates()
        fun readFor(ms: Long): Int {
            val end = System.currentTimeMillis() + ms
            var n = 0
            while (System.currentTimeMillis() < end) if (c.readMessage() is ServerEvent.Update) n++
            return n
        }
        // drain whatever answers the update requests connect() left open, then count unrequested updates
        readFor(500)
        val ticks = readFor(2500)
        assertTrue(ticks >= 2, "$kind: only $ticks updates in 2.5 s with continuous updates on")
        if (exec != null) {
            try {
                inServer("xdotool search --class xterm windowmove ${xy(200, 140)}")
                readFor(1500)
                assertMatchesServerScreenshot(c)
            } finally {
                inServer("xdotool search --class xterm windowmove ${xy(60, 60)}")
            }
        }
        c.pingFence()
        val end = System.currentTimeMillis() + 3000
        while (c.lastRttMs == null && System.currentTimeMillis() < end) c.readMessage()
        println("$kind: continuous updates: $ticks updates in 2.5 s; fences answered ${c.fencesAnswered}; ping RTT ${c.lastRttMs} ms")
        assertTrue(c.lastRttMs != null, "$kind: no answer to a fence ping")
        c.enableContinuousUpdates(false)
        while (c.readMessage() != ServerEvent.EndOfContinuousUpdates) { }
        assertTrue(!c.continuousUpdatesActive)
        c.close()
    }

    /**
     * Adaptive quality (3.10) on a link shaped with tc inside the container. A slideshow of photo-like
     * images (a new one every 300 ms) keeps the server sending. The controller must stay lossless on the
     * open link, move to JPEG when the link drops to 3 Mbit/s, and come back to lossless when it is
     * restored. Xvnc covers servers with continuous updates and fences, x11vnc those without either.
     */
    @Test fun adaptiveQualityFollowsAShapedLink() {
        if (server == null || exec == null || base == "x0vncserver") return
        if (inServer("tc qdisc show dev eth0 >/dev/null 2>&1 && echo ok").decodeToString().trim() != "ok") {
            println("$kind: adaptive quality skipped: no tc in the container (it needs iproute2 and NET_ADMIN)"); return
        }
        inServer("slideshow start")
        val c = connect(jpegQuality = 8)                            // with a JPEG decoder; the controller picks what to offer
        try {
            val aq = AdaptiveQuality(c)
            aq.start()
            val continuous = c.continuousUpdatesSupported
            if (continuous) c.enableContinuousUpdates() else c.requestUpdate()
            val log = StringBuilder()
            /** Reads for [ms]; returns the levels seen. */
            fun phase(name: String, ms: Long): List<Int> {
                val levels = mutableListOf<Int>()
                val at = mutableListOf<Long>()
                val bytes0 = c.bytesReceived
                val start = System.currentTimeMillis()
                val end = start + ms
                var updates = 0
                while (System.currentTimeMillis() < end) {
                    val e = c.readMessage()
                    aq.onEvent(e)
                    if (e is ServerEvent.Update) { updates++; if (!continuous) c.requestUpdate() }
                    if (levels.lastOrNull() != aq.controller.level) { levels += aq.controller.level; at += System.currentTimeMillis() - start }
                }
                val ctl = aq.controller
                val names = levels.mapIndexed { i, l -> (if (l == 0) "lossless" else "q" + ctl.policy.jpegLadder[l - 1].second) + (if (i > 0) " (%.1f s)".format(at[i] / 1000.0) else "") }
                log.append("\n  $name: levels ${names.joinToString(" → ")}; " +
                    "throughput %.1f Mbit/s; received %.2f Mbit/s; %d updates (%.1f/s); queueing %s ms".format(
                        ctl.throughputMbps ?: -1.0, (c.bytesReceived - bytes0) * 8.0 / (ms * 1000), updates, updates * 1000.0 / ms,
                        ctl.queueingDelayMs?.let { "%.0f".format(it) } ?: "n/a"))
                return levels
            }
            val open = phase("open link", 8_000)
            inServer("tc qdisc add dev eth0 root tbf rate 3mbit burst 32kbit latency 400ms")
            val shaped = phase("3 Mbit/s", 15_000)
            inServer("tc qdisc del dev eth0 root")
            val restored = phase("restored", 25_000)
            println("$kind: adaptive quality, ${aq.controller.changes} changes:$log")
            assertEquals(0, open.last(), "$kind: not lossless on the open link:$log")
            assertTrue(shaped.last() >= 1, "$kind: still lossless at 3 Mbit/s:$log")
            assertEquals(0, restored.last(), "$kind: not lossless again after the link was restored:$log")
        } finally {
            inServer("tc qdisc del dev eth0 root 2>/dev/null; slideshow stop")
            c.close()
        }
    }

    /** Moving a window makes Xvnc send CopyRect; the result must still equal the server's screenshot. */
    @Test fun copyRectFromAMovedWindow() {
        if (server == null || exec == null || !detectsWindowCopies) return
        val c = connect()
        val before = c.encodingsSeen[Encoding.COPY_RECT] ?: 0
        try {
            inServer("xdotool search --class xterm windowmove ${xy(200, 140)}")
            val end = System.currentTimeMillis() + 8000
            c.requestUpdate()
            while ((c.encodingsSeen[Encoding.COPY_RECT] ?: 0) == before) {
                if (System.currentTimeMillis() > end) fail("no CopyRect within 8 s of moving a window: ${c.encodingsSeen}")
                waitForUpdate(c); c.requestUpdate()
            }
            follow(c, 1500)
            assertMatchesServerScreenshot(c)
        } finally {
            inServer("xdotool search --class xterm windowmove ${xy(60, 60)}")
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
        // (x11vnc-clip: the X server sees it moved by the clip's origin)
        eventually(c, "pointer at 480,400") { String(inServer("xdotool getmouselocation")).startsWith("x:${480 + ox} y:${400 + oy}") }

        // typed text reaches the xterm under the pointer, which writes it to /tmp/typed
        val text = "Hello, ArcDesk ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
        assertEquals(text.length + 1, c.typeText(text + "\n"))
        eventually(c, "typed text in the xterm") { text in String(inServer("cat /tmp/typed")) }
        // bare keysyms, with the server adding Shift itself (x0vncserver 1.12 drops characters instead)
        if (base != "x0vncserver") {
            val bare = "Bare Keysyms ${Random.nextInt(1000, 9999)}! (#1 & \"2\")"
            c.typeText(bare + "\n", shiftHint = false)
            eventually(c, "bare-keysym text in the xterm") { bare in String(inServer("cat /tmp/typed")) }
        }
        c.close()
    }
}
