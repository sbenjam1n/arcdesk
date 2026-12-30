package dev.arcdesk.app.input

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

/**
 * The phone as a trackpad (execution plan 5.8 and 9.6, index R§15). Fed touch points in phone
 * pixels with their time; Android-free, so it is tested on the JVM.
 *
 * One finger:
 *  - moves the pointer ([TrackpadSettings.pointerSpeed] screen pixels per phone pixel, faster
 *    for quick movements with [TrackpadSettings.acceleration]); a tap clicks;
 *  - tap, then touch again and move: drags with the left button held ([TrackpadSettings.tapDrag]);
 *  - press, hold still, lift: a right click ([TrackpadSettings.holdRightClick]);
 *  - starting in the strip along one edge ([TrackpadSettings.edgeScroll]) and moving along it: scrolls;
 *  - in look mode ([looking], plan 12.5) it turns the view instead, through [look].
 *
 * Two fingers: a tap right-clicks; moving them scrolls, up and down and across (locked to one
 * axis when the movement starts along it), and with [TrackpadSettings.inertia] the scroll coasts
 * on after they lift; spreading or closing them pinches ([TrackpadSettings.pinch]): through [pinch]
 * to resize the screen, or wheel steps with Ctrl held to zoom its content.
 *
 * Three fingers: across moves focus to the next screen; up and down, and a tap, do what the
 * settings say ([TrackpadSettings.threeUp]: show the keyboard, by default), through [action].
 *
 * Thresholds are in dp, times [density]. The view calls [tick] each display frame while
 * [animating] (a scroll coasting).
 */
