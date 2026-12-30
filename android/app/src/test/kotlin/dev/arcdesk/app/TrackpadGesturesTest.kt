package dev.arcdesk.app

import dev.arcdesk.app.input.EdgeScroll
import dev.arcdesk.app.input.PinchAction
import dev.arcdesk.app.input.TrackpadAction
import dev.arcdesk.app.input.TrackpadGestures
import dev.arcdesk.app.input.TrackpadSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The trackpad's gestures (execution plan 5.8, 9.6) at density 1: thresholds in pixels are the dp
 * constants, so a tap moves under 9 px, a wheel notch is 18 px, a swipe 57 px, the edge strip 32 px.
 * Robolectric for the settings' JSON (org.json).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrackpadGesturesTest {
    private val got = mutableListOf<String>()
    private val dxs = mutableListOf<Float>()
    private val router = object : TrackpadGestures.Gestures {
        override fun pointerBy(dx: Float, dy: Float) { got += "move $dx,$dy"; dxs += dx }
        override fun click(button: Int) { got += "click $button" }
        override fun button(button: Int, down: Boolean) { got += "button $button ${if (down) "down" else "up"}" }
        override fun scroll(notches: Int) { got += "scroll $notches" }
        override fun hscroll(notches: Int) { got += "hscroll $notches" }
        override fun zoom(steps: Int) { got += "zoom $steps" }
        override fun swipe(step: Int) { got += "swipe $step" }
    }

    private fun gestures(s: TrackpadSettings = TrackpadSettings()) = TrackpadGestures(
        router, s, density = 1f,
        look = { dx, dy -> got += "look $dx,$dy" },
        action = { got += "action $it" },
        pinch = { f, done -> got += "pinch ${"%.2f".format(java.util.Locale.ROOT, f)} $done" },
    )

    /** Two fingers 2·[span] apart, centred at ([x], [y]), from [t]. */
    private fun TrackpadGestures.two(x: Float, y: Float, span: Float, t: Long) {
        down(x - span, y, t); fingers(2, x, y, span, t)
    }

    private fun scrolled(): Int = got.filter { it.startsWith("scroll ") }.sumOf { it.removePrefix("scroll ").toInt() }

    @Test fun oneFingerMovesTheGainAndATapClicks() {
        val g = gestures()
        g.down(100f, 100f, 0); g.up(100)
        assertEquals(listOf("click 1"), got)
        got.clear(); g.down(100f, 100f, 1000); g.move(1, 110f, 105f, 0f, 1010); g.up(1400)
        assertEquals(listOf("move 20.0,10.0"), got)                     // and no click when lifted
    }

    @Test fun twoFingersTapToRightClickAndScrollUpAndDownAndAcross() {
        val g = gestures()
        g.two(100f, 100f, 20f, 0); g.up(150)
        assertEquals(listOf("click 3"), got)
        // down 90 px: five notches back (natural: the content follows the fingers)
        got.clear(); g.two(100f, 100f, 20f, 1000); g.move(2, 100f, 190f, 20f, 1100); g.up(1600)
        assertEquals(listOf("scroll 5"), got)
        // across, to the right: five notches left
        got.clear(); g.two(100f, 100f, 20f, 2000); g.move(2, 190f, 100f, 20f, 2100); g.up(2600)
        assertEquals(listOf("hscroll 5"), got)
        // diagonally: both
        got.clear(); g.two(100f, 100f, 20f, 3000); g.move(2, 160f, 160f, 20f, 3100); g.up(3600)
        assertEquals(listOf("scroll 3", "hscroll 3"), got)
    }

    @Test fun aScrollThatStartsAlongOneAxisStaysOnIt() {
        val g = gestures()
        g.two(100f, 100f, 20f, 0)
        g.move(2, 120f, 190f, 20f, 100)                                 // mostly down: locked vertical
        g.move(2, 200f, 200f, 20f, 200)                                 // then sideways drift
        g.up(800)
        assertEquals(listOf("scroll 5"), got)
    }

    @Test fun traditionalScrollingAndScrollSpeed() {
        gestures(TrackpadSettings(naturalScroll = false)).run { two(100f, 100f, 20f, 0); move(2, 100f, 190f, 20f, 100); up(600) }
        assertEquals(listOf("scroll -5"), got)
        got.clear()
        gestures(TrackpadSettings(scrollSpeed = 2.0)).run { two(100f, 100f, 20f, 0); move(2, 100f, 190f, 20f, 100); up(600) }
        assertEquals(listOf("scroll 10"), got)
    }

    @Test fun aQuickScrollCoastsOnAfterTheFingersLiftAndSlowsToAStop() {
        val g = gestures()
        g.two(100f, 100f, 20f, 0)
        for (i in 1..4) g.move(2, 100f, 100f + 20f * i, 20f, 10L * i)   // 2 px a ms
        g.up(45)
        val during = scrolled()
        assertTrue(g.animating)
        var t = 45L
        while (g.tick(t) && t < 10_000) t += 16
        assertFalse(g.animating)
        val coasted = scrolled() - during
        // about speed × time constant: 60 px / 35 ms × 325 ms ≈ 557 px, 31 notches
        assertTrue("coasted $coasted", coasted in 26..33)
        assertTrue("took $t ms", t <= 45 + TrackpadGestures.FLING_MAX_MS)
    }

    @Test fun noCoastingWhenTheFingersStoppedFirstOrInertiaIsOffAndATouchStopsIt() {
        var g = gestures()
        g.two(100f, 100f, 20f, 0)
        for (i in 1..4) g.move(2, 100f, 100f + 20f * i, 20f, 10L * i)
        g.up(200)                                                       // still for 160 ms first
        assertFalse(g.animating)
        g = gestures(TrackpadSettings(inertia = false))
        g.two(100f, 100f, 20f, 0)
        for (i in 1..4) g.move(2, 100f, 100f + 20f * i, 20f, 10L * i)
        g.up(45)
        assertFalse(g.animating)
        g = gestures()
        g.two(100f, 100f, 20f, 0)
        for (i in 1..4) g.move(2, 100f, 100f + 20f * i, 20f, 10L * i)
        g.fingers(1, 100f, 180f, 0f, 45)                                // one lifts first: it coasts from there
        assertTrue(g.animating)
        g.up(60)
        assertTrue(g.animating)
        g.down(100f, 100f, 80)
        assertFalse(g.animating)
    }

    @Test fun aPinchResizesFromItsStartAndEndsWhenTheFingersLift() {
        val g = gestures()
        g.two(100f, 100f, 50f, 0)
        g.move(2, 100f, 100f, 75f, 50)
        g.move(2, 100f, 100f, 100f, 100)
        g.up(150)                                                       // quick, but not a right click
        assertEquals(listOf("pinch 1.50 false", "pinch 2.00 false", "pinch 2.00 true"), got)
    }

    @Test fun oneFingerStillAndTheOtherMovingIsAPinchToo() {
        val g = gestures()
        g.down(100f, 100f, 0); g.fingers(2, 120f, 100f, 20f, 0)        // fingers at 100 and 140
        g.move(2, 140f, 100f, 40f, 50)                                  // the second to 180: centroid 20, span 20
        assertEquals(listOf("pinch 2.00 false"), got)
    }

    @Test fun aScrollWhoseFingersFlexALittleIsNoPinch() {
        val g = gestures()
        g.two(100f, 100f, 50f, 0)
        g.move(2, 100f, 130f, 53f, 50)
        assertEquals(listOf("scroll 1"), got)
    }

    @Test fun pinchToZoomTheContentInSteps() {
        val g = gestures(TrackpadSettings(pinch = PinchAction.ZOOM))
        g.two(100f, 100f, 50f, 0)
        g.move(2, 100f, 100f, 80f, 50)                                  // 1.6: two steps of 1.25
        g.move(2, 100f, 100f, 50f, 100)                                 // back to where it began
        g.move(2, 100f, 100f, 30f, 150)                                 // 0.6: two out
        g.up(400)
        assertEquals(listOf("zoom 2", "zoom -2", "zoom -2"), got)
    }

    @Test fun withPinchOffSpreadingFingersScrollOnlyWhenTheyMove() {
        val g = gestures(TrackpadSettings(pinch = PinchAction.OFF))
        g.two(100f, 100f, 50f, 0)
        g.move(2, 100f, 100f, 100f, 50)
        g.move(2, 100f, 136f, 100f, 100)
        g.up(400)
        assertEquals(listOf("scroll 2"), got)
    }

    @Test fun threeFingers() {
        val g = gestures()
        // across, to the left: focus to the right, once
        g.down(300f, 100f, 0); g.fingers(3, 300f, 100f, 30f, 0); g.move(3, 240f, 100f, 30f, 50); g.move(3, 100f, 100f, 30f, 100); g.up(600)
        assertEquals(listOf("swipe 1"), got)
        got.clear(); g.down(300f, 100f, 1000); g.fingers(3, 300f, 100f, 30f, 1000); g.move(3, 300f, 40f, 30f, 1050); g.up(1600)
        assertEquals(listOf("action SHOW_KEYBOARD"), got)
        got.clear(); g.down(300f, 100f, 2000); g.fingers(3, 300f, 100f, 30f, 2000); g.move(3, 300f, 160f, 30f, 2050); g.up(2600)
        assertEquals(listOf("action HIDE_KEYBOARD"), got)
        // a tap: the middle button
        got.clear(); g.down(300f, 100f, 3000); g.fingers(3, 300f, 100f, 30f, 3000); g.up(3200)
        assertEquals(listOf("click 2"), got)
        // held too long for a tap
        got.clear(); g.down(300f, 100f, 4000); g.fingers(3, 300f, 100f, 30f, 4000); g.up(4500)
        assertEquals(emptyList<String>(), got)
    }

    @Test fun threeFingerActionsAreSettings() {
        val g = gestures(TrackpadSettings(threeUp = TrackpadAction.RECENTER, threeDown = TrackpadAction.NONE, threeTap = TrackpadAction.TOGGLE_KEYBOARD))
        g.down(300f, 100f, 0); g.fingers(3, 300f, 100f, 30f, 0); g.move(3, 300f, 40f, 30f, 50); g.up(600)
        g.down(300f, 100f, 1000); g.fingers(3, 300f, 100f, 30f, 1000); g.move(3, 300f, 160f, 30f, 1050); g.up(1600)
        g.down(300f, 100f, 2000); g.fingers(3, 300f, 100f, 30f, 2000); g.up(2200)
        assertEquals(listOf("action RECENTER", "action TOGGLE_KEYBOARD"), got)
    }

    @Test fun tapThenTouchAgainAndMoveDragsWithTheButtonHeld() {
        val g = gestures()
        g.down(100f, 100f, 0); g.up(100)
        g.down(100f, 100f, 250); g.move(1, 110f, 100f, 0f, 260); g.move(1, 120f, 100f, 0f, 270); g.up(400)
        assertEquals(listOf("click 1", "button 1 down", "move 20.0,0.0", "move 20.0,0.0", "button 1 up"), got)
        // after a drag, the next touch only moves
        got.clear(); g.down(100f, 100f, 500); g.move(1, 110f, 100f, 0f, 510); g.up(700)
        assertEquals(listOf("move 20.0,0.0"), got)
    }

    @Test fun twoQuickTapsDoubleClickAndASlowSecondTouchOnlyMoves() {
        val g = gestures()
        g.down(100f, 100f, 0); g.up(100); g.down(100f, 100f, 250); g.up(320)
        assertEquals(listOf("click 1", "click 1"), got)
        got.clear(); g.down(100f, 100f, 1000); g.up(1100); g.down(100f, 100f, 1500); g.move(1, 110f, 100f, 0f, 1510); g.up(1700)
        assertEquals(listOf("click 1", "move 20.0,0.0"), got)
        got.clear()
        val off = gestures(TrackpadSettings(tapDrag = false))
        off.down(100f, 100f, 0); off.up(100); off.down(100f, 100f, 250); off.move(1, 110f, 100f, 0f, 260); off.up(400)
        assertEquals(listOf("click 1", "move 20.0,0.0"), got)
    }

    @Test fun holdStillThenLiftToRightClick() {
        val g = gestures()
        g.down(100f, 100f, 0)
        assertFalse(g.holding(400))
        assertTrue(g.holding(550))
        g.up(600)
        assertEquals(listOf("click 3"), got)
        got.clear(); g.down(100f, 100f, 1000); g.up(1300)                // between a tap and a hold: nothing
        assertEquals(emptyList<String>(), got)
        got.clear()
        val off = gestures(TrackpadSettings(holdRightClick = false))
        off.down(100f, 100f, 0); assertFalse(off.holding(550)); off.up(600)
        assertEquals(emptyList<String>(), got)
    }

    @Test fun oneFingerAlongTheEdgeStripScrollsAndAcrossItMovesThePointer() {
        val g = gestures()
        g.width = 400f
        g.down(390f, 100f, 0)
        g.move(1, 390f, 105f, 0f, 10)                                   // under the slop: undecided, nothing yet
        g.move(1, 391f, 190f, 0f, 20)                                   // along it: from where it landed
        g.move(1, 391f, 208f, 0f, 30)
        g.up(500)
        assertEquals(listOf("scroll 5", "scroll 1"), got)
        got.clear(); g.down(390f, 100f, 1000); g.move(1, 300f, 100f, 0f, 1010); g.move(1, 290f, 100f, 0f, 1020); g.up(1500)
        assertEquals(listOf("move -180.0,0.0", "move -20.0,0.0"), got)
        got.clear(); g.down(200f, 100f, 2000); g.move(1, 200f, 190f, 0f, 2010); g.up(2500)   // not in the strip
        assertEquals(listOf("move 0.0,180.0"), got)
        got.clear(); g.down(390f, 100f, 3000); g.up(3100)                // a tap in the strip still clicks
        assertEquals(listOf("click 1"), got)
    }

    @Test fun theStripCanBeOnTheLeftOrOff() {
        val left = gestures(TrackpadSettings(edgeScroll = EdgeScroll.LEFT)).also { it.width = 400f }
        left.down(10f, 100f, 0); left.move(1, 10f, 190f, 0f, 10); left.up(500)
        left.down(390f, 100f, 1000); left.move(1, 390f, 190f, 0f, 1010); left.up(1500)
        assertEquals(listOf("scroll 5", "move 0.0,180.0"), got)
        got.clear()
        val off = gestures(TrackpadSettings(edgeScroll = EdgeScroll.OFF)).also { it.width = 400f }
        off.down(390f, 100f, 0); off.move(1, 390f, 190f, 0f, 10); off.up(500)
        assertEquals(listOf("move 0.0,180.0"), got)
    }

    @Test fun inLookModeOneFingerTurnsTheViewAndTheRestIsUnchanged() {
        val g = gestures()
        g.looking = true
        g.down(100f, 100f, 0); g.move(1, 130f, 90f, 0f, 10); g.up(400)
        assertEquals(listOf("look 30.0,-10.0"), got)                   // phone pixels, not scaled by the speed
        got.clear(); g.down(100f, 100f, 1000); g.up(1100); assertEquals(listOf("click 1"), got)
        got.clear(); g.two(100f, 100f, 20f, 2000); g.move(2, 100f, 136f, 20f, 2100); g.up(2600)
        assertEquals(listOf("scroll 2"), got)
        g.looking = false
        got.clear(); g.down(100f, 100f, 3000); g.move(1, 110f, 100f, 0f, 3010); g.up(3400)
        assertEquals(listOf("move 20.0,0.0"), got)
    }

    @Test fun accelerationMovesQuickMovementsFurther() {
        val g = gestures(TrackpadSettings(acceleration = true))
        g.down(100f, 100f, 0); g.move(1, 110f, 100f, 0f, 100); g.up(300)    // 0.1 px a ms
        g.down(100f, 100f, 1000); g.move(1, 130f, 100f, 0f, 1010); g.up(1300) // 3 px a ms
        val (slow, fast) = dxs
        assertEquals(10 * 2 * (TrackpadGestures.ACCEL_BASE + TrackpadGestures.ACCEL_GAIN * 0.1f), slow, 1e-3f)
        assertEquals(30 * 2 * TrackpadGestures.ACCEL_MAX, fast, 1e-3f)
    }

    @Test fun settingsKeepTheirValuesAndForgiveOldOrBrokenOnes() {
        val s = TrackpadSettings(pointerSpeed = 3.5, acceleration = true, scrollSpeed = 0.5, naturalScroll = false, inertia = false,
            tapDrag = false, holdRightClick = false, edgeScroll = EdgeScroll.LEFT, pinch = PinchAction.ZOOM,
            threeUp = TrackpadAction.RECENTER, threeDown = TrackpadAction.LOOK, threeTap = TrackpadAction.NONE)
        assertEquals(s, TrackpadSettings.fromJson(s.toJson()))
        assertEquals(TrackpadSettings(), TrackpadSettings.fromJson(null))
        assertEquals(TrackpadSettings(), TrackpadSettings.fromJson("not json"))
        assertEquals(TrackpadSettings(pointerSpeed = 6.0, pinch = PinchAction.ZOOM),
            TrackpadSettings.fromJson("""{"pointerSpeed": 100, "pinch": "ZOOM", "threeUp": "FLY"}"""))
    }
}
