package dev.arcdesk.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic yaw-only head motion: IMU at 500 Hz with a gyro bias, and a delayed absolute reference. */
private class Sim(
    val yawOf: (Double) -> Double,          // true yaw (rad) at time t
    val gyroBiasY: Double = 0.0,            // rad/s, never learned because the head keeps moving
    val gyroNoise: Double = 0.003,
    val seed: Int = 1,
) {
    val rnd = Random(seed)
    fun gauss() = sqrt(-2 * ln(1 - rnd.nextDouble())) * cos(2 * PI * rnd.nextDouble())
    fun qTrue(t: Double) = Quat.fromRotvec(0.0, yawOf(t), 0.0)
    fun imu(t: Double, dt: Double): ImuSample {
        val rate = (yawOf(t + 1e-4) - yawOf(t - 1e-4)) / 2e-4
        return ImuSample(
            gyro = Vec3(gauss() * gyroNoise, rate + gyroBiasY + gauss() * gyroNoise, gauss() * gyroNoise),
            accel = Vec3(0.0, G, 0.0), dt = dt, tHost = t,
        )
    }
}

/**
 * Runs [seconds] of simulation. The reference sees the true orientation in its own frame (rotated by
 * [frameDeg] about up, plus [refNoiseDeg] of yaw noise) at [refHz], and arrives [latencyS] late.
 * [observe] is called after every IMU sample with (t, fused yaw, raw filter yaw).
 */
private fun run(sim: Sim, fusion: MultiSourceFusion, seconds: Double, refHz: Double = 30.0, latencyS: Double = 0.08,
                frameDeg: (Double) -> Double = { 40.0 }, refNoiseDeg: Double = 0.3, confidence: Double = 0.9,
                observe: (Double, Double, Double) -> Unit = { _, _, _ -> }) {
    val dt = 0.002
    val pending = ArrayDeque<Pair<Double, Quat>>()    // (capture time, reference orientation)
    var nextRef = 0.0
    var t = 0.0
    while (t < seconds) {
        fusion.onImu(sim.imu(t, dt))
        if (t >= nextRef) {
            val noisy = Quat.fromRotvec(0.0, rad(frameDeg(t) + sim.gauss() * refNoiseDeg), 0.0) * sim.qTrue(t)
            pending.addLast(t to noisy)
            nextRef += 1.0 / refHz
        }
        while (pending.isNotEmpty() && pending.first().first + latencyS <= t) {
            val (tc, q) = pending.removeFirst()
            fusion.onReferenceAt(q, confidence, tc)        // camera frames carry their capture time
        }
        observe(t, gazeYaw(fusion.state.q), gazeYaw(fusion.filter.state.q))
        t += dt
    }
}

class MultiSourceTest {
    @Test fun yawConventionsAgree() {
        assertTrue(abs(gazeYaw(Quat.fromRotvec(0.0, 0.7, 0.0)) - 0.7) < 1e-12)
        val q = Quat.fromYawPitchRoll(0.4, 0.3, -0.2)
        val d = 0.25
        assertTrue(abs(wrapPi(gazeYaw(Quat.fromRotvec(0.0, d, 0.0) * q) - gazeYaw(q) - d)) < 1e-12)
        assertTrue(abs(wrapPi(3 * PI) - PI) < 1e-12 || abs(wrapPi(3 * PI) + PI) < 1e-12)
        assertTrue(abs(wrapPi(-0.1) + 0.1) < 1e-12)
    }

    /** MT-15: ≤1° of yaw drift per 10 minutes with a camera-like reference. */
    @Test fun referenceCancelsGyroDrift() {
        val sim = Sim({ t -> rad(30.0) * sin(2 * PI * t / 7) }, gyroBiasY = rad(0.02))
        val fusion = MultiSourceFusion()
        var e0: Double? = null
        var worst = 0.0
        var rawEnd = 0.0
        var raw0: Double? = null
        run(sim, fusion, 600.0) { t, fused, raw ->
            val truth = sim.yawOf(t)
            val e = wrapPi(fused - truth)
            val er = wrapPi(raw - truth)
            if (t >= 30.0) {
                val base = e0 ?: e.also { e0 = it }
                val rb = raw0 ?: er.also { raw0 = it }
                worst = maxOf(worst, abs(wrapPi(e - base)))
                rawEnd = abs(wrapPi(er - rb))
            }
        }
        println("MT-15 synthetic: corrected drift ${deg(worst)}° over 9.5 min; uncorrected ${deg(rawEnd)}°")
        assertTrue(rawEnd > rad(8.0), "uncorrected drift should be large, was ${deg(rawEnd)}°")
        assertTrue(worst <= rad(1.0), "corrected drift ${deg(worst)}° over 9.5 min exceeds MT-15")
        assertTrue(fusion.yaw.rejected < fusion.yaw.accepted / 100, "rejected ${fusion.yaw.rejected} of ${fusion.yaw.accepted}")
    }

