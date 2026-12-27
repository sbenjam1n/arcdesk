package dev.arcdesk.core.usb

import dev.arcdesk.core.DEG_TO_RAD
import dev.arcdesk.core.G
import dev.arcdesk.core.GlassesEvent
import dev.arcdesk.core.ImuSample
import dev.arcdesk.core.RayNeoParser
import dev.arcdesk.core.TrackerOutput
import dev.arcdesk.core.Vec3
import dev.arcdesk.core.XrealProtocol

/** A pair of glasses' USB protocol, as the USB driver uses it (execution plan 5.12). */
interface GlassesProtocol {
    val name: String
    /** Report size: every report is padded to this. */
    val frameSize: Int get() = 64

    fun matches(d: UsbDeviceDesc): Boolean
    /** The interfaces that may carry the motion sensor, the most likely first. */
    fun candidates(d: UsbDeviceDesc): List<UsbInterfaceDesc>
    /** Commands sent after claiming, in order (device info, sensor on). */
    fun startCommands(): List<ByteArray>
    fun stopCommand(): ByteArray
    fun imuOn(): ByteArray
    /** Whether a report could begin at [b] (for finding frames in short reads). */
    fun isFrameStart(b: ByteArray, off: Int, len: Int): Boolean
    fun isImu(frame: ByteArray): Boolean
    /** A new stream: forget the last timestamp. */
    fun reset()
    /** A report as samples and events. [tHost] in seconds. */
    fun handle(frame: ByteArray, tHost: Double): List<TrackerOutput>
}

/** RayNeo Air series: one vendor HID interface, `0x66` commands, `0x99` reports. */
class RayNeoUsb(wornThreshold: Double = 0.0) : GlassesProtocol {
    override val name = "rayneo"
    private val parser = RayNeoParser(wornThreshold)

    override fun matches(d: UsbDeviceDesc) = d.vid == RayNeoParser.VID

    override fun candidates(d: UsbDeviceDesc): List<UsbInterfaceDesc> =
        d.interfaces.filter { it.cls == UsbInterfaceDesc.HID && it.interruptIn() != null }
            .sortedBy { if (it.interruptIn()!!.maxPacket == frameSize) 0 else 1 }

    override fun startCommands() = listOf(RayNeoParser.command(RayNeoParser.CMD_INFO), RayNeoParser.command(RayNeoParser.CMD_IMU_ON))
    override fun stopCommand() = RayNeoParser.command(RayNeoParser.CMD_IMU_OFF)
    override fun imuOn() = RayNeoParser.command(RayNeoParser.CMD_IMU_ON)

    override fun isFrameStart(b: ByteArray, off: Int, len: Int): Boolean =
        len >= 1 && b[off] == 0x99.toByte() && (len < 2 || (b[off + 1].toInt() and 0xFF).let { it == RayNeoParser.TYPE_IMU || it == RayNeoParser.TYPE_ACK })

    override fun isImu(frame: ByteArray) = frame.size >= 64 && frame[0] == 0x99.toByte() && (frame[1].toInt() and 0xFF) == RayNeoParser.TYPE_IMU

    override fun reset() = parser.reset()

    override fun handle(frame: ByteArray, tHost: Double): List<TrackerOutput> {
        val (s, ev) = parser.handle(frame, tHost)
        val out = ArrayList<TrackerOutput>(2)
        if (s != null) out += TrackerOutput.Imu(s)
        when (ev) {
            is GlassesEvent.Button -> out += TrackerOutput.Event(ev.name, mapOf("code" to "%02x".format(ev.code)))
            is GlassesEvent.Info -> out += TrackerOutput.Event("info", mapOf("firmware" to (ev.firmware ?: "-"), "ids" to ev.ids.joinToString(",")))
            is GlassesEvent.Worn -> out += TrackerOutput.Event(if (ev.worn) "worn" else "removed")
            null -> {}
        }
        return out
    }
}

/** XREAL Air series (experimental, as on the desktop): the sensor on HID interface 3, `0xAA` commands. */
class XrealUsb : GlassesProtocol {
    override val name = "xreal"
    private var lastTs: Long? = null

    override fun matches(d: UsbDeviceDesc) = d.vid == XrealProtocol.VID

    override fun candidates(d: UsbDeviceDesc): List<UsbInterfaceDesc> =
        d.interfaces.filter { it.cls == UsbInterfaceDesc.HID && it.interruptIn() != null }
            .sortedBy { if (it.id == XrealProtocol.IMU_INTERFACE) 0 else 1 }

    override fun startCommands() = listOf(imuOn())
    override fun stopCommand() = XrealProtocol.command(XrealProtocol.MSG_START_IMU, byteArrayOf(0))
    override fun imuOn() = XrealProtocol.command(XrealProtocol.MSG_START_IMU, byteArrayOf(1))

    override fun isFrameStart(b: ByteArray, off: Int, len: Int): Boolean =
        len >= 1 && (b[off] == 0xAA.toByte() || (b[off] == 0x01.toByte() && (len < 2 || b[off + 1] == 0x02.toByte())))

    override fun isImu(frame: ByteArray) = XrealProtocol.parseImu(frame) != null

    override fun reset() { lastTs = null }

    override fun handle(frame: ByteArray, tHost: Double): List<TrackerOutput> {
        val (ts, g, a) = XrealProtocol.parseImu(frame) ?: return emptyList()
        val prev = lastTs
        val dt = if (prev == null) 0.001 else maxOf(0.0, (ts - prev) / 1e9)
        lastTs = ts
        val s = ImuSample(Vec3(g.x * DEG_TO_RAD, g.y * DEG_TO_RAD, g.z * DEG_TO_RAD), Vec3(a.x * G, a.y * G, a.z * G), dt, tHost)
        return listOf(TrackerOutput.Imu(s))
    }
}
