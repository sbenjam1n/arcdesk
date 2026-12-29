package dev.arcdesk.core.usb

import dev.arcdesk.core.G
import dev.arcdesk.core.RayNeoParser
import dev.arcdesk.core.TrackerOutput
import dev.arcdesk.core.usb.UsbGlassesTracker.State
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The glasses' USB driver against fake devices (execution plan 5.12): the direct path (L0), and
 * each failure mode of index R§26.1 (F1 to F6) with the L1 alternatives that get past it. The
 * fakes stream frames built from the captured RayNeo frame, numbered, so every sample can be
 * checked; time is virtual.
 */
class UsbGlassesTrackerTest {
    private val clock = FakeClock()
    private val bus = FakeBus()
    private val out = mutableListOf<TrackerOutput>()
    private val tracker = UsbGlassesTracker(bus, clock = clock)

    private fun runUntil(seconds: Double = 30.0, cond: () -> Boolean) {
        val end = clock.t + (seconds * 1e9).toLong()
        tracker.run(out::add) { cond() || clock.t > end }
    }

    private fun runFor(seconds: Double) = runUntil(seconds) { false }

    private fun samples() = out.filterIsInstance<TrackerOutput.Imu>().map { it.sample }

    private fun events(name: String) = out.filterIsInstance<TrackerOutput.Event>().filter { it.name == name }

    /** Every RayNeo sample is one of the numbered frames, whole, in order, with the right dt. */
    private fun assertWholeRayNeoFrames(): List<Int> {
        val ks = samples().map { Frames.rayneoIndex(it.gyro.x) }
        ks.forEach { assertEquals(it.roundToInt().toDouble(), it, 1e-3, "a sample that isn't a whole frame: $it") }
        val idx = ks.map { it.roundToInt() }
        idx.zipWithNext().forEach { (a, b) -> assertTrue(b > a, "frames out of order: $a then $b") }
        samples().zip(idx).zipWithNext().forEach { (p, q) -> assertEquals((q.second - p.second) * 0.002, q.first.dt, 1e-9) }
        return idx
    }

