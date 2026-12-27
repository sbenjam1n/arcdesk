package dev.arcdesk.core.usb

import dev.arcdesk.core.RayNeoParser
import dev.arcdesk.core.putF32
import dev.arcdesk.core.putU16
import dev.arcdesk.core.putU32
import dev.arcdesk.core.putU64
import java.io.File

/** A clock that moves only when the driver sleeps or a fake transfer waits. */
class FakeClock : UsbClock {
    var t = 0L
    override fun nanos() = t
    override fun sleep(ms: Long) { t += ms * 1_000_000 }
    fun advanceNs(ns: Long) { t += ns }
}

object Frames {
    private val root = File(System.getProperty("arcdesk.testdata") ?: "../../testdata")
    fun hex(name: String) = File(root, name).readText().trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** The repo root (for the desktop driver's source). */
    val repo: File get() = root.absoluteFile.parentFile

    private val imu by lazy { hex("rayneo/imu_frame.hex") }
    val info by lazy { hex("rayneo/info_frame.hex") }

    /** RayNeo IMU frame [k]: the captured frame with its tick 2 ms on per frame, and gyro x = k / 100 °/s. */
    fun rayneo(k: Int): ByteArray = imu.copyOf().also {
        putU32(it, 40, (1_000_000L + 20L * k) and 0xFFFFFFFFL)
        putF32(it, 16, k / 100f)
    }

    /** The frame number a RayNeo sample came from. */
    fun rayneoIndex(gyroXRad: Double): Double = Math.toDegrees(gyroXRad) * 100

    /** XREAL IMU frame [k]: 1 ms apart, gyro x = k °/s, accel y = 1 g. */
    fun xreal(k: Int): ByteArray = ByteArray(64).also {
        it[0] = 0x01; it[1] = 0x02
        putU64(it, 4, 1_000_000L * k)
        putU16(it, 12, 1); putU32(it, 14, 1)                // gyro multiplier and divisor
        putI24(it, 18, k); putI24(it, 21, 0); putI24(it, 24, 0)
        putU16(it, 27, 1); putU32(it, 29, 1000)             // accel: raw / 1000 g
        putI24(it, 33, 0); putI24(it, 36, 1000); putI24(it, 39, 0)
    }

    private fun putI24(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte() }
}

/**
 * A pair of glasses on the fake bus. Its sensor streams [frame] (k = 0, 1, ...) every [periodNs]
 * from the moment it is turned on, on [sensorInterface] only. The flags make each failure mode.
 */
class FakeGlasses(
    private val clock: FakeClock,
    val desc: UsbDeviceDesc,
    var sensorInterface: Int,
    private val frame: (Int) -> ByteArray,
    private val periodNs: Long,
    private val isImuOn: (ByteArray) -> Boolean,
    private val isImuOff: (ByteArray) -> Boolean = { false },
    private val reply: (ByteArray) -> ByteArray? = { null },
) : UsbLink {
    /** F3: another holder; claims are refused. */
    var claimFails = false
    /** F2: interrupt reads fail at once, even when claimed. GET_REPORT still works. */
    var interruptBusy = false
    /** F4: the sensor starts only after this many IMU-on commands since the claim. */
    var imuOnsNeeded = 1
    /** F5: reports arrive in pieces this big; every [dropEvery]-th piece is lost (0: none). */
    var chunk = 64
    var dropEvery = 0
    var unplugged = false

    val sent = mutableListOf<Pair<String, ByteArray>>()
    val claims = mutableListOf<Int>()
    val releases = mutableListOf<Int>()
    var closed = false
    var getReports = 0

    private var claimed: Int? = null
    private var imuOns = 0
    private var since: Long? = null
    private var k = 0
    private var pieceNo = 0
    private val queue = ArrayDeque<ByteArray>()

    private val running get() = since != null && claimed == sensorInterface

    override fun claim(iface: Int, force: Boolean): Boolean {
        if (claimFails || unplugged) return false
        claims += iface
        claimed = iface
        imuOns = 0
        since = null
        queue.clear()
        return true
    }

    override fun release(iface: Int) {
        releases += iface
        if (claimed == iface) { claimed = null; since = null; queue.clear() }
    }

    private fun command(f: ByteArray, via: String) {
        sent += via to f
        if (isImuOn(f)) {
            imuOns++
            if (imuOns >= imuOnsNeeded && claimed == sensorInterface && since == null) { since = clock.t; k = 0 }
        }
        if (isImuOff(f)) since = null
        if (claimed == sensorInterface) reply(f)?.let { queue.addLast(it) }
    }

    override fun transfer(endpoint: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int {
        if (unplugged) return -1
        if (endpoint and 0x80 == 0) { command(buf.copyOf(len), "out"); return len }
        if (claimed == null || interruptBusy) return -1
        val p = next(timeoutMs) ?: return -1
        p.copyInto(buf)
        return p.size
    }

    private fun next(timeoutMs: Int): ByteArray? {
        while (true) {
            queue.removeFirstOrNull()?.let { return it }
            val start = since
            if (start == null || !running) { clock.advanceNs(timeoutMs * 1_000_000L); return null }
            val due = start + k * periodNs
            if (due > clock.t + timeoutMs * 1_000_000L) { clock.advanceNs(timeoutMs * 1_000_000L); return null }
            if (due > clock.t) clock.t = due
            val f = frame(k++)
            for (o in f.indices step chunk) {
                val piece = f.copyOfRange(o, minOf(f.size, o + chunk))
                pieceNo++
                if (dropEvery > 0 && pieceNo % dropEvery == 0) continue
                queue.addLast(piece)
            }
        }
    }

    override fun control(requestType: Int, request: Int, value: Int, index: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int {
        if (unplugged) return -1
        clock.advanceNs(1_000_000)                          // a control transfer takes about a millisecond
        if (requestType == Hid.OUT_CLASS_INTERFACE && request == Hid.SET_REPORT) { command(buf.copyOf(len), "set_report"); return len }
        if (requestType == Hid.IN_CLASS_INTERFACE && request == Hid.GET_REPORT) {
            if (claimed != index) return -1
            getReports++
            val start = since
            val f = if (start == null || !running) ByteArray(64) else frame(((clock.t - start) / periodNs).toInt())
            f.copyInto(buf)
            return f.size
        }
        return -1
    }

    override fun close() { closed = true }
}

class FakeBus : UsbBus {
    val attached = mutableListOf<FakeGlasses>()
    val permitted = mutableSetOf<String>()
    /** The person's answer to a permission prompt; null: no answer yet. */
    var answer: Boolean? = true
    var prompts = 0
    var openFails = false

    override fun devices() = attached.map { it.desc }
    override fun hasPermission(d: UsbDeviceDesc) = d.name in permitted
    override fun requestPermission(d: UsbDeviceDesc, result: (Boolean) -> Unit) {
        prompts++
        answer?.let { if (it) permitted += d.name; result(it) }
    }
    override fun open(d: UsbDeviceDesc): UsbLink? = if (openFails) null else attached.firstOrNull { it.desc.name == d.name }

    fun plug(g: FakeGlasses, permission: Boolean = true) {
        g.unplugged = false
        attached += g
        if (permission) permitted += g.desc.name
    }

    fun unplug(g: FakeGlasses) {
        attached -= g
        g.unplugged = true
    }
}

object Devices {
    private fun ep(addr: Int, max: Int = 64) = UsbEndpointDesc(addr, UsbEndpointDesc.INTERRUPT, max)

    /**
     * RayNeo-like descriptors: two audio interfaces, then the vendor HID interface (2) with
     * interrupt IN and, unless [outEndpoint] is false, OUT; [extraHid] adds a second HID
     * interface (3), as glasses with a separate button interface might have.
     */
    fun rayneo(name: String, outEndpoint: Boolean = true, extraHid: Boolean = false, maxPacket: Int = 64) = UsbDeviceDesc(
        name, RayNeoParser.VID, RayNeoParser.PID, "RayNeo Air",
        buildList {
            add(UsbInterfaceDesc(0, 1, 1, 0, emptyList()))
            add(UsbInterfaceDesc(1, 1, 2, 0, listOf(UsbEndpointDesc(0x03, 1, 192))))
            add(UsbInterfaceDesc(2, UsbInterfaceDesc.HID, 0, 0, listOfNotNull(ep(0x84, maxPacket), if (outEndpoint) ep(0x05, maxPacket) else null)))
            if (extraHid) add(UsbInterfaceDesc(3, UsbInterfaceDesc.HID, 0, 0, listOf(ep(0x86))))
        },
    )

    fun rayneoGlasses(clock: FakeClock, name: String = "/dev/bus/usb/001/002", sensor: Int = 2, outEndpoint: Boolean = true,
                      extraHid: Boolean = false, maxPacket: Int = 64) =
        FakeGlasses(
            clock, rayneo(name, outEndpoint, extraHid, maxPacket), sensor, Frames::rayneo, 2_000_000L,
            isImuOn = { it[0] == 0x66.toByte() && it[1].toInt() == RayNeoParser.CMD_IMU_ON },
            isImuOff = { it[0] == 0x66.toByte() && it[1].toInt() == RayNeoParser.CMD_IMU_OFF },
            reply = { if (it[0] == 0x66.toByte() && it[1].toInt() == RayNeoParser.CMD_INFO) Frames.info else null },
        )

    /** XREAL-like: five HID interfaces, the sensor on 3. */
    fun xrealGlasses(clock: FakeClock, name: String = "/dev/bus/usb/001/003") = FakeGlasses(
        clock,
        UsbDeviceDesc(name, 0x3318, 0x0428, "XREAL Air 2", (0..4).map { i -> UsbInterfaceDesc(i, UsbInterfaceDesc.HID, 0, 0, listOf(ep(0x81 + i), ep(0x01 + i))) }),
        3, Frames::xreal, 1_000_000L,
        isImuOn = { it[0] == 0xAA.toByte() && it[7].toInt() == 0x19 && it[8].toInt() == 1 },
        isImuOff = { it[0] == 0xAA.toByte() && it[7].toInt() == 0x19 && it[8].toInt() == 0 },
    )
}
