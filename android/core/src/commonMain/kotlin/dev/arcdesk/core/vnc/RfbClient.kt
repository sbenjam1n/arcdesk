// ArcDesk's own RFB (VNC) client core: handshake, security, server messages and client messages
// (index R§8, decision D7). It is blocking and transport-agnostic, so it runs the same over a TCP
// socket, an SSH channel or TLS, and is tested on the JVM with scripted servers.
//
// Typical use (one reader thread):
//   val c = RfbClient(transport, password = { "secret" })
//   c.handshake()
//   c.requestUpdate(incremental = false)
//   while (true) when (val ev = c.readMessage()) { is ServerEvent.Update -> { upload(c.fb.takeDirty()); c.requestUpdate() } ... }
package dev.arcdesk.core.vnc

sealed interface ServerEvent {
    /**
     * A FramebufferUpdate was applied to [RfbClient.fb]. [resized]: the size or screen layout changed.
     * [changedArea]: pixels covered by image rectangles (not pseudo-encodings), for adaptive quality.
     * [bytes]: the message's size on the wire; [wireNanos]: from its first byte to its last, decoding
     * included (adaptive quality, 3.10).
     */
    data class Update(
        val rects: Int, val resized: Boolean, val cursorChanged: Boolean, val changedArea: Long = 0,
        val bytes: Long = 0, val wireNanos: Long = 0,
    ) : ServerEvent
    data object Bell : ServerEvent
    data class CutText(val text: String) : ServerEvent
    /** An extended clipboard message without text: capabilities, notify, request or peek (flags as in [ExtendedClipboard]). */
    data class ClipboardAction(val flags: Long) : ServerEvent
    /** A server Fence. Requests are answered automatically before this is returned. */
    data class Fence(val flags: Long, val payload: ByteArray) : ServerEvent
    /** The server supports continuous updates (first one), or has stopped them (after a disable). */
    data object EndOfContinuousUpdates : ServerEvent
    data object ColourMap : ServerEvent
}

/**
 * Result of a client SetDesktopSize request, reported through ExtendedDesktopSize. FORWARDED: the
 * server passed the request on (wayvnc, to the compositor); if it is granted, the new size arrives
 * later as a change the server made (reason 0).
 */
enum class DesktopSizeStatus(val code: Int) {
    OK(0), PROHIBITED(1), OUT_OF_RESOURCES(2), INVALID_LAYOUT(3), FORWARDED(4), UNKNOWN(-1);
    companion object { fun of(c: Int) = entries.firstOrNull { it.code == c } ?: UNKNOWN }
}

