package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import dev.arcdesk.core.RoomMap
import dev.arcdesk.core.ScreenConfig
import kotlin.math.hypot

/**
 * The room from above (execution plan 5.9), as the desktop panel draws it: rings a metre apart, the
 * field of view where the head points, and the screens. Drag a screen to move it (it keeps its
 * apparent size), pinch to resize it, tap to pick it for the sliders.
 */
@SuppressLint("ViewConstructor")     // built in code only, never from a layout file
class RoomMapView(context: Context, private val listener: Listener) : View(context) {
    interface Listener {
        fun onSelected(index: Int)
        /** The user moved or resized the screen at [index] to [screen]. */
        fun onMoved(index: Int, screen: ScreenConfig)
    }

    var screens: List<ScreenConfig> = emptyList()
        set(v) { field = v; invalidate() }
    var selected = -1
        set(v) { field = v; invalidate() }
    /** Degrees, positive to the right. */
    var headYaw = 0.0
        set(v) { if (v != field) { field = v; invalidate() } }
    /** The glasses' horizontal field of view, degrees. */
    var fovH = 40.0
    var map = RoomMap(1.0, 1.0)
        private set
    private var dragging = -1
    /** The screen as it was when the drag began: each move starts from it, so rounding doesn't add up. */
    private var dragBase: ScreenConfig? = null
    private var pinch: Pair<Double, ScreenConfig>? = null
    private val nearDash = android.graphics.DashPathEffect(floatArrayOf(dp(3).toFloat(), dp(3).toFloat()), 0f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()

    init {
        contentDescription = context.getString(dev.arcdesk.app.R.string.room_map_description)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        map = RoomMap(w.toDouble(), h.toDouble(), bottom = dp(20).toDouble())
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Colours.MAP)
        val ox = map.originX.toFloat()
        val oy = map.originY.toFloat()
        val s = map.scale.toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1).toFloat()
        paint.color = 0xFF1B222C.toInt()
        for (r in 1..6) {
            oval.set(ox - r * s, oy - r * s, ox + r * s, oy + r * s)
            canvas.drawArc(oval, 180f, 180f, false, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xFF3B4655.toInt()
        paint.textSize = dp(11).toFloat()
        for (r in 1..4) canvas.drawText("$r m", ox + dp(3), oy - r * s - dp(3), paint)
        // the nearest a dragged screen goes: nearer, it only turns about the viewer
        val near = (RoomMap.NEAR * s).toFloat()
        paint.style = Paint.Style.STROKE
        paint.pathEffect = nearDash
        oval.set(ox - near, oy - near, ox + near, oy + near)
        canvas.drawArc(oval, 180f, 180f, false, paint)
        paint.pathEffect = null
        // where the head points
        val a0 = (headYaw - fovH / 2 - 90).toFloat()
        oval.set(ox - 4 * s, oy - 4 * s, ox + 4 * s, oy + 4 * s)
        paint.color = 0x1A4CC2FF
        canvas.drawArc(oval, a0, fovH.toFloat(), true, paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0x804CC2FF.toInt()
        canvas.drawArc(oval, a0, fovH.toFloat(), true, paint)
        // the screens
        paint.strokeCap = Paint.Cap.ROUND
        screens.forEachIndexed { i, sc ->
            val pts = map.points(sc).map { (x, z) -> map.toPx(x, z) }
            path.reset()
            pts.forEachIndexed { k, (x, y) -> if (k == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat()) }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(if (i == selected) 4 else 3).toFloat()
            paint.color = when {
                i == selected -> Colours.ACCENT
                sc.enabled -> Colours.TEXT
                else -> 0xFF4A5361.toInt()
            }
            canvas.drawPath(path, paint)
            val (mx, my) = pts[pts.size / 2]
            val dx = mx - ox
            val dy = my - oy
            val dl = hypot(dx, dy).takeIf { it > 0 } ?: 1.0
            val label = sc.name
            paint.style = Paint.Style.FILL
            paint.color = Colours.DIM
            paint.textAlign = Paint.Align.CENTER
            val off = dp(14) + paint.measureText(label) / 2 * kotlin.math.abs(dx / dl)
            canvas.drawText(label, (mx + dx / dl * off).toFloat(), (my + dy / dl * off).toFloat() + dp(4), paint)
            paint.textAlign = Paint.Align.LEFT
        }
        paint.style = Paint.Style.FILL
        paint.color = Colours.ACCENT
        canvas.drawCircle(ox, oy, dp(5).toFloat(), paint)
    }

    @SuppressLint("ClickableViewAccessibility")     // dragging has no click to perform; the sliders do the same
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = map.pick(screens, e.x.toDouble(), e.y.toDouble(), dp(24).toDouble()) ?: return false
                dragging = i
                dragBase = screens[i]
                selected = i
                listener.onSelected(i)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2 && selected in screens.indices) {
                pinch = span(e) to screens[selected]
            }
            MotionEvent.ACTION_MOVE -> {
                val p = pinch
                if (p != null && e.pointerCount >= 2) {
                    listener.onMoved(selected, map.resize(p.second, span(e) / p.first))
                } else if (dragging in screens.indices && p == null) {
                    dragBase?.let { listener.onMoved(dragging, map.drag(it, e.x.toDouble(), e.y.toDouble())) }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                pinch = null
                dragBase = screens.getOrNull(dragging)      // a drag after a pinch starts from the new size
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = -1
                dragBase = null
                pinch = null
            }
        }
        return true
    }

    private fun span(e: MotionEvent): Double = hypot((e.getX(0) - e.getX(1)).toDouble(), (e.getY(0) - e.getY(1)).toDouble()).coerceAtLeast(1.0)
}
