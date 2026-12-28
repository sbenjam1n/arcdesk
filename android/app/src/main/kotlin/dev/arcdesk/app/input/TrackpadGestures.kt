package dev.arcdesk.app.input

import kotlin.math.abs
import kotlin.math.hypot

/**
 * The phone as a trackpad (execution plan 5.8, index R§15): one finger moves the pointer, a tap
 * clicks, a two-finger tap right-clicks, two fingers scroll, and a three-finger swipe moves focus
 * to the next screen. In look mode ([looking], execution plan 12.5) one finger turns the view
 * instead, through [look], in phone pixels. Fed touch points in phone pixels with their time;
 * Android-free, so it is tested on the JVM. [gain] turns phone pixels into screen pixels.
 */
class TrackpadGestures(
    private val router: Gestures,
    private val gain: Float = 2.0f,
    /** Movement, in phone pixels, under which lifting the fingers is a tap. */
    private val slop: Float = 24f,
    private val tapMs: Long = 250,
    /** Two-finger travel, in phone pixels, per wheel notch. */
    private val notchPx: Float = 48f,
    /** Three-finger travel across, in phone pixels, that moves focus. */
    private val swipePx: Float = 150f,
    private val look: (dx: Float, dy: Float) -> Unit = { _, _ -> },
) {
    /** One finger turns the view instead of moving the pointer; taps still click. */
    @Volatile var looking = false

    /** What the gestures do; [InputRouter] in the app. */
    interface Gestures {
        fun pointerBy(dx: Float, dy: Float)
        fun click(button: Int)
        fun scroll(notches: Int)
        fun swipe(step: Int)
    }

    private var downAt = 0L
    private var maxFingers = 0
    private var travel = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startX = 0f
    private var scrollAcc = 0f
    private var swiped = false

    /** The first finger touches at ([x], [y]). */
    fun down(x: Float, y: Float, timeMs: Long) {
        downAt = timeMs; maxFingers = 1; travel = 0f; scrollAcc = 0f; swiped = false
        lastX = x; lastY = y; startX = x
    }

    /** Fingers now down, and their centroid: a finger added or lifted restarts the motion from here. */
    fun fingers(count: Int, x: Float, y: Float) {
        maxFingers = maxOf(maxFingers, count)
        lastX = x; lastY = y
        if (count >= 3) startX = x
    }

    /** The fingers' centroid moved to ([x], [y]) with [count] fingers down. */
    fun move(count: Int, x: Float, y: Float) {
        val dx = x - lastX
        val dy = y - lastY
        lastX = x; lastY = y
        travel += hypot(dx, dy)
        when (count) {
            1 -> if (maxFingers == 1) { if (looking) look(dx, dy) else router.pointerBy(dx * gain, dy * gain) }
            2 -> {
                // fingers moving up scroll the content up into view (natural scrolling): wheel back
                scrollAcc += dy
                val n = (scrollAcc / notchPx).toInt()
                if (n != 0) { router.scroll(n); scrollAcc -= n * notchPx }
            }
            else -> if (!swiped && abs(x - startX) >= swipePx) {
                router.swipe(if (x < startX) +1 else -1)
                swiped = true
            }
        }
    }

    /** The last finger lifted. */
    fun up(timeMs: Long) {
        if (travel < slop && timeMs - downAt <= tapMs) {
            when (maxFingers) {
                1 -> router.click(1)
                2 -> router.click(3)
            }
        }
        maxFingers = 0
    }
}