class TrackpadGestures(
    private val router: Gestures,
    settings: TrackpadSettings = TrackpadSettings(),
    /** Phone pixels per dp. */
    private val density: Float = 1f,
    private val look: (dx: Float, dy: Float) -> Unit = { _, _ -> },
    private val action: (TrackpadAction) -> Unit = {},
    /** A resizing pinch: the screen's width times [factor] of the width when it began; [done] when it ends. */
    private val pinch: (factor: Double, done: Boolean) -> Unit = { _, _ -> },
) {
    @Volatile var settings = settings

    /** One finger turns the view instead of moving the pointer; taps still click. */
    @Volatile var looking = false

    /** The trackpad's width in phone pixels, for the edge strip; 0 while unknown (no strip). */
    var width = 0f

    /** What the gestures do; [InputRouter] in the app. */
    interface Gestures {
        fun pointerBy(dx: Float, dy: Float)
        fun click(button: Int)
        /** Presses or releases [button] (1 left, 2 middle, 3 right). */
        fun button(button: Int, down: Boolean) {}
        /** Wheel notches: positive scrolls up (back). */
        fun scroll(notches: Int)
        /** Sideways wheel notches: positive scrolls left (back). */
        fun hscroll(notches: Int) {}
        /** Zoom steps on the content (Ctrl+wheel): positive zooms in. */
        fun zoom(steps: Int) {}
        fun swipe(step: Int)
    }

    private val slop get() = SLOP_DP * density
    private val notch get() = NOTCH_DP * density / settings.scrollSpeed.toFloat()

    private var downAt = 0L
    private var maxFingers = 0
    /** How far the fingers' centroid has travelled this touch, phone pixels. */
    private var travel = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    /** Where the current number of fingers started: the edge strip's and the swipes' reference. */
    private var startX = 0f
    private var startY = 0f

    // one finger
    private var lastTapUp = -1L
    private var armed = false
    private var dragging = false
    private var inStrip = false
    private var stripDecided = false
    private var edgeScrolling = false
    private var accel = 1f

    // two fingers
    private var two = Two.UNDECIDED
    private var pinched = false
    private var twoTravel = 0f
    private var span0 = 0f
    private var lastSpan = 0f
    private var axis = Axis.FREE
    private var zoomed = 0

    // three fingers
    private var threeDone = false

    // scrolling
    private var accX = 0f
    private var accY = 0f
    private val samples = ArrayDeque<FloatArray>()      // t, dx, dy
    private var vx = 0f
    private var vy = 0f
    private var flingT = 0L
    private var flingUntil = 0L

    private enum class Two { UNDECIDED, SCROLL, PINCH, ENDED }
    private enum class Axis { FREE, VERTICAL, HORIZONTAL }

    /** A scroll is coasting: call [tick] each frame. */
    val animating: Boolean get() = vx != 0f || vy != 0f

    /** The first finger touches at ([x], [y]). */
    fun down(x: Float, y: Float, timeMs: Long) {
        stopFling()
        downAt = timeMs; maxFingers = 1; travel = 0f
        lastX = x; lastY = y; lastT = timeMs; startX = x; startY = y
        armed = settings.tapDrag && !looking && lastTapUp >= 0 && timeMs - lastTapUp <= DOUBLE_TAP_MS
        dragging = false
        accel = 1f
        val strip = STRIP_DP * density
        inStrip = width > 0 && when (settings.edgeScroll) {
            EdgeScroll.OFF -> false
            EdgeScroll.RIGHT -> x >= width - strip
            EdgeScroll.LEFT -> x <= strip
        }
        stripDecided = false; edgeScrolling = false
        two = Two.UNDECIDED; pinched = false; threeDone = false
        resetScroll()
    }

    /**
     * Fingers now down, their centroid, and their [span] (mean distance from the centroid): a finger
     * added or lifted restarts the motion from here.
     */
    fun fingers(count: Int, x: Float, y: Float, span: Float = 0f, timeMs: Long = lastT) {
        val before = maxFingers
        maxFingers = maxOf(maxFingers, count)
        lastX = x; lastY = y; lastT = timeMs
        if (count >= 2 && dragging) { router.button(1, false); dragging = false }
        when {
            count == 2 && before == 1 -> {
                two = Two.UNDECIDED; twoTravel = 0f; span0 = span; lastSpan = span; zoomed = 0
                startX = x; startY = y
                resetScroll()
            }
            count >= 3 -> {
                endTwo(timeMs, fling = false)
                startX = x; startY = y
            }
            count == 1 && maxFingers == 2 -> endTwo(timeMs, fling = true)
        }
    }

    /** The fingers' centroid moved to ([x], [y]) with [count] fingers down, [span] apart. */
    fun move(count: Int, x: Float, y: Float, span: Float = 0f, timeMs: Long = lastT) {
        val dx = x - lastX
        val dy = y - lastY
        val dt = timeMs - lastT
        lastX = x; lastY = y; lastT = timeMs
        travel += hypot(dx, dy)
        when {
            count == 1 && maxFingers == 1 -> one(x, y, dx, dy, dt, timeMs)
            count == 2 && maxFingers == 2 -> twoFingers(x, y, dx, dy, span, timeMs)
            count >= 3 && !threeDone -> {
                val ax = x - startX
                val ay = y - startY
                val far = SWIPE_DP * density
                if (abs(ax) >= far && abs(ax) >= abs(ay)) {
                    router.swipe(if (ax < 0) +1 else -1); threeDone = true
                } else if (abs(ay) >= far && abs(ay) > abs(ax)) {
                    act(if (ay < 0) settings.threeUp else settings.threeDown); threeDone = true
                }
            }
        }
    }

    private fun one(x: Float, y: Float, dx: Float, dy: Float, dt: Long, t: Long) {
        if (inStrip && !stripDecided) {
            // in the edge strip: along it scrolls, across it moves the pointer, from where the finger landed
            val ax = x - startX
            val ay = y - startY
            if (hypot(ax, ay) < slop) return
            stripDecided = true
            edgeScrolling = abs(ay) > abs(ax)
            if (edgeScrolling) { axis = Axis.VERTICAL; scrollBy(0f, ay, t) } else if (looking) look(ax, ay) else pointer(ax, ay, dt)
            return
        }
        if (edgeScrolling) { scrollBy(0f, dy, t); return }
        if (looking) { look(dx, dy); return }
        if (armed && !dragging && travel >= slop) { dragging = true; router.button(1, true) }
        pointer(dx, dy, dt)
    }

    private fun pointer(dx: Float, dy: Float, dt: Long) {
        if (settings.acceleration && dt > 0) {
            val v = hypot(dx, dy) / density / dt           // dp per ms
            accel = (ACCEL_BASE + ACCEL_GAIN * v).coerceIn(ACCEL_BASE, ACCEL_MAX)
        }
        val g = settings.pointerSpeed.toFloat() * (if (settings.acceleration) accel else 1f)
        router.pointerBy(dx * g, dy * g)
    }

    private fun twoFingers(x: Float, y: Float, dx: Float, dy: Float, span: Float, t: Long) {
        twoTravel += hypot(dx, dy)
        if (span > 0) lastSpan = span
        if (two == Two.UNDECIDED) {
            // a scroll moves the centroid and keeps the span; a pinch changes the span, and moves the
            // centroid half as far when one finger stays put
            val spread = abs(span - span0)
            when {
                settings.pinch != PinchAction.OFF && span0 > 0 && spread >= slop && spread >= PINCH_SHARE * twoTravel -> {
                    two = Two.PINCH; pinched = true
                }
                twoTravel >= slop -> {
                    two = Two.SCROLL
                    val ax = abs(x - startX)
                    val ay = abs(y - startY)
                    axis = when {
                        ay >= AXIS_LOCK * ax -> Axis.VERTICAL
                        ax >= AXIS_LOCK * ay -> Axis.HORIZONTAL
                        else -> Axis.FREE
                    }
                    scrollBy(x - startX, y - startY, t)
                    return
                }
                else -> return
            }
        }
        when (two) {
            Two.SCROLL -> scrollBy(dx, dy, t)
            Two.PINCH -> if (span > 0 && span0 > 0) {
                val f = (span / span0).toDouble()
                when (settings.pinch) {
                    PinchAction.RESIZE -> pinch(f, false)
                    PinchAction.ZOOM -> {
                        val steps = (ln(f) / ln(ZOOM_STEP)).toInt()
                        if (steps != zoomed) { router.zoom(steps - zoomed); zoomed = steps }
                    }
                    PinchAction.OFF -> {}
                }
            }
            else -> {}
        }
    }

    /** Two fingers became fewer: a pinch ends; a scroll coasts on if [fling]. */
    private fun endTwo(t: Long, fling: Boolean) {
        if (two == Two.PINCH && settings.pinch == PinchAction.RESIZE) {
            pinch(if (span0 > 0 && lastSpan > 0) (lastSpan / span0).toDouble() else 1.0, true)
        }
        if (two == Two.SCROLL && fling) startFling(t)
        two = Two.ENDED
    }

    /** Finger travel ([dx], [dy]) in phone pixels becomes wheel notches, the remainder kept. */
    private fun scrollBy(dx: Float, dy: Float, t: Long, record: Boolean = true) {
        val sx = if (axis == Axis.VERTICAL) 0f else dx
        val sy = if (axis == Axis.HORIZONTAL) 0f else dy
        if (record) {
            samples.addLast(floatArrayOf(t.toFloat(), sx, sy))
            while (samples.size > 1 && t - samples.first()[0] > VELOCITY_MS) samples.removeFirst()
        }
        // natural: fingers moving down bring what is above into view, a wheel turned back (positive)
        val dir = if (settings.naturalScroll) 1f else -1f
        val n = notch
        accY += sy * dir
        val ny = (accY / n).toInt()
        if (ny != 0) { router.scroll(ny); accY -= ny * n }
        accX += sx * dir
        val nx = (accX / n).toInt()
        if (nx != 0) { router.hscroll(nx); accX -= nx * n }
    }

    private fun resetScroll() {
        accX = 0f; accY = 0f; axis = Axis.FREE; samples.clear()
    }

    private fun startFling(t: Long) {
        if (!settings.inertia || samples.size < 2) return
        val first = samples.first()
        val dt = t - first[0]
        if (dt <= 0 || t - samples.last()[0] > STILL_MS) return       // the fingers stopped before they lifted
        var sx = 0f; var sy = 0f
        for (s in samples.drop(1)) { sx += s[1]; sy += s[2] }
        val fx = sx / dt
        val fy = sy / dt
        if (hypot(fx, fy) < FLING_MIN_DP * density) return
        vx = fx; vy = fy; flingT = t; flingUntil = t + FLING_MAX_MS
    }

    private fun stopFling() { vx = 0f; vy = 0f }

    /** A frame at [timeMs] while a scroll coasts: scrolls on, slowing down; false once it has stopped. */
    fun tick(timeMs: Long): Boolean {
        if (!animating) return false
        val dt = (timeMs - flingT).coerceAtLeast(0)
        flingT = timeMs
        if (dt == 0L) return true
        val decay = exp(-dt / FLING_TAU_MS).toFloat()
        // the distance covered while the speed fell from v to v·decay
        val k = (FLING_TAU_MS * (1 - decay)).toFloat()
        scrollBy(vx * k, vy * k, timeMs, record = false)
        vx *= decay; vy *= decay
        if (hypot(vx, vy) < FLING_STOP_DP * density || timeMs >= flingUntil) stopFling()
        return animating
    }

    /** A finger is held still, long enough that lifting it right-clicks (the view gives a buzz). */
    fun holding(timeMs: Long): Boolean =
        settings.holdRightClick && maxFingers == 1 && !dragging && !edgeScrolling && travel < slop && timeMs - downAt >= HOLD_MS

    /** The last finger lifted. */
    fun up(timeMs: Long) {
        val dur = timeMs - downAt
        val tap = travel < slop
        when {
            maxFingers >= 3 -> if (tap && !threeDone && dur <= THREE_TAP_MS) act(settings.threeTap)
            maxFingers == 2 -> {
                if (tap && !pinched && dur <= TAP_MS) router.click(3)
                if (two != Two.ENDED) endTwo(timeMs, fling = true)
            }
            dragging -> router.button(1, false)
            edgeScrolling -> startFling(timeMs)
            maxFingers == 1 && tap && dur <= TAP_MS -> {
                // a tap; touching again soon after drags (or, tapped again, double-clicks)
                router.click(1); lastTapUp = timeMs; maxFingers = 0; return
            }
            maxFingers == 1 && tap && holding(timeMs) -> router.click(3)
        }
        dragging = false
        lastTapUp = -1
        maxFingers = 0
    }

    private fun act(a: TrackpadAction) {
        when (a) {
            TrackpadAction.NONE -> {}
            TrackpadAction.MIDDLE_CLICK -> router.click(2)
            else -> action(a)
        }
    }

    companion object {
        /** Movement under which lifting the fingers is a tap. */
        const val SLOP_DP = 9f
        const val TAP_MS = 250L
        const val THREE_TAP_MS = 350L
        /** From a tap's lift to the next touch, for that touch to drag. */
        const val DOUBLE_TAP_MS = 300L
        const val HOLD_MS = 500L
        /** Two-finger travel per wheel notch at scroll speed 1. */
        const val NOTCH_DP = 18f
        /** Three-finger travel that swipes. */
        const val SWIPE_DP = 57f
        /** The edge scroll strip's width. */
        const val STRIP_DP = 32f
        /** A scroll that starts this much more along one axis than the other stays on it. */
        const val AXIS_LOCK = 2f
        /** A two-finger movement is a pinch when the span changes by at least this share of the centroid's travel. */
        const val PINCH_SHARE = 0.6f
        const val ZOOM_STEP = 1.25
        const val ACCEL_BASE = 0.6f
        const val ACCEL_GAIN = 1.2f
        const val ACCEL_MAX = 3f
        const val VELOCITY_MS = 80L
        /** Fingers still for this long before they lift: no coasting. */
        const val STILL_MS = 50L
        const val FLING_MIN_DP = 0.3f
        const val FLING_STOP_DP = 0.02f
        const val FLING_TAU_MS = 325.0
        const val FLING_MAX_MS = 4000L
    }
}
