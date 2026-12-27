// The USB host as the glasses driver needs it (execution plan 5.12, index R§5 and R§26): the app
// implements it over Android's UsbManager, tests over fakes with recorded frames.
package dev.arcdesk.core.usb

import java.io.Closeable

/** An endpoint's descriptor. [address] has bit 7 set for IN (device to host). */
data class UsbEndpointDesc(val address: Int, val type: Int, val maxPacket: Int = 64, val interval: Int = 1) {
    val isIn: Boolean get() = address and 0x80 != 0

    companion object {
        const val BULK = 2
        const val INTERRUPT = 3
    }
}

data class UsbInterfaceDesc(val id: Int, val cls: Int, val subclass: Int = 0, val protocol: Int = 0, val endpoints: List<UsbEndpointDesc>) {
    fun interruptIn(): UsbEndpointDesc? = endpoints.firstOrNull { it.isIn && it.type == UsbEndpointDesc.INTERRUPT }
    fun interruptOut(): UsbEndpointDesc? = endpoints.firstOrNull { !it.isIn && it.type == UsbEndpointDesc.INTERRUPT }

    companion object { const val HID = 3 }
}

/** A device as the bus lists it. [name] identifies this attachment: a replug gets a new one. */
data class UsbDeviceDesc(val name: String, val vid: Int, val pid: Int, val product: String?, val interfaces: List<UsbInterfaceDesc>) {
    /** "1bbb:af50". */
    val ids: String get() = "%04x:%04x".format(vid, pid)
}

interface UsbBus {
    fun devices(): List<UsbDeviceDesc>
    fun hasPermission(d: UsbDeviceDesc): Boolean
    /** Asks the person (Android shows a dialog); [result] is called once with the answer, on any thread. */
    fun requestPermission(d: UsbDeviceDesc, result: (Boolean) -> Unit)
    /** Opens the device, or null if it can't be opened (it went away, or something else holds it). */
    fun open(d: UsbDeviceDesc): UsbLink?
}

/** An open device. Transfers return the bytes moved, or a negative number for an error or a timeout. */
interface UsbLink : Closeable {
    fun claim(iface: Int, force: Boolean): Boolean
    fun release(iface: Int)
    /** An interrupt or bulk transfer on [endpoint] (its address). */
    fun transfer(endpoint: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int
    fun control(requestType: Int, request: Int, value: Int, index: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int
}

/** Time for the driver, so tests can run it on a virtual clock. */
interface UsbClock {
    fun nanos(): Long
    fun sleep(ms: Long)

    object System : UsbClock {
        override fun nanos() = java.lang.System.nanoTime()
        override fun sleep(ms: Long) = Thread.sleep(ms)
    }
}

/** HID class requests (HID 1.11, section 7.2), for interfaces without an OUT endpoint or whose interrupt IN fails. */
object Hid {
    const val SET_REPORT = 0x09
    const val GET_REPORT = 0x01
    const val OUT_CLASS_INTERFACE = 0x21
    const val IN_CLASS_INTERFACE = 0xA1
    const val INPUT = 1
    const val OUTPUT = 2

    fun setReport(link: UsbLink, iface: Int, data: ByteArray, timeoutMs: Int = 100): Int =
        link.control(OUT_CLASS_INTERFACE, SET_REPORT, OUTPUT shl 8, iface, data, data.size, timeoutMs)

    fun getReport(link: UsbLink, iface: Int, buf: ByteArray, timeoutMs: Int = 100): Int =
        link.control(IN_CLASS_INTERFACE, GET_REPORT, INPUT shl 8, iface, buf, buf.size, timeoutMs)
}
