package dev.arcdesk.core.usb

import dev.arcdesk.core.usb.UsbGlassesTracker.State
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The glasses USB probe (execution plan 6.1, spike S11; index R§26.1 and R§26.3): one pass down the
 * ladder with the real driver: are the glasses there, can they be claimed, do motion frames come,
 * by which rung, how fast? What failed is classified F1 to F6, with what to try next. The report
 * goes out as JSON and as text, so a person can send it in from any phone.
 */
class UsbProbe(
    private val bus: UsbBus,
    private val clock: UsbClock = UsbClock.System,
    private val protocols: () -> List<GlassesProtocol> = { listOf(RayNeoUsb(), XrealUsb()) },
) {
    /**
     * Probes once: up to [rateSeconds] of streaming to measure the rate, [searchSeconds] to find
     * the glasses, [answerSeconds] for the person to answer the permission prompt. The sensor is
     * turned off and the interface let go at the end. [phone], [time] and [l2] describe where it ran.
     */
    fun run(
        phone: Map<String, String> = emptyMap(),
        time: String = "",
        l2: L2Report = L2Report(),
        rateSeconds: Double = 3.0,
        searchSeconds: Double = 3.0,
        answerSeconds: Double = 30.0,
        maxSeconds: Double = 30.0,
    ): UsbProbeReport {
        val devices = runCatching { bus.devices() }.getOrDefault(emptyList())
        val t = UsbGlassesTracker(bus, protocols(), clock)
        val t0 = clock.nanos()
        var streamingAt = 0L
        var samplesAt = 0L
        var end: Snapshot? = null
        t.run({}) {
            end?.let { return@run true }
            val now = clock.nanos()
            val s = (now - t0) / 1e9
            if (t.connected && streamingAt == 0L) {
                streamingAt = now
                samplesAt = t.samples
            }
            val streaming = streamingAt != 0L
            val finished = when {
                streaming -> (now - streamingAt) / 1e9 >= rateSeconds || !t.connected
                t.state == State.FAILED || t.state == State.REFUSED -> true
                t.state == State.SEARCHING -> s >= searchSeconds
                t.state == State.ASKING -> s >= answerSeconds
                else -> s >= maxSeconds
            }
            if (finished) {
                // what the driver had reached, before stopping it turns the sensor off and lets go
                val rate = if (streaming && now > streamingAt) (t.samples - samplesAt) * 1e9 / (now - streamingAt) else 0.0
                end = Snapshot(t.state, streaming, t.level, t.method, t.iface, rate, if (streaming) t.clockHz else 0.0)
                t.stop()
            }
            finished
        }
        val e = end ?: Snapshot(t.state, false, t.level, t.method, t.iface, 0.0, 0.0)
        val streamed = e.streamed
        val failures = t.failures.map { (f, note) -> FailureReport(f.name, f.text, note) }
        val result = when {
            streamed -> "streaming"
            e.state == State.SEARCHING -> "no glasses"
            e.state == State.REFUSED -> "permission refused"
            e.state == State.ASKING -> "no answer to the permission request"
            else -> "failed"
        }
        val d = t.device
        return UsbProbeReport(
            time = time,
            phone = phone,
            glasses = d?.let { "${it.ids} ${it.product ?: ""}".trim() },
            protocol = t.protocol,
            result = result,
            level = if (streamed) e.level else null,
            method = if (streamed) e.method else null,
            iface = if (streamed) e.iface else null,
            rateHz = Math.round(e.rateHz * 10) / 10.0,
            clockHz = Math.round(e.clockHz * 10) / 10.0,
            lost = t.lost,
            samples = t.samples,
            frames = t.frames,
            shortReads = t.shortReads,
            resyncs = t.resyncs,
            readErrors = t.readErrors,
            timeouts = t.timeouts,
            prompts = t.prompts,
            reclaims = t.reclaims,
            failures = failures,
            attempts = t.attempts.map { AttemptReport(it.iface, it.method, it.level, it.reclaim, it.outcome, it.imuFrames, it.bytes, it.readErrors, it.timeouts, it.pieces) },
            l2 = l2,
            next = advice(streamed, e.level, e.method, failures.map { it.code }, l2),
            seconds = Math.round((clock.nanos() - t0) / 1e8) / 10.0,
            devices = devices.map { it.report() },
        )
    }

    private class Snapshot(
        val state: State, val streamed: Boolean, val level: String, val method: String, val iface: Int, val rateHz: Double, val clockHz: Double,
    )

    companion object {
        val json = Json { prettyPrint = true; encodeDefaults = true }

        /** What to try next (index R§26.3): the rungs that get past what failed. */
        fun advice(streamed: Boolean, level: String, method: String, codes: List<String>, l2: L2Report): List<String> {
            val out = ArrayList<String>()
            if (streamed) {
                out += if (level == "L0") "Direct access works (L0): nothing else is needed." else "Works with an alternative (L1, $method)."
                if ("F5" in codes) out += "Reports came in pieces and were put back together; if tracking stutters, send this report."
                return out
            }
            for (c in codes) out += when (c) {
                "F1" -> "The phone's port may not pass USB data while it carries video. Try an adapter or dock that passes both (L3), " +
                    "a clip-on motion sensor (L5) or the phone's camera (L6)."
                "F2" -> "The system's HID driver may still hold the sensor. " +
                    (if (l2.shizuku || l2.root) "Shizuku or root (L2) can read it another way." else "With Shizuku or root (L2) it could be read another way.")
                "F3" -> "Close any other app for the glasses and probe again. Shizuku (L2a) can release a service that holds them."
                "F4" -> "The sensor sent nothing after being turned on. Please send this report: the glasses may need another command."
                "F5" -> "Only pieces of reports came. Please send this report."
                "F6" -> "Allow USB access when Android asks. Ticking \"always open ArcDesk\" keeps it when the glasses are plugged in again."
                else -> c
            }
            out += "Until then the screens can be used in locked mode, or panned with the phone (L7)."
            return out
        }
    }
}

