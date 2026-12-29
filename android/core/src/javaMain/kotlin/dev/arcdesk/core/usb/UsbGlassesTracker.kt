package dev.arcdesk.core.usb

import dev.arcdesk.core.AxisMap
import dev.arcdesk.core.Capability
import dev.arcdesk.core.HeadTracker
import dev.arcdesk.core.TrackerOutput
import kotlin.math.roundToLong

/** Why direct access to the glasses' motion sensor can fail (index R§26.1). */
enum class UsbFailure(val text: String) {
    F1("no glasses on USB: the phone's port may not carry USB data while it carries video"),
    F2("the interface was claimed but its reads fail: the system's HID driver may still hold it"),
    F3("the glasses can't be opened or claimed: another app or service may hold them"),
    F4("no motion frames after turning the sensor on"),
    F5("short or partial frames from the interrupt endpoint"),
    F6("USB permission refused, or lost when the glasses were plugged in again"),
}

/**
 * The glasses' motion sensor over USB (execution plan 5.12; index R§5 and R§26): rungs L0 and L1
 * of the fallback ladder, on any [UsbBus].
 *
 * - L0: find the glasses (RayNeo VID 0x1BBB, XREAL 0x3318), ask for permission once per plug-in,
 *   open them, claim the sensor's interface with force (detaching the system's HID driver), send
 *   the start commands (on the interrupt OUT endpoint, or as HID SET_REPORT without one), and read
 *   reports from the interrupt IN endpoint.
 * - L1, tried in turn when L0 gets no motion frames: release and claim again, then send the start
 *   commands twice ("claim, IMU on, re-request"); the other candidate interfaces; polling with HID
 *   GET_REPORT control transfers. Short reads are put back together into whole reports, finding
 *   report starts again after a lost piece.
 *
 * What went wrong is kept as [failures] (F1 to F6), so the app can explain it and offer the other
 * rungs. The sensor is poked again after 1.5 s without data and the glasses reopened after 5 s, as
 * the desktop drivers do. Samples are mapped through [axes] and stamped with [clock], which must be
 * the clock the pose is asked for views on.
 */
