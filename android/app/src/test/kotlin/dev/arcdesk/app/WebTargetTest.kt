package dev.arcdesk.app

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.source.CursorOverlay
import dev.arcdesk.app.web.WebInput
import dev.arcdesk.app.web.WebScreen
import dev.arcdesk.app.web.WebTarget
import dev.arcdesk.core.term.Mods
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The trackpad and keyboard on a web screen (execution plan 9.2): what reaches the WebView. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebTargetTest {
    /** What the WebView would get, copied (events are recycled after dispatch). */
    private class Recorder : WebInput {
        val events = mutableListOf<String>()
        override fun touch(e: MotionEvent) = record("touch", e)
        override fun generic(e: MotionEvent) = record("generic", e)
        override fun key(e: KeyEvent): Boolean {
            events += "key ${e.keyCode} ${if (e.action == KeyEvent.ACTION_DOWN) "down" else "up"} meta=${e.metaState} downTime=${e.downTime}"
            return true
        }
        override fun insertText(s: String) { events += "text $s" }
        private fun record(kind: String, e: MotionEvent): Boolean {
            val src = when {
                e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) -> "touchscreen"
                e.isFromSource(InputDevice.SOURCE_MOUSE) -> "mouse"
                else -> "other"
            }
            val scroll = e.getAxisValue(MotionEvent.AXIS_VSCROLL).let { if (it != 0f) " vscroll=${it.toInt()}" else "" }
            events += "$kind ${MotionEvent.actionToString(e.actionMasked)} ${e.x.toInt()},${e.y.toInt()} $src downTime=${e.downTime}$scroll"
            return true
        }
    }

    private var now = 1000L
    private val rec = Recorder()
    private val cursor = CursorOverlay().apply { setShape(WebScreen.ARROW) }
    private val history = mutableListOf<Int>()
    private val target = WebTarget(1920, 1080, rec, cursor, { history += it }) { now }

    @Test fun aTapIsAFingerDownAndUpWhereThePointerIs() {
        target.pointer(960, 540, 1)
        now += 40
        target.pointer(960, 540, 0)
        assertEquals(
            listOf(
                "touch ACTION_DOWN 960,540 touchscreen downTime=1000",
                "touch ACTION_UP 960,540 touchscreen downTime=1000",
            ),
            rec.events,
        )
    }

    @Test fun thePointerHoversAsAMouseAndMovesTheCursor() {
        target.pointer(100, 200, 0)
        assertEquals(listOf("generic ACTION_HOVER_MOVE 100,200 mouse downTime=1000"), rec.events)
        assertArrayEquals(floatArrayOf(100f, 200f, WebScreen.ARROW.w.toFloat(), WebScreen.ARROW.h.toFloat()), cursor.rect, 0f)
        // off the edges: kept on the screen
        target.pointer(-5, 5000, 0)
        assertEquals("generic ACTION_HOVER_MOVE 0,1079 mouse downTime=1000", rec.events.last())
    }

    @Test fun aDragWithTheButtonHeldMovesAFinger() {
        target.pointer(500, 500, 1)
        now += 10
        target.pointer(520, 480, 1)
        now += 10
        target.pointer(540, 460, 0)
        assertEquals(
            listOf(
                "touch ACTION_DOWN 500,500 touchscreen downTime=1000",
                "touch ACTION_MOVE 520,480 touchscreen downTime=1000",
                "touch ACTION_UP 540,460 touchscreen downTime=1000",
            ),
            rec.events,
        )
    }

    @Test fun theWheelScrollsWhereThePointerIs() {
        target.scroll(-3, 700, 300)
        target.scroll(2, 700, 300)
        assertEquals(
            listOf(
                "generic ACTION_SCROLL 700,300 mouse downTime=1000 vscroll=-3",
                "generic ACTION_SCROLL 700,300 mouse downTime=1000 vscroll=2",
            ),
            rec.events,
        )
    }

    @Test fun keysGoToThePageExceptThePhones() {
        val shift = Mods(shift = true)
        assertTrue(target.key(Key(KeyEvent.KEYCODE_A, 30, 'A'.code, shift, down = true)))
        now += 50
        assertTrue(target.key(Key(KeyEvent.KEYCODE_A, 30, 'A'.code, shift, down = false)))
        val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val a = KeyEvent.KEYCODE_A
        assertEquals(listOf("key $a down meta=$meta downTime=1000", "key $a up meta=$meta downTime=1000"), rec.events)
        // Back and volume stay the phone's
        for (k in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP)) assertFalse(target.key(Key(k, 0, 0, Mods(), down = true)))
        assertEquals(2, rec.events.size)
    }

    @Test fun altLeftAndRightGoBackAndForward() {
        val alt = Mods(alt = true)
        assertTrue(target.key(Key(KeyEvent.KEYCODE_DPAD_LEFT, 105, 0, alt, down = true)))
        assertTrue(target.key(Key(KeyEvent.KEYCODE_DPAD_LEFT, 105, 0, alt, down = false)))
        assertTrue(target.key(Key(KeyEvent.KEYCODE_DPAD_RIGHT, 106, 0, alt, down = true)))
        assertEquals(listOf(-1, 1), history)
        assertEquals(emptyList<String>(), rec.events)
    }

    @Test fun typedTextIsInsertedIntoTheFocusedField() {
        target.text("héllo desk")
        assertEquals(listOf("text héllo desk"), rec.events)
        assertEquals(1920 to 1080, target.size)
    }
}