private fun UsbDeviceDesc.report() = DeviceReport(
    name, ids, product,
    interfaces.map { f ->
        InterfaceReport(
            f.id, f.cls, f.subclass, f.protocol,
            f.endpoints.map { e ->
                EndpointReport(
                    "0x%02x".format(e.address), if (e.isIn) "in" else "out",
                    when (e.type) { 0 -> "control"; 1 -> "isochronous"; UsbEndpointDesc.BULK -> "bulk"; UsbEndpointDesc.INTERRUPT -> "interrupt"; else -> "type ${e.type}" },
                    e.maxPacket, e.interval,
                )
            },
        )
    },
)

/** Whether the rungs that need privileges could be tried here (index R§26.2 L2a and L2b). */
@Serializable
data class L2Report(
    val shizuku: Boolean = false,
    val root: Boolean = false,
    /** L2 isn't built yet, so it is only reported. */
    val tried: Boolean = false,
)

@Serializable
data class FailureReport(val code: String, val meaning: String, val note: String)

@Serializable
data class AttemptReport(
    @SerialName("interface") val iface: Int,
    val method: String,
    val level: String,
    val reclaim: Boolean,
    val outcome: String,
    @SerialName("motion_frames") val motionFrames: Int,
    val bytes: Long,
    @SerialName("read_errors") val readErrors: Int,
    val timeouts: Int,
    val pieces: Long,
)

@Serializable
data class EndpointReport(val address: String, val direction: String, val type: String, @SerialName("max_packet") val maxPacket: Int, val interval: Int)

@Serializable
data class InterfaceReport(val id: Int, @SerialName("class") val cls: Int, val subclass: Int, val protocol: Int, val endpoints: List<EndpointReport>)

@Serializable
data class DeviceReport(val name: String, val ids: String, val product: String?, val interfaces: List<InterfaceReport>)

