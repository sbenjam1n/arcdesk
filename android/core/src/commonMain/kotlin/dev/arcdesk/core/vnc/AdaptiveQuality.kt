package dev.arcdesk.core.vnc

/**
 * Adaptive quality (execution plan 3.10, index R§8.6): lossless ZRLE, or Tight with JPEG at a quality
 * that fits what the link delivers. Pure logic with the time passed in, so it is tested without a
 * network; [AdaptiveQuality] connects it to a client.
 *
 * Throughput is bytes ÷ time on the wire of framebuffer updates, from each update's first byte to its
 * last, summed over consecutive updates until there is enough data to mean something. When updates
 * are larger than the socket buffers, that is the link's rate. When the client is slower than the link,
 * it is the client's decoding rate instead, which only errs towards JPEG. The median of the last few
 * such samples is used, so one odd update does not move it.
 *
 * Levels: 0 is lossless, then the JPEG ladder, best first. As in TigerVNC's viewer, lossless needs about
 * 16 Mbit/s. A level is entered above its floor × (1 + hysteresis) and left below floor × (1 − hysteresis),
 * so a link near a boundary does not flap. Going down is immediate (after a short hold); going up is one
 * level at a time after a longer hold, and never while the fence round trip shows a queue on the link.
 */
class QualityController(val policy: Policy = Policy()) {
    data class Policy(
        val losslessMbps: Double = 16.0,
        /** (throughput floor in Mbit/s, JPEG quality 0–9), best first; the last floor should be 0. */
        val jpegLadder: List<Pair<Double, Int>> = listOf(8.0 to 8, 4.0 to 6, 2.0 to 4, 0.0 to 2),
        val hysteresis: Double = 0.25,
        /** Updates are summed until they hold this many bytes, then give one throughput sample. */
        val sampleBytes: Long = 32 * 1024,
        /** Median of this many samples: one odd sample is ignored, two slow ones are believed. */
        val medianOf: Int = 3,
        /** Samples older than this are dropped. */
        val sampleMaxAgeMs: Double = 10_000.0,
        val downHoldMs: Double = 1_000.0,
        val upHoldMs: Double = 4_000.0,
        /** Fence round trip above the window's minimum that counts as a queue on the link. */
        val queueingMs: Double = 150.0,
        val rttWindowMs: Double = 30_000.0,
    ) {
        init {
            require(jpegLadder.isNotEmpty() && jpegLadder.all { it.second in 0..9 }) { "JPEG qualities are 0 to 9" }
            require(jpegLadder.zipWithNext().all { (a, b) -> a.first > b.first }) { "the ladder must go from best to worst" }
            require(hysteresis in 0.0..0.9 && sampleBytes > 0 && medianOf > 0)
        }
    }

    /** 0 is lossless; 1.. index the JPEG ladder. Starts lossless: a LAN is the common case, and the first large update corrects it. */
    var level = 0
        private set
    val levels get() = policy.jpegLadder.size + 1
    /** null for lossless. */
    val jpegQuality: Int? get() = if (level == 0) null else policy.jpegLadder[level - 1].second
    /** Median of the recent throughput samples, Mbit/s. */
    var throughputMbps: Double? = null
        private set
    /** Latest fence round trip minus the window's minimum, ms (servers with fences only). */
    var queueingDelayMs: Double? = null
        private set
    var changes = 0
        private set

    private var lastChangeMs = Double.NEGATIVE_INFINITY
    private var accBytes = 0L
    private var accMs = 0.0
    private val samples = ArrayDeque<Pair<Double, Double>>()   // (at, Mbit/s)
    private val rtts = ArrayDeque<Pair<Double, Double>>()      // (at, ms)

    fun floorMbps(l: Int): Double = if (l == 0) policy.losslessMbps else policy.jpegLadder[l - 1].first

    /** One framebuffer update. Returns true if the level changed. */
    fun onUpdate(bytes: Long, wireMs: Double, nowMs: Double): Boolean {
        if (bytes > 0 && wireMs >= 0) {
            accBytes += bytes; accMs += wireMs
            if (accBytes >= policy.sampleBytes) {
                val mbps = accBytes * 8 / (maxOf(accMs, 0.01) * 1000)   // bytes·8 / µs = Mbit/s
                samples.addLast(nowMs to mbps)
                while (samples.size > policy.medianOf) samples.removeFirst()
                accBytes = 0; accMs = 0.0
            }
        }
        return decide(nowMs)
    }

