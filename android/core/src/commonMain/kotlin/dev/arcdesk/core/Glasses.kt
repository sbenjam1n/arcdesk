// Glasses wire protocols, parsing only (no USB): ports of arcdesk/devices/rayneo.py and xreal.py.
// The Android app feeds these from UsbManager reads; tests feed them captured frames (testdata/rayneo).
package dev.arcdesk.core

import kotlin.math.PI

private fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
internal fun u16le(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
internal fun i16le(b: ByteArray, o: Int) = u16le(b, o).toShort().toInt()
internal fun u32le(b: ByteArray, o: Int): Long =
    (u8(b, o).toLong()) or (u8(b, o + 1).toLong() shl 8) or (u8(b, o + 2).toLong() shl 16) or (u8(b, o + 3).toLong() shl 24)
internal fun i32le(b: ByteArray, o: Int): Int = u32le(b, o).toInt()
internal fun u64le(b: ByteArray, o: Int): Long {
    var v = 0L
    for (i in 7 downTo 0) v = (v shl 8) or u8(b, o + i).toLong()
    return v
}
internal fun f32le(b: ByteArray, o: Int): Float = Float.fromBits(i32le(b, o))

internal fun putU16(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
internal fun putU32(b: ByteArray, o: Int, v: Long) { for (i in 0 until 4) b[o + i] = (v shr (8 * i)).toByte() }
internal fun putU64(b: ByteArray, o: Int, v: Long) { for (i in 0 until 8) b[o + i] = (v shr (8 * i)).toByte() }
internal fun putF32(b: ByteArray, o: Int, v: Float) = putU32(b, o, v.toRawBits().toLong() and 0xFFFFFFFFL)

const val DEG_TO_RAD = PI / 180.0

/** Events the glasses report besides IMU samples. */
sealed interface GlassesEvent {
    data class Button(val name: String, val code: Int) : GlassesEvent
    data class Info(val firmware: String?, val ids: List<String>) : GlassesEvent
    data class Worn(val worn: Boolean, val proximity: Double) : GlassesEvent
}

/**
 * RayNeo Air-series HID protocol (VID 0x1BBB, PID 0xAF50): 64-byte frames.
 * Commands go out as 0x66 cmd value ...; reports come back as 0x99 type ...
 */
class RayNeoParser(var wornThreshold: Double = 0.0) {
    companion object {
        const val VID = 0x1BBB
        const val PID = 0xAF50
        const val TYPE_IMU = 0x65
        const val TYPE_ACK = 0xC8
        const val CMD_INFO = 0x00
        const val CMD_IMU_ON = 0x01
        const val CMD_IMU_OFF = 0x02
        // as arcdesk/devices/rayneo.py, which was checked on the glasses (ProtocolParityTest compares them)
        const val CMD_3D = 0x06
        const val CMD_2D = 0x07
        const val CMD_60HZ = 0x20
        const val CMD_120HZ = 0x21
        val NOTIFY = mapOf(
            0x41 to "sleep", 0x42 to "wake", 0x49 to "button", 0x59 to "button", 0x51 to "volume_down", 0x52 to "volume_up",
            0x09 to "brightness", 0x54 to "wheel", 0x57 to "wheel_long", 0x22 to "wheel_double",
        )

        /** A 64-byte command frame (hidapi needs a leading report id 0; UsbManager does not). */
        fun command(cmd: Int, value: Int = 0, payload: ByteArray = ByteArray(0)): ByteArray {
            val f = ByteArray(64)
            f[0] = 0x66; f[1] = cmd.toByte(); f[2] = value.toByte()
            payload.copyInto(f, 3, 0, minOf(payload.size, 61))
            return f
        }
    }

    private var lastTick: Long? = null
    var temperature = Double.NaN
        private set
    var proximity = Double.NaN
        private set
    var worn: Boolean? = null
        private set
    var firmware: String? = null
        private set

    fun reset() { lastTick = null }

    /** Parse one report; returns an IMU sample and/or an event (either may be null). */
    fun handle(b: ByteArray, tHost: Double): Pair<ImuSample?, GlassesEvent?> {
        if (b.size < 64 || u8(b, 0) != 0x99) return Pair(null, null)
        return when (u8(b, 1)) {
            TYPE_IMU -> {
                val ax = f32le(b, 4).toDouble(); val ay = f32le(b, 8).toDouble(); val az = f32le(b, 12).toDouble()
                val gx = f32le(b, 16).toDouble(); val gy = f32le(b, 20).toDouble(); val gz = f32le(b, 24).toDouble()
                val temp = f32le(b, 28).toDouble()
                val tick = u32le(b, 40)
                val prox = f32le(b, 44).toDouble()
                val prev = lastTick
                val dt = if (prev == null) 0.002 else ((tick - prev) and 0xFFFFFFFFL) / 10000.0
                lastTick = tick
                temperature = temp
                proximity = prox
                val ev = updateWorn(prox)
                Pair(ImuSample(Vec3(gx * DEG_TO_RAD, gy * DEG_TO_RAD, gz * DEG_TO_RAD), Vec3(ax, ay, az), dt, tHost, temp, prox), ev)
            }
            TYPE_ACK -> {
                val code = u8(b, 8)
                val name = NOTIFY[code]
                when {
                    name != null -> Pair(null, GlassesEvent.Button(name, code))
                    code == CMD_INFO && firmware == null -> Pair(null, parseInfo(b))
                    else -> Pair(null, null)
                }
            }
            else -> Pair(null, null)
        }
    }

    private fun parseInfo(b: ByteArray): GlassesEvent.Info {
        val text = b.copyOfRange(4, b.size).map { c -> val v = c.toInt() and 0xFF; if (v in 32..126) v.toChar() else '�' }
            .joinToString("")
        firmware = Regex("[A-Z][a-z]{2} +\\d{1,2} \\d{4}").find(text)?.value
        val ids = Regex("[A-Za-z0-9]{4,}").findAll(text).map { it.value }.take(3).toList()
        return GlassesEvent.Info(firmware, ids)
    }

    private fun updateWorn(prox: Double): GlassesEvent? {
        if (wornThreshold == 0.0 || prox.isNaN()) return null
        val now = prox >= wornThreshold
        if (now == worn) return null
        val prev = worn
        worn = now
        return if (prev != null) GlassesEvent.Worn(now, prox) else null
    }
}

/** XREAL Air-series IMU protocol (VID 0x3318, interface 3): parsing and command building. */
object XrealProtocol {
    const val VID = 0x3318
    val PIDS = mapOf(0x0424 to "Air", 0x0428 to "Air 2", 0x0432 to "Air 2 Pro", 0x0426 to "Air 2 Ultra", 0x0435 to "One")
    const val IMU_INTERFACE = 3
    const val MSG_START_IMU = 0x19

    fun command(msgId: Int, data: ByteArray): ByteArray {
        val body = ByteArray(3 + data.size)
        putU16(body, 0, 3 + data.size)
        body[2] = msgId.toByte()
        data.copyInto(body, 3)
        val pkt = ByteArray(64)
        pkt[0] = 0xAA.toByte()
        putU32(pkt, 1, Crc32.of(body))
        body.copyInto(pkt, 5)
        return pkt
    }

    private fun i24(b: ByteArray, o: Int): Int {
        val v = u8(b, o) or (u8(b, o + 1) shl 8) or (u8(b, o + 2) shl 16)
        return if (v and 0x800000 != 0) v - (1 shl 24) else v
    }

    /** (timestamp ns, gyro deg/s, accel g) or null. */
    fun parseImu(b: ByteArray): Triple<Long, Vec3, Vec3>? {
        if (b.size < 64 || u8(b, 0) != 0x01 || u8(b, 1) != 0x02) return null
        val ts = u64le(b, 4)
        val gm = i16le(b, 12); val gd = i32le(b, 14)
        val am = i16le(b, 27); val ad = i32le(b, 29)
        if (gd == 0 || ad == 0) return null
        val g = Vec3(i24(b, 18) * gm.toDouble() / gd, i24(b, 21) * gm.toDouble() / gd, i24(b, 24) * gm.toDouble() / gd)
        val a = Vec3(i24(b, 33) * am.toDouble() / ad, i24(b, 36) * am.toDouble() / ad, i24(b, 39) * am.toDouble() / ad)
        return Triple(ts, g, a)
    }
}

object Crc32 {
    private val table = LongArray(256) { n ->
        var c = n.toLong()
        repeat(8) { c = if (c and 1L != 0L) 0xEDB88320L xor (c ushr 1) else c ushr 1 }
        c
    }

    fun of(data: ByteArray): Long {
        var c = 0xFFFFFFFFL
        for (b in data) c = table[((c xor (b.toLong() and 0xFF)) and 0xFF).toInt()] xor (c ushr 8)
        return c xor 0xFFFFFFFFL
    }
}
