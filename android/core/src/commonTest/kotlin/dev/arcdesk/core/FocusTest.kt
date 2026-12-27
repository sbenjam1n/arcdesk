package dev.arcdesk.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FocusTest {
    /** Two 0.55 m screens at 1.6 m, centres 20 degrees either side (each about 19.4 degrees wide), and one off. */
    private val screens = listOf(
        ScreenConfig("Left", yaw = -20.0, width = 0.55),
        ScreenConfig("Right", yaw = 20.0, width = 0.55),
        ScreenConfig("Hidden", yaw = 0.0, width = 0.55, enabled = false),
    )

    /** The head turned [yawDeg] (positive to the left, as `Quat.yawPitchRoll` counts it) and pitched [pitchDeg]. */
    private fun look(yawDeg: Double, pitchDeg: Double = 0.0) = Quat.fromYawPitchRoll(rad(yawDeg), rad(pitchDeg))

    @Test fun theGazeHitsAScreenWhereItsCentreIsAndMeasuresHowFarOffItIs() {
        val left = screens[0]
        // a screen at config yaw -20 is to the left: the head turned 20 degrees left looks at its centre
        val centre = left.gazeHit(look(20.0))
        assertEquals(0.0, centre.offDeg)
        assertEquals(0.5, centre.u, 1e-9)
        assertEquals(0.5, centre.v, 1e-9)
        // its right edge is 20 - 9.75 = 10.25 degrees left of ahead: straight ahead is about 10 degrees off it
        val ahead = left.gazeHit(look(0.0))
        assertTrue(ahead.offDeg in 9.5..10.5, "${ahead.offDeg}")
        assertTrue(ahead.u > 1.0)
        // looking up from the centre: above the screen, v below 0
        val up = left.gazeHit(look(20.0, 15.0))
        assertTrue(up.v < 0 && up.offDeg > 0)
        assertEquals(GazeHit.BEHIND, left.gazeHit(look(-160.0)))
    }

    @Test fun focusFollowsTheGazeButNotAcrossTheGapUntilTheOtherScreenIsClearlyNearer() {
        val f = GazeFocus(hysteresisDeg = 2.0)
        assertEquals(0, f.update(look(25.0), screens))
        // straight ahead the two are equally far: focus stays
        assertEquals(0, f.update(look(0.0), screens))
        // one degree right of centre: Right is 2 degrees nearer, not more
        assertEquals(0, f.update(look(-0.9), screens))
        assertEquals(1, f.update(look(-1.5), screens))
        // and back: it stays on Right until Left is clearly nearer
        assertEquals(1, f.update(look(0.9), screens))
        assertEquals(0, f.update(look(1.5), screens))
        assertEquals(0, f.update(look(25.0), screens))
    }

    @Test fun aDisabledScreenNeverGetsFocus() {
        val f = GazeFocus()
        val only = listOf(screens[2], screens[1])
        assertEquals(1, f.update(look(0.0), only))
    }

    @Test fun focusMovedByHandHoldsUntilTheGazeMovesToAnotherScreen() {
        val f = GazeFocus()
        f.update(look(25.0), screens)
        f.move(GazeFocus.next(screens, f.focused, +1))
        assertEquals(1, f.focused)
        // still looking at Left: the swipe holds
        assertEquals(1, f.update(look(22.0), screens))
        // the gaze goes to Right and back to Left: now it leads again
        assertEquals(1, f.update(look(-20.0), screens))
        assertEquals(0, f.update(look(20.0), screens))
    }

    @Test fun aLockPinsFocus() {
        val f = GazeFocus()
        f.update(look(25.0), screens)
        f.lock(1)
        assertEquals(1, f.update(look(25.0), screens))
        f.unlock()
        assertEquals(1, f.update(look(25.0), screens))     // released while on Left: held until the gaze moves
        assertEquals(0, f.update(look(-20.0), screens).let { f.update(look(20.0), screens) })
    }

    @Test fun neighboursRunLeftToRight() {
        assertEquals(listOf(0, 1), GazeFocus.leftToRight(screens))
        assertEquals(1, GazeFocus.neighbour(screens, 0, +1))
        assertEquals(-1, GazeFocus.neighbour(screens, 1, +1))
        assertEquals(0, GazeFocus.next(screens, 1, +1))
        assertEquals(1, GazeFocus.next(screens, 0, -1))
    }
}
