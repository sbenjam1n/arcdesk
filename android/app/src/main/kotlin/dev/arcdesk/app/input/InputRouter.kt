package dev.arcdesk.app.input

import dev.arcdesk.core.GazeFocus
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ScreenConfig

/**
 * Sends the phone's input to the screen with focus (execution plan 5.8, index R§15, decision D8).
 * Focus follows the gaze ([GazeFocus], updated by the renderer every frame) among the screens that
 * take input; a three-finger swipe moves it on, and the lock pins it. The pointer has a position on
 * each screen, in its pixels. Moving it past the left or right edge hands it to the neighbouring
 * screen at the same height, as a second monitor would.
 *
 * Thread-safe: the renderer calls [updateGaze], the phone's main thread the rest.
 */
class InputRouter(screens: List<ScreenConfig>, private val targets: Map<Int, InputTarget>) : TrackpadGestures.Gestures {
    private val lock = Any()
    private val focus = GazeFocus()
    /** The config's screens, those without a target disabled: only screens that take input get focus. */
    private var inputScreens = inputOnly(screens)
    @Volatile private var names = screens.map { it.name }

    private fun inputOnly(screens: List<ScreenConfig>) = screens.mapIndexed { i, s -> if (i in targets) s else s.copy(enabled = false) }

    /** The same screens moved, resized or switched on or off (a live change from the panel). */
    fun updateScreens(screens: List<ScreenConfig>) = synchronized(lock) {
        inputScreens = inputOnly(screens)
        names = screens.map { it.name }
    }
    private val pointers = HashMap<Int, IntArray>()
    private var buttons = 0
    /** Fractions of a pixel the pointer has moved but not yet shown: slow movements add up. */
    private var fracX = 0f
    private var fracY = 0f

    /** The focused screen's index in the config, or -1. */
    @Volatile var focused = -1; private set
    val locked: Boolean get() = synchronized(lock) { focus.locked }
    val focusedName: String get() = names.getOrNull(focused) ?: "-"
    val hasTargets: Boolean get() = targets.isNotEmpty()

    @Volatile var keys = 0L; private set
    @Volatile var texts = 0L; private set
    @Volatile var moves = 0L; private set
    @Volatile var handoffs = 0L; private set
    @Volatile var focusChanges = 0L; private set

    /** Each frame, with the view the renderer draws: focus follows the gaze. */
    fun updateGaze(view: Quat) {
        if (targets.isEmpty()) return
        synchronized(lock) { setFocused(focus.update(view, inputScreens)) }
    }

    private fun setFocused(i: Int) {
        if (i != focused) { focused = i; focusChanges++ }
    }

    private fun target(): InputTarget? = targets[focused]

    fun key(k: Key): Boolean {
        val t = target() ?: return false
        return t.key(k).also { if (it && k.down) keys++ }
    }

    fun text(s: String) {
        if (s.isEmpty()) return
        target()?.text(s) ?: return
        texts++
    }

    /** The pointer on screen [i], in its pixels: its centre until it is first moved. */
    fun pointerOn(i: Int): IntArray? {
        val (w, h) = targets[i]?.size ?: return null
        return pointers.getOrPut(i) { intArrayOf(w / 2, h / 2) }
    }

    /** Moves the pointer by ([dx], [dy]) screen pixels, across an edge onto the next screen if there is one. */
    override fun pointerBy(dx: Float, dy: Float) {
        synchronized(lock) {
            val i = focused
            val p = pointerOn(i) ?: return
            val (w, h) = targets[i]!!.size!!
            val mx = dx + fracX
            val my = dy + fracY
            fracX = mx - mx.toInt()
            fracY = my - my.toInt()
            var x = p[0] + mx.toInt()
            val y = (p[1] + my.toInt()).coerceIn(0, h - 1)
            if (x < 0 || x >= w) {
                val n = GazeFocus.neighbour(inputScreens, i, if (x < 0) -1 else +1)
                val np = if (n >= 0) pointerOn(n) else null
                if (np != null) {
                    val (nw, nh) = targets[n]!!.size!!
                    np[0] = if (x < 0) nw - 1 else 0
                    np[1] = (y.toLong() * nh / h).toInt().coerceIn(0, nh - 1)
                    focus.move(n)
                    setFocused(n)
                    handoffs++
                    targets[n]!!.pointer(np[0], np[1], buttons)
                    moves++
                    return
                }
                x = x.coerceIn(0, w - 1)
            }
            p[0] = x; p[1] = y
            targets[i]!!.pointer(x, y, buttons)
            moves++
        }
    }

    /** Presses or releases [button] (1 left, 2 middle, 3 right) where the pointer is. */
    override fun button(button: Int, down: Boolean) {
        synchronized(lock) {
            val bit = 1 shl (button - 1)
            buttons = if (down) buttons or bit else buttons and bit.inv()
            val p = pointerOn(focused) ?: return
            target()?.pointer(p[0], p[1], buttons)
        }
    }

    override fun click(button: Int) { button(button, true); button(button, false) }

    override fun scroll(notches: Int) {
        synchronized(lock) {
            if (notches == 0) return
            val p = pointerOn(focused) ?: return
            target()?.scroll(notches, p[0], p[1])
        }
    }

    /** Sideways: positive scrolls left. */
    override fun hscroll(notches: Int) {
        synchronized(lock) {
            if (notches == 0) return
            val p = pointerOn(focused) ?: return
            target()?.hscroll(notches, p[0], p[1])
        }
    }

    /** Zooms the focused screen's content where the pointer is (Ctrl+wheel): positive zooms in. */
    override fun zoom(steps: Int) {
        synchronized(lock) {
            if (steps == 0) return
            val p = pointerOn(focused) ?: return
            target()?.zoom(steps, p[0], p[1])
        }
    }

    /** After a swipe, with the screen it gave focus to (the service turns the view to it when nothing else steers). */
    @Volatile var onSwipe: ((Int) -> Unit)? = null

    /** A three-finger swipe: focus to the next screen right ([step] +1) or left, wrapping round. */
    override fun swipe(step: Int) {
        val n = synchronized(lock) {
            val n = GazeFocus.next(inputScreens, focused, step)
            if (n < 0) return
            focus.move(n)
            setFocused(n)
            n
        }
        onSwipe?.invoke(n)
    }

    /** Pins focus to the focused screen, or lets the gaze lead again. */
    fun toggleLock(): Boolean = synchronized(lock) {
        if (focus.locked) focus.unlock() else if (focused >= 0) focus.lock(focused)
        focus.locked
    }
}
