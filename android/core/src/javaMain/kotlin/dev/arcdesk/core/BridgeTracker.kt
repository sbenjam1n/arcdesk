package dev.arcdesk.core

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Live head tracking from desktop ArcDesk's `arcdesk imu-bridge` (execution plan 5.5, R§27.4): an
 * ADIM stream over TCP (docs/adim-format.md). In the emulator, `adb reverse tcp:7701 tcp:7701` makes
 * the computer's bridge 127.0.0.1:7701.
 *
 * IMU samples go to the sink with `dt` from the device timestamps and `tHost` = [clock] at arrival,
 * the clock the renderer gives the pose controller, so prediction covers the time since the sample
 * arrived. A ping every [pingIntervalMs] measures the round-trip time through the bridge (metric
 * MT-13). When the stream ends or fails it reconnects after [retryMs], until [stop].
 */
class BridgeTracker(
    val host: String = "127.0.0.1",
    val port: Int = 7701,
    private val clock: () -> Long = System::nanoTime,
    private val pingIntervalMs: Long = 250,
    private val retryMs: Long = 250,
) : HeadTracker {
    override val id = "bridge"
    /** Not a rung of the fallback ladder (index section 26): a development path from a computer. */
    override val level = "dev"
    override val capabilities = setOf(Capability.IMU)
    @Volatile override var connected = false
        private set

    /** Counters for the status screen and the checks. */
    class Stats(
        val samples: Long,
        val connects: Int,
        val rttP50Ms: Double,
        val rttP95Ms: Double,
        val rttCount: Int,
        /** The latest sample's device time, seconds since the bridge's first sample. */
        val lastDeviceSeconds: Double,
        val lastError: String?,
    )

    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    private var thread: Thread? = null
    @Volatile private var samples = 0L
    @Volatile private var connects = 0
    @Volatile private var lastDeviceNs = 0L
    @Volatile private var lastError: String? = null
    private val rtts = ArrayDeque<Long>()

    /** The latest sample's device time, seconds since the bridge's first sample. */
    val lastDeviceSeconds get() = lastDeviceNs / 1e9

    fun stats(): Stats {
        val sorted = synchronized(rtts) { rtts.sorted() }
        fun pct(p: Double) = if (sorted.isEmpty()) Double.NaN else sorted[minOf(sorted.size - 1, (p * sorted.size).toInt())] / 1e6
        return Stats(samples, connects, pct(0.5), pct(0.95), sorted.size, lastDeviceNs / 1e9, lastError)
    }

    override fun start(sink: (TrackerOutput) -> Unit) {
        check(!running) { "already started" }
        running = true
        thread = Thread({ run(sink) }, "arcdesk-bridge").apply { isDaemon = true; start() }
    }

    override fun stop() {
        running = false
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        thread?.interrupt()
        thread = null
    }

    private fun run(sink: (TrackerOutput) -> Unit) {
        while (running) {
            try {
                Socket().use { s ->
                    socket = s
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(host, port), 2000)
                    s.soTimeout = pingIntervalMs.toInt()
                    connects++
                    connected = true
                    lastError = null
                    sink(TrackerOutput.Event("connected", mapOf("host" to "$host:$port")))
                    stream(s, sink)
                }
            } catch (e: IOException) {
                if (running) lastError = "${e.javaClass.simpleName}: ${e.message}"
            } catch (e: IllegalArgumentException) {      // a malformed stream (bad magic, newer version)
                lastError = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                if (connected) sink(TrackerOutput.Event("disconnected"))
                connected = false
                socket = null
            }
            if (!running) break
            try {
                Thread.sleep(retryMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun stream(s: Socket, sink: (TrackerOutput) -> Unit) {
        val input = s.getInputStream()
        val output = s.getOutputStream()
        val decoder = Adim.Decoder()
        val buf = ByteArray(16 * 1024)
        var prevNs: Long? = null
        var nextPing = 0L
        while (running) {
            val now = clock()
            if (now >= nextPing) {
                output.write(Adim.frame(Adim.PING, 0, longs = longArrayOf(now)))
                output.flush()
                nextPing = now + pingIntervalMs * 1_000_000
            }
            val n = try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (n < 0) return                               // the bridge went away
            val arrived = clock()
            for (f in decoder.feed(buf.copyOf(n))) {
                when (f.kind) {
                    Adim.IMU -> {
                        val dt = prevNs?.let { (f.tNs - it) / 1e9 } ?: NOMINAL_DT
                        prevNs = f.tNs
                        lastDeviceNs = f.tNs
                        val v = f.floats
                        val sample = ImuSample(
                            Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()),
                            Vec3(v[3].toDouble(), v[4].toDouble(), v[5].toDouble()),
                            dt, arrived / 1e9,
                        )
                        samples++
                        sink(TrackerOutput.Imu(sample))
                    }
                    Adim.PONG -> synchronized(rtts) {
                        rtts.addLast(arrived - f.longs[0])
                        if (rtts.size > RTT_WINDOW) rtts.removeFirst()
                    }
                    else -> {}                              // clock frames: not needed for RTT; others: none expected
                }
            }
        }
    }

    companion object {
        const val NOMINAL_DT = 0.002
        const val RTT_WINDOW = 400

        /** "host:port", "port", or empty/"on" for 127.0.0.1:7701. */
        fun parseAddress(spec: String): Pair<String, Int> {
            val s = spec.trim()
            if (s.isEmpty() || s == "on") return "127.0.0.1" to 7701
            val i = s.lastIndexOf(':')
            return if (i < 0) "127.0.0.1" to s.toInt() else s.substring(0, i) to s.substring(i + 1).toInt()
        }
    }
}
