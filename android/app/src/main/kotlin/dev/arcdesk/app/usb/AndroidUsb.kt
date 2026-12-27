package dev.arcdesk.app.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import dev.arcdesk.core.usb.UsbBus
import dev.arcdesk.core.usb.UsbDeviceDesc
import dev.arcdesk.core.usb.UsbEndpointDesc
import dev.arcdesk.core.usb.UsbInterfaceDesc
import dev.arcdesk.core.usb.UsbLink
import java.util.concurrent.ConcurrentHashMap

/**
 * The glasses driver's USB host on Android (execution plan 5.12): `UsbManager` lists devices and
 * asks for permission (a dialog, answered through a broadcast to this app only), and a
 * `UsbDeviceConnection` claims interfaces and moves data. Interrupt endpoints are read and written
 * with `bulkTransfer`, which Android uses for both. Call [close] when done.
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

    override fun release(iface: Int) {
        iface(iface)?.let { conn.releaseInterface(it) }
    }

    override fun transfer(endpoint: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int =
        endpoints[endpoint]?.let { conn.bulkTransfer(it, buf, len, timeoutMs) } ?: -1

    override fun control(requestType: Int, request: Int, value: Int, index: Int, buf: ByteArray, len: Int, timeoutMs: Int): Int =
        conn.controlTransfer(requestType, request, value, index, buf, len, timeoutMs)

    override fun close() = conn.close()
}
