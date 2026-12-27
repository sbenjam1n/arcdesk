package dev.arcdesk.app

import dev.arcdesk.app.tracking.ReplaySteering
import dev.arcdesk.core.G
import dev.arcdesk.core.ImuSample
import dev.arcdesk.core.PoseSettings
import dev.arcdesk.core.ReplayDriver
import dev.arcdesk.core.Vec3
import dev.arcdesk.core.deg
import dev.arcdesk.core.rad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaySteeringTest {
    /** Two seconds at 500 Hz: still for one, then turning left at 20 degrees a second. */
    private val samples = List(1000) { i ->
        val turning = i >= 500
        ImuSample(Vec3(0.0, if (turning) rad(20.0) else 0.0, 0.0), Vec3(0.0, G, 0.0), 0.002, i * 0.002)
    }
    private val settings = { PoseSettings(jitterDeg = 0.0) }

    @Test fun heldAtAStepItShowsWhatTheDriverShowsThereWhateverTheTime() {
        val s = ReplaySteering(samples, settings, holdStep = 90)
        val want = ReplayDriver(samples, settings()).advanceTo(90)
        assertTrue(s.held)
        assertEquals(want, s.view(0))
        assertEquals(want, s.view(5_000_000_000L))
        assertEquals(90, s.step)
        assertEquals(1.5, s.seconds, 1e-12)
        assertTrue("turned left by now", deg(want.yawPitchRoll().first) > 5)
    }

    @Test fun aHoldPastTheEndStopsAtTheLastStep() {
        val s = ReplaySteering(samples, settings, holdStep = 100_000)
        assertEquals(s.lastStep, s.step)
    }

    @Test fun inRealTimeItFollowsTheClockAndLoops() {
        val s = ReplaySteering(samples, settings)
        assertFalse(s.held)
        val t0 = 1_000_000_000L
        s.view(t0)
        assertEquals(0, s.step)
        s.view(t0 + 500_000_000L)
        assertEquals(30, s.step)
        val yawAt30 = s.current
        s.view(t0 + 1_500_000_000L)
        assertEquals(90, s.step)
        assertTrue(deg(s.current.yawPitchRoll().first) > deg(yawAt30.yawPitchRoll().first) + 5)
        s.view(t0 + ((s.lastStep + 1) * 1e9 / 60).toLong() + 1)      // past the end: from the top
        assertEquals(1, s.loops)
        assertEquals(0, s.step)
    }
}
