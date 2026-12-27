package dev.arcdesk.app

import android.view.KeyEvent
import dev.arcdesk.app.doc.PdfTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.source.CursorOverlay
import dev.arcdesk.app.web.WebScreen
import dev.arcdesk.core.PdfLayout
import dev.arcdesk.core.term.Mods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The trackpad and keyboard on a PDF screen (execution plan 9.5), against a real layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfTargetTest {
    private val layout = PdfLayout(List(3) { PdfLayout.PageSize(612.0, 792.0) }, 1920, 1080)
    private var edits = 0
    private val cursor = CursorOverlay().apply { setShape(WebScreen.ARROW) }
    private val target = PdfTarget(1920, 1080, { f -> edits++; f(layout) }, cursor)

    private fun press(code: Int, mods: Mods = Mods()): Boolean {
        val handled = target.key(Key(code, 0, 0, mods, down = true))
        target.key(Key(code, 0, 0, mods, down = false))
        return handled
    }

    @Test fun theWheelScrolls96PixelsANotch() {
        target.scroll(-3, 960, 540)
        assertEquals(288, layout.scrollY)
        target.scroll(1, 960, 540)
        assertEquals(192, layout.scrollY)
    }

    @Test fun aDragWithTheButtonHeldMovesThePage() {
        target.pointer(500, 500, 0)
        target.pointer(500, 400, 0)                  // a hover moves only the cursor
        assertEquals(0, layout.scrollY)
        assertEquals(500f, cursor.rect!![0])
        assertEquals(400f, cursor.rect!![1])
        target.pointer(500, 400, 1)
        target.pointer(480, 300, 1)                  // the page follows the pointer up
        assertEquals(100, layout.scrollY)
        target.pointer(480, 300, 0)
        target.pointer(480, 200, 0)
        assertEquals(100, layout.scrollY)
    }

    @Test fun pageKeysGoAScreenAndArrowsAPage() {
        assertTrue(press(KeyEvent.KEYCODE_PAGE_DOWN))
        assertEquals(972, layout.scrollY)                // 90% of the screen: a little of the last stays
        press(KeyEvent.KEYCODE_SPACE, Mods(shift = true))
        assertEquals(0, layout.scrollY)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(PdfTarget.STEP, layout.scrollY)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(1, layout.page)
        assertEquals(layout.pageRect(1).y, layout.scrollY)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(0, layout.page)
        press(KeyEvent.KEYCODE_MOVE_END)
        assertEquals(layout.maxScrollY, layout.scrollY)
        press(KeyEvent.KEYCODE_MOVE_HOME)
        assertEquals(0, layout.scrollY)
    }

    @Test fun zoomKeysZoomAboutThePointer() {
        target.pointer(700, 400, 0)
        val before = 700 / layout.scale to 400 / layout.scale
        press(KeyEvent.KEYCODE_EQUALS)
        assertEquals(1.25, layout.zoom, 1e-9)
        val r = layout.onScreen(0)
        val after = (700 - r.x) / layout.scale to (400 - r.y) / layout.scale
        assertTrue("$before then $after", abs(before.first - after.first) < 0.5 && abs(before.second - after.second) < 0.5)
        // wider than the screen now: left and right scroll across instead of turning pages
        val x = layout.scrollX
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(x + PdfTarget.STEP, layout.scrollX)
        assertEquals(0, layout.page)
        press(KeyEvent.KEYCODE_MINUS)
        assertEquals(1.0, layout.zoom, 0.0)              // exactly back
        press(KeyEvent.KEYCODE_P)
        assertEquals(1080 / (792 * 1920 / 612.0), layout.zoom, 1e-9)
        press(KeyEvent.KEYCODE_0)
        assertEquals(1.0, layout.zoom, 0.0)
    }

    @Test fun thePhonesKeysStayThePhones() {
        assertFalse(press(KeyEvent.KEYCODE_BACK))
        assertFalse(press(KeyEvent.KEYCODE_VOLUME_DOWN))
        // other keys are taken (nothing else gets them), and typing is ignored
        assertTrue(press(KeyEvent.KEYCODE_A))
        target.text("hello")
        assertEquals(0, layout.scrollY)
        assertEquals(1920 to 1080, target.size)
    }
}
