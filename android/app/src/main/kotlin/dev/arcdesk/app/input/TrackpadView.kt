package dev.arcdesk.app.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import dev.arcdesk.core.PanView

/**
 * The phone's trackpad area (execution plan 5.8): touches go through [TrackpadGestures] to the
 * focused screen. With the pointer captured ([requestPointerCapture]), a mouse's relative motion,
 * buttons and wheel go there directly, and moving past a screen's edge reaches the next screen.
 * [router] and [pan] are looked up on every event: the service may come and go. In look mode
 * ([looking]) one finger turns the view, [pan], instead of moving the pointer (L7, plan 12.5).
 */
@SuppressLint("ViewConstructor")
class TrackpadView(
    context: Context,
    private val router: () -> InputRouter?,
    private val pan: () -> PanView? = { null },
) : View(context) {
    private var gestures: TrackpadGestures? = null
    private var gesturesFor: InputRouter? = null
    private var mouseButtons = 0
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 14 * resources.displayMetrics.density; textAlign = Paint.Align.CENTER }
    var label = "trackpad"
        set(v) { field = v; invalidate() }
    var looking = false
        set(v) { field = v; gestures?.looking = v }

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
            gestures = TrackpadGestures(r, look = { dx, dy -> pan()?.drag((dx / density).toDouble(), (dy / density).toDouble()) })
                .also { it.looking = looking }
            gesturesFor = r
        }
        return gestures
    }

    private fun centroid(e: MotionEvent, skip: Int = -1): Triple<Int, Float, Float> {
        var n = 0; var x = 0f; var y = 0f
        for (i in 0 until e.pointerCount) if (i != skip) { n++; x += e.getX(i); y += e.getY(i) }
        return Triple(n, if (n > 0) x / n else 0f, if (n > 0) y / n else 0f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val g = gestures() ?: return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> g.down(e.x, e.y, e.eventTime)
            MotionEvent.ACTION_POINTER_DOWN -> centroid(e).let { (n, x, y) -> g.fingers(n, x, y) }
            MotionEvent.ACTION_POINTER_UP -> centroid(e, e.actionIndex).let { (n, x, y) -> g.fingers(n, x, y) }
            MotionEvent.ACTION_MOVE -> centroid(e).let { (n, x, y) -> g.move(n, x, y) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> g.up(e.eventTime)
        }
        return true
    }

    /** A mouse's wheel over the trackpad, without capturing the mouse, scrolls the focused screen too. */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            val r = router() ?: return false
            e.getAxisValue(MotionEvent.AXIS_VSCROLL).toInt().takeIf { it != 0 }?.let { r.scroll(it) }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    override fun onCapturedPointerEvent(e: MotionEvent): Boolean {
        val r = router() ?: return false
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) && !e.isFromSource(InputDevice.SOURCE_TOUCHPAD)) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> r.pointerBy(e.x, e.y)
            MotionEvent.ACTION_SCROLL -> e.getAxisValue(MotionEvent.AXIS_VSCROLL).toInt().takeIf { it != 0 }?.let { r.scroll(it) }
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
        canvas.drawText(label, width / 2f, height / 2f, hint)
    }
}
