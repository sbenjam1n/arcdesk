package dev.arcdesk.app.input

import org.json.JSONObject

/** What a three-finger swipe up or down, or a three-finger tap, does. */
enum class TrackpadAction(val label: String) {
    NONE("Nothing"),
    SHOW_KEYBOARD("Show keyboard"),
    HIDE_KEYBOARD("Hide keyboard"),
    TOGGLE_KEYBOARD("Keyboard on/off"),
    MIDDLE_CLICK("Middle click"),
    RECENTER("Recenter"),
    LOCK_FOCUS("Lock focus"),
    LOOK("Look round"),
}

/** Where a one-finger scroll strip runs: for one-handed use, scrolling with the thumb alone. */
enum class EdgeScroll(val label: String) { OFF("Off"), RIGHT("Right edge"), LEFT("Left edge") }

/** What a two-finger pinch does: resize the screen in view, zoom its content (Ctrl+wheel), or nothing. */
enum class PinchAction(val label: String) { RESIZE("Resize screen"), ZOOM("Zoom content"), OFF("Off") }

/**
 * The trackpad's settings (execution plan 9.6), kept on the phone. The defaults keep what the
 * trackpad did before they existed: speed 2, natural scrolling, three fingers across move focus.
 */
data class TrackpadSettings(
    /** Screen pixels per phone pixel. */
    val pointerSpeed: Double = 2.0,
    /** Faster finger movements move the pointer further than slow ones. */
    val acceleration: Boolean = false,
    /** Wheel notches per [TrackpadGestures.NOTCH_DP] of finger travel. */
    val scrollSpeed: Double = 1.0,
    /** The content follows the fingers, as on a phone; off, it moves the other way, as a wheel. */
    val naturalScroll: Boolean = true,
    /** A scroll keeps going after the fingers lift, slowing down. */
    val inertia: Boolean = true,
    /** Tap, then touch again and move: drags with the button held. */
    val tapDrag: Boolean = true,
    /** Press and hold, then lift: a right click (one-handed, no second finger). */
    val holdRightClick: Boolean = true,
    val edgeScroll: EdgeScroll = EdgeScroll.RIGHT,
    val pinch: PinchAction = PinchAction.RESIZE,
    val threeUp: TrackpadAction = TrackpadAction.SHOW_KEYBOARD,
    val threeDown: TrackpadAction = TrackpadAction.HIDE_KEYBOARD,
    val threeTap: TrackpadAction = TrackpadAction.MIDDLE_CLICK,
) {
    fun toJson(): String = JSONObject()
        .put("pointerSpeed", pointerSpeed).put("acceleration", acceleration)
        .put("scrollSpeed", scrollSpeed).put("naturalScroll", naturalScroll).put("inertia", inertia)
        .put("tapDrag", tapDrag).put("holdRightClick", holdRightClick)
        .put("edgeScroll", edgeScroll.name).put("pinch", pinch.name)
        .put("threeUp", threeUp.name).put("threeDown", threeDown.name).put("threeTap", threeTap.name)
        .toString()

    companion object {
        val POINTER_SPEED = 0.5..6.0
        val SCROLL_SPEED = 0.25..4.0

        /** Settings saved by [toJson]; anything missing or unknown keeps its default. */
        fun fromJson(s: String?): TrackpadSettings {
            val d = TrackpadSettings()
            val o = try { JSONObject(s ?: return d) } catch (_: Exception) { return d }
            fun num(k: String, v: Double, r: ClosedFloatingPointRange<Double>) = o.optDouble(k, v).takeIf { !it.isNaN() }?.coerceIn(r) ?: v
            fun <E : Enum<E>> pick(k: String, v: E, all: Array<E>) = all.firstOrNull { it.name == o.optString(k) } ?: v
            return TrackpadSettings(
                pointerSpeed = num("pointerSpeed", d.pointerSpeed, POINTER_SPEED),
                acceleration = o.optBoolean("acceleration", d.acceleration),
                scrollSpeed = num("scrollSpeed", d.scrollSpeed, SCROLL_SPEED),
                naturalScroll = o.optBoolean("naturalScroll", d.naturalScroll),
                inertia = o.optBoolean("inertia", d.inertia),
                tapDrag = o.optBoolean("tapDrag", d.tapDrag),
                holdRightClick = o.optBoolean("holdRightClick", d.holdRightClick),
                edgeScroll = pick("edgeScroll", d.edgeScroll, EdgeScroll.values()),
                pinch = pick("pinch", d.pinch, PinchAction.values()),
                threeUp = pick("threeUp", d.threeUp, TrackpadAction.values()),
                threeDown = pick("threeDown", d.threeDown, TrackpadAction.values()),
                threeTap = pick("threeTap", d.threeTap, TrackpadAction.values()),
            )
        }
    }
}
