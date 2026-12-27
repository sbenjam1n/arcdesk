package dev.arcdesk.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun close(a: Double, b: Double, tol: Double = 1e-6) = assertTrue(abs(a - b) < tol, "$a != $b (tol $tol)")
private fun close(a: Vec3, b: Vec3, tol: Double = 1e-6) { close(a.x, b.x, tol); close(a.y, b.y, tol); close(a.z, b.z, tol) }

class MathTest {
    @Test fun quaternionMatchesMatrix() {
        val q = Quat.fromYawPitchRoll(0.3, -0.2, 0.1)
        val v = Vec3(0.2, -0.5, 0.9)
        close(q.rotate(v), q.toMat4().transform(v))
    }

    @Test fun yawPitchRollRoundtrip() {
        for ((y, p, r) in listOf(Triple(0.4, 0.2, -0.1), Triple(-1.2, -0.5, 0.3), Triple(2.5, 0.0, 0.0))) {
            val got = Quat.fromYawPitchRoll(y, p, r).yawPitchRoll()
            close(got.first, y); close(got.second, p); close(got.third, r)
        }
    }

    @Test fun positiveYawTurnsLeft() {
        assertTrue(Quat.fromAxisAngle(Vec3(0.0, 1.0, 0.0), 0.5).rotate(Vec3(0.0, 0.0, -1.0)).x < 0)
    }

    @Test fun fovFromDiagonal() {
        val (h, v) = fovFromDiagonal(46.0, 16.0 / 9.0)
        assertTrue(h > 40 && h < 41.5 && v > 23 && v < 24.5)
    }

    @Test fun slerpHalfway() {
        val a = Quat.IDENTITY
        val b = Quat.fromAxisAngle(Vec3(0.0, 1.0, 0.0), 1.0)
        close(Quat.angle(a, Quat.slerp(a, b, 0.5)), 0.5)
    }

    @Test fun shortestArcUpsideDown() {
        val q = Quat.shortestArc(Vec3(0.0, -1.0, 0.0), Vec3(0.0, 1.0, 0.0))
        close(q.rotate(Vec3(0.0, -1.0, 0.0)), Vec3(0.0, 1.0, 0.0))
    }

    @Test fun columnMajorForGl() {
        val m = Mat4.translate(1.0, 2.0, 3.0).toColumnMajor()
        assertEquals(listOf(1f, 2f, 3f), listOf(m[12], m[13], m[14]))
    }
}

class GlassesTest {
    private fun imuFrame(tick: Long, gyroDps: Vec3 = Vec3.ZERO, accel: Vec3 = Vec3(0.0, 9.8, 0.0), prox: Float = 400f): ByteArray {
        val b = ByteArray(64)
        b[0] = 0x99.toByte(); b[1] = 0x65
        listOf(accel.x, accel.y, accel.z, gyroDps.x, gyroDps.y, gyroDps.z, 25.0).forEachIndexed { i, v -> putF32(b, 4 + 4 * i, v.toFloat()) }
        putU32(b, 40, tick)
        putF32(b, 44, prox)
        return b
    }

    @Test fun rayneoTickWraparound() {
        val p = RayNeoParser()
        p.handle(imuFrame(0xFFFFFFF0L), 0.0)
        val s = assertNotNull(p.handle(imuFrame(4), 0.0).first)
        close(s.dt, 20 / 10000.0, 1e-12)
    }

    @Test fun rayneoGyroInRadians() {
        val s = assertNotNull(RayNeoParser().handle(imuFrame(1, Vec3(90.0, 0.0, 0.0)), 0.0).first)
        close(s.gyro.x, kotlin.math.PI / 2, 1e-6)
    }

    @Test fun rayneoButtonsAndWorn() {
        val p = RayNeoParser(wornThreshold = 300.0)
        val sleep = ByteArray(64).also { it[0] = 0x99.toByte(); it[1] = 0xC8.toByte(); it[8] = 0x41 }
        assertEquals(GlassesEvent.Button("sleep", 0x41), p.handle(sleep, 0.0).second)
        p.handle(imuFrame(1, prox = 400f), 0.0)                  // first reading sets the state quietly
        assertEquals(GlassesEvent.Worn(false, 100.0), p.handle(imuFrame(2, prox = 100f), 0.0).second)
    }

