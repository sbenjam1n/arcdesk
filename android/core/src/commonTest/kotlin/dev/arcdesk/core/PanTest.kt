package dev.arcdesk.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PanTest {
    private val screens = listOf(
        ScreenConfig("Left", yaw = -38.0, width = 1.0),
        ScreenConfig("Center", yaw = 0.0, width = 1.0),
        ScreenConfig("Right", yaw = 38.0, width = 1.0),
        ScreenConfig("Above", yaw = 0.0, pitch = 30.0, width = 1.0),
    )

    /** Where the view looks: yaw positive right, pitch up, in degrees (as screens are placed). */
    private fun looking(q: Quat): Pair<Double, Double> {
        val (yaw, pitch, _) = q.yawPitchRoll()
        return -deg(yaw) to deg(pitch)
    }

    @Test fun draggingRightLooksRightAndDraggingUpLooksUp() {
        val pan = PanView(degPerDp = 0.25)
        pan.drag(152.0, 0.0)                    // 38 degrees
        val (yaw, pitch) = looking(pan.view())
        assertEquals(38.0, yaw, 1e-9)
        assertEquals(0.0, pitch, 1e-9)
        assertEquals(0.0, screens[2].gazeHit(pan.view()).offDeg, 1e-6)
        pan.drag(0.0, -40.0)                    // finger up: look up 10 degrees
        assertEquals(10.0, pan.pitch, 1e-9)
        assertEquals(10.0, looking(pan.view()).second, 1e-9)
        assertEquals(2, pan.turns)
    }

    @Test fun pitchStopsShortOfStraightUpAndYawWrapsRound() {
        val pan = PanView(degPerDp = 1.0, maxPitch = 80.0)
        pan.drag(0.0, -500.0)
        assertEquals(80.0, pan.pitch)
        pan.reset()
        pan.drag(200.0, 0.0)
        assertEquals(-160.0, pan.yaw, 1e-9)
        assertEquals(-160.0, looking(pan.view()).first, 1e-9)
    }

    @Test fun turningToAScreenGivesItTheGaze() {
        val pan = PanView()
        val focus = GazeFocus()
        for (i in screens.indices) {
            pan.turnTo(screens[i])
            assertEquals(i, focus.update(pan.view(), screens), screens[i].name)
            assertEquals(0.0, screens[i].gazeHit(pan.view()).offDeg, 1e-6)
        }
    }

    @Test fun thePanTurnsWhateverTheHeadDoes() {
        val pan = PanView()
        val head = Quat.fromYawPitchRoll(rad(-10.0), 0.0)       // the head 10 degrees right
        assertSame(head, pan.view(head))                         // no pan: the head's view, untouched
        pan.drag(120.0, 0.0)                                     // 30 degrees more
        assertEquals(40.0, looking(pan.view(head)).first, 1e-9)
    }

    @Test fun phoneMotionWaitsForGravityThenTimesEachGyroscopeReading() {
        val m = PhoneMotion()
        assertNull(m.gyro(0.0, 0.1, 0.0, 1_000_000_000, 1.0))
        m.accel(0.0, 9.8, 0.0)
        val first = m.gyro(0.0, 0.1, 0.0, 1_005_000_000, 1.005)!!
        assertEquals(0.0, first.dt)
        val next = m.gyro(0.0, 0.1, 0.0, 1_010_000_000, 1.010)!!
        assertEquals(0.005, next.dt, 1e-12)
        assertEquals(Vec3(0.0, 9.8, 0.0), next.accel)
        assertEquals(2, m.samples)
    }

    @Test fun theScreensRotationMapsThePhonesAxes() {
        val v = Vec3(1.0, 2.0, 3.0)
        assertEquals(v, PhoneMotion.screenFrame(v, 0))
        assertEquals(Vec3(-2.0, 1.0, 3.0), PhoneMotion.screenFrame(v, 1))
        assertEquals(Vec3(-1.0, -2.0, 3.0), PhoneMotion.screenFrame(v, 2))
        assertEquals(Vec3(2.0, -1.0, 3.0), PhoneMotion.screenFrame(v, 3))
        assertEquals(PhoneMotion.screenFrame(v, 1), PhoneMotion.screenFrame(v, 5))
    }

    /** A phone turned [turnRadPerS] to the left for a second, held [rotation] quarter turns round, through the filter. */
    private fun turnLeft(rotation: Int, turnRadPerS: Double): Double {
        // the screen's up and its vertical axis, in the phone's natural frame, for each rotation
        val up = when (rotation) { 1 -> Vec3(1.0, 0.0, 0.0); 2 -> Vec3(0.0, -1.0, 0.0); 3 -> Vec3(-1.0, 0.0, 0.0); else -> Vec3(0.0, 1.0, 0.0) }
        val m = PhoneMotion()
        val filter = OrientationFilter()
        m.accel(up.x * G, up.y * G, up.z * G)
        for (i in 0..200) {
            val w = if (i == 0) 0.0 else turnRadPerS
            val s = m.gyro(up.x * w, up.y * w, up.z * w, 1_000_000_000L + i * 5_000_000L, 1.0 + i * 0.005, rotation)!!
            filter.update(s)
        }
        return deg(filter.state.q.yawPitchRoll().first)
    }

    @Test fun aPhoneHeldSidewaysTurnsTheViewAsOneHeldUpright() {
        val upright = turnLeft(0, 0.5)
        assertTrue(upright in 27.0..30.0, "$upright")           // 0.5 rad/s for one second: about 28.6 degrees left
        for (r in 1..3) assertEquals(upright, turnLeft(r, 0.5), 0.5, "rotation $r")
    }
}
