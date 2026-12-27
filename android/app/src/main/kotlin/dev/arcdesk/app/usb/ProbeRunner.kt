package dev.arcdesk.app.usb

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.arcdesk.core.usb.L2Report
import dev.arcdesk.core.usb.UsbClock
import dev.arcdesk.core.usb.UsbProbe
import dev.arcdesk.core.usb.UsbProbeReport
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Runs the glasses USB probe (execution plan 6.1, spike S11) off the main thread. The service's own
 * reader is paused meanwhile, so the two don't fight over the glasses. The last report is kept in
 * `files/probe/` as JSON and text, and shared as text with the JSON after it.
 */
object ProbeRunner {
    const val SHIZUKU = "moe.shizuku.privileged.api"

    /** A probe is running: the service doesn't read the glasses meanwhile. */
    @Volatile var running = false
        private set

    private val main = Handler(Looper.getMainLooper())

    /**
     * Starts a probe unless one runs. [service] gives the service at that moment (it may start or
     * stop meanwhile). Call on the main thread; [done] comes on it too.
     */
    fun start(context: Context, service: () -> Pausable?, done: (UsbProbeReport) -> Unit): Boolean {
        if (running) return false
        running = true
        service()?.pauseUsb()
        val app = context.applicationContext
        Thread({
            val time = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()
            val report = try {
                val bus = AndroidUsbBus(app)
                try {
                    val clock = object : UsbClock {
                        override fun nanos() = SystemClock.elapsedRealtimeNanos()
                        override fun sleep(ms: Long) = Thread.sleep(ms)
                    }
                    UsbProbe(bus, clock).run(phone(app), time, l2(app))
                } finally {
                    bus.close()
                }
            } catch (e: Exception) {                // still a report, and the service gets the glasses back
                UsbProbeReport(time = time, phone = phone(app), result = "error: ${e.javaClass.simpleName}: ${e.message}")
            }
            runCatching { save(app, report) }
            main.post {
                running = false
                service()?.resumeUsb()
                done(report)
            }
        }, "usb-probe").apply { isDaemon = true; start() }
        return true
    }

    /** What the service does around a probe. */
    interface Pausable {
        fun pauseUsb()
        fun resumeUsb()
    }

    fun phone(context: Context): Map<String, String> = linkedMapOf(
        "maker" to Build.MANUFACTURER,
        "model" to Build.MODEL,
        "android" to Build.VERSION.RELEASE,
        "sdk" to Build.VERSION.SDK_INT.toString(),
        "app" to (runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"),
    )

    /** Whether Shizuku is installed and the phone is rooted (L2a and L2b, index R§26.2); only reported. */
    fun l2(context: Context): L2Report {
        val shizuku = try {
            context.packageManager.getPackageInfo(SHIZUKU, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        val root = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su").any { File(it).exists() }
        return L2Report(shizuku = shizuku, root = root)
    }

    private fun dir(context: Context) = File(context.filesDir, "probe")

    private fun save(context: Context, r: UsbProbeReport) {
        val d = dir(context).apply { mkdirs() }
        for ((name, body) in listOf("usb-probe.txt" to r.text(), "usb-probe.json" to r.json())) {
            File(d, "$name.tmp").apply { writeText(body); renameTo(File(d, name)) }
        }
    }

    /** The last report, if a probe has run. */
    fun last(context: Context): UsbProbeReport? =
        runCatching { UsbProbeReport.fromJson(File(dir(context), "usb-probe.json").readText()) }.getOrNull()

    /** One tap shares the report: the text, then the JSON. */
    fun shareIntent(r: UsbProbeReport): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "ArcDesk USB probe: ${r.result}${r.glasses?.let { ", $it" } ?: ""}")
            .putExtra(Intent.EXTRA_TEXT, r.text() + "\n\n" + r.json()),
        null,
    )
}
