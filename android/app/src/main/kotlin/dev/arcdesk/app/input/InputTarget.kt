package dev.arcdesk.app.input

import dev.arcdesk.app.source.VncScreens
import dev.arcdesk.app.term.TermSource
import dev.arcdesk.core.term.Mods
import dev.arcdesk.core.term.TermKeys
import dev.arcdesk.core.vnc.Keysym
import dev.arcdesk.core.vnc.XtScancode

/** A key as the phone reports it: Android key code, evdev scan code, the character it makes (0 if none) and modifiers. */
data class Key(val keyCode: Int, val scanCode: Int, val unicodeChar: Int, val mods: Mods, val down: Boolean, val repeat: Int = 0)

/**
 * A screen that takes input (execution plan 5.8): keys, typed text, and a pointer in the screen's
 * own pixels, kept by [InputRouter]. Calls come from the phone's main thread and must not block.
 */
interface InputTarget {
    /** The screen's size in pixels for the pointer; null while it has none (a VNC monitor not made yet). */
    val size: Pair<Int, Int>?
    fun key(k: Key): Boolean
    fun text(s: String)
    /** The pointer is now at ([x], [y]) with [buttons] held (bit 0 left, 1 middle, 2 right). */
    fun pointer(x: Int, y: Int, buttons: Int) {}
    /** [notches] of the wheel at ([x], [y]): positive scrolls up (back). */
    fun scroll(notches: Int, x: Int, y: Int)
    /** [notches] of the sideways wheel at ([x], [y]): positive scrolls left (back). Screens that can't: nothing. */
    fun hscroll(notches: Int, x: Int, y: Int) {}
    /** Zooms the content at ([x], [y]) by [steps] (Ctrl+wheel): positive zooms in. Screens that can't: nothing. */
    fun zoom(steps: Int, x: Int, y: Int) {}
}

/** One VNC monitor: its pixels are a rectangle of the host's framebuffer. */
class VncTarget(private val vnc: VncScreens, private val monitor: VncScreens.Monitor) : InputTarget {
    override val size get() = monitor.rect?.let { it.w to it.h }

    override fun key(k: Key): Boolean {
        val sym = Keysym.fromAndroid(k.keyCode, k.unicodeChar) ?: return false
        val xt = XtScancode.fromEvdev(k.scanCode)
        // a held key repeats on the server's side; Android's repeats would double it
        if (k.repeat > 0) return true
        vnc.session.input { it.keyScancode(sym, xt, k.down) }
        return true
    }

    override fun text(s: String) = vnc.session.input { it.typeText(s) }

    override fun pointer(x: Int, y: Int, buttons: Int) {
        val r = monitor.rect ?: return
        vnc.movePointer(r.x + x.coerceIn(0, r.w - 1), r.y + y.coerceIn(0, r.h - 1), buttons)
    }

    override fun scroll(notches: Int, x: Int, y: Int) {
        val r = monitor.rect ?: return
        val px = r.x + x.coerceIn(0, r.w - 1)
        val py = r.y + y.coerceIn(0, r.h - 1)
        wheel(px, py, if (notches > 0) 8 else 16, kotlin.math.abs(notches))
    }

    /** Buttons 6 and 7, X's sideways wheel: left and right. */
    override fun hscroll(notches: Int, x: Int, y: Int) {
        val r = monitor.rect ?: return
        wheel(r.x + x.coerceIn(0, r.w - 1), r.y + y.coerceIn(0, r.h - 1), if (notches > 0) 32 else 64, kotlin.math.abs(notches))
    }

    /** Ctrl held while the wheel turns: zooms in most desktop programs (browsers, editors, viewers). */
    override fun zoom(steps: Int, x: Int, y: Int) {
        val r = monitor.rect ?: return
        val ctrl = XtScancode.fromEvdev(CTRL_EVDEV)
        vnc.session.input { it.keyScancode(Keysym.CONTROL_L, ctrl, true) }
        wheel(r.x + x.coerceIn(0, r.w - 1), r.y + y.coerceIn(0, r.h - 1), if (steps > 0) 8 else 16, kotlin.math.abs(steps))
        vnc.session.input { it.keyScancode(Keysym.CONTROL_L, ctrl, false) }
    }

    private fun wheel(px: Int, py: Int, mask: Int, n: Int) {
        repeat(n) { vnc.session.input { c -> c.pointer(px, py, mask); c.pointer(px, py, 0) } }
    }

    private companion object { const val CTRL_EVDEV = 29 }
}

/** A terminal: keys become what xterm sends, the wheel scrolls back or goes to the program. */
class TermTarget(private val source: TermSource) : InputTarget {
    override val size get() = source.width to source.height

    override fun key(k: Key): Boolean {
        if (!k.down) return TermKeys.encode(k.keyCode, k.unicodeChar, k.mods, source.term) != null
        val bytes = TermKeys.encode(k.keyCode, k.unicodeChar, k.mods, source.term) ?: return false
        source.scrollToBottom()
        source.send(bytes)
        return true
    }

    override fun text(s: String) {
        source.scrollToBottom()
        source.send(TermKeys.text(s, source.term))
    }

    override fun scroll(notches: Int, x: Int, y: Int) {
        val g = source.grid
        val col = ((x - g.originX) / g.cellW).coerceIn(0, g.cols - 1)
        val row = ((y - g.originY) / g.cellH).coerceIn(0, g.rows - 1)
        val t = source.term
        val up = notches > 0
        repeat(kotlin.math.abs(notches)) {
            val wheel = TermKeys.wheel(up, col, row, t)
            when {
                wheel != null -> source.send(wheel)
                t.altScreen -> source.send(TermKeys.alternateScroll(up, t))
                else -> source.scrollBy(if (up) LINES_PER_NOTCH else -LINES_PER_NOTCH)
            }
        }
    }

    private companion object { const val LINES_PER_NOTCH = 3 }
}
