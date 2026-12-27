package dev.arcdesk.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import dev.arcdesk.app.display.AndroidDisplays
import dev.arcdesk.app.display.DisplayChooser
import dev.arcdesk.app.display.DisplayInfo
import dev.arcdesk.app.display.DisplayMode
import dev.arcdesk.app.display.GlassesPresentation
import dev.arcdesk.app.gl.FrameStats
import java.io.FileDescriptor
import java.io.PrintWriter

/**
 * Keeps the glasses drawing while the phone UI is closed (execution plan 5.1, R§16). It finds the
 * glasses' display, shows a [GlassesPresentation] on it, and follows displays coming and going.
 * Foreground service type `connectedDevice`: the glasses are a USB device, and the screens come
 * over the network. `adb shell dumpsys activity service dev.arcdesk.app/.ArcDeskService` prints
 * [statusText], which the emulator and phone checks read.
 */
class ArcDeskService : Service() {
    companion object {
        private const val CHANNEL = "glasses"
        private const val NOTIFICATION_ID = 1
        /** The solid colour of execution plan 5.1, until the renderer (5.2) draws real screens. */
        const val TEST_COLOUR = 0xFF2060C0.toInt()

        fun start(context: Context) { context.startForegroundService(Intent(context, ArcDeskService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, ArcDeskService::class.java)) }
    }

    inner class LocalBinder : Binder() {
        val service: ArcDeskService get() = this@ArcDeskService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var displays: DisplayManager
    private var presentation: GlassesPresentation? = null
    private var shownOn: DisplayInfo? = null
    private var shownMode: DisplayMode? = null
    @Volatile private var lastError: String? = null

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = update()
        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == shownOn?.id) dismiss()
            update()
        }
        override fun onDisplayChanged(displayId: Int) {
            if (presentation == null) update()
        }
    }

    override fun onCreate() {
        super.onCreate()
        displays = getSystemService(DisplayManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_glasses), NotificationManager.IMPORTANCE_LOW),
        )
        displays.registerDisplayListener(listener, main)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {     // e.g. a foreground-service type the system refuses
            lastError = "startForeground: ${e.javaClass.simpleName}: ${e.message}"
            stopSelf()
            return START_NOT_STICKY
        }
        update()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        displays.unregisterDisplayListener(listener)
        dismiss()
        super.onDestroy()
    }

    /** Shows the presentation if it isn't shown and a suitable display exists. */
    private fun update() {
        if (presentation != null) return
        val choice = DisplayChooser.chooseDisplay(AndroidDisplays.all(displays)) ?: return
        val display = displays.getDisplay(choice.id) ?: return
        val mode = DisplayChooser.chooseMode(choice)
        val p = GlassesPresentation(this, display, mode?.id ?: 0, TEST_COLOUR, FrameStats())
        p.setOnDismissListener {
            if (presentation === p) {
                presentation = null
                shownOn = null
                shownMode = null
            }
        }
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            lastError = "show on display ${choice.id}: ${e.message}"
            return
        } catch (e: WindowManager.BadTokenException) {
            lastError = "show on display ${choice.id}: ${e.message}"
            return
        }
        presentation = p
        shownOn = choice
        shownMode = mode
        lastError = null
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun dismiss() {
        presentation?.dismiss()
        presentation = null
        shownOn = null
        shownMode = null
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = shownOn?.let { getString(R.string.notification_drawing, it.name) } ?: getString(R.string.notification_waiting)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    /** One line per fact, `key=value` where a script reads it. */
    fun statusText(): String = buildString {
        appendLine("service=running")
        for (d in AndroidDisplays.all(displays)) {
            append("display ${d.id} \"${d.name}\"")
            if (d.presentation) append(" presentation")
            appendLine(" current=${d.currentMode} modes=${d.modes.joinToString(",")}")
        }
        val p = presentation
        val shown = shownOn
        if (p != null && shown != null) {
            val s = p.stats
            appendLine("presentation=shown display=${shown.id} mode=${shownMode}")
            appendLine("frames=${s.frames} fps=${"%.1f".format(s.fps)} maxIntervalMs=${"%.1f".format(s.maxIntervalMs)} surface=${s.width}x${s.height}")
            if (s.glRenderer.isNotEmpty()) appendLine("gl=${s.glRenderer}")
            s.error?.let { appendLine("glError=$it") }
        } else {
            appendLine("presentation=none")
        }
        lastError?.let { appendLine("error=$it") }
    }

    override fun dump(fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        writer.print(statusText())
    }
}
