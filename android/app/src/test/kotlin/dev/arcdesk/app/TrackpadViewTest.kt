package dev.arcdesk.app

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import dev.arcdesk.app.input.InputRouter
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.input.PinchAction
import dev.arcdesk.app.input.TrackpadAction
import dev.arcdesk.app.input.TrackpadSettings
import dev.arcdesk.app.input.TrackpadView
import dev.arcdesk.app.ui.InputTabView
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ScreenConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The trackpad view and the Input tab (execution plan 9.6) with real multi-touch events, which
 * the emulator can't be given without breaking its keyboard: the fingers' spread pinches, three
 * fingers reach the tab's actions, a quick scroll coasts on display frames, and Enter and typed
 * text from the phone's keyboard reach the screen with focus.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")          // density 1: the gestures' dp are pixels
class TrackpadViewTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private class Fake : InputTarget {
        val got = mutableListOf<String>()
        override val size = 1920 to 1080
        override fun key(k: Key): Boolean { got += "key ${k.keyCode} ${if (k.down) "down" else "up"}"; return true }
        override fun text(s: String) { got += "text $s" }
        override fun scroll(notches: Int, x: Int, y: Int) { got += "scroll $notches" }
        override fun hscroll(notches: Int, x: Int, y: Int) { got += "hscroll $notches" }
        override fun zoom(steps: Int, x: Int, y: Int) { got += "zoom $steps" }
    }

    private val target = Fake()
    private val router = InputRouter(listOf(ScreenConfig("Desk")), mapOf(0 to target)).also { it.updateGaze(Quat.IDENTITY) }
    private val got = mutableListOf<String>()
    private var t0 = SystemClock.uptimeMillis()

    private fun pad(s: TrackpadSettings = TrackpadSettings()) = TrackpadView(
        context, { router }, { null }, { a -> got += "action $a" }, { f, done -> got += "pinch ${"%.1f".format(java.util.Locale.ROOT, f)} $done" },
    ).also { it.settings = s; it.layout(0, 0, 400, 800) }

    /** An event [dt] ms after the start, its fingers at [pts]; [index] is the finger going down or up. */
    private fun TrackpadView.touch(dt: Long, action: Int, vararg pts: Pair<Float, Float>, index: Int = 0) {
        val props = Array(pts.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(pts.size) { i -> MotionEvent.PointerCoords().apply { x = pts[i].first; y = pts[i].second; pressure = 1f; size = 1f } }
        val a = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
        val e = MotionEvent.obtain(t0, t0 + dt, a, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        dispatchTouchEvent(e)
        e.recycle()
    }

    @Test fun twoFingersSpreadingApartPinchAndMovingTogetherScroll() {
        val v = pad()
        v.touch(0, MotionEvent.ACTION_DOWN, 100f to 400f)
        v.touch(10, MotionEvent.ACTION_POINTER_DOWN, 100f to 400f, 200f to 400f, index = 1)            // span 50
        v.touch(60, MotionEvent.ACTION_MOVE, 50f to 400f, 250f to 400f)                                // span 100
        v.touch(100, MotionEvent.ACTION_POINTER_UP, 50f to 400f, 250f to 400f, index = 1)
        v.touch(110, MotionEvent.ACTION_UP, 50f to 400f)
        assertEquals(listOf("pinch 2.0 false", "pinch 2.0 true"), got)
        assertEquals(emptyList<String>(), target.got)                                                // and no right click

        v.touch(1000, MotionEvent.ACTION_DOWN, 100f to 300f)
        v.touch(1010, MotionEvent.ACTION_POINTER_DOWN, 100f to 300f, 200f to 300f, index = 1)
        v.touch(1100, MotionEvent.ACTION_MOVE, 100f to 390f, 200f to 390f)
        v.touch(1600, MotionEvent.ACTION_POINTER_UP, 100f to 390f, 200f to 390f, index = 0)
        v.touch(1610, MotionEvent.ACTION_UP, 200f to 390f)
        assertEquals(listOf("scroll 5"), target.got)
    }

    @Test fun pinchToZoomGoesToTheScreenWithFocus() {
        val v = pad(TrackpadSettings(pinch = PinchAction.ZOOM))
        v.touch(0, MotionEvent.ACTION_DOWN, 100f to 400f)
        v.touch(10, MotionEvent.ACTION_POINTER_DOWN, 100f to 400f, 200f to 400f, index = 1)
        v.touch(60, MotionEvent.ACTION_MOVE, 60f to 400f, 240f to 400f)                                // 1.8: two steps
        v.touch(110, MotionEvent.ACTION_UP, 60f to 400f)
        assertEquals(listOf("zoom 2"), target.got)
    }

    @Test fun threeFingersUpAndDownAreTheTabsActions() {
        val v = pad()
        v.touch(0, MotionEvent.ACTION_DOWN, 100f to 400f)
        v.touch(5, MotionEvent.ACTION_POINTER_DOWN, 100f to 400f, 150f to 400f, index = 1)
        v.touch(10, MotionEvent.ACTION_POINTER_DOWN, 100f to 400f, 150f to 400f, 200f to 400f, index = 2)
        v.touch(60, MotionEvent.ACTION_MOVE, 100f to 330f, 150f to 330f, 200f to 330f)
        v.touch(300, MotionEvent.ACTION_UP, 100f to 330f)
        assertEquals(listOf("action ${TrackpadAction.SHOW_KEYBOARD}"), got)
    }

    @Test fun theThumbScrollsAlongTheRightEdgeAndAQuickScrollCoastsOn() {
        // in a window: the coasting runs on its display frames
        val v = pad()
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        activity.setContentView(v, android.view.ViewGroup.LayoutParams(400, 800))
        shadowOf(Looper.getMainLooper()).idle()
        t0 = SystemClock.uptimeMillis()
        v.touch(0, MotionEvent.ACTION_DOWN, 390f to 100f)
        for (i in 1..5) v.touch(10L * i, MotionEvent.ACTION_MOVE, 390f to 100f + 30f * i)             // 3 px a ms
        v.touch(55, MotionEvent.ACTION_UP, 390f to 250f)
        val lifted = target.got.sumOf { it.removePrefix("scroll ").toInt() }
        assertEquals(8, lifted)                                                                      // 150 px
        // the display frames after: the scroll coasts on, slowing, and stops
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        val all = target.got.sumOf { it.removePrefix("scroll ").toInt() }
        assertTrue("coasted ${all - lifted}", all - lifted > 20)
        val after = target.got.size
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(after, target.got.size)
    }

    @Test fun enterAndTextFromThePhonesKeyboardGoToTheScreenWithFocus() {
        val tab = InputTabView(context, { null }, { router })
        tab.typing.setText("ls")
        tab.typing.onEditorAction(EditorInfo.IME_ACTION_NONE)          // Enter, as the keyboard's action key
        tab.typing.setText("a\nb")                                     // or committed as a new line
        assertEquals(listOf("text ls", "key 66 down", "key 66 up", "text a", "key 66 down", "key 66 up", "text b"), target.got)
        assertEquals("", tab.typing.text.toString())
    }

    @Test fun theTabsSettingsAreKeptAndUsed() {
        val a = InputTabView(context, { null }, { router })
        val s = TrackpadSettings(pointerSpeed = 3.0, pinch = PinchAction.ZOOM)
        a.apply(s)
        assertEquals(s, a.trackpad.settings)
        val b = InputTabView(context, { null }, { router })              // the next start
        assertEquals(s, b.settings)
        assertEquals(s, b.trackpad.settings)
    }
}
