package dev.arcdesk.core.vnc

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The adaptive quality controller (3.10) against a simulated link: a screen that changes five times a
 * second, update sizes that shrink with each JPEG level, and the time each takes at the link's rate.
 */
class QualityControllerTest {
    /** Bytes per update at each level: lossless, then JPEG 8, 6, 4, 2 (roughly a 640×480 photo). */
    private val sizes = longArrayOf(600_000, 150_000, 80_000, 50_000, 30_000)

    private class Trace(val levelAt: MutableList<Pair<Double, Int>> = mutableListOf())

    /** Runs the controller from [fromMs] to [toMs] with the link at [mbps](t); returns the levels over time. */
    private fun QualityController.run(fromMs: Double, toMs: Double, mbps: (Double) -> Double, trace: Trace = Trace()): Trace {
        var t = fromMs
        while (t < toMs) {
            val bytes = sizes[level]
            val wireMs = bytes * 8 / (mbps(t) * 1000)
            t += wireMs
            onUpdate(bytes, wireMs, t)
            trace.levelAt += t to level
            t = maxOf(t, t - wireMs + 200.0)   // the next change comes 200 ms after this one started
        }
        return trace
    }

    private fun Trace.levelAt(ms: Double) = levelAt.last { it.first <= ms }.second

    @Test fun staysLosslessOnAFastLink() {
        val c = QualityController()
        c.run(0.0, 20_000.0, { 100.0 })
        assertEquals(0, c.level)
        assertEquals(0, c.changes)
        assertTrue(c.throughputMbps!! in 99.0..101.0, "${c.throughputMbps}")
    }

    @Test fun dropsToJpegWhenTheLinkSlowsAndComesBack() {
        val c = QualityController()
        val link = { t: Double -> if (t in 10_000.0..40_000.0) 3.0 else 100.0 }
        val tr = c.run(0.0, 70_000.0, link)
        assertEquals(0, tr.levelAt(9_900.0))
        // 3 Mbit/s is above the 2 Mbit/s floor of JPEG quality 4 (level 3): straight there
        val firstDown = tr.levelAt.first { it.first > 10_000.0 && it.second != 0 }
        assertEquals(3, firstDown.second)
        // two lossless updates at 3 Mbit/s take 3.2 s; the median of three needs both
        assertTrue(firstDown.first < 14_000.0, "took until ${firstDown.first} ms")
        assertEquals(3, tr.levelAt(39_900.0))
        // back up one level per hold: 3 → 2 → 1 → 0
        assertEquals(0, tr.levelAt(69_900.0))
        assertEquals(4, c.changes)
        val recovered = tr.levelAt.first { it.first > 40_000.0 && it.second == 0 }.first
        assertTrue(recovered < 40_000.0 + 3 * 4_000 + 3_000, "lossless again only at $recovered ms")
    }

    @Test fun aLinkNearABoundaryDoesNotFlap() {
        val rnd = Random(5)
        // around the 16 Mbit/s lossless floor: 13–19 Mbit/s stays inside the 12–20 band
        val c = QualityController()
        c.run(0.0, 60_000.0, { 13.0 + 6 * rnd.nextDouble() })
        assertEquals(0, c.level); assertEquals(0, c.changes)
        // and from JPEG quality 8 (level 1), the same link does not climb to lossless
        val d = QualityController()
        d.run(0.0, 5_000.0, { 10.0 })
        assertEquals(1, d.level)
        d.run(5_000.0, 65_000.0, { 13.0 + 6 * rnd.nextDouble() })
        assertEquals(1, d.level); assertEquals(1, d.changes)
    }

    @Test fun aQueueOnTheLinkHoldsBackGoingUp() {
        val c = QualityController()
        c.run(0.0, 5_000.0, { 1.0 })
        assertEquals(4, c.level)
        c.onRtt(20.0, 5_000.0)
        c.onRtt(400.0, 5_100.0)                        // 380 ms of queue
        c.run(5_100.0, 15_000.0, { 100.0 })
        assertEquals(4, c.level, "went up with a queue on the link")
        c.onRtt(25.0, 15_000.0)
        c.run(15_000.0, 40_000.0, { 100.0 })
        assertEquals(0, c.level)
    }

    @Test fun smallUpdatesAddUpBeforeTheyCount() {
        val c = QualityController()
        repeat(30) { c.onUpdate(1_000, 4.0, it * 10.0) }      // 2 Mbit/s, but only 30 KB in all
        assertEquals(null, c.throughputMbps)
        repeat(3) { c.onUpdate(1_000, 4.0, 300.0 + it) }      // 33 KB: one sample
        assertEquals(2.0, c.throughputMbps!!, 1e-9)
        assertEquals(3, c.level)
    }

    @Test fun oldSamplesExpire() {
        val c = QualityController()
        c.run(0.0, 3_000.0, { 100.0 })
        c.onUpdate(10, 1.0, 20_000.0)
        assertEquals(100.0, c.throughputMbps!!, 1.0)          // no new sample: the old estimate is kept as is
        assertEquals(0, c.level)
    }

    @Test fun policyIsChecked() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { QualityController.Policy(jpegLadder = listOf(4.0 to 6, 8.0 to 8)) }
        kotlin.test.assertFailsWith<IllegalArgumentException> { QualityController.Policy(jpegLadder = listOf(1.0 to 10)) }
    }
}
