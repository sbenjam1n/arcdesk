package dev.arcdesk.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin

/** A number the control panel edits with a slider, between [min] and [max] in steps of [step]. */
data class Slider(val key: String, val label: String, val min: Double, val max: Double, val step: Double) {
    /** How many steps the slider has. */
    val steps: Int get() = round((max - min) / step).toInt()

    /** [v] clamped to the range and rounded to a step. */
    fun snap(v: Double): Double = (min + round((v.coerceIn(min, max) - min) / step) * step).let { round(it * 1e6) / 1e6 }

    fun valueAt(stepIndex: Int): Double = snap(min + stepIndex * step)
    fun stepOf(v: Double): Int = round((v.coerceIn(min, max) - min) / step).toInt()

    /** The value as the panel shows it: as many decimals as the step has. */
    fun format(v: Double): String {
        val decimals = when {
            step >= 1 -> 0
            step >= 0.1 -> 1
            step >= 0.01 -> 2
            else -> 3
        }
        var m = 1.0
        repeat(decimals) { m *= 10 }
        val r = round(v * m) / m
        if (decimals == 0) return r.toLong().toString()
        val neg = r < 0
        val whole = abs(r).toLong()
        val frac = round((abs(r) - whole) * m).toLong().toString().padStart(decimals, '0')
        return (if (neg) "-" else "") + "$whole.$frac"
    }
}

/**
 * The phone's control panel (execution plan 5.9, index R§16): the fields it edits, as the desktop
 * panel (`arcdesk/control/panel.html`) edits them, with the same ranges.
 */
object Panel {
    /** Every number a screen has (index R§17). With [ScreenConfig.enabled], all of a screen's fields. */
    val SCREEN = listOf(
        Slider("yaw", "Yaw °", -90.0, 90.0, 0.5),
        Slider("pitch", "Pitch °", -60.0, 60.0, 0.5),
        Slider("roll", "Roll °", -30.0, 30.0, 0.5),
        Slider("distance", "Distance m", 0.4, 6.0, 0.01),
        Slider("width", "Width m", 0.2, 6.0, 0.01),
        Slider("curvature", "Curvature", 0.0, 1.0, 0.01),
        Slider("opacity", "Opacity", 0.1, 1.0, 0.01),
    )

    /** Tracking and optics (index R§17), with the desktop panel's extras (follow speed, sharpen). */
    val GLOBAL = listOf(
        Slider("fov_diagonal", "FOV diag °", 30.0, 70.0, 0.5),
        Slider("predict_ms", "Predict ms", 0.0, 50.0, 1.0),
        Slider("follow_threshold", "Follow at °", 3.0, 60.0, 1.0),
        Slider("follow_speed", "Follow speed", 0.3, 10.0, 0.1),
        Slider("jitter_deg", "Jitter °", 0.0, 0.3, 0.005),
        Slider("sharpen", "Sharpen", 0.0, 1.0, 0.05),
        Slider("ipd_mm", "IPD mm", 50.0, 80.0, 0.5),
    )

    val MODES = listOf("anchored", "follow", "locked")

    /** Remote resolutions offered for a screen, as the desktop panel offers them. */
    val RESOLUTIONS = listOf(
        1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 1080, 3440 to 1440, 5120 to 1440, 3840 to 2160, 1080 to 1920,
    )

    fun get(sc: ScreenConfig, key: String): Double = when (key) {
        "yaw" -> sc.yaw
        "pitch" -> sc.pitch
        "roll" -> sc.roll
        "distance" -> sc.distance
        "width" -> sc.width
        "curvature" -> sc.curvature
        "opacity" -> sc.opacity
        else -> throw IllegalArgumentException("no screen field \"$key\"")
    }

    /** The screen with [key] set to [v], snapped to its slider. */
    fun set(sc: ScreenConfig, key: String, v: Double): ScreenConfig {
        val x = slider(SCREEN, key).snap(v)
        return when (key) {
            "yaw" -> sc.copy(yaw = x)
            "pitch" -> sc.copy(pitch = x)
            "roll" -> sc.copy(roll = x)
            "distance" -> sc.copy(distance = x)
            "width" -> sc.copy(width = x)
            "curvature" -> sc.copy(curvature = x)
            else -> sc.copy(opacity = x)
        }
    }

    fun get(cfg: Config, key: String): Double = when (key) {
        "fov_diagonal" -> cfg.fovDiagonal
        "predict_ms" -> cfg.predictMs
        "follow_threshold" -> cfg.followThreshold
        "follow_speed" -> cfg.followSpeed
        "jitter_deg" -> cfg.jitterDeg
        "sharpen" -> cfg.sharpen
        "ipd_mm" -> cfg.ipdMm
        else -> throw IllegalArgumentException("no setting \"$key\"")
    }

    fun set(cfg: Config, key: String, v: Double): Config {
        val x = slider(GLOBAL, key).snap(v)
        return when (key) {
            "fov_diagonal" -> cfg.copy(fovDiagonal = x)
            "predict_ms" -> cfg.copy(predictMs = x)
            "follow_threshold" -> cfg.copy(followThreshold = x)
            "follow_speed" -> cfg.copy(followSpeed = x)
            "jitter_deg" -> cfg.copy(jitterDeg = x)
            "sharpen" -> cfg.copy(sharpen = x)
            else -> cfg.copy(ipdMm = x)
        }
    }

    private fun slider(list: List<Slider>, key: String) =
        list.firstOrNull { it.key == key } ?: throw IllegalArgumentException("no slider \"$key\"")

    /** A screen added after [last], as the desktop panel adds one: 38° to its right. */
    fun newScreen(existing: List<ScreenConfig>): ScreenConfig {
        val last = existing.lastOrNull()
        return ScreenConfig(name = "Screen ${existing.size + 1}", yaw = (last?.yaw?.plus(38.0) ?: 0.0).coerceIn(-90.0, 90.0))
    }