    @Test fun directInterruptReadsStreamAtL0() {
        val g = Devices.rayneoGlasses(clock)
        bus.plug(g)
        runUntil { tracker.samples >= 1500 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals("L0", tracker.level)
        assertEquals("interrupt", tracker.method)
        assertEquals(2, tracker.iface)
        assertEquals(emptyMap(), tracker.failures)
        assertEquals((0 until 1500).toList(), assertWholeRayNeoFrames().take(1500))
        assertEquals(500.0, tracker.rateHz, 1.0)
        // device info, then the sensor on, on the OUT endpoint; the info reply is read
        assertEquals(listOf("out" to RayNeoParser.CMD_INFO, "out" to RayNeoParser.CMD_IMU_ON), g.sent.map { it.first to it.second[1].toInt() })
        assertEquals("Feb 18 2025", events("info").single().detail["firmware"])
        assertEquals("L0", events("connected").single().detail["level"])
        assertEquals(listOf(2), g.claims)
        assertEquals(0, bus.prompts)
    }

    @Test fun samplesLostOnTheWayAreCountedByTheGlassesTimestamps() {
        // every tenth report never arrives: the phone gets 450 a second, the glasses still send 500
        bus.plug(Devices.rayneoGlasses(clock).apply { dropEvery = 10 })
        runUntil { tracker.samples >= 2700 }
        assertEquals(450.0, tracker.rateHz, 2.0)
        assertEquals(500.0, tracker.clockHz, 0.1)
        val sent = Frames.rayneoIndex(samples().last().gyro.x).roundToInt() + 1
        assertEquals((sent - tracker.samples).toDouble(), tracker.lost.toDouble(), 1.0)
        assertTrue(tracker.lost in 290..310, tracker.lost.toString())
        assertTrue(" usbLost=${tracker.lost} usbSamples=" in tracker.statusLine(), tracker.statusLine())   // rates show 0 once stopped
    }

    @Test fun nothingLostWhenEveryReportArrives() {
        bus.plug(Devices.rayneoGlasses(clock))
        runUntil { tracker.samples >= 1500 }
        assertEquals(0L, tracker.lost)
        assertEquals(tracker.rateHz, tracker.clockHz, 1.0)
    }

    @Test fun stoppingTurnsTheSensorOffAndLetsGo() {
        val g = Devices.rayneoGlasses(clock)
        bus.plug(g)
        tracker.run({ o -> out += o; if (tracker.samples >= 200) tracker.stop() }) { false }
        assertEquals(State.STOPPED, tracker.state)
        assertFalse(tracker.connected)
        assertEquals(RayNeoParser.CMD_IMU_OFF, g.sent.last().second[1].toInt())
        assertEquals(listOf(2), g.releases)
        assertTrue(g.closed)
        assertEquals(1, events("disconnected").size)
    }

    @Test fun withoutAnOutEndpointCommandsGoAsSetReport() {
        val g = Devices.rayneoGlasses(clock, outEndpoint = false)
        bus.plug(g)
        runUntil { tracker.samples >= 100 }
        assertEquals("L0", tracker.level)
        assertEquals(listOf("set_report", "set_report"), g.sent.map { it.first })
        assertContentEquals(RayNeoParser.command(RayNeoParser.CMD_IMU_ON), g.sent[1].second)
    }

    @Test fun f1NoDeviceIsReportedAndGlassesPluggedInLaterArePickedUp() {
        runFor(5.0)
        assertEquals(State.SEARCHING, tracker.state)
        assertEquals(setOf(UsbFailure.F1), tracker.failures.keys)
        assertEquals(0, tracker.samples)
        assertTrue(tracker.statusLine().endsWith(" usbFailures=F1"), tracker.statusLine())
        bus.plug(Devices.rayneoGlasses(clock))
        runUntil { tracker.samples >= 100 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals(emptyMap(), tracker.failures)
    }

    @Test fun f2FailingReadsAfterTheClaimFallBackToGetReport() {
        val g = Devices.rayneoGlasses(clock).apply { interruptBusy = true }
        bus.plug(g)
        runUntil { tracker.samples >= 1000 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals("L1", tracker.level)
        assertEquals("get_report", tracker.method)
        assertEquals(setOf(UsbFailure.F2), tracker.failures.keys)
        assertEquals(1, tracker.reclaims)                   // claim, IMU on, re-request was tried first
        val idx = assertWholeRayNeoFrames()
        // polls take a millisecond, so no frame is missed at 500 Hz
        assertEquals((idx.first()..idx.last()).toList(), idx)
        assertEquals(500.0, tracker.rateHz, 2.0)
    }

    @Test fun f3AHeldDeviceIsExplainedAndTakenWhenLetGo() {
        val g = Devices.rayneoGlasses(clock).apply { claimFails = true }
        bus.plug(g)
        runFor(10.0)
        assertEquals(State.FAILED, tracker.state)
        assertEquals(setOf(UsbFailure.F3), tracker.failures.keys)
        assertEquals(0, tracker.samples)
        g.claimFails = false                                // the other app lets go
        runUntil { tracker.samples >= 100 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals("L0", tracker.level)
    }

    @Test fun f3ADeviceThatCantBeOpened() {
        bus.openFails = true
        bus.plug(Devices.rayneoGlasses(clock))
        runFor(5.0)
        assertEquals(State.FAILED, tracker.state)
        assertEquals("the device can't be opened", tracker.failures[UsbFailure.F3])
        bus.openFails = false
        runUntil { tracker.samples >= 10 }
        assertEquals(State.STREAMING, tracker.state)
    }

    @Test fun f4ASensorThatWantsAskingAgainIsReclaimedAndReRequested() {
        val g = Devices.rayneoGlasses(clock).apply { imuOnsNeeded = 2 }
        bus.plug(g)
        runUntil { tracker.samples >= 100 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals("L1", tracker.level)
        assertEquals("interrupt", tracker.method)
        assertEquals(setOf(UsbFailure.F4), tracker.failures.keys)
        assertEquals(1, tracker.reclaims)
        assertEquals(listOf(2, 2), g.claims)
    }

    @Test fun f4TheSensorOnAnotherInterfaceIsFound() {
        val g = Devices.rayneoGlasses(clock, sensor = 3, extraHid = true)
        bus.plug(g)
        runUntil { tracker.samples >= 100 }
        assertEquals(State.STREAMING, tracker.state)
        assertEquals("L1", tracker.level)
        assertEquals(3, tracker.iface)
        assertEquals(setOf(UsbFailure.F4), tracker.failures.keys)
        assertEquals(listOf(2, 2, 3), g.claims)
    }

    @Test fun f4ASensorThatNeverStartsIsReportedAfterEveryAlternative() {
        val g = Devices.rayneoGlasses(clock).apply { imuOnsNeeded = 99 }
        bus.plug(g)
        runUntil { tracker.state == State.FAILED }
        assertEquals(State.FAILED, tracker.state)
        assertEquals(setOf(UsbFailure.F4), tracker.failures.keys)
        assertTrue(g.getReports > 0, "GET_REPORT was tried")
        assertEquals(1, tracker.reclaims)                   // and claim, IMU on, re-request
    }

    @Test fun f5ShortPacketsArePutBackTogetherAndLostPiecesSkipped() {
        for ((chunk, drop) in listOf(32 to 0, 32 to 51, 20 to 0, 20 to 37)) {
            val c = FakeClock()
            val b = FakeBus()
            val o = mutableListOf<TrackerOutput>()
            val t = UsbGlassesTracker(b, clock = c)
            val g = Devices.rayneoGlasses(c, maxPacket = chunk).apply { this.chunk = chunk; dropEvery = drop }
            b.plug(g)
            t.run(o::add) { t.samples >= 500 }
            val label = "pieces of $chunk, every ${drop}th lost"
            assertEquals(State.STREAMING, t.state, label)
            assertEquals("L1", t.level, label)
            assertEquals("interrupt+reassembly", t.method, label)
            assertEquals(setOf(UsbFailure.F5), t.failures.keys, label)
            out.clear(); out += o
            val idx = assertWholeRayNeoFrames()
            if (drop == 0) {
                assertEquals((0 until idx.size).toList(), idx, label)
                assertEquals(0, t.resyncs, label)
            } else {
                assertTrue(t.resyncs > 0, label)
                assertTrue(idx.size > 400, "$label: only ${idx.size} frames")
            }
        }
    }

    @Test fun f6ARefusalIsAskedOnceAPlugInAndALostPermissionIsNoted() {
        bus.answer = false
        val g1 = Devices.rayneoGlasses(clock, name = "/dev/bus/usb/001/004")
        bus.plug(g1, permission = false)
        runFor(20.0)
        assertEquals(State.REFUSED, tracker.state)
        assertEquals(1, bus.prompts)                        // not asked again and again
        assertEquals(setOf(UsbFailure.F6), tracker.failures.keys)
        // plugged in again: asked again; yes this time
        bus.unplug(g1)
        runFor(2.0)
        bus.answer = true
        val g2 = Devices.rayneoGlasses(clock, name = "/dev/bus/usb/001/005")
        bus.plug(g2, permission = false)
        runUntil { tracker.state == State.STREAMING }
        assertEquals(2, bus.prompts)
        assertEquals(emptyMap(), tracker.failures)
        // and again: Android forgot the permission, which is worth knowing
        bus.unplug(g2)
        runFor(2.0)
        val g3 = Devices.rayneoGlasses(clock, name = "/dev/bus/usb/001/006")
        bus.plug(g3, permission = false)
        val before = tracker.samples
        runUntil { tracker.samples >= before + 100 }
        assertEquals(3, bus.prompts)
        assertTrue(tracker.failures[UsbFailure.F6]!!.startsWith("permission lost"), tracker.failures.toString())
        // a refusal can be asked about again from the app
        bus.answer = false
        bus.unplug(g3)
        runFor(2.0)
        bus.plug(Devices.rayneoGlasses(clock, name = "/dev/bus/usb/001/007"), permission = false)
        runFor(5.0)
        assertEquals(State.REFUSED, tracker.state)
        bus.answer = true
        tracker.retry()
        runUntil { tracker.state == State.STREAMING }
        assertEquals(5, bus.prompts)
    }

    @Test fun unpluggedMidStreamIsFoundAgain() {
        val g = Devices.rayneoGlasses(clock)
        bus.plug(g)
        runUntil { tracker.samples >= 300 }
        bus.unplug(g)
        runFor(3.0)
        assertEquals(State.SEARCHING, tracker.state)
        assertEquals(setOf(UsbFailure.F1), tracker.failures.keys)
        assertEquals(1, events("disconnected").size)
        bus.plug(Devices.rayneoGlasses(clock, name = "/dev/bus/usb/001/009"))
        runUntil { tracker.samples >= 600 }
        assertEquals(2, events("connected").size)
        assertEquals(State.STREAMING, tracker.state)
    }

    /** Runs once, through [phases]: each acts when its condition holds, the last ends the run. */
    private fun phases(vararg p: Pair<() -> Boolean, () -> Unit>) {
        var i = 0
        runUntil(60.0) {
            if (i < p.size && p[i].first()) { p[i].second(); i++ }
            i == p.size
        }
        assertEquals(p.size, i, "phases done")
    }

    @Test fun aSensorThatGoesQuietIsPokedThenReopened() {
        val g = Devices.rayneoGlasses(clock)
        bus.plug(g)
        var t0 = 0L
        var n = 0L
        var pokes = 0
        var claimsAfterNap = emptyList<Int>()
        var failuresAfterNap = emptyMap<UsbFailure, String>()
        phases(
            { tracker.samples >= 100 } to { g.sensorInterface = -1; t0 = clock.t },      // asleep for 3 s
            { clock.t - t0 > 3_000_000_000L } to { pokes = tracker.imuOnResends; g.sensorInterface = 2; n = tracker.samples },
            { tracker.samples >= n + 100 } to { claimsAfterNap = g.claims.toList(); failuresAfterNap = tracker.failures },
            { true } to { g.sensorInterface = -1; t0 = clock.t },                        // then quiet for 7 s
            { clock.t - t0 > 7_000_000_000L } to { g.sensorInterface = 2; n = tracker.samples },
            { tracker.samples >= n + 100 } to {},
        )
        assertTrue(pokes >= 1, "poked while quiet: $pokes")
        assertEquals(listOf(2), claimsAfterNap)             // not reopened for a short sleep
        assertEquals(emptyMap(), failuresAfterNap)
        assertEquals("the motion frames stopped", tracker.failures[UsbFailure.F4])
        assertTrue(g.claims.size > 1, "reopened")
        assertEquals(State.STREAMING, tracker.state)
    }

    @Test fun xrealStreamsFromItsSensorInterface() {
        val g = Devices.xrealGlasses(clock)
        bus.plug(g)
        runUntil { tracker.samples >= 1500 }
        assertEquals("xreal", tracker.protocol)
        assertEquals(3, tracker.iface)
        assertEquals("L0", tracker.level)
        assertEquals(listOf(3), g.claims)
        assertEquals(0x19, g.sent.single().second[7].toInt())
        val s = samples()
        s.forEachIndexed { k, x -> assertEquals(Math.toRadians(k.toDouble()), x.gyro.x, 1e-9); assertEquals(G, x.accel.y, 1e-9) }
        assertTrue(s.drop(1).all { abs(it.dt - 0.001) < 1e-12 })
        assertEquals(1000.0, tracker.rateHz, 2.0)
    }
}