    /** One fence round trip. Returns true if the level changed. */
    fun onRtt(rttMs: Double, nowMs: Double): Boolean {
        rtts.addLast(nowMs to rttMs)
        while (rtts.first().first < nowMs - policy.rttWindowMs) rtts.removeFirst()
        queueingDelayMs = rttMs - rtts.minOf { it.second }
        return decide(nowMs)
    }

    /** The level the throughput alone asks for, with hysteresis around the current one. */
    fun target(mbps: Double): Int {
        val h = policy.hysteresis
        for (l in 0 until levels) {
            val f = floorMbps(l)
            val need = when {
                l < level -> f * (1 + h)      // better than now: clearly above its floor
                l == level -> f * (1 - h)     // stay unless clearly below
                else -> f
            }
            if (mbps >= need) return l
        }
        return levels - 1
    }

    private fun decide(nowMs: Double): Boolean {
        while (samples.isNotEmpty() && samples.first().first < nowMs - policy.sampleMaxAgeMs) samples.removeFirst()
        if (samples.isEmpty()) return false
        val sorted = samples.map { it.second }.sorted()
        val mbps = sorted[sorted.size / 2]
        throughputMbps = mbps
        val want = target(mbps)
        val since = nowMs - lastChangeMs
        val queued = (queueingDelayMs ?: 0.0) > policy.queueingMs
        val next = when {
            want > level && since >= policy.downHoldMs -> want
            want < level && since >= policy.upHoldMs && !queued -> level - 1
            else -> return false
        }
        level = next
        lastChangeMs = nowMs
        changes++
        // samples taken at the old level describe the old update sizes; the link is the same, so keep
        // them, but restart the partial sum so one sample does not mix two levels
        accBytes = 0; accMs = 0.0
        return true
    }
}

/**
 * Drives a [QualityController] from a live client: call [start] after the handshake, then [onEvent]
 * with every message the reader thread reads (all calls on that thread). It pings with fences where
 * the server has them, and re-sends SetEncodings when the level changes. Without a JPEG decoder it
 * only measures.
 */
class AdaptiveQuality(
    private val client: RfbClient,
    val controller: QualityController = QualityController(),
    private val pingEveryMs: Double = 500.0,
    private val clock: () -> Double = { monotonicMs() },
) {
    private var lastPingMs = Double.NEGATIVE_INFINITY
    private var rttSeen = 0L
    private val window = ArrayDeque<Triple<Double, Long, Long>>()  // (at, bytes, area) of recent updates

    /** Updates per second and Mbit/s received over the last two seconds (MT-6). */
    var updateRate = 0.0
        private set
    var receivedMbps = 0.0
        private set

    fun start() = apply()

    fun onEvent(e: ServerEvent) {
        val now = clock()
        var changed = false
        if (e is ServerEvent.Update) {
            changed = controller.onUpdate(e.bytes, e.wireNanos / 1e6, now)
            if (e.changedArea > 0) window.addLast(Triple(now, e.bytes, e.changedArea))
        }
        if (client.rttSamples != rttSeen) {
            rttSeen = client.rttSamples
            client.lastRttMs?.let { changed = controller.onRtt(it, now) || changed }
        }
        while (window.isNotEmpty() && window.first().first < now - WINDOW_MS) window.removeFirst()
        updateRate = window.size * 1000.0 / WINDOW_MS
        receivedMbps = window.sumOf { it.second } * 8 / (WINDOW_MS * 1000)
        if (Encoding.FENCE in client.serverSupports && now - lastPingMs >= pingEveryMs) {
            client.pingFence(); lastPingMs = now
        }
        if (changed) apply()
    }

    private fun apply() {
        if (!client.jpegAvailable) return
        val q = controller.jpegQuality
        if (q == null) client.configureEncodings(LOSSLESS, jpegQuality = null)
        else client.configureEncodings(JPEG, jpegQuality = q)
    }

    companion object {
        private const val WINDOW_MS = 2_000.0
        /** ZRLE first: lossless, and cheap to decode. */
        val LOSSLESS = RfbClient.DEFAULT_ENCODINGS
        /** Tight first, so the server can use JPEG for photo-like areas. */
        val JPEG = listOf(Encoding.TIGHT) + RfbClient.DEFAULT_ENCODINGS.filter { it != Encoding.TIGHT }
        private val origin = kotlin.time.TimeSource.Monotonic.markNow()
        fun monotonicMs(): Double = origin.elapsedNow().inWholeMicroseconds / 1000.0
    }
}