@Serializable
data class UsbProbeReport(
    val tool: String = "ArcDesk USB probe",
    val format: Int = 1,
    val time: String = "",
    val phone: Map<String, String> = emptyMap(),
    val glasses: String? = null,
    val protocol: String? = null,
    /** streaming, no glasses, permission refused, no answer to the permission request, or failed. */
    val result: String,
    val level: String? = null,
    val method: String? = null,
    @SerialName("interface") val iface: Int? = null,
    @SerialName("rate_hz") val rateHz: Double = 0.0,
    /** The glasses' own rate, by their timestamps (the last second); 0 if not streaming. */
    @SerialName("clock_hz") val clockHz: Double = 0.0,
    /** Samples lost on the way, from gaps in the glasses' timestamps. */
    val lost: Long = 0,
    val samples: Long = 0,
    val frames: Long = 0,
    @SerialName("short_reads") val shortReads: Long = 0,
    val resyncs: Long = 0,
    @SerialName("read_errors") val readErrors: Long = 0,
    val timeouts: Long = 0,
    val prompts: Int = 0,
    val reclaims: Int = 0,
    val failures: List<FailureReport> = emptyList(),
    val attempts: List<AttemptReport> = emptyList(),
    val l2: L2Report = L2Report(),
    val next: List<String> = emptyList(),
    val seconds: Double = 0.0,
    val devices: List<DeviceReport> = emptyList(),
) {
    fun json(): String = UsbProbe.json.encodeToString(serializer(), this)

    /** The report for people. */
    fun text(): String = buildString {
        appendLine("$tool${if (time.isNotEmpty()) ", $time" else ""}")
        if (phone.isNotEmpty()) appendLine("Phone: " + phone.entries.joinToString(", ") { "${it.key} ${it.value}" })
        appendLine("Glasses: ${glasses?.let { "$it ($protocol)" } ?: "none found"}")
        appendLine(
            "Result: $result" + if (result == "streaming") {
                " at $level ($method, interface $iface), ${"%.0f".format(rateHz)} samples/s" +
                    if (clockHz > 0) " (the glasses' clock: ${"%.0f".format(clockHz)}/s)" else ""
            } else "",
        )
        if (failures.isEmpty()) appendLine("Failures: none")
        else {
            appendLine("Failures:")
            for (f in failures) appendLine("  ${f.code}: ${f.meaning} (${f.note})")
        }
        if (attempts.isNotEmpty()) {
            appendLine("Tries:")
            for (a in attempts) {
                appendLine(
                    "  ${a.level} interface ${a.iface} ${a.method}${if (a.reclaim) " (claimed again, asked twice)" else ""}: ${a.outcome}" +
                        " (${a.motionFrames} motion frames, ${a.bytes} bytes, ${a.readErrors} read errors, ${a.timeouts} timeouts)",
                )
            }
        }
        appendLine("Counts: $samples samples, $lost lost, $frames reports, $shortReads short reads, $resyncs resyncs, $prompts permission prompts, $reclaims claims again")
        appendLine("L2: Shizuku ${if (l2.shizuku) "installed" else "not installed"}, root ${if (l2.root) "found" else "not found"} (L2 isn't built yet, so not tried)")
        appendLine("Next:")
        for (n in next) appendLine("  - $n")
        appendLine("USB devices (${devices.size}):")
        for (d in devices) {
            appendLine("  ${d.ids} ${d.product ?: ""} at ${d.name}".trimEnd())
            for (f in d.interfaces) {
                appendLine(
                    "    interface ${f.id} class ${f.cls}${if (f.cls == UsbInterfaceDesc.HID) " (HID)" else ""}: " +
                        f.endpoints.joinToString(", ") { "${it.address} ${it.direction} ${it.type} ${it.maxPacket}" }.ifEmpty { "no endpoints" },
                )
            }
        }
        append("Took ${seconds}s.")
    }

    companion object {
        fun fromJson(s: String): UsbProbeReport = UsbProbe.json.decodeFromString(serializer(), s)
    }
}
