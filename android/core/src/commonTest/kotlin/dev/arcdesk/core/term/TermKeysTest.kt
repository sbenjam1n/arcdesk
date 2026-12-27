package dev.arcdesk.core.term

import dev.arcdesk.core.vnc.AndroidKeyCode as K
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TermKeysTest {
    private fun enc(code: Int, ch: Int = 0, mods: Mods = Mods.NONE, appCursor: Boolean = false, appKeypad: Boolean = false) =
        TermKeys.encode(code, ch, mods, appCursor, appKeypad)?.decodeToString()

    @Test fun cursorKeysFollowTheApplicationCursorModeAndCarryModifiers() {
        assertEquals("\u001b[A", enc(K.DPAD_UP))
        assertEquals("\u001bOA", enc(K.DPAD_UP, appCursor = true))
        assertEquals("\u001b[1;5C", enc(K.DPAD_RIGHT, mods = Mods(ctrl = true), appCursor = true))
        assertEquals("\u001b[1;2D", enc(K.DPAD_LEFT, mods = Mods(shift = true)))
        assertEquals("\u001b[H", enc(K.MOVE_HOME))
        assertEquals("\u001bOF", enc(K.MOVE_END, appCursor = true))
    }

    @Test fun editingAndFunctionKeys() {
        assertEquals("\u001b[2~", enc(K.INSERT))
        assertEquals("\u001b[3~", enc(K.FORWARD_DEL))
        assertEquals("\u001b[5;3~", enc(K.PAGE_UP, mods = Mods(alt = true)))
        assertEquals("\u001bOP", enc(K.F1))
        assertEquals("\u001b[1;5S", enc(K.F1 + 3, mods = Mods(ctrl = true)))
        assertEquals("\u001b[15~", enc(K.F1 + 4))
        assertEquals("\u001b[24~", enc(K.F12))
    }

    @Test fun enterTabBackspaceAndEscape() {
        assertEquals("\r", enc(K.ENTER))
        assertEquals("\t", enc(K.TAB))
        assertEquals("\u001b[Z", enc(K.TAB, mods = Mods(shift = true)))
        assertEquals("\u007f", enc(K.DEL))
        assertEquals("\u0008", enc(K.DEL, mods = Mods(ctrl = true)))
        assertEquals("\u001b\u007f", enc(K.DEL, mods = Mods(alt = true)))
        assertEquals("\u001b", enc(K.ESCAPE))
    }

    @Test fun ctrlAltAndCharacters() {
        assertEquals("\u0003", enc(K.A + 2, 'c'.code, Mods(ctrl = true)))
        assertEquals("\u0003", enc(K.A + 2, 'C'.code, Mods(ctrl = true, shift = true)))
        assertEquals("\u0000", enc(K.SPACE, ' '.code, Mods(ctrl = true)))
        assertEquals("\u001b", enc(K.LEFT_BRACKET, '['.code, Mods(ctrl = true)))
        assertEquals("\u001bx", enc(K.A + 23, 'x'.code, Mods(alt = true)))
        assertEquals("\u001b\u0018", enc(K.A + 23, 'x'.code, Mods(alt = true, ctrl = true)))
        assertEquals("é", enc(0, 'é'.code))
        assertEquals("😀", enc(0, 0x1F600))
        assertNull(enc(K.SHIFT_LEFT))
    }

    @Test fun theKeypadInApplicationMode() {
        assertEquals("\u001bOp", enc(K.NUMPAD_0, '0'.code, appKeypad = true))
        assertEquals("\u001bOM", enc(K.NUMPAD_ENTER, appKeypad = true))
        assertEquals("7", enc(K.NUMPAD_0 + 7, '7'.code))
        assertEquals("\r", enc(K.NUMPAD_ENTER))
    }

    @Test fun textIsBracketedWhenPastedAndTheProgramAsked() {
        val t = Terminal(20, 4)
        assertEquals("a\rb", TermKeys.text("a\nb", t, paste = true).decodeToString())
        t.feed("\u001b[?2004h")
        assertEquals("\u001b[200~a\rb\u001b[201~", TermKeys.text("a\r\nb", t, paste = true).decodeToString())
        assertEquals("ab", TermKeys.text("ab", t).decodeToString())
        t.feed("\u001b[?1h")
        assertEquals("\u001bOA", TermKeys.encode(K.DPAD_UP, 0, Mods.NONE, t)!!.decodeToString())
    }

    @Test fun theWheelWithMouseTrackingOrAsArrowKeys() {
        val t = Terminal(20, 4)
        assertNull(TermKeys.wheel(true, 3, 1, t))
        assertEquals("\u001b[A\u001b[A\u001b[A", TermKeys.alternateScroll(true, t).decodeToString())
        t.feed("\u001b[?1000h")
        assertEquals("\u001b[M" + (32 + 64).toChar() + (32 + 4).toChar() + (32 + 2).toChar(), TermKeys.wheel(true, 3, 1, t)!!.map { (it.toInt() and 0xff).toChar() }.joinToString(""))
        t.feed("\u001b[?1006h")
        assertEquals("\u001b[<65;4;2M", TermKeys.wheel(false, 3, 1, t)!!.decodeToString())
    }
}
