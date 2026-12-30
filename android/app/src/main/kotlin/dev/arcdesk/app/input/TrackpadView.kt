package dev.arcdesk.app.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import dev.arcdesk.core.PanView
import kotlin.math.hypot

/**
 * The phone's trackpad area (execution plan 5.8, 9.6): touches go through [TrackpadGestures] to the
 * focused screen. With the pointer captured ([requestPointerCapture]), a mouse's relative motion,
 * buttons and wheel go there directly, and moving past a screen's edge reaches the next screen.
 * [router] and [pan] are looked up on every event: the service may come and go. In look mode
 * ([looking]) one finger turns the view, [pan], instead of moving the pointer (L7, plan 12.5).
 * Three-finger swipes and taps that the settings give an action reach [action]; a resizing pinch,
 * [pinch]. A coasting scroll is run each display frame.
 */
@SuppressLint("ViewConstructor")
class TrackpadView(
    context: Context,
    private val router: () -> InputRouter?,
    private val pan: () -> PanView? = { null },
    private val action: (TrackpadAction) -> Unit = {},
    private val pinch: (factor: Double, done: Boolean) -> Unit = { _, _ -> },
) : View(context) {
    private var gestures: TrackpadGestures? = null
    private var gesturesFor: InputRouter? = null
    private var mouseButtons = 0
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 14 * resources.displayMetrics.density; textAlign = Paint.Align.CENTER }
    var label = "trackpad"
        set(v) { field = v; invalidate() }
    var looking = false
        set(v) { field = v; gestures?.looking = v }
    var settings = TrackpadSettings()
        set(v) { field = v; gestures?.settings = v; invalidate() }
    private val strip = Paint().apply { color = Color.rgb(0x2C, 0x32, 0x3A) }
    private val coast = object : Runnable {
        override fun run() { if (gestures?.tick(SystemClock.uptimeMillis()) == true) postOnAnimation(this) }
    }
    private val hold = Runnable { if (gestures?.holding(SystemClock.uptimeMillis()) == true) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    init {
        tag = "input.trackpad"
        isFocusable = true
        // focus in touch mode too: "Capture mouse" focuses it after a tap, and captured events go to the focused view
        isFocusableInTouchMode = true
        contentDescription = context.getString(dev.arcdesk.app.R.string.trackpad_description)
        setBackgroundColor(Color.rgb(0x20, 0x24, 0x28))
    }

    private fun gestures(): TrackpadGestures? {
        val r = router() ?: return null
        if (r !== gesturesFor) {
            val density = resources.displayMetrics.density
            gestures = TrackpadGestures(
                r, settings, density,
                look = { dx, dy -> pan()?.drag((dx / density).toDouble(), (dy / density).toDouble()) },
                action = action, pinch = pinch,
            ).also { it.looking = looking; it.width = width.toFloat() }
            gesturesFor = r
        }
        return gestures
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        gestures?.width = w.toFloat()
    }

    /** The fingers down (but [skip]), their centroid, and their mean distance from it. */
    private class Touch(val n: Int, val x: Float, val y: Float, val span: Float)

    private fun touch(e: MotionEvent, skip: Int = -1): Touch {
        var n = 0; var x = 0f; var y = 0f
        for (i in 0 until e.pointerCount) if (i != skip) { n++; x += e.getX(i); y += e.getY(i) }
        if (n == 0) return Touch(0, 0f, 0f, 0f)
        x /= n; y /= n
        var d = 0f
        for (i in 0 until e.pointerCount) if (i != skip) d += hypot(e.getX(i) - x, e.getY(i) - y)
        return Touch(n, x, y, d / n)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val g = gestures() ?: return true
        val t = e.eventTime
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(coast)
                g.down(e.x, e.y, t)
                removeCallbacks(hold)
                if (settings.holdRightClick) postDelayed(hold, TrackpadGestures.HOLD_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> touch(e).let { g.fingers(it.n, it.x, it.y, it.span, t) }
            MotionEvent.ACTION_POINTER_UP -> touch(e, e.actionIndex).let { g.fingers(it.n, it.x, it.y, it.span, t) }
            MotionEvent.ACTION_MOVE -> touch(e).let { g.move(it.n, it.x, it.y, it.span, t) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                g.up(t)
            }
        }
        if (g.animating) { removeCallbacks(coast); postOnAnimation(coast) }
        return true
    }

    /** A mouse's wheel over the trackpad, without capturing the mouse, scrolls the focused screen too. */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            val r = router() ?: return false
            e.getAxisValue(MotionEvent.AXIS_VSCROLL).toInt().takeIf { it != 0 }?.let { r.scroll(it) }
            e.getAxisValue(MotionEvent.AXIS_HSCROLL).toInt().takeIf { it != 0 }?.let { r.hscroll(-it) }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    override fun onCapturedPointerEvent(e: MotionEvent): Boolean {
        val r = router() ?: return false
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) && !e.isFromSource(InputDevice.SOURCE_TOUCHPAD)) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> r.pointerBy(e.x, e.y)
            MotionEvent.ACTION_SCROLL -> {
                e.getAxisValue(MotionEvent.AXIS_VSCROLL).toInt().takeIf { it != 0 }?.let { r.scroll(it) }
                e.getAxisValue(MotionEvent.AXIS_HSCROLL).toInt().takeIf { it != 0 }?.let { r.hscroll(-it) }
            }
        }
        // buttons: press and release each that changed (primary, tertiary, secondary)
        val now = e.buttonState
        for ((mask, button) in listOf(MotionEvent.BUTTON_PRIMARY to 1, MotionEvent.BUTTON_TERTIARY to 2, MotionEvent.BUTTON_SECONDARY to 3)) {
            if ((now xor mouseButtons) and mask != 0) r.button(button, now and mask != 0)
        }
        mouseButtons = now
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // the one-finger scroll strip, so the thumb can find it
        val sw = TrackpadGestures.STRIP_DP * resources.displayMetrics.density
        when (settings.edgeScroll) {
            EdgeScroll.RIGHT -> canvas.drawRect(width - sw, 0f, width.toFloat(), height.toFloat(), strip)
            EdgeScroll.LEFT -> canvas.drawRect(0f, 0f, sw, height.toFloat(), strip)
            EdgeScroll.OFF -> {}
        }
        canvas.drawText(label, width / 2f, height / 2f, hint)
    }
}
