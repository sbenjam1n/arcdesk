package dev.arcdesk.app.source

import dev.arcdesk.core.Config
import dev.arcdesk.core.Source
import dev.arcdesk.core.vnc.Framebuffer
import dev.arcdesk.core.vnc.JvmArd
import dev.arcdesk.core.vnc.Rect
import dev.arcdesk.core.vnc.RfbClient
import dev.arcdesk.core.vnc.SecurityType
import dev.arcdesk.core.vnc.SocketTransport
import dev.arcdesk.core.vnc.VncSession

/**
 * One VNC host's monitors as screen sources (execution plan 5.6, index R§8.4 modes A and C). A
 * [VncSession] keeps the host connected; each update's changed rectangles are copied, clipped, into
 * the source of every monitor they touch, and the next update is asked for once those sources have
 * uploaded them. Each monitor gets its own texture rather than a crop of one shared texture: nothing
 * bleeds across a monitor's edge when the screen is filtered, and no texture has to be as wide as
 * the whole remote desk. The remote cursor's shape is drawn locally ([CursorOverlay]) on the monitor
 * the pointer is on.
 *
 * [monitors]: each source's label and the monitor index it shows (0-based, in the server's layout);
 * null shows the whole framebuffer.
 */
class VncScreens(
    val hostId: String,
    address: String,
    port: Int,
    monitors: List<Pair<String, Int?>>,
    wantScreens: List<Pair<Int, Int>> = emptyList(),
    password: () -> String? = { null },
    /** Called before each attempt to connect (Wake-on-LAN, 5.11). */
    beforeConnect: () -> Unit = {},
    /** How to reach the server, given its address and port; null for a plain socket (else an SSH tunnel, 4.8). */
    transport: ((String, Int) -> dev.arcdesk.core.vnc.RfbTransport)? = null,
    /** The host's user name: with it, a Mac logs in as that user (Apple Remote Desktop, 3.9). */
    user: String = "",
    /** The host's `security` ("auto", "none", "vnc", "ard" or "vencrypt"); see [SecurityType.forHost]. */
    security: String = "auto",
) : VncSession.Sink {
    class Monitor(val index: Int?, label: String) {
        val cursor = CursorOverlay()
        val source = PixelBufferSource(label, cursor).also { it.edit { finish() } }     // settled = caught up
        /** Where the monitor is in the framebuffer; null while the server has no such monitor. */
        @Volatile var rect: Rect? = null
    }

    val monitors = monitors.map { (label, index) -> Monitor(index, label) }
    val session = VncSession(
        address, port, this, password = password, wantScreens = wantScreens,
        connect = { h, p -> beforeConnect(); transport?.invoke(h, p) ?: SocketTransport(h, p, connectTimeoutMs = 3000) },
        newClient = { t, pw ->
            RfbClient(t, password = pw, username = { user.ifEmpty { null } }, ard = JvmArd, requiredSecurity = SecurityType.forHost(security))
        },
    )
    @Volatile var connected = false
        private set

    fun start() = session.start()

    fun close() {
        session.stop()
        monitors.forEach { it.source.close() }
    }

    /** Moves the remote pointer to ([x], [y]) in framebuffer pixels, and the local cursor with it. */
    fun placePointer(x: Int, y: Int) {
        session.placePointer(x, y)
        placeCursor()
    }

    /** Input: the pointer to ([x], [y]) in the framebuffer with [buttons] held, and the local cursor with it. */
    fun movePointer(x: Int, y: Int, buttons: Int = 0) {
        session.pointer(x, y, buttons)
        placeCursor()
    }

    override fun onConnection(connected: Boolean) {
        this.connected = connected
    }

    override fun onFrame(fb: Framebuffer, dirty: List<Rect>, layoutChanged: Boolean, cursorChanged: Boolean) {
        for (m in monitors) {
            val r = if (m.index == null) Rect(0, 0, fb.width, fb.height) else fb.screens.getOrNull(m.index)?.rect
            val fresh = layoutChanged || r != m.rect
            m.rect = r
            if (r == null || r.isEmpty()) continue
            m.source.edit {
                if (width != r.w || height != r.h) resize(r.w, r.h)
                for (d in if (fresh) listOf(r) else dirty) {
                    val c = intersect(d, r) ?: continue
                    for (y in c.y until c.bottom) {
                        fb.pixels.copyInto(pixels, (y - r.y) * width + (c.x - r.x), y * fb.width + c.x, y * fb.width + c.right)
                    }
                    markDirty(Rect(c.x - r.x, c.y - r.y, c.w, c.h))
                }
            }
        }
        if (cursorChanged) monitors.forEach { it.cursor.setShape(fb.cursor) }
        if (cursorChanged || layoutChanged) placeCursor()
    }

    override fun awaitCaughtUp(timeoutMs: Long): Boolean {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        for (m in monitors) {
            if (m.rect == null) continue
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0 || !m.source.awaitUploaded(left)) return false
        }
        return true
    }

    private fun placeCursor() {
        val p = session.pointer
        for (m in monitors) {
            val r = m.rect
            if (p == null || r == null || p.first !in r.x until r.right || p.second !in r.y until r.bottom) m.cursor.moveTo(null, null)
            else m.cursor.moveTo(p.first - r.x, p.second - r.y)
        }
    }

    private fun intersect(a: Rect, b: Rect): Rect? {
        val x = maxOf(a.x, b.x)
        val y = maxOf(a.y, b.y)
        val w = minOf(a.right, b.right) - x
        val h = minOf(a.bottom, b.bottom) - y
        return if (w > 0 && h > 0) Rect(x, y, w, h) else null
    }
}

