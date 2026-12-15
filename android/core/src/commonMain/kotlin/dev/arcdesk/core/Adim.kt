// ADIM head-tracking sample format: a port of arcdesk/adim.py. Spec: docs/adim-format.md.
package dev.arcdesk.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object Adim {
    val MAGIC = byteArrayOf('A'.code.toByte(), 'D'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte())
    const val VERSION = 1
    const val IMU = 1
    const val ORIENTATION = 2
    const val POSITION = 3
    const val CLOCK = 4
    const val PING = 5
    const val PONG = 6
    const val HEADER_SIZE = 12
    const val FRAME_HEADER = 10

    /** Payload: float values for imu/orientation/position, integer values for clock/ping/pong. */
    class Frame(val kind: Int, val tNs: Long, val floats: FloatArray = FloatArray(0), val longs: LongArray = LongArray(0)) {
        override fun toString() = "Frame(kind=$kind, t=$tNs, ${floats.toList()}${longs.toList()})"
    }

    private val floatCount = mapOf(IMU to 6, ORIENTATION to 5, POSITION to 4)
    private val longCount = mapOf(CLOCK to 1, PING to 1, PONG to 2)

    fun header(meta: Map<String, JsonElement> = emptyMap()): ByteArray {
        val m = LinkedHashMap<String, JsonElement>()
        m["axes"] = JsonPrimitive("x right, y up, z towards the face")
        m["units"] = JsonObject(sortedMapOf("accel" to JsonPrimitive("m/s^2"), "gyro" to JsonPrimitive("rad/s"),
            "position" to JsonPrimitive("m"), "time" to JsonPrimitive("ns")))
        m.putAll(meta)
        val blob = JsonObject(m.toSortedMap()).toString().encodeToByteArray()
        val out = ByteArray(HEADER_SIZE + blob.size)
        MAGIC.copyInto(out)
        putU16(out, 4, VERSION)
        putU16(out, 6, 0)
        putU32(out, 8, blob.size.toLong())
        blob.copyInto(out, HEADER_SIZE)
        return out
    }

    fun frame(kind: Int, tNs: Long, floats: FloatArray = FloatArray(0), longs: LongArray = LongArray(0)): ByteArray {
        val plen = floats.size * 4 + longs.size * 8
        val out = ByteArray(FRAME_HEADER + plen)
        out[0] = kind.toByte(); out[1] = plen.toByte()
        putU64(out, 2, tNs)
        var o = FRAME_HEADER
        for (f in floats) { putF32(out, o, f); o += 4 }
        for (l in longs) { putU64(out, o, l); o += 8 }
        return out
    }

    fun imuFrame(tNs: Long, gyro: Vec3, accel: Vec3) = frame(IMU, tNs, floatArrayOf(
        gyro.x.toFloat(), gyro.y.toFloat(), gyro.z.toFloat(), accel.x.toFloat(), accel.y.toFloat(), accel.z.toFloat()))

    /** Incremental decoder: feed bytes as they arrive (file or TCP stream). */
    class Decoder {
        private var buf = ByteArray(0)
        var meta: JsonObject? = null
            private set
        var version = 0
            private set

        fun feed(data: ByteArray): List<Frame> {
            buf += data
            val out = ArrayList<Frame>()
            if (meta == null) {
                if (buf.size < HEADER_SIZE) return out
                require(buf.copyOfRange(0, 4).contentEquals(MAGIC)) { "not an ADIM stream (bad magic)" }
                val v = u16le(buf, 4)
                require(v <= VERSION) { "ADIM version $v is newer than supported ($VERSION)" }
                val n = u32le(buf, 8).toInt()
                if (buf.size < HEADER_SIZE + n) return out
                meta = Json.parseToJsonElement(buf.decodeToString(HEADER_SIZE, HEADER_SIZE + n)) as JsonObject
                version = v
                buf = buf.copyOfRange(HEADER_SIZE + n, buf.size)
            }
            var pos = 0
            while (buf.size - pos >= FRAME_HEADER) {
                val kind = buf[pos].toInt() and 0xFF
                val plen = buf[pos + 1].toInt() and 0xFF
                val end = pos + FRAME_HEADER + plen
                if (end > buf.size) break
                val t = u64le(buf, pos + 2)
                val p = pos + FRAME_HEADER
                val nf = floatCount[kind]
                val nl = longCount[kind]
                if (nf != null && plen == nf * 4) out += Frame(kind, t, FloatArray(nf) { f32le(buf, p + 4 * it) })
                else if (nl != null && plen == nl * 8) out += Frame(kind, t, longs = LongArray(nl) { u64le(buf, p + 8 * it) })
                // else: unknown kind or size, skipped (forward compatibility)
                pos = end
            }
            if (pos > 0) buf = buf.copyOfRange(pos, buf.size)
            return out
        }
    }

    /** IMU frames -> samples, dt from device timestamps, tHost on the device clock (seconds). */
    fun imuSamples(frames: List<Frame>, nominalDt: Double = 0.002): List<ImuSample> {
        val out = ArrayList<ImuSample>()
        var prev: Long? = null
        for (f in frames) {
            if (f.kind != IMU) continue
            val dt = prev?.let { (f.tNs - it) / 1e9 } ?: nominalDt
            prev = f.tNs
            val v = f.floats
            out += ImuSample(Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()),
                Vec3(v[3].toDouble(), v[4].toDouble(), v[5].toDouble()), dt, f.tNs / 1e9)
        }
        return out
    }
}