class RfbClient(
    private var transport: RfbTransport,
    /** Asked only if the server requires VNC Authentication; null = no password available. */
    private val password: () -> String? = { null },
    private val shared: Boolean = true,
    /** Encodings to offer, most preferred first; pseudo-encodings are appended automatically. */
    preferred: List<Int> = DEFAULT_ENCODINGS,
    /** Needed for Tight JPEG; without it no JPEG quality level is offered, so Tight stays lossless. */
    private val jpeg: JpegDecoder? = null,
    /** JPEG quality level 0–9 (Tight); null = lossless only. Ignored without [jpeg]. */
    jpegQuality: Int? = null,
    /** zlib effort 0–9 for ZRLE, Zlib and Tight; null = the server's default. */
    compressLevel: Int? = null,
    /** Offer ContinuousUpdates and Fence (index VNC-24); fences are then answered automatically. */
    private val offerContinuousUpdates: Boolean = true,
    /** Largest framebuffer accepted from the server (it is untrusted); see [RfbLimits.MAX_PIXELS]. */
    private val maxPixels: Long = RfbLimits.MAX_PIXELS,
    /** TLS for VeNCrypt; with it, VeNCrypt is preferred over unencrypted security types. */
    private val tls: TlsUpgrade? = null,
    /** User name, asked only for VeNCrypt X509Plain. */
    private val username: () -> String? = { null },
    /** Refuse to connect without encryption. */
    private val requireEncryption: Boolean = false,
    /** Cursor shape encodings offered, most preferred first (TigerVNC picks alpha, then Cursor, then XCursor itself). */
    private val cursorEncodings: List<Int> = listOf(Encoding.CURSOR_WITH_ALPHA, Encoding.CURSOR, Encoding.X_CURSOR),
    /** With the extended clipboard: fetch the text whenever the server announces a change. */
    private val autoRequestClipboard: Boolean = true,
    /** Offer the extended (UTF-8) clipboard; without it, the legacy Latin-1 clipboard. */
    private val offerExtendedClipboard: Boolean = true,
    /** Apple Remote Desktop login (macOS user accounts, security type 30); it also needs [username]. */
    private val ard: ArdCrypto? = null,
    /** Use only this security type (a host's `security`, see [SecurityType.forHost]); null takes the best one offered. */
    private val requiredSecurity: Int? = null,
) {
    private val r = RfbReader(transport)
    private val sendLock = SendLock()
    private fun send(b: ByteArray) = sendLock.locked { transport.write(b) }

    /** The server accepts QEMU extended key events (scancodes); see [keyScancode]. */
    var qemuKeysSupported = false
        private set
    /** The server's extended clipboard capabilities (null: legacy Latin-1 clipboard only). */
    var clipboardCaps: Long? = null
        private set
    /** The largest text the server accepts unsolicited (from its capabilities). */
    var clipboardMaxText = 0L
        private set
    @kotlin.concurrent.Volatile private var localClipboard: String? = null

    /** The connection is encrypted (VeNCrypt with TLS). */
    var encrypted = false
        private set
    /** The VeNCrypt subtype in use, if any (see [VeNCrypt]). */
    var vencryptSubtype: Int? = null
        private set

    var preferred: List<Int> = preferred
        private set
    var jpegQuality: Int? = jpegQuality?.also { require(it in 0..9) }
        private set
    var compressLevel: Int? = compressLevel?.also { require(it in 0..9) }
        private set

    var serverVersion = ""
        private set
    /** Negotiated minor version: 3, 7 or 8. */
    var minor = 0
        private set
    var securityType = SecurityType.INVALID
        private set
    var desktopName = ""
        private set
    var serverPixelFormat: PixelFormat? = null
        private set
    lateinit var fb: Framebuffer
        private set

    /** Pseudo-encodings the server has shown it supports (by using them). */
    val serverSupports = mutableSetOf<Int>()
    /** Last ExtendedDesktopSize result for a SetDesktopSize request we sent. */
    var lastResizeStatus: DesktopSizeStatus? = null
        private set
    var updates = 0L
        private set
    /** Server messages read so far (after the handshake). */
    var messages = 0L
        private set
    /** How many rectangles arrived in each encoding (diagnostics, adaptive quality). */
    val encodingsSeen = mutableMapOf<Int, Long>()
    val bytesReceived get() = r.bytesRead

    private val zlibLazy = lazy { ZlibDecoder() }
    private val zrleLazy = lazy { ZrleDecoder() }
    private val zlib by zlibLazy
    private val zrle by zrleLazy
    private val trle by lazy { TileRleDecoder(16, allowPaletteReuse = true) }
    private val tightLazy = lazy { TightDecoder(jpeg) }
    private val tight by tightLazy
    /** Tight rectangles per method (fill, jpeg, copy, palette, gradient). */
    val tightStats: Map<String, Long> get() = if (tightLazy.isInitialized()) tight.stats else emptyMap()

    /** The server sent EndOfContinuousUpdates, so EnableContinuousUpdates may be used. */
    var continuousUpdatesSupported = false
        private set
    var continuousUpdatesActive = false
        private set
    /** Server fence requests answered so far. */
    var fencesAnswered = 0L
        private set
    /** Round-trip time of the last [pingFence], in milliseconds (index R§8.6). */
    var lastRttMs: Double? = null
        private set
    /** Fence round trips measured so far; [lastRttMs] holds the latest. */
    var rttSamples = 0L
        private set
    /** Tight JPEG can be decoded, so the JPEG quality pseudo-encodings can be offered. */
    val jpegAvailable: Boolean get() = jpeg != null
    private val pings = mutableMapOf<Long, kotlin.time.TimeSource.Monotonic.ValueTimeMark>()
    private var pingSeq = 0L

    // ------------------------------------------------------------------ handshake

    /** Version, security and initialisation. On any failure the connection is closed before the exception propagates. */
    fun handshake() {
        try {
            handshakeSteps()
        } catch (e: Throwable) {
            try { transport.close() } catch (_: Exception) {}
            throw e
        }
    }

    private fun handshakeSteps() {
        negotiateVersion()
        negotiateSecurity()
        send(byteArrayOf(if (shared) 1 else 0))          // ClientInit
        val w = r.u16()
        val h = r.u16()
        serverPixelFormat = PixelFormat.read(r)
        desktopName = r.string(latin1 = false)
        fb = Framebuffer(w, h, maxPixels)
        setPixelFormat(PixelFormat.ARGB32)
        setEncodings(encodingList())
    }

    private fun negotiateVersion() {
        val v = r.bytes(12).decodeToString()
        val m = Regex("RFB (\\d{3})\\.(\\d{3})\n").matchEntire(v) ?: throw RfbException("not a VNC server (greeting \"${v.trim()}\")")
        serverVersion = v.trim()
        val major = m.groupValues[1].toInt()
        val srvMinor = m.groupValues[2].toInt()
        if (major < 3) throw RfbException("unsupported RFB version $serverVersion")
        minor = when {
            major > 3 -> 8                          // RealVNC 4.x/5.x advertise 4.x but speak 3.8
            srvMinor >= 8 -> 8                      // includes Apple's 3.889
            srvMinor == 7 -> 7
            else -> 3                               // 3.3, and 3.5 / 3.4 variants behave as 3.3
        }
        send("RFB 003.00$minor\n".encodeToByteArray())
    }

    private fun negotiateSecurity() {
        val type: Int
        if (minor == 3) {
            type = r.s32()
            if (type == SecurityType.INVALID) throw RfbException("server refused the connection: ${r.string(latin1 = true)}")
            if (requireEncryption) throw RfbException("the server speaks RFB 3.3, which has no encrypted security types")
            // RFB 3.3 has only these two; the server picks, so a VeNCrypt pick here is a broken or hostile server (found by fuzzing, 3.11)
            if (type != SecurityType.NONE && type != SecurityType.VNC_AUTH) throw RfbException("RFB 3.3 server chose security type $type, which RFB 3.3 does not have")
            if (requiredSecurity != null && type != requiredSecurity)
                throw RfbException("the server uses ${SecurityType.name(type)}, not ${SecurityType.name(requiredSecurity)}")
        } else {
            val n = r.u8()
            if (n == 0) throw RfbException("server refused the connection: ${r.string(latin1 = true)}")
            val offered = (0 until n).map { r.u8() }
            type = when {
                requiredSecurity != null -> if (requiredSecurity in offered) requiredSecurity
                    else throw RfbException("the server doesn't offer ${SecurityType.name(requiredSecurity)} (it offers ${offered.joinToString { SecurityType.name(it) }})")
                tls != null && SecurityType.VENCRYPT in offered -> SecurityType.VENCRYPT
                requireEncryption -> throw RfbException("no encrypted security type " +
                    (if (tls == null) "available (no TLS configured)" else "offered (server offers ${offered.joinToString()})"))
                SecurityType.NONE in offered -> SecurityType.NONE
                // with a user name, a macOS host logs in as that user rather than with its VNC password
                ard != null && SecurityType.ARD in offered && username() != null -> SecurityType.ARD
                SecurityType.VNC_AUTH in offered -> SecurityType.VNC_AUTH
                ard != null && SecurityType.ARD in offered -> SecurityType.ARD
                else -> throw RfbException("no supported security type (server offers ${offered.joinToString { SecurityType.name(it) }})")
            }
            if (requireEncryption && type != SecurityType.VENCRYPT) throw RfbException("${SecurityType.name(type)} is not encrypted, and encryption is required")
            send(byteArrayOf(type.toByte()))
        }
        securityType = type
        when (type) {
            SecurityType.NONE -> if (minor == 8) checkSecurityResult()
            SecurityType.VNC_AUTH -> { vncAuthentication(); checkSecurityResult() }
            SecurityType.VENCRYPT -> { veNCrypt(); checkSecurityResult() }
            SecurityType.ARD -> { ardAuthentication(); checkSecurityResult() }
            else -> throw RfbException("unsupported security type $type")
        }
    }

    private fun vncAuthentication() {
        val challenge = r.bytes(16)
        val pw = password() ?: throw RfbException("the server needs a VNC password")
        send(Des.vncResponse(pw, challenge))
    }

    /** Apple Remote Desktop login (index VNC-03): the server's group and key, then our encrypted credentials and key. See [Ard]. */
    private fun ardAuthentication() {
        val crypto = ard ?: throw RfbException("the server chose a macOS login (Apple Remote Desktop), which isn't available here")
        val generator = r.u16()
        val keyLen = r.u16()
        if (keyLen !in Ard.MIN_KEY_BYTES..Ard.MAX_KEY_BYTES) throw RfbException("the server's login key length ($keyLen bytes) is unusable")
        val prime = r.bytes(keyLen)
        val serverPublic = r.bytes(keyLen)
        val user = username() ?: throw RfbException("the server needs a user name (macOS login)")
        val pw = password() ?: throw RfbException("the server needs a password")
        send(Ard.response(crypto, generator, prime, serverPublic, user, pw))
    }

    /** VeNCrypt 0.2 (index VNC-04): version, subtype, then TLS with a certificate, then the inner authentication. */
    private fun veNCrypt() {
        val major = r.u8()
        val minorV = r.u8()
        if (major != 0 || minorV < 2) { send(byteArrayOf(0, 0)); throw RfbException("unsupported VeNCrypt version $major.$minorV") }
        send(byteArrayOf(0, 2))
        if (r.u8() != 0) throw RfbException("the server refused VeNCrypt 0.2")
        val n = r.u8()
        val offered = (0 until n).map { r.u32().toInt() }
        // the server's order is its preference; only the certificate (X509) subtypes are taken
        val subtype = offered.firstOrNull { it in VeNCrypt.X509_NONE..VeNCrypt.X509_PLAIN }
            ?: throw if (offered.any { it in VeNCrypt.TLS_NONE..VeNCrypt.TLS_PLAIN }) AnonymousTlsOnlyException(offered)
                     else RfbException("no supported VeNCrypt subtype (server offers ${offered.joinToString { VeNCrypt.name(it) }})")
        send(RfbWriter().s32(subtype).toByteArray())
        if (r.u8() == 0) throw RfbException("the server refused TLS")
        val secure = (tls ?: throw RfbException("the server chose VeNCrypt, but no TLS is configured")).upgrade(transport)
        sendLock.locked { transport = secure }
        r.switchTo(secure)
        encrypted = true
        vencryptSubtype = subtype
        when (subtype) {
            VeNCrypt.X509_NONE -> {}
            VeNCrypt.X509_VNC -> vncAuthentication()
            VeNCrypt.X509_PLAIN -> {
                val user = (username() ?: throw RfbException("the server needs a user name")).encodeToByteArray()
                val pw = (password() ?: throw RfbException("the server needs a password")).encodeToByteArray()
                send(RfbWriter().s32(user.size).s32(pw.size).bytes(user).bytes(pw).toByteArray())
            }
        }
    }

    private fun checkSecurityResult() {
        if (r.u32() == 0L) return
        val reason = if (minor == 8) r.string(latin1 = true) else ""
        throw RfbException("authentication failed" + if (reason.isNotEmpty()) ": $reason" else "")
    }

    private fun encodingList(): List<Int> = buildList {
        addAll(preferred)
        addAll(listOf(Encoding.EXTENDED_DESKTOP_SIZE, Encoding.DESKTOP_SIZE, Encoding.LAST_RECT))
        addAll(cursorEncodings)
        addAll(listOf(Encoding.DESKTOP_NAME, Encoding.QEMU_EXTENDED_KEY))
        if (offerExtendedClipboard) add(Encoding.EXTENDED_CLIPBOARD)
        if (offerContinuousUpdates) { add(Encoding.FENCE); add(Encoding.CONTINUOUS_UPDATES) }
        if (jpeg != null) jpegQuality?.let { add(Encoding.QUALITY_LEVEL_0 + it) }
        compressLevel?.let { add(Encoding.COMPRESS_LEVEL_0 + it) }
    }

    /** Change encodings, JPEG quality or compression mid-session (adaptive quality, 3.10); re-sends SetEncodings. */
    fun configureEncodings(preferred: List<Int> = this.preferred, jpegQuality: Int? = this.jpegQuality, compressLevel: Int? = this.compressLevel) {
        require(jpegQuality == null || jpegQuality in 0..9); require(compressLevel == null || compressLevel in 0..9)
        this.preferred = preferred; this.jpegQuality = jpegQuality; this.compressLevel = compressLevel
        setEncodings(encodingList())
    }

    // ------------------------------------------------------------------ client messages

    fun setPixelFormat(pf: PixelFormat) {
        val w = RfbWriter().u8(0).pad(3)
        pf.write(w)
        send(w.toByteArray())
    }

    fun setEncodings(encodings: List<Int>) {
        val w = RfbWriter().u8(2).pad(1).u16(encodings.size)
        encodings.forEach { w.s32(it) }
        send(w.toByteArray())
    }

    fun requestUpdate(incremental: Boolean = true, x: Int = 0, y: Int = 0, w: Int = fb.width, h: Int = fb.height) {
        send(RfbWriter().u8(3).u8(if (incremental) 1 else 0).u16(x).u16(y).u16(w).u16(h).toByteArray())
    }

    fun key(keysym: Long, down: Boolean) {
        send(RfbWriter().u8(4).u8(if (down) 1 else 0).pad(2).s32(keysym.toInt()).toByteArray())
    }

    /**
     * A key with its scancode ([XtScancode], e.g. from an Android hardware keyboard's evdev code), so
     * the server uses its own layout. Falls back to [key] when the server has not confirmed QEMU
     * extended key events or the scancode is unknown (0), as the spec requires.
     */
    fun keyScancode(keysym: Long, xtCode: Int, down: Boolean) {
        if (!qemuKeysSupported || xtCode == 0) return key(keysym, down)
        send(RfbWriter().u8(255).u8(0).u16(if (down) 1 else 0).s32(keysym.toInt()).s32(xtCode).toByteArray())
    }

    /**
     * Types [text] as key presses, one keysym per character (see [Keysym.forText]); returns how many
     * characters were sent. With [shiftHint], characters that need Shift on a US keyboard are sent with
     * Shift_L held, as a physical keyboard would (RFC 6143 §7.5.4 lets servers treat Shift as a hint;
     * x0vncserver needs it). Turn it off for a server that mistypes symbols with Shift held.
     */
    fun typeText(text: String, shiftHint: Boolean = true): Int {
        val syms = Keysym.forText(text)
        val w = RfbWriter()
        fun ev(k: Long, down: Int) { w.u8(4).u8(down).pad(2).s32(k.toInt()) }
        for (k in syms) {
            val shift = shiftHint && Keysym.shiftedOnUsLayout(k)
            if (shift) ev(Keysym.SHIFT_L, 1)
            ev(k, 1); ev(k, 0)
            if (shift) ev(Keysym.SHIFT_L, 0)
        }
        if (syms.isNotEmpty()) send(w.toByteArray())
        return syms.size
    }

    /** Buttons held, as last sent by [pointer]. */
    var buttons = 0
        private set

    /** [buttons]: bit 0 left, 1 middle, 2 right, 3/4 wheel up/down, 5/6 wheel left/right. */
    fun pointer(x: Int, y: Int, buttons: Int) {
        pendingPointer = null
        sendPointer(x, y, buttons)
    }

    private fun sendPointer(x: Int, y: Int, buttons: Int) {
        val cx = x.coerceIn(0, maxOf(0, fb.width - 1))
        val cy = y.coerceIn(0, maxOf(0, fb.height - 1))
        this.buttons = buttons and 0x07
        send(RfbWriter().u8(5).u8(buttons and 0xFF).u16(cx).u16(cy).toByteArray())
    }

    private var pendingPointer: Pair<Int, Int>? = null

    /**
     * Tell the server where this client's pointer is; call it once after connecting, before the first
     * update request. TigerVNC draws the pointer into the framebuffer itself (and gives the client an
     * empty cursor shape) until the cursor moves to where this client last pointed, and it notices only
     * real movement, sampled once per pass of its event loop. So this moves one pixel to the side now and
     * to (x, y) after the next framebuffer update: at least one of the two moves the cursor, the server
     * then sends the real cursor shape, and the framebuffer no longer contains it.
     */
    fun placePointer(x: Int, y: Int) {
        pointer(if (x > 0) x - 1 else x + 1, y, buttons)
        pendingPointer = x to y
    }

    /**
     * Mouse wheel as RFB servers expect it: one press and release of button 4 (up), 5 (down), 6 (left)
     * or 7 (right) per step, keeping held buttons held. [dy] > 0 scrolls up; [dx] > 0 scrolls right.
     */
    fun scroll(x: Int, y: Int, dy: Int, dx: Int = 0) {
        val held = buttons
        val steps = minOf(kotlin.math.abs(dy), 64) to minOf(kotlin.math.abs(dx), 64)
        repeat(steps.first) { pointer(x, y, held or if (dy > 0) 8 else 16); pointer(x, y, held) }
        repeat(steps.second) { pointer(x, y, held or if (dx > 0) 64 else 32); pointer(x, y, held) }
    }

    /** Legacy clipboard: Latin-1 only; characters outside it become '?'. */
    /**
     * Set the server's clipboard. With the extended clipboard (index VNC-26) the text goes as UTF-8:
     * sent at once if the server accepts that much unsolicited, otherwise announced (notify) and
     * sent when the server asks. Without it, legacy Latin-1, with `?` for anything else.
     *
     * Servers built on libvncserver advertise the extended clipboard from the library (without
     * notify) even when the application only handles Latin-1, as x11vnc 0.9.16 does. To them the
     * legacy text goes first, then the UTF-8, so a server that understands both ends with the UTF-8.
     */
    fun cutText(text: String) {
        localClipboard = text
        val caps = clipboardCaps ?: return legacyCutText(text)
        val ec = ExtendedClipboard
        if (caps and ec.NOTIFY == 0L) legacyCutText(text)
        when {
            caps and ec.PROVIDE != 0L && caps and ec.TEXT != 0L && ec.wireText(text).size <= clipboardMaxText -> send(ec.provideMessage(text))
            caps and ec.NOTIFY != 0L -> send(ec.actionMessage(ec.NOTIFY or ec.TEXT))
        }
    }

    private fun legacyCutText(text: String) {
        val b = ByteArray(text.length) { i -> text[i].code.let { if (it < 256) it.toByte() else '?'.code.toByte() } }
        send(RfbWriter().u8(6).pad(3).s32(b.size).bytes(b).toByteArray())
    }

    /** Ask the server for its clipboard text (extended clipboard only); it arrives as [ServerEvent.CutText]. */
    fun requestClipboard() {
        if (clipboardCaps != null) send(ExtendedClipboard.actionMessage(ExtendedClipboard.REQUEST or ExtendedClipboard.TEXT))
    }

    /** Ask the server for a new size and monitor layout (index R§8.4 mode C). */
    fun setDesktopSize(width: Int, height: Int, screens: List<RemoteScreen>) {
        require(screens.isNotEmpty() && screens.size <= 255)
        val w = RfbWriter().u8(251).pad(1).u16(width).u16(height).u8(screens.size).pad(1)
        for (s in screens) w.s32(s.id.toInt()).u16(s.x).u16(s.y).u16(s.w).u16(s.h).s32(s.flags.toInt())
        send(w.toByteArray())
    }

    /**
     * Ask the server to send updates for the area whenever it changes, without update requests (index
     * VNC-24). Needs [continuousUpdatesSupported]. After a disable the server confirms with
     * EndOfContinuousUpdates. After a resize, enable again for the new size.
     */
    fun enableContinuousUpdates(enable: Boolean = true, x: Int = 0, y: Int = 0, w: Int = fb.width, h: Int = fb.height) {
        check(!enable || continuousUpdatesSupported) { "the server has not offered continuous updates" }
        send(RfbWriter().u8(150).u8(if (enable) 1 else 0).u16(x).u16(y).u16(w).u16(h).toByteArray())
        if (enable) continuousUpdatesActive = true
    }

    /** Send a fence request; the server echoes it, and [lastRttMs] is set when the echo arrives. */
    fun pingFence() {
        val id = ++pingSeq
        pings[id] = kotlin.time.TimeSource.Monotonic.markNow()
        if (pings.size > 16) pings.remove(pings.keys.min())
        val payload = RfbWriter().bytes(PING_TAG).s32((id ushr 32).toInt()).s32(id.toInt()).toByteArray()
        writeFence(FENCE_REQUEST, payload)
    }

    private fun writeFence(flags: Long, payload: ByteArray) {
        send(RfbWriter().u8(248).pad(3).s32(flags.toInt()).u8(payload.size).bytes(payload).toByteArray())
    }

    fun close() {
        transport.close()
        if (zlibLazy.isInitialized()) zlib.close()
        if (zrleLazy.isInitialized()) zrle.close()
        if (tightLazy.isInitialized()) tight.close()
    }

    // ------------------------------------------------------------------ server messages

    /** Read and apply one server message. Blocks until it has arrived. */
    fun readMessage(): ServerEvent = readMessageInner().also { messages++ }

    private fun readMessageInner(): ServerEvent = when (val type = r.u8()) {
        0 -> framebufferUpdate()
        1 -> { r.skip(1); r.u16(); val n = r.u16(); r.skip(n * 6); ServerEvent.ColourMap }
        2 -> ServerEvent.Bell
        3 -> {
            r.skip(3)
            val len = r.s32()
            if (len < 0) {
                val n = -len.toLong()
                if (n > RfbLimits.MAX_CUT_TEXT) throw RfbException("clipboard message too large")
                extendedClipboard(r.bytes(n.toInt()))
            } else {
                if (len > RfbLimits.MAX_CUT_TEXT) throw RfbException("clipboard text too large")
                val b = r.bytes(len)
                ServerEvent.CutText(CharArray(b.size) { (b[it].toInt() and 0xFF).toChar() }.concatToString())
            }
        }
        150 -> {
            if (!continuousUpdatesSupported) continuousUpdatesSupported = true else continuousUpdatesActive = false
            ServerEvent.EndOfContinuousUpdates
        }
        248 -> {
            r.skip(3)
            val flags = r.u32()
            val n = r.u8()
            if (n > 64) throw RfbException("fence payload too long")
            val payload = r.bytes(n)
            serverSupports += Encoding.FENCE
            if (flags and FENCE_REQUEST != 0L) {
                // This client handles messages in order, so BlockBefore and BlockAfter hold trivially;
                // SyncNext is not supported and is cleared, as the spec allows.
                writeFence(flags and (FENCE_BLOCK_BEFORE or FENCE_BLOCK_AFTER), payload)
                fencesAnswered++
            } else if (n == 12 && payload.copyOfRange(0, 4).contentEquals(PING_TAG)) {
                val id = (be32(payload, 4) shl 32) or be32(payload, 8)
                pings.remove(id)?.let { lastRttMs = it.elapsedNow().inWholeMicroseconds / 1000.0; rttSamples++ }
            }
            ServerEvent.Fence(flags, payload)
        }
        else -> throw RfbException("unknown server message type $type")
    }

    private fun extendedClipboard(m: ByteArray): ServerEvent {
        val ec = ExtendedClipboard
        if (m.size < 4) throw RfbException("extended clipboard message of ${m.size} bytes")
        val flags = be32(m, 0)
        val actions = flags and 0xFF000000L
        when {
            flags and ec.CAPS != 0L -> {
                val formats = ec.formatCount(flags)
                if (m.size < 4 + 4 * formats) throw RfbException("extended clipboard caps without sizes")
                clipboardMaxText = if (flags and ec.TEXT != 0L) be32(m, 4) else 0
                clipboardCaps = flags
                send(ec.capsMessage())
            }
            actions == ec.PROVIDE -> {
                val text = ec.readProvide(flags, m.copyOfRange(4, m.size), RfbLimits.MAX_CUT_TEXT)
                if (text != null) return ServerEvent.CutText(text)
            }
            actions == ec.NOTIFY ->
                if (autoRequestClipboard && flags and ec.TEXT != 0L && clipboardCaps != null) send(ec.actionMessage(ec.REQUEST or ec.TEXT))
            actions == ec.REQUEST ->
                send(ec.provideMessage(localClipboard.takeIf { flags and ec.TEXT != 0L }))
            actions == ec.PEEK ->
                send(ec.actionMessage(ec.NOTIFY or (if (localClipboard != null) ec.TEXT else 0L)))
        }
        return ServerEvent.ClipboardAction(flags)
    }

    private fun framebufferUpdate(): ServerEvent.Update {
        val started = kotlin.time.TimeSource.Monotonic.markNow()   // the type byte has just arrived
        val firstByte = r.bytesRead - 1
        r.skip(1)
        val count = r.u16()                                // 0xFFFF with LastRect means "until LastRect"
        var resized = false
        var cursor = false
        var area = 0L
        var n = 0
        while (count == 0xFFFF || n < count) {
            val x = r.u16(); val y = r.u16(); val w = r.u16(); val h = r.u16()
            val enc = r.s32()
            n++
            val rect = Rect(x, y, w, h)
            encodingsSeen[enc] = (encodingsSeen[enc] ?: 0L) + 1
            when (enc) {
                Encoding.RAW -> RawDecoder.decode(r, fb, rect)
                Encoding.COPY_RECT -> CopyRectDecoder.decode(r, fb, rect)
                Encoding.HEXTILE -> HextileDecoder.decode(r, fb, rect)
                Encoding.ZLIB -> zlib.decode(r, fb, rect)
                Encoding.TRLE -> trle.decode(r, fb, rect)
                Encoding.ZRLE -> zrle.decode(r, fb, rect)
                Encoding.TIGHT -> tight.decode(r, fb, rect)
                Encoding.LAST_RECT -> { serverSupports += enc; break }
                Encoding.CURSOR -> { fb.cursor = CursorDecoder.decode(r, x, y, w, h); cursor = true; serverSupports += enc; continue }
                Encoding.X_CURSOR -> { fb.cursor = CursorDecoder.decodeX(r, x, y, w, h); cursor = true; serverSupports += enc; continue }
                Encoding.CURSOR_WITH_ALPHA -> { fb.cursor = CursorDecoder.decodeAlpha(r, x, y, w, h); cursor = true; serverSupports += enc; continue }
                Encoding.QEMU_EXTENDED_KEY -> { qemuKeysSupported = true; serverSupports += enc; continue }
                Encoding.DESKTOP_SIZE -> { fb.resize(w, h); resized = true; serverSupports += enc; continue }
                Encoding.EXTENDED_DESKTOP_SIZE -> { if (extendedDesktopSize(x, y, w, h)) resized = true; serverSupports += enc; continue }
                Encoding.DESKTOP_NAME -> { desktopName = r.string(); serverSupports += enc; continue }
                else -> throw RfbException("server used ${Encoding.name(enc)}, which was not offered")
            }
            fb.markDirty(rect)
            area += rect.area
        }
        updates++
        pendingPointer?.let { (px, py) -> pendingPointer = null; sendPointer(px, py, buttons) }
        return ServerEvent.Update(n, resized, cursor, area, r.bytesRead - firstByte, started.elapsedNow().inWholeNanoseconds)
    }

    companion object {
        val DEFAULT_ENCODINGS = listOf(Encoding.ZRLE, Encoding.TIGHT, Encoding.HEXTILE, Encoding.ZLIB, Encoding.TRLE, Encoding.COPY_RECT, Encoding.RAW)
        const val FENCE_BLOCK_BEFORE = 1L
        const val FENCE_BLOCK_AFTER = 2L
        const val FENCE_SYNC_NEXT = 4L
        const val FENCE_REQUEST = 0x80000000L
        private val PING_TAG = "ADpg".encodeToByteArray()
        private fun be32(b: ByteArray, o: Int): Long = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (b[o + i].toLong() and 0xFF) }
    }

    /** ExtendedDesktopSize: x = reason (0 server, 1 this client, 2 another client), y = status. */
    private fun extendedDesktopSize(reason: Int, status: Int, w: Int, h: Int): Boolean {
        val n = r.u8()
        r.skip(3)
        val screens = (0 until n).map { RemoteScreen(r.u32(), r.u16(), r.u16(), r.u16(), r.u16(), r.u32()) }
        if (reason == 1) lastResizeStatus = DesktopSizeStatus.of(status)
        if (status != 0) return false                       // a refused request: nothing changed
        val changed = w != fb.width || h != fb.height
        if (changed) fb.resize(w, h)
        val valid = screens.filter { it.w > 0 && it.h > 0 && it.x + it.w <= w && it.y + it.h <= h }
        val layout = valid.ifEmpty { listOf(RemoteScreen(0, 0, 0, w, h)) }
        val layoutChanged = layout != fb.screens
        fb.screens = layout
        return changed || layoutChanged
    }
}
