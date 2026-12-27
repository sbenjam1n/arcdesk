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
import android.os.SystemClock
import android.view.WindowManager
import dev.arcdesk.app.display.AndroidDisplays
import dev.arcdesk.app.display.DisplayChooser
import dev.arcdesk.app.display.DisplayInfo
import dev.arcdesk.app.display.DisplayMode
import dev.arcdesk.app.display.GlassesPresentation
import dev.arcdesk.app.gl.FrameDrawer
import dev.arcdesk.app.gl.FrameStats
import dev.arcdesk.app.gl.Hud
import dev.arcdesk.app.gl.SolidColourDrawer
import dev.arcdesk.app.gl.TestSceneDrawer
import dev.arcdesk.app.gl.TestSource
import dev.arcdesk.core.Config
import dev.arcdesk.core.Quat
import java.io.File
import java.io.FileDescriptor
import java.io.PrintWriter

/**
 * Keeps the glasses drawing while the phone UI is closed (execution plan 5.1, R§16). It finds the
 * glasses' display, shows a [GlassesPresentation] on it, and follows displays coming and going.
 * It draws the config's screens (`files/config.json`, the desktop's format; defaults without it)
 * with synthetic sources until real ones exist (5.2, 5.3). Start extras: `scene` = `pattern`
 * (default), `pieces`, `random` or `surface` (see [TestSource]) or `colour` (5.1's solid colour);
 * `still` = true to stop the pattern's marker at t = 0; and `hud` to show the overlay without head tracking, e.g. `lost,following,calibrating=0.5,flash` (tests).
 * Foreground service type `connectedDevice`: the glasses are a USB device, and the screens come
 * over the network. `adb shell dumpsys activity service dev.arcdesk.app/.ArcDeskService` prints
 * [statusText], which the emulator and phone checks read.
 */
class ArcDeskService : Service() {
    companion object {
        private const val CHANNEL = "glasses"
        private const val NOTIFICATION_ID = 1
        /** The `hud` start extra: comma-separated `lost`, `following`, `flash`, `calibrating=0.5`. */
        fun parseHud(spec: String?): Hud {
            var h = Hud()
            for (part in spec.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                h = when {
                    part == "lost" -> h.copy(trackerLost = true)
                    part == "following" -> h.copy(following = true)
                    part == "flash" -> h.copy(flashUntil = Double.MAX_VALUE)
                    part.startsWith("calibrating=") -> h.copy(calibrating = part.substringAfter('=').toDoubleOrNull())
                    else -> h
                }
            }
            return h
        }

        /** The solid colour of execution plan 5.1, until the renderer (5.2) draws real screens. */
        const val TEST_COLOUR = 0xFF2060C0.toInt()

        fun start(context: Context, scene: String? = null, still: Boolean = false, hud: String? = null) {
            val i = Intent(context, ArcDeskService::class.java)
            scene?.let { i.putExtra("scene", it) }
            hud?.let { i.putExtra("hud", it) }
            i.putExtra("still", still)
            context.startForegroundService(i)
        }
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
    private var scene = "pattern"
    /** The drawer the render thread has now, for the sources' status. */
    @Volatile private var drawing: FrameDrawer? = null
    private var still = false
    private var hudSpec = ""
    private var config = Config()
    private var configNote = "defaults"
    private val started = SystemClock.elapsedRealtimeNanos()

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
        val newScene = intent?.getStringExtra("scene") ?: "pattern"
        val newStill = intent?.getBooleanExtra("still", false) ?: false
        val newHud = intent?.getStringExtra("hud") ?: ""
        val oldConfig = config
        loadConfig()
        if (presentation != null && (newScene != scene || newStill != still || newHud != hudSpec || config != oldConfig)) dismiss()
        scene = newScene
        still = newStill
        hudSpec = newHud
        update()
        return START_NOT_STICKY
    }

    private fun loadConfig() {
        val f = File(filesDir, "config.json")
        if (!f.exists()) {
            config = Config()
            configNote = "defaults"
            return
        }
        try {
            config = Config.fromJson(f.readText())
            configNote = f.path
        } catch (e: Exception) {    // a broken file must not stop the glasses: defaults, and say why
            config = Config()
            configNote = "defaults (${f.name}: ${e.javaClass.simpleName}: ${e.message})"
        }
    }

    private fun drawer(): FrameDrawer = when (scene) {
        "colour" -> SolidColourDrawer(TEST_COLOUR)
        else -> {
            val clock: () -> Double = if (still) ({ 0.0 }) else ({ (SystemClock.elapsedRealtimeNanos() - started) / 1e9 })
            val hud = parseHud(hudSpec)
            val kind = TestSceneDrawer.parseKind(scene) ?: TestSource.PATTERN
            // head tracking steers it in 5.4
            TestSceneDrawer(config, kind, still, view = { Quat.IDENTITY }, clock = clock, hud = { hud })
        }
    }.also { drawing = it }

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
        val p = GlassesPresentation(this, display, mode?.id ?: 0, ::drawer, FrameStats())
        p.setOnDismissListener {
            if (presentation === p) {
                // Android took it down, not us: it does that when the display changes size, as the
                // glasses do between 2D (1920×1080) and side-by-side 3D (3840×1080). Show it again.
                presentation = null
                shownOn = null
                shownMode = null
                main.post { update() }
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
            appendLine("presentation=shown display=${shown.id} requestedMode=${shownMode}")
            appendLine("scene=$scene still=$still hud=${hudSpec.ifEmpty { "-" }} screens=${config.screens.size} stereo=${config.stereo}")
            appendLine("config=$configNote")
            appendLine("frames=${s.frames} fps=${"%.1f".format(s.fps)} maxIntervalMs=${"%.1f".format(s.maxIntervalMs)} surface=${s.width}x${s.height}")
            appendLine("render=${s.phase} initMs=${s.initMs} firstFrameMs=${s.firstFrameMs}")
            if (s.glRenderer.isNotEmpty()) appendLine("gl=${s.glRenderer}")
            s.error?.let { appendLine("glError=$it") }
            drawing?.sources?.let { list ->
                if (list.isNotEmpty()) appendLine("sources=${list.size} settled=${list.count { it.settled }}")
                drawing?.budget?.let {
                    appendLine("uploadBudgetMs=${it.frameNanos / 1e6} uploadMBps=${"%.0f".format(1000 / it.nanosPerByte)}")
                }
                for (src in list) {
                    val st = src.stats
                    appendLine(
                        "source ${src.label} ${if (src.external) "external" else "pixels"} ${src.width}x${src.height}" +
                            " produced=${st.produced} uploads=${st.uploads} rects=${st.rects} mb=${"%.1f".format(st.bytes / 1e6)}" +
                            " updateMs=${st.updateNanos / 1_000_000} waitMs=${st.waitNanos / 1_000_000} deferred=${st.deferred}",
                    )
                }
            }
        } else {
            appendLine("presentation=none")
        }
        lastError?.let { appendLine("error=$it") }
    }

    override fun dump(fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        writer.print(statusText())
    }
}
