package dev.arcdesk.core

import kotlin.math.abs
import kotlin.math.acos

/**
 * Where the gaze (the view's forward direction) meets a screen: [offDeg], how far it is from the
 * screen in degrees (0 when it falls on it), and the point it meets the screen's plane, [u] across
 * and [v] down, 0..1 on the screen (outside that range off it). Curved screens are taken as flat.
 */
data class GazeHit(val offDeg: Double, val u: Double, val v: Double) {
    val onScreen: Boolean get() = offDeg == 0.0

    companion object {
        val BEHIND = GazeHit(180.0, Double.NaN, Double.NaN)
    }
}

/** Where [view]'s gaze meets this screen; [view] is the head relative to the scene, as the renderer uses it. */
fun ScreenConfig.gazeHit(view: Quat): GazeHit {
    // the gaze in the screen's own frame, where the screen faces +z at z = -distance
    val toScreen = Quat.fromYawPitchRoll(rad(-yaw), rad(pitch), rad(roll)).conj()
    val d = toScreen.rotate(view.rotate(Vec3(0.0, 0.0, -1.0)))
    if (d.z >= -1e-9) return GazeHit.BEHIND
    val t = -distance / d.z
    val x = d.x * t
    val y = d.y * t
    val hw = width / 2
    val hh = height / 2
    val u = x / width + 0.5
    val v = 0.5 - y / height
    if (abs(x) <= hw && abs(y) <= hh) return GazeHit(0.0, u, v)
    // the nearest point of the screen, and the angle to it
    val p = Vec3(x.coerceIn(-hw, hw), y.coerceIn(-hh, hh), -distance)
    val cos = (d.dot(p) / (d.norm() * p.norm())).coerceIn(-1.0, 1.0)
    return GazeHit(deg(acos(cos)), u, v)
}

/**
 * Which screen keyboard and pointer input goes to (execution plan 5.8, index R§15, decision D8):
 * the screen nearest the centre of the view. The screen with focus keeps it until another is
 * [hysteresisDeg] nearer, so looking along the gap between two screens doesn't flicker between them.
 * [move] passes focus on by hand (a swipe on the phone, the pointer leaving a screen's edge); it
 * holds until the gaze settles on another screen. [lock] pins focus to one screen until [unlock].
 */
class GazeFocus(val hysteresisDeg: Double = 2.0) {
    /** The focused screen's index in the config, or -1 before the first [update] or with no screens. */
    var focused = -1; private set
    var locked = false; private set
    /** The screen the gaze was nearest when focus was last moved by hand; -1 when the gaze leads. */
    private var heldWhileGazeOn = -1
    /** The screen the gaze is nearest, as of the last [update]. */
    var nearest = -1; private set

    /** Updates focus for [view]; returns [focused]. Disabled screens never get focus. */
    fun update(view: Quat, screens: List<ScreenConfig>): Int {
        val off = DoubleArray(screens.size) { i -> if (screens[i].enabled) screens[i].gazeHit(view).offDeg else Double.MAX_VALUE }
        var best = -1
        for (i in off.indices) if (off[i] < Double.MAX_VALUE && (best < 0 || off[i] < off[best])) best = i
        nearest = best
        if (focused !in screens.indices || !screens[focused].enabled) { focused = best; heldWhileGazeOn = -1; return focused }
        if (locked || best < 0) return focused
        if (heldWhileGazeOn >= 0) {
            if (best == heldWhileGazeOn) return focused
            heldWhileGazeOn = -1
        }
        if (best != focused && off[best] + hysteresisDeg < off[focused]) focused = best
        return focused
    }

    /** Gives focus to [index] by hand: it holds until the gaze moves to another screen (or always, if locked). */
    fun move(index: Int) {
        focused = index
        heldWhileGazeOn = nearest
    }

    /** Pins focus to [index] (the focused screen by default). */
    fun lock(index: Int = focused) { focused = index; locked = true }

    fun unlock() { locked = false; heldWhileGazeOn = nearest }

    companion object {
        /** Enabled screens from left to right (by yaw), for moving focus to the next one. */
        fun leftToRight(screens: List<ScreenConfig>): List<Int> =
            screens.indices.filter { screens[it].enabled }.sortedBy { screens[it].yaw }

        /** The screen next to [index] in [step]'s direction (+1 right, -1 left), or -1 at the end of the row. */
        fun neighbour(screens: List<ScreenConfig>, index: Int, step: Int): Int {
            val row = leftToRight(screens)
            val at = row.indexOf(index)
            if (at < 0) return row.firstOrNull() ?: -1
            return row.getOrElse(at + step) { -1 }
        }

        /** As [neighbour], but wrapping round at the ends (a three-finger swipe). */
        fun next(screens: List<ScreenConfig>, index: Int, step: Int): Int {
            val row = leftToRight(screens)
            if (row.isEmpty()) return -1
            val at = row.indexOf(index)
            return row[((if (at < 0) 0 else at + step) % row.size + row.size) % row.size]
        }
    }
}
