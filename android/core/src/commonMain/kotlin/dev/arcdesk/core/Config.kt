// ArcDesk configuration: same JSON as desktop (~/.config/arcdesk/config.json, arcdesk/config.py).
// Unknown keys are kept out of the way (ignored), so desktop and Android can share one file.
package dev.arcdesk.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ScreenConfig(
    val name: String = "Screen 1",
    val source: String = "virtual",
    @SerialName("width_px") val widthPx: Int = 1920,
    @SerialName("height_px") val heightPx: Int = 1080,
    val hidpi: Boolean = false,
    val refresh: Int = 60,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val roll: Double = 0.0,
    val distance: Double = 1.6,
    val width: Double = 1.0,
    val curvature: Double = 0.0,
    val opacity: Double = 1.0,
    val enabled: Boolean = true,
) {
    val height get() = width * heightPx / widthPx

    /** Model matrix: rotate into place, then push out to [distance] (renderer.py ScreenView.model). */
    fun model(): Mat4 = Quat.fromYawPitchRoll(rad(-yaw), rad(pitch), rad(roll)).toMat4() * Mat4.translate(0.0, 0.0, -distance)
}

@Serializable
data class Config(
    val tracker: String = "auto",
    @SerialName("imu_axes") val imuAxes: String = "",
    @SerialName("worn_threshold") val wornThreshold: Double = 0.0,
    @SerialName("fov_diagonal") val fovDiagonal: Double = 46.0,
    val mode: String = "anchored",
    @SerialName("follow_threshold") val followThreshold: Double = 18.0,
    @SerialName("follow_speed") val followSpeed: Double = 2.5,
    @SerialName("recenter_pitch") val recenterPitch: Boolean = true,
    @SerialName("predict_ms") val predictMs: Double = 16.0,
    @SerialName("jitter_deg") val jitterDeg: Double = 0.03,
    val sharpen: Double = 0.2,
    val stereo: Boolean = false,
    @SerialName("ipd_mm") val ipdMm: Double = 63.0,
    val buttons: Map<String, String> = mapOf("button" to "recenter", "wheel_double" to "mode"),
    val screens: List<ScreenConfig> = listOf(ScreenConfig()),
) {
    fun poseSettings() = PoseSettings(Mode.of(mode), followThreshold, followSpeed, recenterPitch, predictMs, jitterDeg)

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
        fun fromJson(s: String): Config = json.decodeFromString(serializer(), s)

        val PRESETS: Map<String, List<ScreenConfig>> = mapOf(
            "single" to listOf(ScreenConfig("Main")),
            "big" to listOf(ScreenConfig("Cinema", width = 2.6, distance = 2.6, curvature = 0.3)),
            "ultrawide" to listOf(ScreenConfig("Ultrawide", widthPx = 3840, width = 2.4, distance = 1.5, curvature = 1.0)),
            "triple" to listOf(ScreenConfig("Left", yaw = -38.0), ScreenConfig("Center"), ScreenConfig("Right", yaw = 38.0)),
            "stack" to listOf(ScreenConfig("Top", pitch = 17.0, distance = 1.7), ScreenConfig("Bottom", pitch = -15.0)),
        )
    }
}

/** Screen geometry: a port of arcdesk/render/gl.py screen_mesh. */
object Geometry {
    /**
     * Triangle-strip vertices (x, y, z, u, v) for a screen centred at the origin, facing +z.
     * curvature c in [0, 1]: cylinder radius = distance / c; arc length is preserved.
     */
    fun screenMesh(width: Double, height: Double, curvature: Double, distance: Double, segments: Int = 64): FloatArray {
        val c = curvature.coerceIn(0.0, 1.0)
        val segs = if (c > 1e-3) segments else 1
        val radius = if (c > 1e-3) distance / c else 0.0
        val out = FloatArray((segs + 1) * 2 * 5)
        var o = 0
        for (i in 0..segs) {
            val u = i.toDouble() / segs
            val s = (u - 0.5) * width
            val x: Double
            val z: Double
            if (radius != 0.0) {
                val phi = s / radius
                x = radius * kotlin.math.sin(phi); z = radius * (1 - kotlin.math.cos(phi))
            } else {
                x = s; z = 0.0
            }
            for ((y, v) in listOf(-height / 2 to 1.0, height / 2 to 0.0)) {
                out[o++] = x.toFloat(); out[o++] = y.toFloat(); out[o++] = z.toFloat(); out[o++] = u.toFloat(); out[o++] = v.toFloat()
            }
        }
        return out
    }
}

/** Remote-resolution helpers for VNC screens (index R§8.5). */
object Resolution {
    /** Pixels per degree the glasses resolve: about 1920 px across ~40 deg, so ~48 px/deg. */
    const val GLASSES_PX_PER_DEG = 48.0

    /** Angular width (degrees) of a flat screen [width] metres wide at [distance] metres. */
    fun angularWidthDeg(width: Double, distance: Double) = deg(2 * kotlin.math.atan(width / (2 * distance)))

    /**
     * The remote framebuffer size worth asking for: as many pixels as the glasses can show across the
     * screen's angular size, rounded to a multiple of 8, clamped to [minW, maxW], keeping [aspect].
     */
    fun ideal(width: Double, distance: Double, aspect: Double = 16.0 / 9.0,
              pxPerDeg: Double = GLASSES_PX_PER_DEG, minW: Int = 640, maxW: Int = 7680): Pair<Int, Int> {
        val w = (angularWidthDeg(width, distance) * pxPerDeg).coerceIn(minW.toDouble(), maxW.toDouble())
        val wi = (kotlin.math.round(w / 8) * 8).toInt()
        val hi = (kotlin.math.round(wi / aspect / 8) * 8).toInt()
        return Pair(wi, hi)
    }
}
