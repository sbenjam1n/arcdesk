// Head orientation from a 6-axis IMU: a port of arcdesk/fusion.py (keep the two in step;
// testdata/golden/*.filter.jsonl pins the behaviour, see docs/adim-format.md).
//
// Mahony-style complementary filter: gyro integration (bias-corrected), gravity correction for
// pitch/roll, gyro bias learned whenever the head is still, constant-velocity prediction.
package dev.arcdesk.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

const val G = 9.80665

/** One IMU reading. gyro rad/s, accel m/s^2, body frame (x right, y up, z towards the face). */
data class ImuSample(
    val gyro: Vec3,
    val accel: Vec3,
    val dt: Double,          // seconds since the previous sample (device clock)
    val tHost: Double,       // seconds, host clock when received
    val temperature: Double = Double.NaN,
    val proximity: Double = Double.NaN,
)

data class FilterState(
    val q: Quat = Quat.IDENTITY,         // body -> world
    val omega: Vec3 = Vec3.ZERO,         // bias-corrected gyro, body frame, rad/s
    val tHost: Double = 0.0,
    val calibrated: Boolean = false,
    val atRest: Boolean = false,
)

class OrientationFilter(
    val kp: Double = 0.6,
    val kpStartup: Double = 8.0,
    val accelGate: Double = 0.6,
    val startupSeconds: Double = 1.5,
    restGyroDps: Double = 2.0,
    val restWindowS: Double = 0.8,
    maxBiasStepDps: Double = 0.6,
    restDriftDps: Double = 0.3,
    initialBias: Vec3 = Vec3.ZERO,
) {
    private val restGyro = rad(restGyroDps)
    private val maxBiasStep = rad(maxBiasStepDps)
    private val restDrift = rad(restDriftDps)

    val bias = doubleArrayOf(initialBias.x, initialBias.y, initialBias.z)
    var biasFromRest = false
        private set
    private var q = Quat.IDENTITY
    private var initialized = false
    private var elapsed = 0.0
    private val restBuf = ArrayDeque<Vec3>()
    private var restTime = 0.0
    private var lpGyro: DoubleArray? = null

    var state = FilterState()
        private set
    var samples = 0L
        private set
    var rateHz = 0.0
        private set
    private var rateT0: Double? = null
    private var rateN = 0

    fun update(s: ImuSample) {
        val (gx, gy, gz) = Triple(s.gyro.x, s.gyro.y, s.gyro.z)
        val (ax, ay, az) = Triple(s.accel.x, s.accel.y, s.accel.z)
        val an = sqrt(ax * ax + ay * ay + az * az)
        samples++
        trackRate(s.tHost)

        if (!initialized) {
            if (an < 1e-3) return
            val upBody = Vec3(ax / an, ay / an, az / an)
            q = Quat.shortestArc(upBody, Vec3(0.0, 1.0, 0.0))
            initialized = true
            publish(s, Vec3.ZERO)
            return
        }

        var dt = s.dt
        if (!(dt >= 0.0 && dt <= 0.05)) dt = 0.002
        elapsed += dt

        learnBias(s, an, dt)

        val wx = gx - bias[0]
        val wy = gy - bias[1]
        val wz = gz - bias[2]
        val omega = Vec3(wx, wy, wz)

        var ex = 0.0
        var ey = 0.0
        var ez = 0.0
        if (an > 1e-3 && abs(an - G) < accelGate) {
            val mx = ax / an
            val my = ay / an
            val mz = az / an
            val v = q.conj().rotate(Vec3(0.0, 1.0, 0.0))
            ex = my * v.z - mz * v.y
            ey = mz * v.x - mx * v.z
            ez = mx * v.y - my * v.x
        }
        val k = if (elapsed < startupSeconds) kpStartup else kp
        val cx = wx + k * ex
        val cy = wy + k * ey
        val cz = wz + k * ez
        if (dt > 0) q = (q * Quat.fromRotvec(cx * dt, cy * dt, cz * dt)).normalized()
        publish(s, omega)
    }

    private fun publish(s: ImuSample, omega: Vec3) {
        state = FilterState(
            q = q, omega = omega, tHost = s.tHost,
            calibrated = biasFromRest || elapsed >= startupSeconds,
            atRest = restTime > 0.25,
        )
    }

    private fun trackRate(t: Double) {
        val t0 = rateT0
        if (t0 == null) {
            rateT0 = t; rateN = 0
            return
        }
        rateN++
        if (t - t0 >= 1.0) {
            rateHz = rateN / (t - t0)
            rateT0 = t; rateN = 0
        }
    }

    private fun learnBias(s: ImuSample, an: Double, dt: Double) {
        val g = doubleArrayOf(s.gyro.x, s.gyro.y, s.gyro.z)
        val lp = lpGyro ?: g.copyOf().also { lpGyro = it }
        val a = min(1.0, dt / 0.25)
        for (i in 0 until 3) lp[i] += a * (g[i] - lp[i])
        var devSq = 0.0
        for (i in 0 until 3) devSq += (g[i] - lp[i]) * (g[i] - lp[i])
        val dev = sqrt(devSq)
        var magSq = 0.0
        for (i in 0 until 3) magSq += (g[i] - bias[i]) * (g[i] - bias[i])
        val mag = sqrt(magSq)
        val still = dev < restGyro && mag < 2 * restGyro && abs(an - G) < 0.5
        if (!still) {
            restBuf.clear()
            restTime = 0.0
            return
        }
        restBuf.addLast(s.gyro)
        restTime += dt
        if (restTime < restWindowS) return
        val n = restBuf.size
        val h = n / 2
        val older = DoubleArray(3)
        val newer = DoubleArray(3)
        val mean = DoubleArray(3)
        for (i in 0 until 3) {
            var a0 = 0.0
            var a1 = 0.0
            for (k in 0 until n) if (k < h) a0 += restBuf[k][i] else a1 += restBuf[k][i]
            older[i] = a0 / h
            newer[i] = a1 / (n - h)
            mean[i] = (older[i] * h + newer[i] * (n - h)) / n
        }
        var stepSq = 0.0
        var driftSq = 0.0
        for (i in 0 until 3) {
            stepSq += (mean[i] - bias[i]) * (mean[i] - bias[i])
            driftSq += (newer[i] - older[i]) * (newer[i] - older[i])
        }
        val step = sqrt(stepSq)
        // A head at rest reads a constant (the bias): the window's halves agree. A turn slowing down or
        // speeding up, such as the end of a sweep, passes the tests above but not this one (plan 1.12).
        val drift = sqrt(driftSq)
        val first = !biasFromRest
        if (drift < restDrift && (first || step < maxBiasStep)) {
            val alpha = if (first) 1.0 else 0.3
            for (i in 0 until 3) bias[i] += alpha * (mean[i] - bias[i])
            biasFromRest = true
        }
        repeat(n / 2) { restBuf.removeFirst() }
        restTime = restWindowS / 2
    }

    /** Orientation extrapolated to host time [at] (+ [extra] seconds). */
    fun predict(at: Double, extra: Double = 0.0): Quat {
        val st = state
        val dt = if (st.tHost != 0.0) maxOf(0.0, minOf(0.1, at - st.tHost)) + extra else 0.0
        if (dt <= 0) return st.q
        val w = st.omega
        return (st.q * Quat.fromRotvec(w.x * dt, w.y * dt, w.z * dt)).normalized()
    }

    fun reset() {
        initialized = false
        elapsed = 0.0
    }
}

