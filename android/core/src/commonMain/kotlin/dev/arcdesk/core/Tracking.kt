// Pluggable head trackers (decisions D11/D12): every source of head motion, from the glasses'
// own IMU to a clip-on sensor or the phone camera, implements HeadTracker and reports in the
// shared body frame (x right, y up, z towards the face), so fusion and pose never care which.
package dev.arcdesk.core

/** What a tracker can measure. */
enum class Capability { IMU, ORIENTATION, POSITION }

sealed interface TrackerOutput {
    data class Imu(val sample: ImuSample) : TrackerOutput
    data class Orientation(val q: Quat, val confidence: Double, val tHost: Double) : TrackerOutput
    data class Position(val p: Vec3, val confidence: Double, val tHost: Double) : TrackerOutput
    data class Event(val name: String, val detail: Map<String, String> = emptyMap()) : TrackerOutput
}

interface HeadTracker {
    /** Short id, e.g. "rayneo", "xreal", "ble-clip", "camera", "bridge", "replay". */
    val id: String
    /** The fallback-ladder rung this tracker implements (L0..L7, index section 26). */
    val level: String
    val capabilities: Set<Capability>
    val connected: Boolean
    fun start(sink: (TrackerOutput) -> Unit)
    fun stop()
}

/** Axis remap, as in arcdesk/devices/base.py: "x,y,z", "-y,x,z", ... */
class AxisMap private constructor(private val idx: IntArray, private val sign: DoubleArray) {
    fun apply(v: Vec3) = Vec3(v[idx[0]] * sign[0], v[idx[1]] * sign[1], v[idx[2]] * sign[2])
    fun apply(s: ImuSample) = s.copy(gyro = apply(s.gyro), accel = apply(s.accel))

    companion object {
        val IDENTITY = parse("x,y,z")

        fun parse(spec: String): AxisMap {
            val parts = spec.replace(" ", "").split(",")
            require(parts.size == 3) { "bad axis spec '$spec'" }
            val idx = IntArray(3)
            val sign = DoubleArray(3)
            parts.forEachIndexed { i, p ->
                sign[i] = if (p.startsWith("-")) -1.0 else 1.0
                val n = p.trimStart('+', '-')
                require(n.length == 1 && n[0] in "xyz") { "bad axis spec '$spec'" }
                idx[i] = "xyz".indexOf(n)
            }
            require(idx.sorted() == listOf(0, 1, 2)) { "bad axis spec '$spec'" }
            return AxisMap(idx, sign)
        }
    }
}

/** Replays an ADIM recording through any sink (tests, demo mode, the emulator without a bridge). */
class ReplayTracker(private val samples: List<ImuSample>) : HeadTracker {
    override val id = "replay"
    override val level = "L7"
    override val capabilities = setOf(Capability.IMU)
    override var connected = false
        private set

    /** Pushes every sample immediately (callers pace it if they need real time). */
    override fun start(sink: (TrackerOutput) -> Unit) {
        connected = true
        sink(TrackerOutput.Event("connected", mapOf("samples" to samples.size.toString())))
        for (s in samples) sink(TrackerOutput.Imu(s))
        connected = false
    }

    override fun stop() { connected = false }
}

/** Result of the two-pose axis calibration (`arcdesk calibrate`). */
data class AxisCalibration(
    val spec: String,
    val upAxis: String,
    val towardsFaceAxis: String,
    val tiltDeg: Double,
    val gyroPitchDeg: Double? = null,
    val gyroConsistent: Boolean? = null,
)

/**
 * Work out the IMU axis remap from two still poses: a port of axes_from_poses in arcdesk/__main__.py.
 * [upLevel]: mean accelerometer (raw axes) looking straight ahead; [upDown]: looking down 30-60 deg;
 * [gyroPitchIntegral]: integrated raw gyro while moving between them (optional consistency check).
 */
fun axesFromPoses(upLevel: Vec3, upDown: Vec3, gyroPitchIntegral: Vec3? = null): AxisCalibration {
    fun argmaxAbs(v: Vec3) = (0 until 3).maxBy { kotlin.math.abs(v[it]) }
    fun unit(i: Int, sign: Double) = Vec3(if (i == 0) sign else 0.0, if (i == 1) sign else 0.0, if (i == 2) sign else 0.0)
    fun specOf(v: Vec3): String { val i = argmaxAbs(v); return (if (v[i] < 0) "-" else "") + "xyz"[i] }
    val iy = argmaxAbs(upLevel)
    val ey = unit(iy, kotlin.math.sign(upLevel[iy]))
    val d = upDown - upLevel
    val dz = Vec3(if (iy == 0) 0.0 else d.x, if (iy == 1) 0.0 else d.y, if (iy == 2) 0.0 else d.z)
    val iz = argmaxAbs(dz)
    val ez = unit(iz, kotlin.math.sign(dz[iz]))          // looking down tips gravity towards the face (+z)
    val ex = ey.cross(ez)
    val spec = listOf(ex, ey, ez).joinToString(",") { specOf(it) }
    val cos = (upLevel.dot(upDown) / (upLevel.norm() * upDown.norm())).coerceIn(-1.0, 1.0)
    val tilt = kotlin.math.round(deg(kotlin.math.acos(cos)) * 10) / 10
    var gp: Double? = null
    var ok: Boolean? = null
    if (gyroPitchIntegral != null) {
        val gx = gyroPitchIntegral.dot(ex)                 // pitch-down is negative about +x
        gp = kotlin.math.round(deg(gx) * 10) / 10
        ok = gx < 0 && kotlin.math.abs(kotlin.math.abs(deg(gx)) - tilt) < maxOf(10.0, 0.4 * tilt)
    }
    return AxisCalibration(spec, specOf(ey), specOf(ez), tilt, gp, ok)
}