    @Test fun rayneoCommandFrame() {
        val c = RayNeoParser.command(RayNeoParser.CMD_IMU_ON)
        assertEquals(64, c.size); assertEquals(0x66, c[0].toInt()); assertEquals(1, c[1].toInt())
    }

    @Test fun xrealCommandCrcAndImuRoundtrip() {
        val cmd = XrealProtocol.command(0x19, byteArrayOf(1))
        assertEquals(0xAA, cmd[0].toInt() and 0xFF); assertEquals(64, cmd.size)
        assertEquals(Crc32.of(cmd.copyOfRange(5, 9)), u32le(cmd, 1))
        assertEquals(0xCBF43926L, Crc32.of("123456789".encodeToByteArray()))
        val pkt = ByteArray(64)
        pkt[0] = 1; pkt[1] = 2
        putU64(pkt, 4, 123456789L)
        putU16(pkt, 12, 1); putU32(pkt, 14, 1000)
        listOf(1500, -2500, 0).forEachIndexed { i, v -> for (k in 0 until 3) pkt[18 + 3 * i + k] = (v shr (8 * k)).toByte() }
        putU16(pkt, 27, 1); putU32(pkt, 29, 8192)
        listOf(0, 8192, -4096).forEachIndexed { i, v -> for (k in 0 until 3) pkt[33 + 3 * i + k] = (v shr (8 * k)).toByte() }
        val (ts, g, a) = assertNotNull(XrealProtocol.parseImu(pkt))
        assertEquals(123456789L, ts)
        close(g, Vec3(1.5, -2.5, 0.0)); close(a, Vec3(0.0, 1.0, -0.5))
    }

    @Test fun axisRemap() {
        close(AxisMap.parse("-y,x,z").apply(Vec3(1.0, 2.0, 3.0)), Vec3(-2.0, 1.0, 3.0))
        assertFailsWith<IllegalArgumentException> { AxisMap.parse("x,x,z") }
    }
}

class AdimTest {
    @Test fun roundtripByteByByteWithUnknownKind() {
        val data = Adim.header() + Adim.imuFrame(2_000_000, Vec3(0.1, 0.2, 0.3), Vec3(0.0, 9.8, 0.0)) +
            byteArrayOf(99, 3, 5, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3) + Adim.frame(Adim.PONG, 7, longs = longArrayOf(11, 22))
        val d = Adim.Decoder()
        val frames = data.flatMap { d.feed(byteArrayOf(it)) }
        assertEquals(listOf(Adim.IMU, Adim.PONG), frames.map { it.kind })
        close(frames[0].floats[4].toDouble(), 9.8, 1e-5)
        assertEquals(listOf(11L, 22L), frames[1].longs.toList())
        assertEquals("\"x right, y up, z towards the face\"", d.meta!!["axes"].toString())
    }

    @Test fun badMagic() {
        assertFailsWith<IllegalArgumentException> { Adim.Decoder().feed("NOPE".encodeToByteArray() + ByteArray(20)) }
    }
}

/** A stand-in orientation source for pose tests (like the desktop's _FakeFilter). */
private class FakeSource(var q: Quat) : OrientationSource {
    override val state get() = FilterState(q = q)
    override fun predict(at: Double, extra: Double) = q
}

class PoseTest {
    @Test fun recenterAndModes() {
        val s = PoseSettings(jitterDeg = 0.0)
        val q = Quat.fromYawPitchRoll(0.7, 0.1, 0.0)
        val src = FakeSource(q)
        val pc = PoseController(s, src)
        pc.recenter()
        assertTrue(Quat.angle(pc.view(0.0), Quat.IDENTITY) < 1e-6)
        s.mode = Mode.LOCKED
        assertEquals(Quat.IDENTITY, pc.view(0.01))
        s.mode = Mode.ANCHORED
        src.q = q * Quat.fromAxisAngle(Vec3(0.0, 1.0, 0.0), 0.3)
        close(Quat.angle(pc.view(0.02), Quat.IDENTITY), 0.3)
    }