/** Pose modes: a port of arcdesk/pose.py. */
enum class Mode { ANCHORED, FOLLOW, LOCKED;
    val key get() = name.lowercase()
    companion object { fun of(s: String) = entries.firstOrNull { it.key == s } ?: ANCHORED }
}

class PoseSettings(
    var mode: Mode = Mode.ANCHORED,
    var followThreshold: Double = 18.0,
    var followSpeed: Double = 2.5,
    var recenterPitch: Boolean = true,
    var predictMs: Double = 16.0,
    var jitterDeg: Double = 0.03,
)

/** Something that provides the current filter state and prediction (the filter, or a fake in tests). */
interface OrientationSource {
    val state: FilterState
    fun predict(at: Double, extra: Double): Quat
}

fun OrientationFilter.asSource(): OrientationSource = object : OrientationSource {
    override val state get() = this@asSource.state
    override fun predict(at: Double, extra: Double) = this@asSource.predict(at, extra)
}

class PoseController(val settings: PoseSettings, val source: OrientationSource) {
    var ref: Quat = Quat.IDENTITY
        private set
    var following = false
        private set
    var last: Quat? = null
        private set
    private var lastT: Double? = null
    private var recenterAt: Double? = null
    var recenters = 0
        private set

    private fun level(q: Quat): Quat {
        val (yaw, pitch, _) = q.yawPitchRoll()
        return Quat.fromYawPitchRoll(yaw, if (settings.recenterPitch) pitch else 0.0, 0.0)
    }

    /** Recenter now, or at host time [at] (deferred). */
    fun recenter(at: Double? = null) {
        if (at != null) {
            recenterAt = at
            return
        }
        ref = level(source.state.q)
        last = null
        following = false
        recenters++
    }

    fun cycleMode(): Mode {
        val all = Mode.entries
        settings.mode = all[(all.indexOf(settings.mode) + 1) % all.size]
        if (settings.mode != Mode.LOCKED) recenter()
        return settings.mode
    }

    /** View rotation (head relative to the scene reference) at host time [now]. */
    fun view(now: Double): Quat {
        val dt = lastT?.let { min(0.1, now - it) } ?: 0.0
        lastT = now
        recenterAt?.let { if (now >= it) { recenterAt = null; recenter() } }

        if (settings.mode == Mode.LOCKED) {
            following = false
            return Quat.IDENTITY
        }
        val q = source.predict(now, settings.predictMs / 1000.0)
        if (settings.mode == Mode.FOLLOW) {
            val target = level(q)
            val ang = deg(Quat.angle(ref, target))
            if (ang > settings.followThreshold) following = true
            if (following) {
                val k = 1.0 - exp(-settings.followSpeed * dt)
                ref = Quat.slerp(ref, target, k)
                if (ang < 1.0) following = false
            }
        } else {
            following = false
        }
        var qRel = ref.conj() * q
        val j = rad(settings.jitterDeg)
        val prev = last
        if (j > 0 && prev != null) {
            val a = Quat.angle(prev, qRel)
            if (a < 2 * j) {
                val t = a / (2 * j)
                qRel = Quat.slerp(prev, qRel, t * t)
            }
        }
        last = qRel
        return qRel
    }
}
