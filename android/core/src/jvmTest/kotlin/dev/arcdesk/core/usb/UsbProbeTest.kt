package dev.arcdesk.core.usb

import dev.arcdesk.core.RayNeoParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The glasses USB probe (execution plan 6.1, spike S11) on fake devices: each run's report says
 * what happened, by which rung, how fast, which failures (F1 to F6) were met and what to try next,
 * the same way in JSON and in text.
 */
class UsbProbeTest {
    private val clock = FakeClock()
    private val bus = FakeBus()
    private val probe = UsbProbe(bus, clock)

    private fun run(l2: L2Report = L2Report()) =
        probe.run(phone = mapOf("model" to "test phone", "android" to "16"), time = "2026-12-27T12:00:00Z", l2 = l2)

    /** The JSON reads back as the same report, and has the documented names. */
    private fun roundTrips(r: UsbProbeReport) {
        assertEquals(r, UsbProbeReport.fromJson(r.json()))
        val keys = Json.parseToJsonElement(r.json()).jsonObject.keys
        assertTrue(keys.containsAll(listOf("result", "level", "method", "interface", "rate_hz", "failures", "attempts", "next", "devices")), keys.toString())
    }

    @Test fun glassesThatWorkDirectlyAreReportedAtL0() {
        val g = Devices.rayneoGlasses(clock)
        bus.plug(g)
        val r = run()
        assertEquals("streaming", r.result)
        assertEquals("1bbb:af50 RayNeo Air", r.glasses)
        assertEquals("rayneo", r.protocol)
        assertEquals("L0", r.level)
        assertEquals("interrupt", r.method)
        assertEquals(2, r.iface)
        assertEquals(500.0, r.rateHz, 2.0)
        assertEquals(500.0, r.clockHz, 0.1)          // the glasses' timestamps agree, and nothing is lost
        assertEquals(0L, r.lost)
        assertEquals(emptyList(), r.failures)
        assertEquals(listOf(AttemptReport(2, "interrupt", "L0", false, "ok", 20, 21 * 64L, 0, 0, 0)), r.attempts)
        assertEquals(listOf("Direct access works (L0): nothing else is needed."), r.next)
        // about 1.5 s of probing at most, then 3 s measuring the rate
        assertTrue(r.seconds in 3.0..4.6, r.seconds.toString())
        // every interface and endpoint is listed
        val d = r.devices.single()
        assertEquals(listOf(0, 1, 2), d.interfaces.map { it.id })
        assertEquals(
            listOf(EndpointReport("0x84", "in", "interrupt", 64, 1), EndpointReport("0x05", "out", "interrupt", 64, 1)),
            d.interfaces[2].endpoints,
        )
        // the probe leaves the glasses as it found them: the sensor off, the interface let go
        assertEquals(RayNeoParser.CMD_IMU_OFF, g.sent.last().second[1].toInt())
        assertEquals(listOf(2), g.releases)
        assertTrue(g.closed)
        roundTrips(r)
        val text = r.text()
        for (line in listOf(
            "ArcDesk USB probe, 2026-12-27T12:00:00Z",
            "Phone: model test phone, android 16",
            "Glasses: 1bbb:af50 RayNeo Air (rayneo)",
            "Result: streaming at L0 (interrupt, interface 2), 500 samples/s (the glasses' clock: 500/s)",
            "Failures: none",
            "  L0 interface 2 interrupt: ok (20 motion frames, 1344 bytes, 0 read errors, 0 timeouts)",
            "  - Direct access works (L0): nothing else is needed.",
            "  1bbb:af50 RayNeo Air at /dev/bus/usb/001/002",
            "    interface 2 class 3 (HID): 0x84 in interrupt 64, 0x05 out interrupt 64",
            "    interface 0 class 1: no endpoints",
        )) assertTrue(line in text.lines(), "missing \"$line\" in:\n$text")
    }

    @Test fun f1NoGlassesSaysWhatToTry() {
        val r = run()
        assertEquals("no glasses", r.result)
        assertEquals(listOf("F1"), r.failures.map { it.code })
        assertEquals(UsbFailure.F1.text, r.failures[0].meaning)
        assertEquals(null, r.glasses)
        assertEquals(emptyList(), r.attempts)
        assertTrue(r.next[0].contains("(L3)") && r.next[0].contains("(L5)") && r.next[0].contains("(L6)"), r.next.toString())
        assertTrue(r.next.last().contains("(L7)"), r.next.toString())
        assertTrue(r.seconds in 3.0..4.5, r.seconds.toString())
        roundTrips(r)
        assertTrue("Glasses: none found" in r.text().lines(), r.text())
    }