class UsbGlassesTracker(
    private val bus: UsbBus,
    private val protocols: List<GlassesProtocol> = listOf(RayNeoUsb(), XrealUsb()),
    private val clock: UsbClock = UsbClock.System,
    @Volatile var axes: AxisMap = AxisMap.IDENTITY,
    private val probeMs: Long = 1500,
    private val retryMs: Long = 3000,
) : HeadTracker {
    override val id = "glasses-usb"
    @Volatile override var level = "L0"
        private set
    override val capabilities = setOf(Capability.IMU)
    /** Motion frames are coming in. */
    @Volatile override var connected = false
        private set

    enum class State { SEARCHING, ASKING, REFUSED, OPENING, PROBING, STREAMING, FAILED, STOPPED }

    @Volatile var state = State.SEARCHING
        private set
    @Volatile var device: UsbDeviceDesc? = null
        private set
    @Volatile var protocol: String? = null
        private set
    /** How reports are read: "interrupt", "interrupt+reassembly" or "get_report". */
    @Volatile var method = "-"
        private set
    @Volatile var iface = -1
        private set
    /** Motion frames came in at some point since [start]. */
    @Volatile var everStreamed = false
        private set

    @Volatile var samples = 0L
        private set
    @Volatile var frames = 0L
        private set
    @Volatile var shortReads = 0L
        private set
    @Volatile var resyncs = 0L
        private set
    @Volatile var readErrors = 0L
        private set
    @Volatile var timeouts = 0L
        private set
    @Volatile var prompts = 0
        private set
    @Volatile var reclaims = 0
        private set
    @Volatile var imuOnResends = 0
        private set
    /** Samples a second over the last whole second of streaming (kept after it stops). */
    @Volatile var rateHz = 0.0
        private set
    /**
     * The glasses' own sample rate, by their timestamps: one over the mean step between samples that
     * came one after another, over the same window as [rateHz]. With nothing lost and the two clocks
     * agreeing, it equals [rateHz].
     */
    @Volatile var clockHz = 0.0
        private set
    /**
     * Samples lost on the way, from the glasses' timestamps: a sample more than 1.5 steps after the
     * one before stands for the ones missing between them. The step is the median of the last
     * clean ones, so gaps don't stretch it.
     */
    @Volatile var lost = 0L
        private set
    private var steps = 0L                      // samples one step after the one before, this stream
    private var stepSeconds = 0.0               // and their dt summed
    private val recent = DoubleArray(32)        // the last clean steps (reader thread only)
    private val sorted = DoubleArray(32)
    private var recentN = 0
    private var recentAt = 0

    private fun typicalStep(): Double {
        if (recentN < 3) return 0.0
        recent.copyInto(sorted, 0, 0, recentN)
        sorted.sort(0, recentN)
        return sorted[recentN / 2]
    }

    private val seen = LinkedHashMap<UsbFailure, String>()

    /** One try at reading the sensor: where, how, and what came of it (for the probe report, 6.1). */
    data class Attempt(
        val iface: Int,
        val method: String,
        val level: String,
        val reclaim: Boolean,
        /** ok, claim_refused, read_errors, quiet, pieces or gone. */
        val outcome: String,
        val imuFrames: Int = 0,
        val bytes: Long = 0,
        val readErrors: Int = 0,
        val timeouts: Int = 0,
        val pieces: Long = 0,
    )

    private val tried = ArrayList<Attempt>()

    /** The tries since the glasses were last plugged in. */
    val attempts: List<Attempt> get() = synchronized(seen) { ArrayList(tried) }

    private fun record(a: Attempt) = synchronized(seen) { tried += a }

    private fun forget() = synchronized(seen) { seen.clear(); tried.clear() }

    /** Failures met since the glasses were last plugged in (F1 while none are), each with its first note. */
    val failures: Map<UsbFailure, String> get() = synchronized(seen) { LinkedHashMap(seen) }

    private var sink: (TrackerOutput) -> Unit = {}
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var askedFor: String? = null
    @Volatile private var answer: Boolean? = null
    @Volatile private var retryNow = false
    private val granted = HashSet<String>()

    override fun start(sink: (TrackerOutput) -> Unit) {
        this.sink = sink
        running = true
        thread = Thread({ loop { false } }, "glasses-usb").apply { isDaemon = true; start() }
    }

    override fun stop() {
        running = false
        thread?.let { it.interrupt(); it.join(2000) }
        thread = null
        state = State.STOPPED
        connected = false
    }

    /** Try again now: after a refusal (asking again) or a failure. */
    fun retry() {
        askedFor = null
        retryNow = true
    }

    /** Runs the driver on the calling thread until [done] (tests, on a virtual clock). */
    fun run(sink: (TrackerOutput) -> Unit, done: () -> Boolean) {
        this.sink = sink
        running = true
        loop(done)
    }

    private fun loop(done: () -> Boolean) {
        try {
            while (running && !done()) step(done)
        } catch (_: InterruptedException) {
        }
    }

    private fun fail(f: UsbFailure, note: String) {
        val added = synchronized(seen) { seen.putIfAbsent(f, note) == null }     // the first note: what went wrong first
        if (added) sink(TrackerOutput.Event("failure", mapOf("code" to f.name, "note" to note)))
    }

    private fun present(d: UsbDeviceDesc) = bus.devices().any { it.name == d.name }

    private fun step(done: () -> Boolean) {
        val found = bus.devices().firstNotNullOfOrNull { d -> protocols.firstOrNull { it.matches(d) }?.let { d to it } }
        if (found == null) {
            if (device != null) {
                device = null
                forget()
            }
            state = State.SEARCHING
            fail(UsbFailure.F1, "no USB device with VID 1bbb (RayNeo) or 3318 (XREAL)")
            clock.sleep(1000)
            return
        }
        val (d, proto) = found
        if (device?.name != d.name) {                       // plugged in (again)
            forget()
            device = d
            protocol = proto.name
        }
        if (!bus.hasPermission(d)) {
            when {
                askedFor != d.name -> {
                    askedFor = d.name
                    answer = null
                    prompts++
                    if (d.ids in granted) fail(UsbFailure.F6, "permission lost when the glasses were plugged in again; asked again")
                    state = State.ASKING
                    bus.requestPermission(d) { answer = it }
                }
                answer == false -> {
                    state = State.REFUSED
                    fail(UsbFailure.F6, "permission refused; asked again when the glasses are plugged in again")
                }
            }
            clock.sleep(100)
            return
        }
        granted += d.ids
        state = State.OPENING
        val link = bus.open(d)
        if (link == null) {
            fail(UsbFailure.F3, "the device can't be opened")
            state = State.FAILED
            waitRetry(d)
            return
        }
        try {
            if (!session(link, d, proto, done)) {
                state = State.FAILED
                waitRetry(d)
            }
        } finally {
            connected = false
            runCatching { link.close() }
        }
    }

    private fun waitRetry(d: UsbDeviceDesc) {
        retryNow = false
        val end = clock.nanos() + retryMs * 1_000_000
        while (running && !retryNow && clock.nanos() < end && present(d)) clock.sleep(100)
    }

    private enum class Read { INTERRUPT, GET_REPORT }

    private class Plan(val iface: UsbInterfaceDesc, val read: Read, val level: String, val reclaim: Boolean) {
        val method get() = if (read == Read.GET_REPORT) "get_report" else "interrupt"
    }

    /** One opening of the glasses. False when nothing worked (to wait before trying again). */
    private fun session(link: UsbLink, d: UsbDeviceDesc, proto: GlassesProtocol, done: () -> Boolean): Boolean {
        val cands = proto.candidates(d)
        if (cands.isEmpty()) {
            fail(UsbFailure.F4, "no HID interface with an interrupt IN endpoint")
            return false
        }
        state = State.PROBING
        val plan = buildList {
            add(Plan(cands[0], Read.INTERRUPT, "L0", reclaim = false))
            add(Plan(cands[0], Read.INTERRUPT, "L1", reclaim = true))
            for (c in cands.drop(1)) add(Plan(c, Read.INTERRUPT, "L1", reclaim = false))
            for (c in cands) add(Plan(c, Read.GET_REPORT, "L1", reclaim = false))
        }
        var claimed: Int? = null
        try {
            for (a in plan) {
                if (!running || done()) return true
                if (!present(d)) return true
                if (claimed != a.iface.id) {
                    claimed?.let { link.release(it) }
                    claimed = null
                    if (!link.claim(a.iface.id, force = true)) {
                        fail(UsbFailure.F3, "interface ${a.iface.id} can't be claimed")
                        record(Attempt(a.iface.id, a.method, a.level, a.reclaim, "claim_refused"))
                        continue
                    }
                    claimed = a.iface.id
                } else if (a.reclaim) {
                    link.release(a.iface.id)
                    reclaims++
                    if (!link.claim(a.iface.id, force = true)) {
                        claimed = null
                        fail(UsbFailure.F3, "interface ${a.iface.id} can't be claimed again")
                        record(Attempt(a.iface.id, a.method, a.level, a.reclaim, "claim_refused"))
                        continue
                    }
                }
                iface = a.iface.id
                val out = Commands(link, a.iface)
                proto.reset()
                proto.startCommands().forEach { out.send(it) }
                if (a.reclaim) {                            // re-request after a moment
                    clock.sleep(50)
                    proto.startCommands().forEach { out.send(it) }
                }
                val r = Reader(link, a, proto)
                val result = probe(r, proto, d, done)
                record(
                    Attempt(
                        a.iface.id, a.method, a.level, a.reclaim, result.outcome, r.imu, r.bytes, r.fastErrors, r.quiet, r.pieces,
                    ),
                )
                when (result) {
                    Probe.OK -> {
                        level = if (a.level == "L0" && r.reassembled == 0L) "L0" else "L1"
                        stream(r, out, proto, d, done)
                        if (!running) runCatching { out.send(proto.stopCommand()) }
                        return true
                    }
                    Probe.ERRORS -> fail(UsbFailure.F2, "interface ${a.iface.id}: reads fail right after the claim")
                    Probe.QUIET -> fail(
                        UsbFailure.F4,
                        "interface ${a.iface.id}${if (a.read == Read.GET_REPORT) " by GET_REPORT" else ""}: no motion frames after IMU on",
                    )
                    Probe.GARBLED -> fail(UsbFailure.F5, "interface ${a.iface.id}: only pieces of reports")
                    Probe.GONE -> return true
                }
            }
            return false
        } finally {
            claimed?.let { runCatching { link.release(it) } }
        }
    }

    /** Sends commands on the interrupt OUT endpoint, or by SET_REPORT if there is none or it fails. */
    private inner class Commands(private val link: UsbLink, private val iface: UsbInterfaceDesc) {
        private var out = iface.interruptOut()

        fun send(frame: ByteArray): Boolean {
            out?.let { ep ->
                if (link.transfer(ep.address, frame, frame.size, 100) >= 0) return true
                out = null                                  // use control transfers from now on
            }
            return Hid.setReport(link, iface.id, frame) >= 0
        }
    }

    /**
     * Reads reports, by interrupt transfers or GET_REPORT polls. Short reads are gathered into
     * whole reports: a piece that begins a report drops an unfinished one before it (a piece was
     * lost), and a piece that neither begins nor continues one is dropped.
     */
    private inner class Reader(private val link: UsbLink, a: Plan, private val proto: GlassesProtocol) {
        private val iface = a.iface
        private val read = a.read
        private val ep = a.iface.interruptIn()!!
        private val size = proto.frameSize
        private val buf = ByteArray(maxOf(size, ep.maxPacket))
        private val pending = ByteArray(size)
        private var pendingLen = 0
        private var last: ByteArray? = null
        var bytes = 0L
        var fastErrors = 0
        var quiet = 0
        var reassembled = 0L
        var pieces = 0L
        /** Motion frames seen while probing. */
        var imu = 0

        val methodName: String
            get() = when {
                read == Read.GET_REPORT -> "get_report"
                reassembled > 0 -> "interrupt+reassembly"
                else -> "interrupt"
            }

        /** Reads once: calls [onFrame] for each whole report. Returns the bytes that came (0 for none). */
        fun readOnce(timeoutMs: Int, onFrame: (ByteArray) -> Unit): Int {
            val t0 = clock.nanos()
            val n = if (read == Read.INTERRUPT) link.transfer(ep.address, buf, buf.size, timeoutMs) else Hid.getReport(link, iface.id, buf, timeoutMs)
            if (n <= 0) {
                if ((clock.nanos() - t0) / 1_000_000.0 < timeoutMs / 2.0) {
                    fastErrors++
                    readErrors++
                    clock.sleep(2)                          // a failing endpoint: don't spin
                } else {
                    quiet++
                    timeouts++
                }
                return 0
            }
            bytes += n
            if (read == Read.GET_REPORT) {
                val f = buf.copyOf(size)
                if (last?.contentEquals(f) == true) {       // the same report again: nothing new yet
                    clock.sleep(1)
                    return 0
                }
                last = f
                onFrame(f)
                return n
            }
            if (n % size == 0 && pendingLen == 0 && proto.isFrameStart(buf, 0, n)) {
                for (o in 0 until n step size) onFrame(buf.copyOfRange(o, o + size))
                return n
            }
            pieces++
            if (n < size) shortReads++
            var o = 0
            while (o < n) {
                val starts = proto.isFrameStart(buf, o, n - o)
                if (pendingLen > 0 && starts) {             // a new report before the last one finished
                    pendingLen = 0
                    resyncs++
                }
                if (pendingLen == 0 && !starts) {           // not the start of a report: drop the rest
                    resyncs++
                    break
                }
                val take = minOf(size - pendingLen, n - o)
                buf.copyInto(pending, pendingLen, o, o + take)
                pendingLen += take
                o += take
                if (pendingLen == size) {
                    onFrame(pending.copyOf())
                    pendingLen = 0
                    reassembled++
                }
            }
            return n
        }
    }

    private enum class Probe(val outcome: String) { OK("ok"), ERRORS("read_errors"), QUIET("quiet"), GARBLED("pieces"), GONE("gone") }

    /** Reads for up to [probeMs]: are motion frames coming? */
    private fun probe(r: Reader, proto: GlassesProtocol, d: UsbDeviceDesc, done: () -> Boolean): Probe {
        val end = clock.nanos() + probeMs * 1_000_000
        while (running && !done() && clock.nanos() < end && r.imu < 20) {
            r.readOnce(100) { f -> if (proto.isImu(f)) r.imu++; deliver(f, proto) }
        }
        if (r.imu >= 5) {
            if (r.reassembled > 0) fail(UsbFailure.F5, "reports arrive in pieces; put back together")
            return Probe.OK
        }
        return when {
            !present(d) -> Probe.GONE
            r.bytes == 0L && r.fastErrors >= 5 && r.fastErrors >= r.quiet -> Probe.ERRORS
            r.bytes > 0 && r.pieces > 0 -> Probe.GARBLED
            else -> Probe.QUIET
        }
    }

    private fun stream(r: Reader, out: Commands, proto: GlassesProtocol, d: UsbDeviceDesc, done: () -> Boolean) {
        state = State.STREAMING
        method = r.methodName
        connected = true
        everStreamed = true
        sink(TrackerOutput.Event("connected", mapOf("device" to d.ids, "protocol" to proto.name, "level" to level, "method" to method, "interface" to iface.toString())))
        var lastData = clock.nanos()
        var lastPoke = lastData
        var windowStart = lastData
        var windowSamples = samples
        steps = 0
        stepSeconds = 0.0
        recentN = 0
        recentAt = 0
        var windowSteps = 0L
        var windowStepSeconds = 0.0
        try {
            while (running && !done()) {
                val n = r.readOnce(200) { f -> deliver(f, proto) }
                val now = clock.nanos()
                if (n > 0) {
                    lastData = now
                    lastPoke = now
                } else {
                    if (!present(d)) break
                    if (now - lastData > 5_000_000_000L) {      // still nothing after pokes: open them again
                        fail(UsbFailure.F4, "the motion frames stopped")
                        break
                    }
                    if (now - lastPoke > 1_500_000_000L) {      // asleep or replugged: poke the sensor
                        out.send(proto.imuOn())
                        imuOnResends++
                        lastPoke = now
                    }
                }
                if (r.reassembled > 0 && method != r.methodName) {
                    method = r.methodName
                    level = "L1"
                    fail(UsbFailure.F5, "reports arrive in pieces; put back together")
                }
                if (now - windowStart >= 1_000_000_000L) {
                    rateHz = (samples - windowSamples) * 1e9 / (now - windowStart)
                    val sec = stepSeconds - windowStepSeconds
                    clockHz = if (sec > 0) (steps - windowSteps) / sec else 0.0
                    windowStart = now
                    windowSamples = samples
                    windowSteps = steps
                    windowStepSeconds = stepSeconds
                }
            }
        } finally {
            connected = false
            sink(TrackerOutput.Event("disconnected"))
        }
    }

    private fun deliver(frame: ByteArray, proto: GlassesProtocol) {
        frames++
        val t = clock.nanos() / 1e9
        for (o in proto.handle(frame, t)) {
            if (o is TrackerOutput.Imu) {
                samples++
                val dt = o.sample.dt
                val step = typicalStep()
                if (step > 0 && dt > 1.5 * step) {
                    lost += (dt / step).roundToLong() - 1
                } else if (dt > 0) {
                    steps++
                    stepSeconds += dt
                    recent[recentAt] = dt
                    recentAt = (recentAt + 1) % recent.size
                    if (recentN < recent.size) recentN++
                }
                sink(TrackerOutput.Imu(axes.apply(o.sample)))
            } else {
                sink(o)
            }
        }
    }

    /**
     * One status line, `usb usbState=... usbFailures=F1,...`. Every key starts with "usb": status
     * readers merge all lines' keys, and plain ones like `frames` belong to the renderer.
     */
    fun statusLine(): String {
        val d = device
        val f = failures.keys.joinToString(",") { it.name }.ifEmpty { "-" }
        return "usb usbState=${state.name.lowercase()} usbDevice=${d?.ids ?: "-"} usbProtocol=${protocol ?: "-"} usbLevel=$level" +
            " usbMethod=$method usbInterface=$iface usbRateHz=${"%.0f".format(if (connected) rateHz else 0.0)}" +
            " usbClockHz=${"%.1f".format(if (connected) clockHz else 0.0)} usbLost=$lost usbSamples=$samples" +
            " usbFrames=$frames usbShortReads=$shortReads usbResyncs=$resyncs usbReadErrors=$readErrors usbTimeouts=$timeouts" +
            " usbPrompts=$prompts usbReclaims=$reclaims usbImuOn=$imuOnResends usbFailures=$f"
    }
}
