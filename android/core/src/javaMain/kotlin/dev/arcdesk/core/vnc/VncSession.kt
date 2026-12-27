package dev.arcdesk.core.vnc

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * One VNC host kept connected (execution plan 5.6, index R§8.4, R§8.6, R§8.9). A reader thread
 * connects, runs the handshake, and hands every update to the [Sink] before asking for the next.
 * The sink's [Sink.awaitCaughtUp] holds that request back until the screens have uploaded what they
 * have, so a renderer short of upload time slows the server down instead of piling up changes (the
 * per-frame budget of 5.3).
 *
 * With [wantScreens] (each monitor's size, in index order) longer than the server's own layout and
 * a server that takes ExtendedDesktopSize, it asks once per connection for that many monitors side
 * by side (mode C). It never asks for fewer. After an error it reconnects, waiting [retryMs] at
 * first and twice as long each time after, up to [maxRetryMs].
 */
class VncSession(
    val host: String,
    val port: Int,
    private val sink: Sink,
    private val password: () -> String? = { null },
    private val wantScreens: List<Pair<Int, Int>> = emptyList(),
    private val connect: (String, Int) -> RfbTransport = { h, p -> SocketTransport(h, p, connectTimeoutMs = 3000) },
    private val newClient: (RfbTransport, () -> String?) -> RfbClient = { t, pw -> RfbClient(t, password = pw) },
    private val retryMs: Long = 1000,
    private val maxRetryMs: Long = 10_000,
    private val catchUpTimeoutMs: Long = 250,
) {
    /** Where the pixels go. Every call is on the session's thread. */
    interface Sink {
        /**
         * An update was applied to [fb]: copy out [dirty]. [layoutChanged]: the size or the monitor
         * layout changed (or this is a new connection), so every monitor's rectangle may have moved.
         */
        fun onFrame(fb: Framebuffer, dirty: List<Rect>, layoutChanged: Boolean, cursorChanged: Boolean)

        /** Blocks until everything handed over has been uploaded, or [timeoutMs] passes; false on timeout. */
        fun awaitCaughtUp(timeoutMs: Long): Boolean = true

        fun onConnection(connected: Boolean) {}
    }

    data class Stats(
        val connected: Boolean,
        val connects: Int,
        val updates: Long,
        val rects: Long,
        val bytes: Long,
        val width: Int,
        val height: Int,
        val screens: List<RemoteScreen>,
        /** Updates whose next request waited for the screens to catch up, and how long in all. */
        val waits: Long,
        val waitMs: Double,
        /** Time spent reading and decoding updates, from each one's first byte to its last. */
        val decodeMs: Double,
        /** Time the sink spent taking each update's pixels (copying them out). */
        val sinkMs: Double,
        val timeouts: Long,
        val layoutRequested: Boolean,
        val layoutStatus: DesktopSizeStatus?,
        val desktopName: String?,
        val security: Int?,
        val cursor: String?,
        val lastError: String?,
    )

    @Volatile private var running = false
    @Volatile private var client: RfbClient? = null
    @Volatile private var transport: RfbTransport? = null
    private var thread: Thread? = null
    @Volatile private var connects = 0
    @Volatile private var lastError: String? = null
    @Volatile private var layoutRequested = false
    private val updates = AtomicLong()
    private val rects = AtomicLong()
    private val bytes = AtomicLong()
    private val waits = AtomicLong()
    private val waitNanos = AtomicLong()
    private val timeouts = AtomicLong()
    private val decodeNanos = AtomicLong()
    private val sinkNanos = AtomicLong()
    /** The last pointer position asked for, in framebuffer pixels; sent again after a reconnect. */
    @Volatile var pointer: Pair<Int, Int>? = null
        private set

    val connected: Boolean get() = client != null

    companion object {
        /** Between the nudge and the move to where the pointer goes: one pass of the server's event loop. */
        const val NUDGE_MS = 60L
    }

    /** Starts connecting. A stopped session doesn't start again: make a new one. */
    fun start() {
        check(!pointerThread.isShutdown) { "a stopped session doesn't start again" }
        if (running) return
        running = true
        thread = Thread(::run, "vnc-$host:$port").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        pointerThread.shutdownNow()
        try {
            transport?.close()
        } catch (_: Exception) {
        }
        thread?.interrupt()
        thread?.join(2000)
        thread = null
    }

    /**
     * Moves the remote pointer to ([x], [y]) without pressing anything. TigerVNC hands a client the
     * cursor shape (and stops drawing the cursor into its pixels) only when the cursor really moves
     * to where that client points, so this goes one pixel to the side first and on to ([x], [y])
     * [NUDGE_MS] later: the cursor may already be there (Xvnc centres it after a layout change).
     * The client's own placePointer finishes the move after the next update instead, which a still
     * desktop never sends; it is for right after the handshake.
     */
    fun placePointer(x: Int, y: Int) {
        pointer = x to y
        nudge(client ?: return, x, y)
    }

    /** Both moves on the pointer thread: never the caller's (Android refuses network I/O on its main thread). */
    private fun nudge(c: RfbClient, x: Int, y: Int) {
        val send = { px: Int, py: Int ->
            if (client === c && pointer == x to y) {
                runCatching { c.pointer(px, py, 0) }.onFailure { lastError = "pointer: ${it.javaClass.simpleName}: ${it.message}" }
            }
        }
        try {
            pointerThread.execute { send(if (x > 0) x - 1 else x + 1, y) }
            pointerThread.schedule({ send(x, y) }, NUDGE_MS, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {     // stopped
        }
    }

    /**
     * Runs [block] with the connected client on the input thread, after everything sent before it
     * (keys, pointer moves and text keep their order). Dropped while not connected (execution plan 5.8).
     */
    fun input(block: (RfbClient) -> Unit) {
        try {
            pointerThread.execute {
                val c = client ?: return@execute
                runCatching { block(c); inputs++ }.onFailure { lastError = "input: ${it.javaClass.simpleName}: ${it.message}" }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {     // stopped
        }
    }

    /** Moves the pointer to ([x], [y]) with [buttons] held (see [RfbClient.pointer]), as it is: input, not placement. */
    fun pointer(x: Int, y: Int, buttons: Int) {
        pointer = x to y
        input { it.pointer(x, y, buttons) }
    }

    /** Input messages sent ([input]). */
    @Volatile var inputs = 0L
        private set

    /** Pointer placement and input: never the caller's thread (Android refuses network I/O on its main thread). */
    private val pointerThread: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vnc-input-$host:$port").apply { isDaemon = true } }

    fun stats(): Stats {
        val c = client
        val fb = c?.let { runCatching { it.fb }.getOrNull() }
        return Stats(
            connected = c != null, connects = connects, updates = updates.get(), rects = rects.get(), bytes = bytes.get(),
            width = fb?.width ?: 0, height = fb?.height ?: 0, screens = fb?.screens ?: emptyList(),
            waits = waits.get(), waitMs = waitNanos.get() / 1e6, decodeMs = decodeNanos.get() / 1e6,
            sinkMs = sinkNanos.get() / 1e6, timeouts = timeouts.get(),
            layoutRequested = layoutRequested, layoutStatus = c?.lastResizeStatus, desktopName = c?.desktopName,
            security = c?.securityType, cursor = fb?.cursor?.let { "${it.w}x${it.h}" }, lastError = lastError,
        )
    }

    private fun run() {
        var delay = retryMs
        while (running) {
            try {
                session()
                delay = retryMs                     // a clean end (the server closed): try again soon
            } catch (e: Exception) {
                if (!running) break
                lastError = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                val was = client != null
                client = null
                try {
                    transport?.close()
                } catch (_: Exception) {
                }
                transport = null
                if (was) sink.onConnection(false)
            }
            if (!running) break
            try {
                Thread.sleep(delay)
            } catch (_: InterruptedException) {
                break
            }
            delay = minOf(delay * 2, maxRetryMs)
        }
    }

    private fun session() {
        val t = connect(host, port)
        transport = t
        if (!running) return
        val c = newClient(t, password)
        c.handshake()
        layoutRequested = false
        client = c
        connects++
        lastError = null
        sink.onConnection(true)
        pointer?.let { (x, y) -> c.placePointer(x, y) }
        c.requestUpdate(incremental = false)
        var first = true
        while (running) {
            when (val ev = c.readMessage()) {
                is ServerEvent.Update -> {
                    updates.incrementAndGet()
                    rects.addAndGet(ev.rects.toLong())
                    bytes.addAndGet(ev.bytes)
                    decodeNanos.addAndGet(ev.wireNanos)
                    val s0 = System.nanoTime()
                    sink.onFrame(c.fb, c.fb.takeDirty(), ev.resized || first, ev.cursorChanged)
                    sinkNanos.addAndGet(System.nanoTime() - s0)
                    first = false
                    // placed before a larger layout arrived, the pointer was clamped to the old size
                    if (ev.resized) pointer?.let { (x, y) -> if (x < c.fb.width && y < c.fb.height) nudge(c, x, y) }
                    if (!layoutRequested && wantScreens.size > c.fb.screens.size && Encoding.EXTENDED_DESKTOP_SIZE in c.serverSupports) {
                        layoutRequested = true
                        val h = wantScreens.maxOf { it.second }
                        var x = 0
                        val screens = wantScreens.mapIndexed { i, (w, sh) -> RemoteScreen(i + 1L, x, 0, w, sh).also { x += w } }
                        c.setDesktopSize(x, h, screens)
                    }
                    val t0 = System.nanoTime()
                    val caughtUp = sink.awaitCaughtUp(catchUpTimeoutMs)
                    val waited = System.nanoTime() - t0
                    if (waited > 100_000) {
                        waits.incrementAndGet()
                        waitNanos.addAndGet(waited)
                    }
                    if (!caughtUp) timeouts.incrementAndGet()
                    // after a new size the server expects a full request (RFB 7.5.3)
                    c.requestUpdate(incremental = !ev.resized)
                }
                else -> {}                          // bell, clipboard and fences: input and clipboard come in 5.8
            }
        }
    }
}
