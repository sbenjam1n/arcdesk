package dev.arcdesk.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Tests against the fixtures shared with the desktop Python tests (repo-root testdata/). */
class FixtureTest {
    private val root = File(System.getProperty("arcdesk.testdata") ?: "../../testdata")
    private fun hex(name: String) = File(root, name).readText().trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun realRayneoImuFrame() {
        val p = RayNeoParser()
        val s = assertNotNull(p.handle(hex("rayneo/imu_frame.hex"), 0.0).first)
        val want = listOf(-0.30758, -9.18859, -3.57011)
        for (i in 0 until 3) assertTrue(abs(s.accel[i] - want[i]) < 1e-3)
        assertTrue(abs(p.temperature - 22.84) < 0.01)
        assertEquals(468.0, p.proximity)
        for (i in 0 until 3) assertTrue(abs(s.gyro[i]) < 0.01)
    }

    @Test fun realRayneoInfoFrame() {
        val ev = RayNeoParser().handle(hex("rayneo/info_frame.hex"), 0.0).second
        assertEquals("Feb 18 2025", (ev as GlassesEvent.Info).firmware)
    }

    @Test fun desktopConfigFilesLoad() {
        val raw = File(root, "config/default.json").readText()
        val d = Config.fromJson(raw)
        assertEquals(Config(), d.copy(extras = emptyMap()))
        // desktop-only keys are kept and written back with the same values
        assertTrue(listOf("present", "arrange", "hotkeys", "display_match", "unmirror").all { it in d.extras })
        val original = Json.parseToJsonElement(raw).jsonObject
        val rewritten = Json.parseToJsonElement(d.toJson()).jsonObject
        for ((k, v) in original) assertEquals(v, rewritten[k], k)
        val t = Config.fromJson(File(root, "config/triple_follow.json").readText())
        assertEquals(listOf("Left", "Center", "Right"), t.screens.map { it.name })
        assertEquals(Mode.FOLLOW, t.poseSettings().mode)
        assertEquals(listOf(-38.0, 0.0, 38.0), t.screens.map { it.yaw })
        assertEquals(Config.PRESETS["triple"], t.screens)
        assertEquals(d, Config.fromJson(d.toJson()))
    }

    /**
     * Execution plan 5.4: the replay driver reproduces desktop render-replay's views at every 6th step
     * of the golden recording, anchored and in follow mode.
     */
    @Test fun replayDriverMatchesDesktopRenderReplay() {
        val samples = ReplayDriver.samplesOf(File(root, "recordings/sim_golden.adim").readBytes())
        val golden = Json.parseToJsonElement(File(root, "golden/sim_golden.replay.json").readText()).jsonObject
        assertEquals(60.0, golden["fps"]!!.jsonPrimitive.double)
        val configs = golden["configs"]!!.jsonObject
        assertEquals(setOf("default.json", "triple_follow.json"), configs.keys)
        for ((name, c) in configs) {
            val cfg = Config.fromJson(File(root, "config/$name").readText())
            val steps = c.jsonObject["steps"]!!.jsonArray.map { it.jsonObject }
            val d = ReplayDriver(samples, cfg.poseSettings())
            assertEquals(steps.last()["k"]!!.jsonPrimitive.int / 6, d.lastStep / 6, name)
            var worst = 0.0
            var followed = 0
            for (e in steps) {
                val k = e["k"]!!.jsonPrimitive.int
                val q = d.advanceTo(k)
                val want = e["q"]!!.jsonArray.map { it.jsonPrimitive.double }
                worst = maxOf(worst, (0 until 4).maxOf { abs(q.toList()[it] - want[it]) })
                assertEquals(e["following"]!!.jsonPrimitive.boolean, d.following, "$name following at step $k")
                if (d.following) followed++
            }
            assertTrue(worst < 1e-9, "$name: worst quaternion difference $worst")
            if (name == "triple_follow.json") assertTrue(followed > 5) else assertEquals(0, followed)
        }
    }

    /**
     * MT-5: the Kotlin filter reproduces the desktop filter on the golden recording within 0.01 deg.
     * (In practice the two agree to ~1e-12 rad: same algorithm, same doubles.)
     */
    @Test fun goldenFilterMatchesDesktop() {
        val d = Adim.Decoder()
        val frames = d.feed(File(root, "recordings/sim_golden.adim").readBytes())
        assertEquals("\"simulated (golden)\"", d.meta!!["device"].toString())
        val samples = Adim.imuSamples(frames)
        val lines = File(root, "golden/sim_golden.filter.jsonl").readLines()
        val head = Json.parseToJsonElement(lines[0]).jsonObject
        val predictS = head["predict_s"]!!.jsonPrimitive.double
        val expected = lines.drop(1).map { Json.parseToJsonElement(it).jsonObject }
        val f = OrientationFilter()
        var k = 0
        var worst = 0.0
        for ((i, s) in samples.withIndex()) {
            f.update(s)
            if (k < expected.size && expected[k]["i"]!!.jsonPrimitive.int == i) {
                val e = expected[k]
                val q = Quat.of(e["q"]!!.jsonArray.map { it.jsonPrimitive.double })
                val pred = Quat.of(e["pred"]!!.jsonArray.map { it.jsonPrimitive.double })
                val dq = (0 until 4).maxOf { j -> abs(q.toList()[j] - f.state.q.toList()[j]) }
                val dp = (0 until 4).maxOf { j -> abs(pred.toList()[j] - f.predict(s.tHost, predictS).toList()[j]) }
                worst = maxOf(worst, dq, dp)
                assertEquals(e["calibrated"]!!.jsonPrimitive.boolean, f.state.calibrated, "calibrated at $i")
                assertEquals(e["at_rest"]!!.jsonPrimitive.boolean, f.state.atRest, "at_rest at $i")
                k++
            }
        }
        assertEquals(expected.size, k)
        // 0.01 deg ~ 8.7e-5 in quaternion components; demand much better
        assertTrue(worst < 1e-9, "worst component difference $worst")
        println("golden: ${expected.size} checkpoints, worst quaternion component difference $worst")
    }
}

/** 1.4: the Kotlin writer reproduces the Python-written fixture byte for byte (scripts/make_golden.py). */
class CrossLanguageTest {
    private val root = File(System.getProperty("arcdesk.testdata") ?: "../../testdata")

    @Test fun kotlinWriterMatchesPythonWriter() {
        val bytes = Adim.header(mapOf("device" to kotlinx.serialization.json.JsonPrimitive("crosslang"))) +
            Adim.frame(Adim.IMU, 2_000_000, floatArrayOf(0.01f, -0.02f, 0.03f, 0.1f, 9.8f, -0.2f)) +
            Adim.frame(Adim.IMU, 4_000_000, floatArrayOf(0.5f, 0.25f, -0.125f, 0.0f, 9.80665f, 0.0f)) +
            Adim.frame(Adim.CLOCK, 4_000_000, longs = longArrayOf(1_234_567_890_123L)) +
            Adim.frame(Adim.ORIENTATION, 6_000_000, floatArrayOf(1f, 0f, 0f, 0f, 0.75f)) +
            Adim.frame(Adim.POSITION, 6_000_000, floatArrayOf(0.01f, -0.02f, 0.5f, 0.5f))
        val want = File(root, "recordings/crosslang.adim").readBytes()
        assertEquals(want.toList(), bytes.toList())
        val d = Adim.Decoder()
        assertEquals(listOf(1, 1, 4, 2, 3), d.feed(want).map { it.kind })
    }
}