    @Test fun f2ReadsThatFailAreReportedWithTheRungThatWorked() {
        bus.plug(Devices.rayneoGlasses(clock).apply { interruptBusy = true })
        val r = run(L2Report(shizuku = true))
        assertEquals("streaming", r.result)
        assertEquals("L1", r.level)
        assertEquals("get_report", r.method)
        assertEquals(listOf("F2"), r.failures.map { it.code })
        assertEquals(
            listOf("L0 interrupt false read_errors", "L1 interrupt true read_errors", "L1 get_report false ok"),
            r.attempts.map { "${it.level} ${it.method} ${it.reclaim} ${it.outcome}" },
        )
        assertTrue(r.attempts[0].readErrors > 0)
        assertEquals(500.0, r.rateHz, 2.0)
        assertEquals(listOf("Works with an alternative (L1, get_report)."), r.next)
        val text = r.text()
        assertTrue(text.lines().any { it.startsWith("Result: streaming at L1 (get_report, interface 2), 500 samples/s") }, text)
        assertTrue(text.lines().any { it.startsWith("  L1 interface 2 interrupt (claimed again, asked twice): read_errors") }, text)
        assertTrue("L2: Shizuku installed, root not found (L2 isn't built yet, so not tried)" in text.lines(), text)
        roundTrips(r)
    }

    @Test fun f3HeldGlassesAreReported() {
        bus.plug(Devices.rayneoGlasses(clock).apply { claimFails = true })
        val r = run()
        assertEquals("failed", r.result)
        assertEquals(listOf("F3"), r.failures.map { it.code })
        assertEquals(setOf("claim_refused"), r.attempts.map { it.outcome }.toSet())
        assertEquals(null, r.level)
        assertEquals(0.0, r.rateHz)
        assertTrue(r.next[0].startsWith("Close any other app"), r.next.toString())
        roundTrips(r)
    }

    @Test fun f3GlassesThatCannotBeOpenedAreReported() {
        bus.plug(Devices.rayneoGlasses(clock))
        bus.openFails = true
        val r = run()
        assertEquals("failed", r.result)
        assertEquals(listOf("F3"), r.failures.map { it.code })
        assertEquals("the device can't be opened", r.failures[0].note)
    }

    @Test fun f4ASensorThatNeverStartsIsReportedAfterEveryRung() {
        bus.plug(Devices.rayneoGlasses(clock).apply { imuOnsNeeded = 99 })
        val r = run()
        assertEquals("failed", r.result)
        assertEquals(listOf("F4"), r.failures.map { it.code })
        assertEquals(
            listOf("L0 interrupt false quiet", "L1 interrupt true quiet", "L1 get_report false quiet"),
            r.attempts.map { "${it.level} ${it.method} ${it.reclaim} ${it.outcome}" },
        )
        assertTrue(r.next[0].contains("send this report"), r.next.toString())
        roundTrips(r)
    }

    @Test fun f5PiecesAreReportedAndPutBackTogether() {
        bus.plug(Devices.rayneoGlasses(clock).apply { chunk = 32 })
        val r = run()
        assertEquals("streaming", r.result)
        assertEquals("L1", r.level)
        assertEquals("interrupt+reassembly", r.method)
        assertEquals(listOf("F5"), r.failures.map { it.code })
        assertTrue(r.attempts[0].pieces > 0, r.attempts.toString())
        assertTrue(r.shortReads > 0)
        assertEquals(500.0, r.rateHz, 2.0)
        assertTrue(r.next.any { it.contains("put back together") }, r.next.toString())
        roundTrips(r)
    }

    @Test fun f6ARefusalAndNoAnswerAreReported() {
        bus.answer = false
        bus.plug(Devices.rayneoGlasses(clock), permission = false)
        val r = run()
        assertEquals("permission refused", r.result)
        assertEquals(listOf("F6"), r.failures.map { it.code })
        assertEquals(1, r.prompts)
        assertTrue(r.next[0].startsWith("Allow USB access"), r.next.toString())
        roundTrips(r)

        val c = FakeClock()
        val b = FakeBus().apply { answer = null }
        b.plug(Devices.rayneoGlasses(c), permission = false)
        val waited = UsbProbe(b, c).run()
        assertEquals("no answer to the permission request", waited.result)
        assertTrue(waited.seconds in 30.0..31.5, waited.seconds.toString())
    }

    @Test fun xrealIsProbedOnItsSensorInterface() {
        bus.plug(Devices.xrealGlasses(clock))
        val r = run()
        assertEquals("streaming", r.result)
        assertEquals("xreal", r.protocol)
        assertEquals(3, r.iface)
        assertEquals(1000.0, r.rateHz, 3.0)
        assertEquals(5, r.devices.single().interfaces.size)
        roundTrips(r)
    }
}
