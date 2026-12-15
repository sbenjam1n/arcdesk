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
     */
    data class Update(val rects: Int, val resized: Boolean, val cursorChanged: Boolean, val changedArea: Long = 0) : ServerEvent
    data object Bell : ServerEvent
    data class CutText(val text: String) : ServerEvent
    data class Fence(val flags: Long, val payload: ByteArray) : ServerEvent
    data object EndOfContinuousUpdates : ServerEvent
    data object ColourMap : ServerEvent
}

/** Result of a client SetDesktopSize request, reported through ExtendedDesktopSize. */
enum class DesktopSizeStatus(val code: Int) {
    OK(0), PROHIBITED(1), OUT_OF_RESOURCES(2), INVALID_LAYOUT(3), UNKNOWN(-1);
    companion object { fun of(c: Int) = entries.firstOrNull { it.code == c } ?: UNKNOWN }
}

class RfbClient(
    private val transport: RfbTransport,
    /** Asked only if the server requires VNC Authentication; null = no password available. */
    private val password: () -> String? = { null },
    private val shared: Boolean = true,
    /** Encodings to offer, most preferred first; pseudo-encodings are appended automatically. */
    private val preferred: List<Int> = listOf(Encoding.ZRLE, Encoding.HEXTILE, Encoding.ZLIB, Encoding.TRLE, Encoding.COPY_RECT, Encoding.RAW),
) {
    private val r = RfbReader(transport)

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
    /** How many rectangles arrived in each encoding (diagnostics, adaptive quality). */
    val encodingsSeen = mutableMapOf<Int, Long>()
    val bytesReceived get() = r.bytesRead

    private val zlibLazy = lazy { ZlibDecoder() }
    private val zrleLazy = lazy { ZrleDecoder() }
    private val zlib by zlibLazy
    private val zrle by zrleLazy
    private val trle by lazy { TileRleDecoder(16, allowPaletteReuse = true) }

    // ------------------------------------------------------------------ handshake

    fun handshake() {
        negotiateVersion()
        negotiateSecurity()
        transport.write(byteArrayOf(if (shared) 1 else 0))          // ClientInit
        val w = r.u16()
        val h = r.u16()
        serverPixelFormat = PixelFormat.read(r)
        desktopName = r.string(latin1 = false)
        fb = Framebuffer(w, h)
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
        transport.write("RFB 003.00$minor\n".encodeToByteArray())
    }

    private fun negotiateSecurity() {
        val type: Int
        if (minor == 3) {
            type = r.s32()
            if (type == SecurityType.INVALID) throw RfbException("server refused the connection: ${r.string(latin1 = true)}")
        } else {
            val n = r.u8()
            if (n == 0) throw RfbException("server refused the connection: ${r.string(latin1 = true)}")
            val offered = (0 until n).map { r.u8() }
            type = when {
                SecurityType.NONE in offered -> SecurityType.NONE
                SecurityType.VNC_AUTH in offered -> SecurityType.VNC_AUTH
                else -> throw RfbException("no supported security type (server offers ${offered.joinToString()})")
            }
            transport.write(byteArrayOf(type.toByte()))
        }
        securityType = type
        when (type) {
            SecurityType.NONE -> if (minor == 8) checkSecurityResult()
            SecurityType.VNC_AUTH -> {
                val challenge = r.bytes(16)
                val pw = password() ?: throw RfbException("the server needs a VNC password")
                transport.write(Des.vncResponse(pw, challenge))
                checkSecurityResult()
            }
            else -> throw RfbException("unsupported security type $type")
        }
    }

    private fun checkSecurityResult() {
        if (r.u32() == 0L) return
        val reason = if (minor == 8) r.string(latin1 = true) else ""
        throw RfbException("authentication failed" + if (reason.isNotEmpty()) ": $reason" else "")
    }

    private fun encodingList(): List<Int> = preferred + listOf(
        Encoding.EXTENDED_DESKTOP_SIZE, Encoding.DESKTOP_SIZE, Encoding.LAST_RECT, Encoding.CURSOR, Encoding.DESKTOP_NAME,
    )

    // ------------------------------------------------------------------ client messages

    fun setPixelFormat(pf: PixelFormat) {
        val w = RfbWriter().u8(0).pad(3)
        pf.write(w)
        transport.write(w.toByteArray())
    }

    fun setEncodings(encodings: List<Int>) {
        val w = RfbWriter().u8(2).pad(1).u16(encodings.size)
        encodings.forEach { w.s32(it) }
        transport.write(w.toByteArray())
    }

    fun requestUpdate(incremental: Boolean = true, x: Int = 0, y: Int = 0, w: Int = fb.width, h: Int = fb.height) {
        transport.write(RfbWriter().u8(3).u8(if (incremental) 1 else 0).u16(x).u16(y).u16(w).u16(h).toByteArray())
    }

    fun key(keysym: Long, down: Boolean) {
        transport.write(RfbWriter().u8(4).u8(if (down) 1 else 0).pad(2).s32(keysym.toInt()).toByteArray())
    }

    /** [buttons]: bit 0 left, 1 middle, 2 right, 3/4 wheel up/down, 5/6 wheel left/right. */
    fun pointer(x: Int, y: Int, buttons: Int) {
        val cx = x.coerceIn(0, maxOf(0, fb.width - 1))
        val cy = y.coerceIn(0, maxOf(0, fb.height - 1))
        transport.write(RfbWriter().u8(5).u8(buttons and 0xFF).u16(cx).u16(cy).toByteArray())
    }

    /** Legacy clipboard: Latin-1 only; characters outside it become '?'. */
    fun cutText(text: String) {
        val b = ByteArray(text.length) { i -> text[i].code.let { if (it < 256) it.toByte() else '?'.code.toByte() } }
        transport.write(RfbWriter().u8(6).pad(3).s32(b.size).bytes(b).toByteArray())
    }

    /** Ask the server for a new size and monitor layout (index R§8.4 mode C). */
    fun setDesktopSize(width: Int, height: Int, screens: List<RemoteScreen>) {
        require(screens.isNotEmpty() && screens.size <= 255)
        val w = RfbWriter().u8(251).pad(1).u16(width).u16(height).u8(screens.size).pad(1)
        for (s in screens) w.s32(s.id.toInt()).u16(s.x).u16(s.y).u16(s.w).u16(s.h).s32(s.flags.toInt())
        transport.write(w.toByteArray())
    }

    fun close() {
        transport.close()
        if (zlibLazy.isInitialized()) zlib.close()
        if (zrleLazy.isInitialized()) zrle.close()
    }

    // ------------------------------------------------------------------ server messages

    /** Read and apply one server message. Blocks until it has arrived. */
    fun readMessage(): ServerEvent = when (val type = r.u8()) {
        0 -> framebufferUpdate()
        1 -> { r.skip(1); r.u16(); val n = r.u16(); r.skip(n * 6); ServerEvent.ColourMap }
        2 -> ServerEvent.Bell
        3 -> {
            r.skip(3)
            val len = r.s32()
            if (len < 0) {                                  // extended clipboard: not negotiated, skip it
                val n = -len.toLong()
                if (n > RfbLimits.MAX_CUT_TEXT) throw RfbException("clipboard message too large")
                r.skip(n.toInt()); ServerEvent.CutText("")
            } else {
                if (len > RfbLimits.MAX_CUT_TEXT) throw RfbException("clipboard text too large")
                val b = r.bytes(len)
                ServerEvent.CutText(CharArray(b.size) { (b[it].toInt() and 0xFF).toChar() }.concatToString())
            }
        }
        150 -> ServerEvent.EndOfContinuousUpdates
        248 -> {
            r.skip(3)
            val flags = r.u32()
            val n = r.u8()
            if (n > 64) throw RfbException("fence payload too long")
            ServerEvent.Fence(flags, r.bytes(n))
        }
        else -> throw RfbException("unknown server message type $type")
    }

    private fun framebufferUpdate(): ServerEvent.Update {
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
                Encoding.LAST_RECT -> { serverSupports += enc; break }
                Encoding.CURSOR -> { fb.cursor = CursorDecoder.decode(r, x, y, w, h); cursor = true; serverSupports += enc; continue }
                Encoding.DESKTOP_SIZE -> { fb.resize(w, h); resized = true; serverSupports += enc; continue }
                Encoding.EXTENDED_DESKTOP_SIZE -> { if (extendedDesktopSize(x, y, w, h)) resized = true; serverSupports += enc; continue }
                Encoding.DESKTOP_NAME -> { desktopName = r.string(); serverSupports += enc; continue }
                else -> throw RfbException("server used ${Encoding.name(enc)}, which was not offered")
            }
            fb.markDirty(rect)
            area += rect.area
        }
        updates++
        return ServerEvent.Update(n, resized, cursor, area)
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