    /** The config with [preset]'s screens (see [Config.PRESETS]). */
    fun preset(cfg: Config, preset: String): Config =
        cfg.copy(screens = Config.PRESETS[preset] ?: throw IllegalArgumentException("no preset \"$preset\""))
}

/** What applying a new config to a running app takes, the least first. */
enum class ConfigChange {
    /** Nothing changed. */
    NONE,
    /** Only placement, looks and tracking: the renderer and pose take it on the next frame. */
    LIVE,
    /** The set of screens, their pixels or what they show changed: the screens are rebuilt, connections kept. */
    SCREENS,
    /** Hosts or the screens' sources changed: connections to VNC and SSH hosts, web pages, PDFs and videos are remade too. */
    CONNECTIONS;

    companion object {
        fun of(old: Config, new: Config): ConfigChange = when {
            old == new -> NONE
            old.hosts != new.hosts || remote(old) != remote(new) -> CONNECTIONS
            old.screens.size != new.screens.size || old.tracker != new.tracker ||
                old.screens.zip(new.screens).any { (a, b) ->
                    a.widthPx != b.widthPx || a.heightPx != b.heightPx || a.name != b.name || a.source != b.source
                } -> SCREENS
            else -> LIVE
        }

        /**
         * The screens that connect somewhere, by index (connections are kept per screen index), with
         * their pixels: a VNC server is asked for its screens' sizes when the connection opens.
         */
        private fun remote(cfg: Config) = cfg.screens.mapIndexedNotNull { i, sc ->
            sc.sourceSpec.takeIf { it is Source.Vnc || it is Source.Ssh || it is Source.Web || it is Source.Pdf || it is Source.Video }?.let { listOf(i, sc.source, sc.widthPx, sc.heightPx) }
        }
    }
}

/**
 * The room seen from above (execution plan 5.9), as the desktop panel draws it: the viewer at the
 * bottom centre of a [width]×[height] map, looking up the page, [metres] metres of room above
 * them, screens as lines (arcs when curved). Positive yaw is to the right. A screen dragged to a
 * point faces the viewer from there, and keeps its apparent size as it moves nearer or further.
 */
class RoomMap(val width: Double, val height: Double, val bottom: Double = 40.0, metres: Double = 4.2) {
    /** Map pixels per metre. */
    val scale = height / metres
    val originX get() = width / 2
    val originY get() = height - bottom

    fun toPx(x: Double, z: Double): Pair<Double, Double> = (originX + x * scale) to (originY + z * scale)
    fun fromPx(px: Double, py: Double): Pair<Double, Double> = ((px - originX) / scale) to ((py - originY) / scale)

    /** The screen's line from above, in room metres (x right, z towards the viewer), [n] segments. */
    fun points(sc: ScreenConfig, n: Int = 24): List<Pair<Double, Double>> {
        val c = sc.curvature.coerceIn(0.0, 1.0)
        val r = if (c > 1e-3) sc.distance / c else 0.0
        val yaw = sc.yaw * PI / 180
        return (0..n).map { i ->
            val u = (i.toDouble() / n - 0.5) * sc.width
            var x: Double
            var z: Double
            if (r != 0.0) {
                val p = u / r
                x = r * sin(p); z = r * (1 - cos(p))
            } else {
                x = u; z = 0.0
            }
            z -= sc.distance
            (x * cos(yaw) - z * sin(yaw)) to (x * sin(yaw) + z * cos(yaw))
        }
    }

    /** The middle of the screen's line, in map pixels: where to grab it. */
    fun handle(sc: ScreenConfig): Pair<Double, Double> = points(sc).let { it[it.size / 2] }.let { (x, z) -> toPx(x, z) }

    /** The enabled-or-not screen whose line passes within [radius] pixels of the point, the nearest; or null. */
    fun pick(screens: List<ScreenConfig>, px: Double, py: Double, radius: Double = 18.0): Int? {
        var best: Int? = null
        var bd = radius
        screens.forEachIndexed { i, sc ->
            for ((x, z) in points(sc)) {
                val (sx, sy) = toPx(x, z)
                val d = hypot(sx - px, sy - py)
                if (d < bd) { bd = d; best = i }
            }
        }
        return best
    }

    /**
     * The screen moved so its middle is at the map point, as the desktop panel moves it: yaw to half
     * a degree, the distance from [NEAR] to [FAR] m, and the width in proportion to the distance, so
     * the screen keeps its apparent size wherever it goes. The width has no limits of its own: one
     * at the slider's 0.2 m let a narrow screen (a phone's) stop shrinking on the way in and grow on
     * the glasses instead. Past [NEAR] the screen only turns about the viewer, along the ring drawn there.
     */
    fun drag(sc: ScreenConfig, px: Double, py: Double): ScreenConfig {
        val (x, z) = fromPx(px, py)
        val dist = round(hypot(x, z).coerceIn(NEAR, FAR) * 100) / 100
        val yaw = (round(atan2(x, -z) * 180 / PI * 2) / 2).coerceIn(-90.0, 90.0)
        val width = sc.width * dist / sc.distance
        return sc.copy(yaw = yaw, distance = dist, width = round(width * 1000) / 1000)
    }

    companion object {
        /** The nearest and furthest a drag puts a screen, metres: the distance slider's range. */
        const val NEAR = 0.4
        const val FAR = 6.0
    }

    /** The screen [factor] times as wide (a pinch). */
    fun resize(sc: ScreenConfig, factor: Double): ScreenConfig = sc.copy(width = round((sc.width * factor).coerceIn(0.2, 6.0) * 100) / 100)
}