    /** A late reference must not delay rotation: during a fast turn the fused yaw tracks the truth at once. */
    @Test fun delayedReferenceAddsNoRotationLatency() {
        val turn = { t: Double -> if (t < 5.0) 0.0 else if (t > 5.3) rad(90.0) else rad(90.0) * (t - 5.0) / 0.3 }
        val sim = Sim(turn, gyroNoise = 0.0)
        val fusion = MultiSourceFusion()
        var worst = 0.0
        var offset: Double? = null
        run(sim, fusion, 8.0, latencyS = 0.15, refNoiseDeg = 0.0) { t, fused, raw ->
            // what the reference adds on top of the IMU filter; it must not move during the turn
            if (t > 3.0) {
                val e = wrapPi(fused - raw)
                val o = offset ?: e.also { offset = it }
                worst = maxOf(worst, abs(wrapPi(e - o)))
            }
        }
        println("latency test: the reference moved the fused yaw by at most ${deg(worst)}° around the turn")
        assertTrue(worst < rad(0.05), "the late reference pulled the fused yaw by up to ${deg(worst)}°")
        // every reference sample matched the IMU orientation at its capture time, none looked like an outlier
        assertEquals(0L, fusion.yaw.rejected)
        assertEquals(0L, fusion.stale)
    }

    @Test fun referenceThatChangesFrameIsRealignedWithoutAJump() {
        val sim = Sim({ t -> rad(20.0) * sin(2 * PI * t / 5) }, gyroNoise = 0.0)
        val fusion = MultiSourceFusion()
        var before = 0.0
        run(sim, fusion, 40.0, frameDeg = { t -> if (t < 20.0) 40.0 else 130.0 }, refNoiseDeg = 0.0) { t, _, _ ->
            if (t < 20.0) before = fusion.yaw.correction
        }
        assertEquals(1, fusion.yaw.realigns)
        assertTrue(abs(fusion.yaw.correction - before) < rad(0.5), "correction jumped to ${deg(fusion.yaw.correction)}°")
    }

    @Test fun lowConfidenceIsIgnored() {
        val sim = Sim({ 0.0 }, gyroBiasY = rad(0.05))
        val fusion = MultiSourceFusion()
        run(sim, fusion, 5.0, confidence = 0.2)
        assertEquals(0.0, fusion.yaw.correction)
        assertEquals(0L, fusion.yaw.accepted)
        assertTrue(fusion.yaw.rejected > 100)
    }

    @Test fun clockOffsetOneWayAndRoundTrip() {
        val rnd = Random(7)
        fun expo(mean: Double) = -mean * ln(1 - rnd.nextDouble())
        val drift = 50e-6
        fun device(tHost: Double) = (tHost - 3.7) * (1 + drift)

        val oneWay = ClockOffsetEstimator()
        assertNull(oneWay.toHost(1.0))
        var t = 100.0
        while (t < 160.0) {                                       // 60 s of samples at 200 Hz
            val lat = 0.002 + expo(0.005)
            oneWay.observe(device(t), t + lat)
            t += 0.005
        }
        val trueOffset = t - device(t)
        val e1 = oneWay.offset!! - trueOffset
        assertTrue(e1 > 0.0 && e1 < 0.003, "one-way offset error ${e1 * 1000} ms (expect ~ the 2 ms minimum latency)")

        val ping = ClockOffsetEstimator()
        t = 100.0
        while (t < 160.0) {                                       // a ping every 100 ms
            val up = 0.0005 + expo(0.003)
            val down = 0.0005 + expo(0.003)
            ping.observeRoundTrip(t, device(t + up), t + up + down)
            t += 0.1
        }
        val e2 = abs(ping.offset!! - (t - device(t)))
        assertTrue(e2 < 0.001, "round-trip offset error ${e2 * 1000} ms")
        assertTrue(ping.uncertainty!! >= e2 - 1e-4, "uncertainty ${ping.uncertainty} should bound the error $e2")
    }

    @Test fun historyInterpolatesAndRejectsOutOfRange() {
        val h = OrientationHistory(spanS = 1.0)
        assertNull(h.at(0.0))
        h.add(0.0, Quat.IDENTITY)
        h.add(1.0, Quat.fromRotvec(0.0, 1.0, 0.0))
        assertTrue(abs(gazeYaw(h.at(0.5)!!) - 0.5) < 1e-9)
        assertTrue(abs(gazeYaw(h.at(1.03)!!) - 1.0) < 1e-9)       // just past the newest: newest
        assertNull(h.at(1.2))
        h.add(2.5, Quat.IDENTITY)                                // older than 1 s is dropped
        assertNull(h.at(1.0))
        assertTrue(historyFor(0.15) >= 0.3 + 0.5)
    }
}