    @Test fun followCatchesUp() {
        val s = PoseSettings(mode = Mode.FOLLOW, jitterDeg = 0.0, followThreshold = 10.0, followSpeed = 5.0)
        val src = FakeSource(Quat.IDENTITY)
        val pc = PoseController(s, src)
        pc.recenter()
        src.q = Quat.fromYawPitchRoll(rad(40.0), 0.0, 0.0)
        var v = Quat.IDENTITY
        for (i in 0 until 300) v = pc.view(i / 60.0)
        assertTrue(deg(Quat.angle(v, Quat.IDENTITY)) < 2.0)
    }

    @Test fun filterLevelsAndLearnsBiasAtRest() {
        // tilted 30 deg in pitch, still, with a constant gyro bias
        val p = rad(30.0)
        val accel = Vec3(0.0, G * cos(p), -G * sin(p))
        val bias = Vec3(rad(0.5), rad(-0.4), rad(0.3))
        val f = OrientationFilter()
        for (i in 0 until 2000) f.update(ImuSample(bias, accel, 0.002, i * 0.002))
        val (_, pitch, roll) = f.state.q.yawPitchRoll()
        close(pitch, p, rad(0.2)); close(roll, 0.0, rad(0.2))
        close(Vec3(f.bias[0], f.bias[1], f.bias[2]), bias, rad(0.02))
        assertTrue(f.state.calibrated && f.state.atRest)
    }

    /**
     * The desktop simulator's sweep (devices/sim.py, `angles("sweep")` and `imu_from_motion`), joined
     * at [t0]; the head holds still after [holdAfter]. Returns the largest yaw or pitch error (deg)
     * after the startup, and the filter.
     */
    private fun sweep(t0: Double, seconds: Double = 30.0, bias: Vec3 = Vec3.ZERO, holdAfter: Double = Double.MAX_VALUE): Pair<Double, OrientationFilter> {
        fun at(t: Double): Pair<Double, Double> {
            val u = minOf(t, holdAfter)
            return rad(25.0) * sin(u * 0.35) to rad(8.0) * sin(u * 0.23)
        }
        val f = OrientationFilter()
        val dt = 0.002
        val yaw0 = at(t0).first
        var prev = at(t0)
        var worst = 0.0
        for (n in 1..(seconds * 500).toInt()) {
            val cur = at(t0 + n * dt)
            val dyaw = (cur.first - prev.first) / dt
            val dpitch = (cur.second - prev.second) / dt
            val pitch = cur.second
            val gyro = Vec3(dpitch, dyaw * cos(pitch), -dyaw * sin(pitch))
            val accel = Vec3(0.0, G * cos(pitch), -G * sin(pitch))
            prev = cur
            f.update(ImuSample(Vec3(gyro.x + bias.x, gyro.y + bias.y, gyro.z + bias.z), accel, dt, n * dt))
            if (n * dt < 1.5) continue                      // the startup's gravity alignment
            val (y, p, _) = f.state.q.yawPitchRoll()
            worst = maxOf(worst, abs(deg(y - (cur.first - yaw0))), abs(deg(p - cur.second)))
        }
        return worst to f
    }

    /** Plan 1.12: a turn slowing at the end of a sweep is not a head at rest, so its rate isn't learned as bias. */
    @Test fun aSweepJoinedMidTurnIsFollowed() {
        for (t0 in listOf(0.0, 2.0, 4.0, 4.4, 5.0, 6.0, 9.0, 13.5)) {
            val (worst, f) = sweep(t0)
            assertTrue(worst < 2.0, "joined at $t0 s: off by $worst deg, bias ${f.bias.map { deg(it) }}")
        }
    }

    @Test fun biasIsLearnedWhenTheHeadStopsAfterASweep() {
        val bias = Vec3(rad(0.4), rad(-0.3), rad(0.2))
        val (_, f) = sweep(4.4, seconds = 12.0, bias = bias, holdAfter = 12.4)
        assertTrue(f.biasFromRest)
        close(Vec3(f.bias[0], f.bias[1], f.bias[2]), bias, rad(0.03))
    }
}

