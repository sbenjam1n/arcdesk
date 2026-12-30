package dev.arcdesk.app

import dev.arcdesk.app.source.Cadence
import dev.arcdesk.app.source.FrameGaps
import dev.arcdesk.app.source.FrameRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The frame queue's order and fences (execution plan 9.3), and the missing-frame count. */
class FrameRingTest {
    private var nextFence = 100L
    private fun fence() = nextFence++

    /** Writes one frame stamped [t]; returns its slot. */
    private fun FrameRing.write(t: Long): Int {
        val c = claim()
        queued(c.slot, fence(), t)
        return c.slot
    }

    @Test
    fun framesAreShownInOrderOneAtATime() {
        val r = FrameRing()
        assertNull(r.take(::fence))
        r.write(1); r.write(2)
        assertEquals(1L, r.take(::fence)!!.timestampNs)
        assertEquals(2L, r.take(::fence)!!.timestampNs)
        assertNull("nothing new: keep showing frame 2", r.take(::fence))
        assertEquals(0L, r.skipped)
    }

    @Test
    fun aFullQueuePushesOutTheOldestSoThePictureIsNeverFarBehind() {
        val r = FrameRing(slots = 4, maxQueued = 2)
        r.write(1)
        r.take(::fence)
        for (t in 2L..5L) r.write(t)            // 4 frames while the renderer took none
        assertEquals(2L, r.skipped)
        assertEquals(4L, r.take(::fence)!!.timestampNs)
        assertEquals(5L, r.take(::fence)!!.timestampNs)
    }

    @Test
    fun fencesOrderTheWritesAndTheReads() {
        val r = FrameRing()
        val c = r.claim()
        assertEquals("a fresh slot has nothing to wait for", 0L, c.wait)
        r.queued(c.slot, 7L, 1)
        val t = r.take { 0L }!!
        assertEquals("the renderer waits for the write", 7L, t.fence)
        r.write(2)
        r.take { 9L }                           // stops showing the first slot: its reads end at fence 9
        // the writer comes round to that slot once the others free before it have been used
        val waits = (0 until 4).map { val k = r.claim(); r.queued(k.slot, fence(), 3); r.take { 0L }; k }
        val again = waits.first { it.slot == c.slot }
        assertEquals("written again only after the renderer's reads", 9L, again.wait)
    }

    @Test
    fun aFramePushedOutHandsItsFenceBackToDelete() {
        val r = FrameRing(slots = 4, maxQueued = 2)
        repeat(3) { val c = r.claim(); r.queued(c.slot, 50L + it, it.toLong()) }     // the first is pushed out
        assertEquals(1L, r.skipped)
        val stale = (0 until 4).map { r.take { 0L }; val c = r.claim(); r.queued(c.slot, 0L, 9); c.stale }.filter { it != 0L }
        assertEquals(1L, r.skipped)
        assertEquals("the first frame's write fence, never waited on, comes back once", listOf(50L), stale)
    }

    @Test
    fun drainGivesBackEveryFenceStillHeld() {
        val r = FrameRing()
        r.write(1); r.write(2)
        r.take { 77L }                          // nothing shown before: no fence made
        r.take { 78L }                          // stops showing frame 1: its reads end at 78
        r.write(3)                              // waiting, with its write fence
        val held = r.drain().toSet()
        assertEquals(setOf(78L, nextFence - 1), held)
        assertNull(r.take(::fence))
        assertEquals(-1, r.shown)
    }

    @Test
    fun aWriterAndARendererOnTheirOwnClocksLoseNothingWhileTheQueueKeepsUp() {
        // frames every 16.67 ms with up to 6 ms of jitter; the renderer takes one every 16.67 ms, offset
        val r = FrameRing()
        val rnd = Random(3)
        val events = mutableListOf<Pair<Double, Int>>()     // time, 0 frame / 1 renderer
        for (k in 0 until 600) {
            events += k * 16.667 + rnd.nextDouble(-3.0, 3.0) to 0
            events += k * 16.667 + 0.3 to 1
        }
        val shown = mutableListOf<Long>()
        var stamp = 0L
        for ((_, e) in events.sortedBy { it.first }) {
            if (e == 0) r.write(stamp++) else r.take(::fence)?.let { shown += it.timestampNs }
        }
        assertEquals(0L, r.skipped)
        assertEquals("in order, none missing", (0L until shown.size).toList(), shown)
        assertTrue(shown.size >= 598)
    }

    @Test
    fun gapsCountTheFramesMissingBetweenThoseShown() {
        val g = FrameGaps()
        val iv = 16_666_667L
        var t = 1_000_000_000L
        repeat(10) { g.shown(t); t += iv }
        assertEquals(0L, g.missed)
        t += iv                                  // one frame missing
        g.shown(t); t += iv
        t += 2 * iv                              // two
        g.shown(t); t += iv
        repeat(5) { g.shown(t); t += iv }
        assertEquals(3L, g.missed)
        t += 30 * iv                             // a pause: not frames missing
        g.shown(t)
        assertEquals(3L, g.missed)
        assertEquals(18L, g.shown)
    }

    @Test
    fun aThirtyFramesASecondVideoMissesNothing() {
        val g = FrameGaps()
        var t = 5L
        repeat(60) { g.shown(t); t += 33_333_333L + (it % 3) * 400_000L }
        assertEquals(0L, g.missed)
        assertNotEquals(0L, g.shown)
    }

    @Test
    fun theCadenceIsTheVideosRateThroughABurstAtTheStartAndDroppedFrames() {
        val c = Cadence()
        var t = 1_000_000_000L
        repeat(5) { c.frame(t); t += 1_000_000L }          // the decoder's first frames, together
        repeat(40) { k -> c.frame(t); t += if (k % 7 == 3) 2 * 33_333_333L else 33_333_333L }   // 30 fps, some dropped
        assertEquals(33_333_333.0, c.intervalNs.toDouble(), 1e6)
        val fast = Cadence()
        t = 0L
        repeat(40) { k -> t += 16_666_667L + (k % 3 - 1) * 2_000_000L; fast.frame(t) }   // 60 fps, jittered
        assertTrue(fast.intervalNs < dev.arcdesk.app.media.VideoScreen.QUEUE_BELOW_NS)
        assertTrue(c.intervalNs > dev.arcdesk.app.media.VideoScreen.QUEUE_BELOW_NS)
    }

    @Test
    fun aBurstIsNotTheIntervalForTheMissingCount() {
        val g = FrameGaps()
        var t = 1_000_000_000L
        repeat(4) { g.shown(t); t += 500_000L }             // a burst
        repeat(20) { g.shown(t); t += 33_333_333L }
        assertEquals(0L, g.missed)
    }
}
