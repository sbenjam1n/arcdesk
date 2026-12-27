package dev.arcdesk.app.term

import android.opengl.GLES30
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SourceStats
import dev.arcdesk.app.source.UploadBudget
import dev.arcdesk.core.Config
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.Source
import dev.arcdesk.core.ssh.HostKeyPrompt
import dev.arcdesk.core.ssh.KnownHosts
import dev.arcdesk.core.ssh.SshAuth
import dev.arcdesk.core.ssh.SshConnection
import dev.arcdesk.core.ssh.SshException
import dev.arcdesk.core.ssh.SshHost
import dev.arcdesk.core.ssh.SshShell
import dev.arcdesk.core.term.TermGrid
import dev.arcdesk.core.term.TermLayout
import dev.arcdesk.core.term.TermSizing
import dev.arcdesk.core.term.TermView
import dev.arcdesk.core.term.Terminal
import dev.arcdesk.core.term.TerminalListener
import dev.arcdesk.core.term.TerminalTheme
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * A terminal as a floating screen (execution plan 5.7): a [Terminal] fed from any thread, drawn by
 * [TermRenderer] into its own texture on the GL thread. Only rows that changed are drawn again, plus
 * the rows the cursor left and entered; nothing is drawn when nothing changed.
 */
class TermSource(override val label: String, val grid: TermGrid, theme: TerminalTheme = TerminalTheme.SEE_THROUGH) : ScreenSource {
    /** Fair, so that the GL thread gets the terminal after at most one slice of a flood. */
    private val lock = ReentrantLock(true)
    private val writes = Executors.newSingleThreadExecutor { r -> Thread(r, "term-write-$label").apply { isDaemon = true } }
    /** Where the terminal's replies (cursor reports, device attributes) and typed input go. */
    @Volatile var output: ((ByteArray) -> Unit)? = null
    val term = Terminal(grid.cols, grid.rows, respond = { b -> send(b) })
    @Volatile var title = ""; private set
    private val layout = TermLayout(grid, theme)
    private var renderer: TermRenderer? = null
    private var full = true
    /** Lines scrolled back into the scrollback (index SSH-09); 0 shows the live screen. Any thread. */
    @Volatile var scrollOffset = 0; private set
    private var drawnOffset = 0
    private var lastCursor = -1L
    private var blinkOn = true
    /** Bytes fed in, and frames in which something was drawn. */
    @Volatile var fed = 0L; private set
    @Volatile var draws = 0L; private set
    @Volatile var rowsDrawn = 0L; private set
    /** Of the GL thread's time ([SourceStats.updateNanos]), laying the cells out (the rest is GL). */
    @Volatile var layoutNanos = 0L; private set
    /** Glyphs drawn into the atlas, and how often it filled up and started over. */
    val rasterized: Long get() = renderer?.rasterized ?: 0
    val atlasResets: Int get() = renderer?.atlasResets ?: 0
    /** Set when a frame has drawn everything fed so far. */
    @Volatile var drawnFed = 0L; private set

    override val width get() = grid.textureW
    override val height get() = grid.textureH
    override val target get() = GLES30.GL_TEXTURE_2D
    override val texture get() = renderer?.texture ?: 0
    override val swapRb get() = false
    override val texMatrix get() = ScreenSource.IDENTITY
    override val stats = SourceStats()
    override val settled get() = false
    override val premultipliedAlpha get() = true

    init {
        term.listener = object : TerminalListener {
            override fun titleChanged(title: String) { this@TermSource.title = title }
        }
    }