class GeometryTest {
    @Test fun screenMeshCurvature() {
        val flat = Geometry.screenMesh(1.0, 0.5625, 0.0, 1.6)
        val xs = flat.indices.filter { it % 5 == 0 }.map { flat[it].toDouble() }
        close(xs.max() - xs.min(), 1.0)
        val curved = Geometry.screenMesh(1.0, 0.5625, 1.0, 1.6)
        for (i in curved.indices step 5) close(kotlin.math.hypot(curved[i].toDouble(), curved[i + 2] - 1.6), 1.6, 1e-5)
    }

    @Test fun screenModelPlacesTripleLeftToTheLeft() {
        val left = Config.PRESETS.getValue("triple")[0]
        val centre = left.model().transform(Vec3.ZERO)
        assertTrue(centre.x < 0 && centre.z < 0)
        close(centre.norm(), 1.6)
    }
}

class MoreCoreTest {
    @Test fun axisCalibrationIdentityAndRotated() {
        val p = rad(-45.0)
        val level = Vec3(0.0, G, 0.0)
        val down = Vec3(0.0, G * cos(p), -G * sin(p))
        val c = axesFromPoses(level, down, Vec3(p, 0.0, 0.0))
        assertEquals("x,y,z", c.spec); assertEquals(true, c.gyroConsistent)
        fun raw(v: Vec3) = Vec3(-v.y, v.x, v.z)              // raw_x = -y_true, raw_y = x_true
        val r = axesFromPoses(raw(level), raw(down), raw(Vec3(p, 0.0, 0.0)))
        close(AxisMap.parse(r.spec).apply(raw(down)), down, 1e-9)
        assertEquals(true, r.gyroConsistent)
    }

    @Test fun idealRemoteResolution() {
        // (screen width m, distance m) -> remote size
        val table = listOf(
            Triple(1.0, 1.6, Pair(1664, 936)),      // default screen, ~35 deg
            Triple(2.6, 2.6, Pair(2552, 1432)),     // "big" preset, ~53 deg
            Triple(0.2, 1.6, Pair(640, 360)),       // tiny: clamped to the minimum
        )
        for ((w, d, want) in table) assertEquals(want, Resolution.ideal(w, d), "width $w at $d")
    }

    @Test fun yawIntegrationAndPrediction() {
        val f = OrientationFilter()
        val up = Vec3(0.0, G, 0.0)
        val w = rad(30.0)                                     // 30 deg/s about +y (turning left)
        f.update(ImuSample(Vec3.ZERO, up, 0.002, 0.0))       // initial alignment
        for (i in 1..500) f.update(ImuSample(Vec3(0.0, w, 0.0), up, 0.002, i * 0.002))
        close(deg(f.state.q.yawPitchRoll().first), 30.0, 0.05)
        val ahead = f.predict(1.0, 0.1)
        close(deg(ahead.yawPitchRoll().first), 33.0, 0.05)
    }

    @Test fun gravityCorrectsATiltedStart() {
        // starts level by the first sample, then gravity says the head is pitched down 20 deg
        val f = OrientationFilter()
        f.update(ImuSample(Vec3.ZERO, Vec3(0.0, G, 0.0), 0.002, 0.0))
        val p = rad(-20.0)
        val acc = Vec3(0.0, G * cos(p), -G * sin(p))
        for (i in 1..1500) f.update(ImuSample(Vec3.ZERO, acc, 0.002, i * 0.002))
        close(deg(f.state.q.yawPitchRoll().second), -20.0, 0.5)
    }

    @Test fun replayKeepsOriginalTiming() {
        val samples = listOf(0.002, 0.0021, 0.0019, 0.004).mapIndexed { i, dt -> ImuSample(Vec3.ZERO, Vec3(0.0, G, 0.0), dt, i.toDouble()) }
        val got = ArrayList<ImuSample>()
        ReplayTracker(samples).start { if (it is TrackerOutput.Imu) got += it.sample }
        assertEquals(samples.map { it.dt }, got.map { it.dt })
    }
}
