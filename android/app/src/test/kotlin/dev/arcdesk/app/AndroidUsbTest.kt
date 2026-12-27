package dev.arcdesk.app

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Looper
import android.os.Parcelable
import androidx.test.core.app.ApplicationProvider
import dev.arcdesk.app.usb.AndroidUsbBus
import dev.arcdesk.app.usb.ProbeRunner
import dev.arcdesk.core.usb.UsbDeviceDesc
import dev.arcdesk.core.usb.UsbEndpointDesc
import dev.arcdesk.core.usb.UsbInterfaceDesc
import dev.arcdesk.core.usb.UsbProbeReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.lang.reflect.Proxy

/**
 * The glasses driver's Android side (execution plan 5.12): devices as `UsbManager` lists them, the
 * permission answer coming back by broadcast, and the service reading the sensor when the config
 * allows. The driver itself is tested against fakes in core (UsbGlassesTrackerTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidUsbTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(UsbManager::class.java)

    /** A RayNeo-like device: the vendor HID interface 2 with interrupt IN 0x84 and OUT 0x05 (hidden constructors). */
    private fun glasses(name: String = "/dev/bus/usb/001/002"): UsbDevice {
        val i = Int::class.javaPrimitiveType!!
        val z = Boolean::class.javaPrimitiveType!!
        fun ep(addr: Int) = UsbEndpoint::class.java.getConstructor(i, i, i, i).newInstance(addr, 3, 64, 1)
        val intf = UsbInterface::class.java.getConstructor(i, i, String::class.java, i, i, i).newInstance(2, 0, "sensor", 3, 0, 0)
        UsbInterface::class.java.getMethod("setEndpoints", Array<Parcelable>::class.java).invoke(intf, arrayOf<Parcelable>(ep(0x84), ep(0x05)))
        val cfg = UsbConfiguration::class.java.getConstructor(i, String::class.java, i, i).newInstance(1, "config", 0x80, 250)
        UsbConfiguration::class.java.getMethod("setInterfaces", Array<Parcelable>::class.java).invoke(cfg, arrayOf<Parcelable>(intf))
        val builder = Class.forName("android.hardware.usb.UsbDevice\$Builder")
        val b = builder.getConstructor(
            String::class.java, i, i, i, i, i, String::class.java, String::class.java, String::class.java,
            Array<UsbConfiguration>::class.java, String::class.java, z, z, z, z, z,
        ).newInstance(name, 0x1BBB, 0xAF50, 0, 0, 0, "RayNeo", "RayNeo Air", "1.0", arrayOf(cfg), "0001", false, false, false, false, false)
        val reader = Class.forName("android.hardware.usb.IUsbSerialReader")
        val proxy = Proxy.newProxyInstance(reader.classLoader, arrayOf(reader)) { _, m, _ -> if (m.name == "getSerial") "0001" else null }
        return builder.getMethod("build", reader).invoke(b, proxy) as UsbDevice
    }

    @Test fun devicesAreDescribedForTheDriver() {
        shadowOf(manager).addOrUpdateUsbDevice(glasses(), true)
        val bus = AndroidUsbBus(context)
        val d = bus.devices().single()
        val sensor = UsbInterfaceDesc(2, 3, 0, 0, listOf(UsbEndpointDesc(0x84, 3, 64, 1), UsbEndpointDesc(0x05, 3, 64, 1)))
        assertEquals(UsbDeviceDesc("/dev/bus/usb/001/002", 0x1BBB, 0xAF50, "RayNeo Air", listOf(sensor)), d)
        assertEquals("1bbb:af50", d.ids)
        assertTrue(bus.hasPermission(d))
        bus.close()
    }

    @Test fun thePermissionAnswerComesBackByBroadcast() {
        val dev = glasses()
        shadowOf(manager).addOrUpdateUsbDevice(dev, false)
        val bus = AndroidUsbBus(context)
        val d = bus.devices().single()
        assertFalse(bus.hasPermission(d))
        var answer: Boolean? = null
        bus.requestPermission(d) { answer = it }
        // what the system sends once the person has answered the dialog
        context.sendBroadcast(
            Intent("${context.packageName}.USB_PERMISSION").setPackage(context.packageName)
                .putExtra(UsbManager.EXTRA_DEVICE, dev).putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, true),
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(true, answer)
        bus.close()
    }

    private fun usbLines(s: ArcDeskService, want: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 5000
        while (true) {
            val lines = s.statusText().lines().filter { it.startsWith("usb") }
            if (want(lines) || System.currentTimeMillis() > end) return lines
            Thread.sleep(50)
        }
    }

    @Test fun theServiceLooksForTheGlassesAndOpensThem() {
        val s = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        val none = usbLines(s) { l -> l.any { "usbFailures=F1" in it } }
        assertTrue(none.toString(), none.first().startsWith("usb usbState=searching usbDevice=-"))
        assertTrue(none.toString(), none.any { it.startsWith("usbFailure=F1 ") })
        // glasses plugged in, with permission: opened, and the sensor's interface claimed and probed
        // (Robolectric's connection sends no motion frames)
        shadowOf(manager).addOrUpdateUsbDevice(glasses(), true)
        val found = usbLines(s) { l -> l.any { "usbDevice=1bbb:af50" in it && " usbInterface=2 " in it } }
        assertTrue(found.toString(), found.first().contains("usbDevice=1bbb:af50 usbProtocol=rayneo usbLevel=L0"))
        assertFalse(found.toString(), found.any { it.startsWith("usbFailure=F1") })
        s.onDestroy()
    }

    @Test fun theProbeTakesTheGlassesFromTheServiceAndSharesItsReport() {
        val s = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        assertTrue(usbLines(s) { it.isNotEmpty() }.isNotEmpty())
        var report: UsbProbeReport? = null
        assertTrue(ProbeRunner.start(context, { s }) { report = it })
        assertTrue(ProbeRunner.running)
        assertFalse(ProbeRunner.start(context, { s }) {})                  // one at a time
        // the service let go of the glasses, and doesn't take them back on a new start
        s.onStartCommand(null, 0, 2)
        assertEquals(emptyList<String>(), s.statusText().lines().filter { it.startsWith("usb") })
        val end = System.currentTimeMillis() + 10_000
        while (report == null && System.currentTimeMillis() < end) {
            Thread.sleep(20)
            // Robolectric's SystemClock, which the probe times itself by, moves only when told to
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
        val r = report!!
        assertFalse(ProbeRunner.running)
        assertEquals("no glasses", r.result)
        assertEquals(listOf("F1"), r.failures.map { it.code })
        assertEquals(Build.MODEL, r.phone["model"])
        assertEquals("0.1.0", r.phone["app"])
        // the service reads the glasses again
        assertTrue(usbLines(s) { it.isNotEmpty() }.isNotEmpty())
        // kept as JSON and text
        assertEquals(r, ProbeRunner.last(context))
        assertEquals(r.text(), File(context.filesDir, "probe/usb-probe.txt").readText())
        // one tap shares the text, then the JSON
        val share = ProbeRunner.shareIntent(r)
        assertEquals(Intent.ACTION_CHOOSER, share.action)
        val inner = share.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("text/plain", inner.type)
        assertEquals("ArcDesk USB probe: no glasses", inner.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(r.text() + "\n\n" + r.json(), inner.getStringExtra(Intent.EXTRA_TEXT))
        s.onDestroy()
    }
}