    /** In slices, letting go of the terminal in between, so a flood never holds up a frame for long. */
    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        var at = offset
        val end = offset + length
        while (at < end) {
            val n = minOf(FEED_SLICE, end - at)
            lock.withLock { term.feed(bytes, at, n); fed += n }
            at += n
        }
        stats.produced++
    }

    fun feed(text: String) = feed(text.encodeToByteArray())

    /** Sends [bytes] to the shell, in order, off the caller's thread. */
    fun send(bytes: ByteArray) {
        val out = output ?: return
        runCatching { writes.execute { runCatching { out(bytes) } } }
    }

    /** Scrolls the view [lines] back (positive) or forward, within the scrollback; the screen redraws. */
    fun scrollBy(lines: Int) = lock.withLock {
        scrollOffset = (scrollOffset + lines).coerceIn(0, if (term.altScreen) 0 else term.scrollbackSize)
    }

    /** Back to the live screen (typing does this). */
    fun scrollToBottom() { if (scrollOffset != 0) lock.withLock { scrollOffset = 0 } }

    /** The screen's text, for tests. */
    fun text(): List<String> = lock.withLock { term.text() }

    override fun attach() {
        renderer = TermRenderer(grid).also { it.init() }
        full = true
    }

    override fun update(budget: UploadBudget) {
        val r = renderer ?: return
        val t0 = System.nanoTime()
        val blink = (t0 / BLINK_NANOS) % 2 == 0L
        var from: Int
        var to: Int
        val whole: Boolean
        lock.lock()
        stats.waitNanos += System.nanoTime() - t0
        try {
            val dirty = term.takeDirtyRows()
            val cursor = (term.cursorY.toLong() shl 32) or (term.cursorX.toLong() shl 8) or
                (if (term.cursorVisible) 1L else 0L) or (term.cursorStyle.toLong() shl 1)
            from = dirty.indexOfFirst { it }
            to = dirty.indexOfLast { it }
            fun include(row: Int) { if (row in 0 until grid.rows) { from = if (from < 0) row else minOf(from, row); to = maxOf(to, row) } }
            if (cursor != lastCursor) { include((lastCursor ushr 32).toInt()); include(term.cursorY); lastCursor = cursor }
            if (blink != blinkOn) { blinkOn = blink; if (term.cursorBlink) include(term.cursorY) }
            val offset = scrollOffset
            if (offset != drawnOffset) { full = true; drawnOffset = offset }
            if (drawnOffset != 0 && from >= 0) full = true      // scrolled back, the view's rows aren't the screen's
            whole = full
            if (!whole && from < 0) { drawnFed = fed; stats.updateNanos += System.nanoTime() - t0; return }
            // a row's glyphs may overhang its neighbours (italics), so they are laid out too and clipped
            val rows = if (whole) null else maxOf(0, from - 1)..minOf(grid.rows - 1, to + 1)
            val tl = System.nanoTime()
            layout.layout(term, TermView(scrollOffset = drawnOffset, blinkOn = blinkOn, rows = rows))
            layoutNanos += System.nanoTime() - tl
            drawnFed = fed
        } finally {
            lock.unlock()
        }
        full = false
        if (whole) r.draw(layout, null, null) else r.draw(layout, from, to)
        draws++
        rowsDrawn += if (whole) grid.rows else to - from + 1
        stats.uploads++
        stats.rects += 1
        stats.updateNanos += System.nanoTime() - t0
    }

    override fun detach() {
        renderer?.release()
        renderer = null
    }

    override fun close() {
        output = null
        writes.shutdownNow()
    }

    private companion object {
        const val BLINK_NANOS = 530_000_000L
        const val FEED_SLICE = 2048
    }
}

/**
 * One shell on [host] shown by [source] (index SSH-05): opened once the host is connected, with the
 * terminal's size, [command] typed in when it starts. When the connection drops, the terminal says
 * so and a new shell opens on the next connection; its old text stays until the new shell draws.
 */
class TermSession(val host: SshHost, val source: TermSource, val command: String) {
    @Volatile var shells = 0; private set
    @Volatile var open = false; private set
    @Volatile var lastError: String? = null; private set
    @Volatile private var closed = false
    @Volatile private var shell: SshShell? = null
    private var worker: Thread? = null

    fun start() {
        worker = thread(isDaemon = true, name = "term-${source.label}") { run() }
    }

    private fun run() {
        try {
            loop()
        } catch (_: InterruptedException) {        // closed while waiting for a connection
        }
    }

    private fun loop() {
        val buf = ByteArray(16384)
        while (!closed) {
            val conn: SshConnection = try {
                host.connection(60_000)
            } catch (e: SshException) {
                if (closed) return
                lastError = e.message
                if (e.permanent) { notice("ArcDesk: ${e.message}"); return }
                continue
            }
            try {
                val s = conn.shell("xterm-256color", source.term.cols, source.term.rows)
                shell = s
                shells++
                open = true
                source.output = { b -> s.output.write(b); s.output.flush() }
                if (command.isNotEmpty()) source.send((command + "\r").encodeToByteArray())
                val input = s.input
                while (!closed) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) source.feed(buf, 0, n)
                }
                if (closed) return
                notice("ArcDesk: the shell ended${s.exitStatus?.let { " (status $it)" } ?: ""}")
                // a shell the user ended stays ended until the connection comes back (input, 5.8, will reopen it)
                waitForReconnect(conn)
            } catch (e: IOException) {
                if (closed) return
                lastError = e.message
                notice("ArcDesk: ${e.message}; trying again")
                // a lost connection comes back through the host; a refused shell on a live one is tried again
                waitForReconnect(conn, RETRY_MS)
            } finally {
                open = false
                source.output = null
                runCatching { shell?.close() }
                shell = null
            }
        }
    }

    /** Until [old] drops (or [maxMs] passes), or the session is closed. */
    private fun waitForReconnect(old: SshConnection, maxMs: Long = Long.MAX_VALUE) {
        val end = System.currentTimeMillis() + minOf(maxMs, Long.MAX_VALUE / 2)
        try {
            while (!closed && old.isConnected && System.currentTimeMillis() < end) Thread.sleep(500)
        } catch (_: InterruptedException) {}
    }

    private fun notice(text: String) = source.feed("\r\n\u001b[0;33m[$text]\u001b[0m\r\n")

    private companion object { const val RETRY_MS = 5_000L }

    fun close() {
        closed = true
        runCatching { shell?.close() }
        worker?.interrupt()
        source.close()
    }
}