/**
 * The VNC hosts the config's screens show, one [VncScreens] each (execution plan 5.6). Screens
 * whose source is `vnc:<host>` or `vnc:<host>#<monitor>` get a source here; asking for more
 * monitors than a server has asks it for that many (mode C), each the size of the screen that shows
 * it. Passwords come with Keystore-backed secrets (5.10): until then only hosts without one connect.
 */
/**
 * The config's VNC hosts; [password] gives a host's password by its id, when the server asks.
 * [beforeConnect] runs before each attempt to connect to a host. A host with `via_ssh` is reached
 * through [viaSsh]: a tunnel over that SSH host's connection to the address and port as the SSH
 * server sees them (4.8, index R§12), so a server listening only on its own 127.0.0.1 is reachable.
 */
class VncHub(
    config: Config,
    password: (String) -> String? = { null },
    beforeConnect: (dev.arcdesk.core.Host) -> Unit = {},
    viaSsh: (sshHostId: String, address: String, port: Int) -> dev.arcdesk.core.vnc.RfbTransport =
        { id, _, _ -> throw java.io.IOException("no SSH connection to \"$id\"") },
) {
    val hosts: List<VncScreens>
    /** Problems with the config's VNC screens, for the status. */
    val notes = mutableListOf<String>()
    private val byScreen = HashMap<Int, ScreenSource>()

    init {
        val wanted = LinkedHashMap<String, MutableList<Pair<Int, Source.Vnc>>>()
        config.screens.forEachIndexed { i, sc ->
            val src = Source.parse(sc.source)
            if (src is Source.Vnc) wanted.getOrPut(src.hostId) { mutableListOf() } += i to src
        }
        hosts = wanted.mapNotNull { (id, screens) ->
            val host = config.host(id)
            if (host == null || host.kind != "vnc") {
                notes += "vnc:$id: no such VNC host in the config"
                return@mapNotNull null
            }
            val indexed = screens.mapNotNull { (i, s) -> s.screen?.let { it to config.screens[i] } }
            val want = if (indexed.isEmpty()) emptyList() else (0..indexed.maxOf { it.first }).map { k ->
                val sc = indexed.firstOrNull { it.first == k }?.second ?: indexed.first().second
                sc.widthPx to sc.heightPx
            }
            val tunnel = host.viaSsh.takeIf { it.isNotEmpty() }?.let { ssh -> { h: String, p: Int -> viaSsh(ssh, h, p) } }
            VncScreens(id, host.address, host.effectivePort, screens.map { (i, s) -> config.screens[i].name to s.screen }, want,
                password = { password(id) }, beforeConnect = { beforeConnect(host) }, transport = tunnel,
                user = host.user, security = host.security).also { v ->
                screens.forEachIndexed { k, (i, _) -> byScreen[i] = v.monitors[k].source }
            }
        }
    }

    /** The source for the config's screen number [index], if it shows VNC. */
    fun sourceFor(index: Int): ScreenSource? = byScreen[index]

    /** The config's screen number that shows [monitor]. */
    fun indexOf(monitor: VncScreens.Monitor): Int? = byScreen.entries.firstOrNull { it.value === monitor.source }?.key

    fun start() = hosts.forEach { it.start() }

    fun close() = hosts.forEach { it.close() }
}
