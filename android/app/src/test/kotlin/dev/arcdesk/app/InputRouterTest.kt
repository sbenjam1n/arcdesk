package dev.arcdesk.app

import dev.arcdesk.app.input.InputRouter
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.input.TrackpadGestures
import dev.arcdesk.core.PanView
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.rad
import dev.arcdesk.core.term.Mods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRouterTest {
    private class Fake(override val size: Pair<Int, Int>?) : InputTarget {
        val got = mutableListOf<String>()
        override fun key(k: Key): Boolean { if (k.down) got += "key ${k.keyCode}"; return k.keyCode != 4 }   // 4: Back
        override fun text(s: String) { got += "text $s" }
        override fun pointer(x: Int, y: Int, buttons: Int) { got += "pointer $x,$y,$buttons" }
        override fun scroll(notches: Int, x: Int, y: Int) { got += "scroll $notches at $x,$y" }
    }

    private val screens = listOf(
        ScreenConfig("Left", yaw = -20.0, width = 0.55),
        ScreenConfig("Pattern", yaw = 0.0, width = 0.3),        // no target: never focused
        ScreenConfig("Right", yaw = 20.0, width = 0.55),
    )
    private val left = Fake(100 to 50)
    private val right = Fake(200 to 100)
    private val router = InputRouter(screens, mapOf(0 to left, 2 to right))
    private fun look(yawDeg: Double) = Quat.fromYawPitchRoll(rad(yawDeg), 0.0)
    private fun key(code: Int) = Key(code, 0, 0, Mods.NONE, down = true)

    @Test fun keysAndTextGoToTheScreenInViewAndScreensWithoutInputAreSkipped() {
        router.updateGaze(look(20.0))
        assertEquals(0, router.focused)
        assertTrue(router.key(key(29)))
        router.text("hi")
        // looking at the pattern in the middle: still Left (the pattern takes no input), then Right
        router.updateGaze(look(0.0))
        assertEquals(0, router.focused)
        router.updateGaze(look(-20.0))
        assertEquals("Right", router.focusedName)
        assertFalse("Back stays the phone's", router.key(key(4)))
        router.key(key(30))
        assertEquals(listOf("key 29", "text hi"), left.got)
        assertEquals(listOf("key 4", "key 30"), right.got)
        assertEquals(2L, router.keys)
    }

    @Test fun thePointerCrossesAnEdgeOntoTheNextScreenAtTheSameHeight() {
        router.updateGaze(look(20.0))
        router.pointerBy(30f, 10f)               // from the centre (50, 25)
        assertEquals("pointer 80,35,0", left.got.last())
        router.pointerBy(25f, 0f)                // past x = 99: onto Right's left edge, 35/50 of the way down
        assertEquals(2, router.focused)
        assertEquals("pointer 0,70,0", right.got.last())
        assertEquals(1L, router.handoffs)
        // the gaze is still on Left, but the hand-off holds until it moves to another screen
        router.updateGaze(look(20.0))
        assertEquals(2, router.focused)
        router.pointerBy(500f, 0f)               // no screen right of Right: stops at its edge
        assertEquals("pointer 199,70,0", right.got.last())
        router.click(3)
        assertEquals(listOf("pointer 199,70,4", "pointer 199,70,0"), right.got.takeLast(2))
    }

    @Test fun slowMovementsAddUp() {
        router.updateGaze(look(20.0))
        repeat(10) { router.pointerBy(0.4f, 0f) }
        assertEquals("pointer 54,25,0", left.got.last())
    }

    @Test fun aSwipeMovesFocusAndTheLockPinsIt() {
        router.updateGaze(look(20.0))
        router.swipe(+1)
        assertEquals(2, router.focused)
        router.swipe(+1)
        assertEquals(0, router.focused)
        assertTrue(router.toggleLock())
        router.updateGaze(look(-20.0))
        assertEquals(0, router.focused)
        assertFalse(router.toggleLock())
    }

    @Test fun trackpadGestures() {
        val got = mutableListOf<String>()
        val g = TrackpadGestures(object : TrackpadGestures.Gestures {
            override fun pointerBy(dx: Float, dy: Float) { got += "move $dx,$dy" }
            override fun click(button: Int) { got += "click $button" }
            override fun scroll(notches: Int) { got += "scroll $notches" }
            override fun swipe(step: Int) { got += "swipe $step" }
        }, gain = 2f)
        // a tap
        g.down(100f, 100f, 0); g.up(100); assertEquals("click 1", got.last())
        // a drag: moves, and no click when lifted
        got.clear(); g.down(100f, 100f, 0); g.move(1, 110f, 105f); g.up(400)
        assertEquals(listOf("move 20.0,10.0"), got)
        // a two-finger tap: right click
        got.clear(); g.down(100f, 100f, 0); g.fingers(2, 120f, 100f); g.up(150); assertEquals(listOf("click 3"), got)
        // two fingers down 100 px: two notches back
        got.clear(); g.down(100f, 100f, 0); g.fingers(2, 120f, 100f); g.move(2, 120f, 200f); g.up(600)
        assertEquals(listOf("scroll 2"), got)
        // three fingers to the left: focus to the right, once
        got.clear(); g.down(300f, 100f, 0); g.fingers(3, 300f, 100f); g.move(3, 100f, 100f); g.move(3, 50f, 100f); g.up(600)
        assertEquals(listOf("swipe 1"), got)
    }

    @Test fun inLookModeOneFingerTurnsTheViewAndTheRestIsUnchanged() {
        val got = mutableListOf<String>()
        val g = TrackpadGestures(object : TrackpadGestures.Gestures {
            override fun pointerBy(dx: Float, dy: Float) { got += "move $dx,$dy" }
            override fun click(button: Int) { got += "click $button" }
            override fun scroll(notches: Int) { got += "scroll $notches" }
            override fun swipe(step: Int) { got += "swipe $step" }
        }, gain = 2f, look = { dx, dy -> got += "look $dx,$dy" })
        g.looking = true
        g.down(100f, 100f, 0); g.move(1, 130f, 90f); g.up(400)
        assertEquals(listOf("look 30.0,-10.0"), got)                   // phone pixels, not scaled by the gain
        got.clear(); g.down(100f, 100f, 0); g.up(100); assertEquals(listOf("click 1"), got)
        got.clear(); g.down(100f, 100f, 0); g.fingers(2, 120f, 100f); g.move(2, 120f, 200f); g.up(600)
        assertEquals(listOf("scroll 2"), got)
        g.looking = false
        got.clear(); g.down(100f, 100f, 0); g.move(1, 110f, 100f); g.up(400)
        assertEquals(listOf("move 20.0,0.0"), got)
    }

    @Test fun aSwipeSaysWhichScreenItFocused() {
        val swiped = mutableListOf<Int>()
        router.onSwipe = { swiped += it }
        router.updateGaze(look(20.0))
        router.swipe(+1)
        router.swipe(+1)
        assertEquals(listOf(2, 0), swiped)
        val none = InputRouter(screens, emptyMap()).apply { onSwipe = { swiped += it } }
        none.swipe(+1)                                                  // no screen takes input: nothing to say
        assertEquals(listOf(2, 0), swiped)
    }

    @Test fun turningTheViewToTheSwipedScreenKeepsFocusThere() {
        val pan = PanView()
        router.onSwipe = { i -> pan.turnTo(screens[i]) }
        router.updateGaze(pan.view())                                   // straight ahead: Left and Right are as near
        val first = router.focused
        router.swipe(+1)
        val next = router.focused
        assertTrue(next != first)
        repeat(3) { router.updateGaze(pan.view()) }                     // the frames after: the gaze is on it now
        assertEquals(next, router.focused)
        assertEquals(screens[next].yaw, pan.yaw, 1e-9)
    }
}