/**
 * The config's terminal screens (execution plan 5.7): one [SshHost] per host, one [TermSession] per
 * screen showing `ssh:<host>`. Logs in with [auth]'s key or password for the host's user; host keys
 * are checked against [knownHosts], and a new one is trusted only if [prompt] says so.
 */
class TermHub(
    config: Config,
    auth: (dev.arcdesk.core.Host) -> SshAuth?,
    knownHosts: KnownHosts,
    prompt: HostKeyPrompt,
    /** Called before each attempt to connect to a host (Wake-on-LAN, 5.11). It must not throw. */
    beforeConnect: (dev.arcdesk.core.Host) -> Unit = {},
    /** More SSH hosts to connect to with no terminal: VNC tunnels (4.8) and `arcdesk host`'s layout (11.5). */
    alsoHosts: Collection<String> = emptyList(),
    /**
     * The hub this one replaces: its connections to hosts whose settings are unchanged are taken over
     * rather than made again (a login costs seconds), unless they have failed for good. The caller
     * closes [previous] afterwards, which leaves the taken connections alone.
     */
    previous: TermHub? = null,
) {
    val hosts = LinkedHashMap<String, SshHost>()
    /** Each host's settings, to know whether a later hub may take its connection over. */
    private val specs = HashMap<String, dev.arcdesk.core.Host>()
    val sessions = mutableListOf<Pair<Int, TermSession>>()
    /** Problems with the config's terminal screens, for the status. */
    val notes = mutableListOf<String>()
    private val byScreen = HashMap<Int, TermSource>()

    init {
        val counts = HashMap<String, Int>()
        config.screens.forEachIndexed { i, sc ->
            val src = Source.parse(sc.source) as? Source.Ssh ?: return@forEachIndexed
            val h = config.host(src.hostId)
            if (h == null || h.kind != "ssh") { notes += "ssh:${src.hostId}: no such SSH host in the config"; return@forEachIndexed }
            val a = auth(h)
            if (a == null) { notes += "ssh:${h.id}: no key or password for ${h.user.ifEmpty { "(no user)" }}"; return@forEachIndexed }
            val host = hosts.getOrPut(h.id) { previous?.handOver(h) ?: SshHost(h.id, { beforeConnect(h); SshConnection(h.address, h.effectivePort, a, knownHosts, prompt) }) }
            specs[h.id] = h
            val n = (counts[h.id] ?: 0) + 1
            counts[h.id] = n
            val source = TermSource(sc.name, gridFor(sc))
            byScreen[i] = source
            sessions += i to TermSession(host, source, h.command.replace("{n}", n.toString()))
        }
        for (id in alsoHosts) {
            if (id in hosts) continue
            val h = config.host(id)
            if (h == null || h.kind != "ssh") { notes += "via_ssh $id: no such SSH host in the config"; continue }
            val a = auth(h)
            if (a == null) { notes += "ssh:${h.id}: no key or password for ${h.user.ifEmpty { "(no user)" }}"; continue }
            hosts[id] = previous?.handOver(h) ?: SshHost(h.id, { beforeConnect(h); SshConnection(h.address, h.effectivePort, a, knownHosts, prompt) })
            specs[id] = h
        }
    }

    /** Gives up the connection to [h] to a newer hub, if its settings are the same and it hasn't failed for good. */
    private fun handOver(h: dev.arcdesk.core.Host): SshHost? {
        if (specs[h.id] != h) return null
        val x = hosts[h.id] ?: return null
        if (x.state is SshHost.State.Failed || x.state is SshHost.State.Closed) return null
        hosts.remove(h.id)
        specs.remove(h.id)
        return x
    }

    fun sourceFor(index: Int): ScreenSource? = byScreen[index]

    fun hostOf(session: TermSession): String = hosts.entries.firstOrNull { it.value === session.host }?.key ?: "-"

    fun start() {
        hosts.values.forEach { it.start() }
        sessions.forEach { it.second.start() }
    }

    fun close() {
        sessions.forEach { it.second.close() }
        hosts.values.forEach { runCatching { it.close() } }
    }

    companion object {
        /** Lines 0.45° tall on the screen's angular size (index SSH-03). */
        fun gridFor(sc: ScreenConfig): TermGrid =
            TermSizing.byLineHeight(sc.width, sc.distance, sc.widthPx.toDouble() / sc.heightPx)
    }
}
