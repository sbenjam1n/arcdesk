package dev.arcdesk.app.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import dev.arcdesk.core.usb.UsbBus
import dev.arcdesk.core.usb.UsbDeviceDesc
import dev.arcdesk.core.usb.UsbEndpointDesc
import dev.arcdesk.core.usb.UsbInterfaceDesc
import dev.arcdesk.core.usb.UsbLink
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException

/**
 * The glasses driver's USB host on Android (execution plan 5.12): `UsbManager` lists devices and
 * asks for permission (a dialog, answered through a broadcast to this app only), and a
 * `UsbDeviceConnection` claims interfaces and moves data. Interrupt IN endpoints are read through
 * queued requests ([InQueue]); everything else goes with `bulkTransfer`, which Android uses for
 * interrupt endpoints too. Call [close] when done.
 */
class AndroidUsbBus(private val context: Context) : UsbBus {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val byName = ConcurrentHashMap<String, UsbDevice>()
    private val waiting = ConcurrentHashMap<String, (Boolean) -> Unit>()
    private val action = "${context.packageName}.USB_PERMISSION"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != action) return
            val d: UsbDevice? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            val granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            d?.let { waiting.remove(it.deviceName)?.invoke(granted) }
        }
    }

    init {
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, IntentFilter(action))
    }

    fun close() = runCatching { context.unregisterReceiver(receiver) }

    override fun devices(): List<UsbDeviceDesc> {
        val list = manager?.deviceList?.values.orEmpty()
        byName.keys.retainAll(list.map { it.deviceName }.toSet())
        return list.map { d -> byName[d.deviceName] = d; describe(d) }
    }

    override fun hasPermission(d: UsbDeviceDesc): Boolean = byName[d.name]?.let { manager?.hasPermission(it) } ?: false

    override fun requestPermission(d: UsbDeviceDesc, result: (Boolean) -> Unit) {
        val dev = byName[d.name]
        val m = manager
        if (dev == null || m == null) return result(false)
        waiting[d.name] = result
        // mutable, so the system can add the device and the answer; explicit (this package) as Android 14 requires
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        m.requestPermission(dev, PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags))
    }

    override fun open(d: UsbDeviceDesc): UsbLink? {
        val dev = byName[d.name] ?: return null
        val conn = manager?.openDevice(dev) ?: return null
        return AndroidUsbLink(dev, conn)
    }

    companion object {
        fun describe(d: UsbDevice) = UsbDeviceDesc(
            d.deviceName, d.vendorId, d.productId, d.productName,
            interfaces(d).distinctBy { it.id }.map { f ->
                UsbInterfaceDesc(
                    f.id, f.interfaceClass, f.interfaceSubclass, f.interfaceProtocol,
                    (0 until f.endpointCount).map { e -> f.getEndpoint(e).let { UsbEndpointDesc(it.address, it.type, it.maxPacketSize, it.interval) } },
                )
            },
        )

        /** Every interface, alternate settings included (the first of an id is setting 0). */
        fun interfaces(d: UsbDevice): List<UsbInterface> = (0 until d.interfaceCount).map { d.getInterface(it) }
    }
}

private class AndroidUsbLink(private val dev: UsbDevice, private val conn: UsbDeviceConnection) : UsbLink {
    private val endpoints = HashMap<Int, UsbEndpoint>().apply {
        for (f in AndroidUsbBus.interfaces(dev)) for (e in 0 until f.endpointCount) f.getEndpoint(e).let { putIfAbsent(it.address, it) }
    }

    private fun iface(id: Int): UsbInterface? = AndroidUsbBus.interfaces(dev).firstOrNull { it.id == id }

    override fun claim(iface: Int, force: Boolean): Boolean = iface(iface)?.let { conn.claimInterface(it, force) } ?: false

    /** Request queues by IN endpoint address; null: requests couldn't be set up there, so `bulkTransfer`. */
    private val ins = HashMap<Int, InQueue?>()

    override fun release(iface: Int) {
        val f = iface(iface) ?: return
        val addrs = (0 until f.endpointCount).map { f.getEndpoint(it).address }
        synchronized(ins) { addrs.mapNotNull { ins.remove(it) } }.forEach { it.close() }
        conn.releaseInterface(f)
    }

    override fun transfer(endpoint: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int {
        val ep = endpoints[endpoint] ?: return -1
        if (ep.direction == UsbConstants.USB_DIR_IN && ep.type == UsbConstants.USB_ENDPOINT_XFER_INT) {
            val q = synchronized(ins) {
                if (endpoint !in ins) ins[endpoint] = runCatching { InQueue(conn, ep) }.getOrNull()
                ins[endpoint]
            }
            if (q != null) return q.read(buf, len, timeoutMs)
        }
        return conn.bulkTransfer(ep, buf, len, timeoutMs)
    }

    override fun control(requestType: Int, request: Int, value: Int, index: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int =
        conn.controlTransfer(requestType, request, value, index, buf, len, timeoutMs)

    override fun close() {
        synchronized(ins) { ins.values.filterNotNull().also { ins.clear() } }.forEach { it.close() }
        conn.close()
    }
}

/**
 * An interrupt IN endpoint read through [DEPTH] queued requests, from one thread. The host polls an
 * interrupt endpoint only while a transfer is queued on it, so with one `bulkTransfer` at a time,
 * reports that come between two reads are lost: on the Sonim XP8, 4% of the glasses' 500 a second.
 * With requests queued it keeps polling while a report is handled, and the reports come in order.
 */
private class InQueue(private val conn: UsbDeviceConnection, ep: UsbEndpoint) {
    private val requests = List(DEPTH) {
        UsbRequest().also { r ->
            check(r.initialize(conn, ep)) { "the request can't be set up" }
            r.clientData = ByteBuffer.allocate(ep.maxPacketSize)
        }
    }
    private var queued = 0

    init {
        requests.forEach(::requeue)
        check(queued > 0) { "nothing could be queued" }
    }

    private fun requeue(r: UsbRequest) {
        val b = r.clientData as ByteBuffer
        b.clear()
        if (r.queue(b)) queued++
    }

    /** The next report, as `bulkTransfer` gives it: the bytes, or -1 for a timeout or an error. */
    fun read(buf: ByteArray, len: Int, timeoutMs: Int): Int {
        if (queued == 0) return -1
        val r = try {
            conn.requestWait(timeoutMs.toLong())
        } catch (e: TimeoutException) {
            null
        } ?: return -1
        queued--
        val b = r.clientData as ByteBuffer
        val n = minOf(b.position(), len)            // a finished request's position is the bytes that came
        b.flip()
        b.get(buf, 0, n)
        requeue(r)
        return n
    }

    /** Cancels what is queued and takes it back before freeing it, so the interface can be let go. */
    fun close() {
        requests.forEach { it.cancel() }
        val end = System.nanoTime() + 300_000_000L
        while (queued > 0 && System.nanoTime() < end) {
            try {
                conn.requestWait(50) ?: break
            } catch (e: TimeoutException) {
                break
            }
            queued--
        }
        requests.forEach { it.close() }
    }

    companion object {
        /** 16 reports: 32 ms at 500 a second that the reader thread may be away. */
        const val DEPTH = 16
    }
}
