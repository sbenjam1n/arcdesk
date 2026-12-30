package dev.arcdesk.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.net.nsd.NsdManager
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
import dev.arcdesk.app.gl.ScreensDrawer
import dev.arcdesk.app.gl.SolidColourDrawer
import dev.arcdesk.app.gl.TestSource
import dev.arcdesk.app.source.VncHub
import dev.arcdesk.app.input.InputRouter
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.TermTarget
import dev.arcdesk.app.input.VncTarget
import dev.arcdesk.app.term.FileKnownHosts
import dev.arcdesk.app.term.TermHub
import dev.arcdesk.app.term.TermSource
import dev.arcdesk.app.secrets.KeystoreCipher
import dev.arcdesk.app.secrets.SecretStore
import dev.arcdesk.app.secrets.SecureSshKeyStorage
import dev.arcdesk.core.ConfigChange
import dev.arcdesk.core.Panel
import dev.arcdesk.core.Host
import dev.arcdesk.core.deg
import dev.arcdesk.core.withHostLayout
import dev.arcdesk.core.ssh.HostKeyPrompt
import dev.arcdesk.core.ssh.HostApi
import dev.arcdesk.core.ssh.SshAuth
import dev.arcdesk.core.ssh.SshHost
import dev.arcdesk.core.ssh.SshKeyInfo
import dev.arcdesk.core.ssh.SshKeyType
import dev.arcdesk.core.ssh.SshKeys
import dev.arcdesk.app.tracking.LiveSteering
import dev.arcdesk.app.tracking.PhoneTracker
import dev.arcdesk.app.tracking.bridgeSteering
import dev.arcdesk.app.usb.AndroidUsbBus
import dev.arcdesk.app.usb.ProbeRunner
import dev.arcdesk.app.doc.PdfHub
import dev.arcdesk.app.doc.PdfTarget
import dev.arcdesk.app.media.MirrorHub
import dev.arcdesk.app.media.VideoHub
import dev.arcdesk.app.media.VideoTarget
import dev.arcdesk.app.web.WebHub
import dev.arcdesk.app.web.WebTarget
import dev.arcdesk.app.web.WebViewInput
import dev.arcdesk.core.AxisMap
import dev.arcdesk.core.TrackerOutput
import dev.arcdesk.core.usb.RayNeoUsb
import dev.arcdesk.core.usb.UsbClock
import dev.arcdesk.core.usb.UsbGlassesTracker
import dev.arcdesk.core.usb.XrealUsb
import dev.arcdesk.app.net.Discovery
import dev.arcdesk.core.net.WakeOnLan
import dev.arcdesk.app.tracking.ReplaySteering
import dev.arcdesk.core.BridgeTracker
import dev.arcdesk.core.Config
import dev.arcdesk.core.Source
import dev.arcdesk.core.ImuSample
import dev.arcdesk.core.HeadTracker
import dev.arcdesk.core.PanView
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ReplayDriver
import dev.arcdesk.core.deg
import java.io.File
import java.io.FileDescriptor
import java.io.PrintWriter
import kotlin.concurrent.thread

/** A screen's width range and step, the panel's (index R§17). */
private val WIDTH = dev.arcdesk.core.Panel.SCREEN.first { it.key == "width" }

/**
 * Keeps the glasses drawing while the phone UI is closed (execution plan 5.1, R§16). It finds the
 * glasses' display, shows a [GlassesPresentation] on it, and follows displays coming and going.
 * It draws the config's screens (`files/config.json`, the desktop's format; defaults without it)
 * with synthetic sources until real ones exist (5.2, 5.3). Start extras: `scene` = `pattern`
 * (default), `pieces`, `random` or `surface` (see [TestSource]) or `colour` (5.1's solid colour);
 * `still` = true to stop the pattern's marker at t = 0; `replay` = a recording in `files/` (ADIM) to
 * steer the view with instead of the glasses, played in real time, or held at step `replayStep`
 * (an int, 60 steps a second) with the marker at that moment (5.4); `bridge` = `host:port` of a
 * desktop `arcdesk imu-bridge` to steer it live (`on` for 127.0.0.1:7701, through `adb reverse`;
 * 5.5); `hud` to show the overlay without head tracking, e.g. `lost,following,calibrating=0.5,flash`;
 * `vncPointer` = `x,y` to put every VNC host's pointer there (framebuffer pixels; until input, 5.8);
 * `digest` = true to read every texture back once and show its CRC (tests); `sshTrust` = host key
 * fingerprints (`SHA256:...`, comma-separated) to accept on first use, until the phone UI asks (5.9;
 * kept for later starts without it);
 * `termDump` = true to write each terminal's text to `files/term-<screen>.txt` (tests);
 * and `videoQueue` = false to latch video frames on the renderer's frames instead of as they
 * arrive ([VideoHub.queued], 9.3; tests). Screens
 * whose source is `vnc:<host>` show that host ([VncHub], 5.6), `ssh:<host>` a terminal on it
 * ([TermHub], 5.7, logging in with the app's own key, shown in the status); the others show the
 * synthetic source.
 * Foreground service type `connectedDevice`: the glasses are a USB device, and the screens come
 * over the network. `adb shell dumpsys activity service dev.arcdesk.app/.ArcDeskService` prints
 * [statusText], which the emulator and phone checks read.
 */
class ArcDeskService : Service(), ProbeRunner.Pausable {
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

        /** Test extras the service takes (see the class comment); others are ignored. */
        val TEST_EXTRAS = listOf("scene", "still", "hud", "replay", "replayStep", "bridge", "vncPointer", "digest", "sshTrust", "termDump", "videoQueue")

        fun start(context: Context, extras: android.os.Bundle? = null) {
            val i = Intent(context, ArcDeskService::class.java)
            if (extras != null) {
                val pass = android.os.Bundle(extras)
                for (k in extras.keySet()) if (k !in TEST_EXTRAS) pass.remove(k)
                i.putExtras(pass)
            }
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
    private var replayName = ""
    private var replayStep = -1
    /** The `replay` recording's samples, read at start; null without one or when it can't be read. */
    private var replaySamples: List<ImuSample>? = null
    /** What steers the view when a recording does; for the status. */
    @Volatile private var steering: ReplaySteering? = null
    private var replayNote = ""
    private var bridgeSpec = ""
    /** Live steering from a desktop bridge, while the `bridge` extra names one. */
    @Volatile private var bridge: LiveSteering<BridgeTracker>? = null
    /** The glasses' own motion sensor over USB (5.12), while the config's tracker allows it. */
    @Volatile private var usb: LiveSteering<UsbGlassesTracker>? = null
    private var usbBus: AndroidUsbBus? = null
    private var usbSpec: String? = null
    /** The phone's own motion sensor (L7, execution plan 12.5), while the config's tracker is `phone`. */
    @Volatile private var phone: LiveSteering<PhoneTracker>? = null
    /** The view turned by hand: a drag on the trackpad in look mode, or focus moved by swipe (L7, 12.5). */
    val pan = PanView()
    private var bridgeNote = ""
    private var config = Config()
    private var configNote = "defaults"
    /** The VNC hosts the config's screens show; rebuilt when the config changes. */
    @Volatile private var vnc: VncHub? = null
    /** Where the phone's keys, text and trackpad go (5.8); rebuilt with the screens that take input. */
    @Volatile var input: InputRouter? = null
        private set
    /** The terminals the config's screens show; rebuilt when the config or [sshTrust] changes. */
    @Volatile private var term: TermHub? = null
    /** The config's `web:` screens (9.2); made once, kept across rebuilds of the glasses' picture. */
    private val web by lazy { WebHub(this, main) }
    /** The config's `pdf:` screens (9.5); a document stays open across rebuilds, like a web page. */
    private val docs by lazy { PdfHub(this) }
    /** The config's `video:` screens (9.3); a video plays on across rebuilds. */
    private val videos by lazy { VideoHub(this) }
    /** The config's `mirror` screens (9.1): the phone's screen, once the user consents. */
    private val mirrors by lazy { MirrorHub(this, main, ::captureEnded) }
    @Volatile private var mirrorNote: String? = null

    /** The capture ended: the service no longer claims media projection. */
    private fun captureEnded() {
        try {
            startForeground(NOTIFICATION_ID, notification(), foregroundTypes())
        } catch (e: RuntimeException) {
            lastError = "startForeground: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /** Whether the phone's screen is being captured for a mirror screen. */
    val capturingPhone: Boolean get() = mirrors.running

    /** The foreground types: a connected device, and media projection while the phone's screen is captured. */
    private fun foregroundTypes(): Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
        if (mirrors.running) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0

    /**
     * The user consented to capturing the phone's screen ([code] and [data] from the consent
     * activity). Android 14 wants the media-projection foreground type before the projection is taken.
     */
    fun startMirror(code: Int, data: Intent) {
        // no mirror screen on the glasses (not started, or none in the config): no capture to sit idle
        if (mirrors.all.isEmpty()) {
            mirrorNote = "no mirror screen showing"
            return
        }
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            if (p == null) {
                mirrorNote = "no projection"
                captureEnded()
                return
            }
            mirrors.start(p)
            mirrorNote = null
        } catch (e: RuntimeException) {
            mirrorNote = "${e.javaClass.simpleName}: ${e.message}"
            captureEnded()
        }
    }

    private var sshTrust = emptySet<String>()
    /** Host keys seen but not trusted: "host:port type fingerprint". */
    private val sshAsked = java.util.concurrent.CopyOnWriteArraySet<String>()
    /**
     * Passwords, passphrases and private keys, encrypted with a key that stays in the Android
     * Keystore (5.10, index R§12). Secrets in `files/secrets-import` are taken in at each start.
     */
    private val secrets by lazy { SecretStore(File(filesDir, "secrets"), KeystoreCipher()) }
    private val keyStorage by lazy { SecureSshKeyStorage(File(filesDir, "ssh/keys"), secrets) }
    private val sshKeys by lazy { SshKeys(keyStorage) }
    /** Secrets taken in from import files since the service started. */
    private var imported = 0
    /** The last problem with the secrets, without its message (which might quote one). */
    @Volatile private var secretsNote: String? = null
    private val knownHosts by lazy { FileKnownHosts(File(filesDir, "ssh/known_hosts")) }
    /** The app's own SSH key, made on first use (index SSH-06), kept encrypted (5.10). */
    @Volatile private var sshKey: SshKeyInfo? = null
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
            startForeground(NOTIFICATION_ID, notification(), foregroundTypes())
        } catch (e: RuntimeException) {     // e.g. a foreground-service type the system refuses
            lastError = "startForeground: ${e.javaClass.simpleName}: ${e.message}"
            stopSelf()
            return START_NOT_STICKY
        }
        val newScene = intent?.getStringExtra("scene") ?: "pattern"
        val newStill = intent?.getBooleanExtra("still", false) ?: false
        val newHud = intent?.getStringExtra("hud") ?: ""
        val newReplay = intent?.getStringExtra("replay") ?: ""
        val newReplayStep = intent?.getIntExtra("replayStep", -1) ?: -1
        val newBridge = intent?.getStringExtra("bridge") ?: ""
        val newVideoQueue = intent?.getBooleanExtra("videoQueue", true) ?: true
        val queueChanged = newVideoQueue != videos.queued
        videos.queued = newVideoQueue       // before the rebuild: video sources ask at attach
        val oldConfig = config
        saveNow()               // an edit from the panel not yet written must not be lost to the reload
        loadConfig()
        val bridgeChanged = newBridge != bridgeSpec || (newBridge.isNotEmpty() && config != oldConfig)
        if (presentation != null && (newScene != scene || newStill != still || newHud != hudSpec || config != oldConfig ||
                newReplay != replayName || newReplayStep != replayStep || bridgeChanged || queueChanged)
        ) {
            dismiss()
        }
        if (bridgeChanged) startBridge(newBridge)
        startUsb()
        startPhone()
        // trackers kept running take the reloaded mode too: they used to keep the one they started with
        steerWith(config)
        val newSecrets = importSecrets() > 0
        // without the extra, the fingerprints passed before still hold
        val newTrust = intent?.getStringExtra("sshTrust")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: sshTrust
        val newTerm = term == null || config != oldConfig || newTrust != sshTrust || newSecrets
        // SSH first: VNC hosts with via_ssh tunnel through its connections. New secrets log in again.
        if (newTerm) startTerminals(newTrust, reuse = !newSecrets)
        if (vnc == null || config != oldConfig || newSecrets) startVnc()
        web.sync(config)
        docs.sync(config)
        videos.sync(config)
        mirrors.sync(config)
        if (newTerm) startInput()
        intent?.getStringExtra("vncPointer")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 }?.let { (x, y) ->
            vnc?.hosts?.forEach { it.placePointer(x, y) }
        }
        scene = newScene
        still = newStill
        hudSpec = newHud
        replayStep = newReplayStep
        if (newReplay != replayName || replaySamples == null) loadReplay(newReplay)
        update()
        if (intent?.getBooleanExtra("termDump", false) == true) dumpTerminals()
        if (intent?.getBooleanExtra("digest", false) == true) {
            drawing?.sources?.forEach { it.stats.digest = null }
            drawing?.requestDigest()
        }
        return START_NOT_STICKY
    }

    /** The running trackers take [c]'s pose settings (mode, follow, prediction, jitter) from the next frame. */
    private fun steerWith(c: Config) {
        val s = c.poseSettings()
        bridge?.settings(s)
        usb?.settings(s)
        phone?.settings(s)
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

    // ---------------------------------------------------------------- the phone's panel (5.9)

    /** The config the panel edits. Main thread. */
    val currentConfig: Config get() = config
    /** Panel edits taken live, and those that rebuilt the screens. */
    var liveEdits = 0; private set
    var rebuilds = 0; private set
    /** Times the presentation was shown: a live edit doesn't show it again. */
    var shows = 0; private set
    /** The panel's Hide: the glasses show no screens. */
    var hidden = false
        set(v) { field = v; (drawing as? ScreensDrawer)?.hidden = v }
    private val save = Runnable { saveNow() }
    private var unsaved = false

    /**
     * Applies the panel's [new] config (main thread): placement, looks and tracking live, from the
     * next frame; a change to the screens rebuilds them, and one to hosts or sources reconnects too
     * (see [ConfigChange]). Saved to `files/config.json` shortly after.
     */
    fun applyConfig(new: Config) {
        val change = ConfigChange.of(config, new)
        if (change == ConfigChange.NONE) return
        config = new
        unsaved = true
        main.removeCallbacks(save)
        main.postDelayed(save, 300)
        steerWith(new)
        if (change == ConfigChange.LIVE) {
            (drawing as? ScreensDrawer)?.update(new)
            input?.updateScreens(new.screens)
            liveEdits++
            return
        }
        if (change == ConfigChange.CONNECTIONS) {
            startTerminals(sshTrust)        // first: VNC may tunnel through its connections
            startVnc()
        }
        web.sync(new)
        docs.sync(new)
        videos.sync(new)
        mirrors.sync(new)
        startUsb()
        startPhone()
        startInput()
        dismiss()
        update()
        rebuilds++
    }

    private fun saveNow() {
        if (!unsaved) return
        unsaved = false
        main.removeCallbacks(save)
        try {
            val f = File(filesDir, "config.json")
            val tmp = File(filesDir, "config.json.tmp")
            tmp.writeText(config.toJson())
            if (!tmp.renameTo(f)) error("rename failed")
            configNote = f.path
        } catch (e: Exception) {
            lastError = "save config: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /** The screen a resizing pinch began on, and its width then. */
    private var pinchFrom: Pair<Int, Double>? = null
    @Volatile var pinches = 0L; private set

    /**
     * A pinch on the trackpad (execution plan 9.6): the screen with input focus, else the one in
     * view, takes [factor] times the width it had when the pinch began, within the panel's range.
     * Applied live and saved as the panel's changes are; [done] when the fingers lift.
     */
    fun resizeInView(factor: Double, done: Boolean) {
        val c = config
        val from = pinchFrom ?: run {
            val i = input?.focused?.takeIf { it in c.screens.indices }
                ?: (drawing as? ScreensDrawer)?.lastView?.let { v -> dev.arcdesk.core.GazeFocus().update(v, c.screens) }?.takeIf { it in c.screens.indices }
                ?: c.screens.indexOfFirst { it.enabled }.takeIf { it >= 0 }
                ?: return
            (i to c.screens[i].width).also { pinchFrom = it; pinches++ }
        }
        if (done) pinchFrom = null
        val (i, w0) = from
        val sc = c.screens.getOrNull(i) ?: return
        val w = WIDTH.snap(w0 * factor)
        if (w != sc.width) applyConfig(c.copy(screens = c.screens.toMutableList().also { it[i] = sc.copy(width = w) }))
    }

    /** Recenters the scene where the head points, and undoes the pan: straight ahead is the centre again. */
    fun recenter() {
        pan.reset()
        (bridge ?: usb ?: phone)?.recenter()
    }

    /** What steers the default scene: the glasses' sensor once it has sent motion, else the phone's if the config says so. */
    private fun steeringHead(): LiveSteering<out HeadTracker>? {
        usb?.takeIf { it.tracker.everStreamed }?.let { return it }
        return phone
    }

    /** Whether a tracker turns the view as the head (or phone) moves, so a swipe shouldn't turn it too. */
    private fun headSteers(): Boolean =
        config.mode != "locked" && (bridge != null || steering != null || usb?.tracker?.everStreamed == true || phone?.tracker?.connected == true)

    /** The head's yaw in degrees, positive to the right, as last drawn (for the panel's map). */
    val headYaw: Double get() = (drawing as? ScreensDrawer)?.lastView?.let { -deg(it.yawPitchRoll().first) } ?: 0.0

    /** One of the config's hosts and how its connection is. */
    data class HostState(val host: Host, val state: String, val hasPassword: Boolean)

    fun hostStates(): List<HostState> = config.hosts.map { h ->
        val st = when (h.kind) {
            "vnc" -> vnc?.hosts?.firstOrNull { it.hostId == h.id }?.let { v ->
                if (v.connected) "connected" else v.session.stats().lastError?.let { "not connected: $it" } ?: "connecting"
            } ?: "not used"
            "ssh" -> (term?.hosts?.get(h.id)?.state?.let { stateName(it) } ?: "not used") + modeDState(h.id)
            else -> "unknown kind"
        }
        HostState(h, st, has(SecretStore.password(h.kind, h.id)))
    }

    /** How the last "Its screens" (Mode D) on SSH host [id] went, for its line on the Hosts tab. */
    private fun modeDState(id: String): String = if (modeDHost != id) "" else when (modeD) {
        "fetching" -> "; its screens: asking the computer"
        "applied" -> "; its screens: $modeDScreens placed" + (modeDNote?.let { " ($it)" } ?: "")
        "failed" -> "; its screens: ${modeDNote ?: "failed"}"
        else -> ""
    }

    private fun stateName(s: SshHost.State): String = when (s) {
        is SshHost.State.Connected -> "connected"
        is SshHost.State.Connecting -> "connecting"
        is SshHost.State.Waiting -> "waiting to try again (${s.cause.javaClass.simpleName})"
        is SshHost.State.Failed -> "failed: ${s.cause.message}"
        SshHost.State.Idle -> "idle"
        SshHost.State.Closed -> "closed"
    }

    /** Host keys a connection was offered and that nobody has trusted yet: "host:port type fingerprint". */
    fun pendingHostKeys(): List<String> = sshAsked.toList()

    /** Trusts the host key with [fingerprint] (one of [pendingHostKeys]) and connects again. */
    fun trustHostKey(fingerprint: String) {
        startTerminals(sshTrust + fingerprint)
        reconnected()
    }

    /** Stores (or with null, forgets) a host's password, encrypted, and connects again. */
    fun setPassword(host: Host, password: CharArray?) {
        val name = SecretStore.password(host.kind, host.id)
        try {
            if (password == null) secrets.delete(name)
            else {
                val b = String(password).toByteArray()
                secrets.put(name, b)
                b.fill(0)
            }
        } catch (e: Exception) {
            secretsNote = "$name: ${e.javaClass.simpleName}"
        }
        startTerminals(sshTrust, reuse = false)     // log in again with the new password
        startVnc()
        reconnected()
    }

    // Wake-on-LAN and discovery (execution plan 5.11, index R§8.9)

    private val wolLast = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val wolSent = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var wolNote: String? = null

    /**
     * Sends [h]'s Wake-on-LAN packet, if it has a MAC address: to the networks' broadcast addresses
     * and to its own address. A connection calls this before each attempt, so a sleeping computer
     * is woken by the first and reached by a later one; then it is sent at most every 10 s, as
     * retries come faster. [now]: send whatever the time (the Hosts tab's Wake button). Never throws;
     * it does network work, so not on the main thread.
     */
    fun wake(h: Host, now: Boolean = false) {
        if (h.wolMac.isBlank()) return
        val t = SystemClock.elapsedRealtime()
        val last = wolLast[h.id]
        if (!now && last != null && t - last < 10_000) return
        wolLast[h.id] = t
        try {
            val own = runCatching { java.net.InetAddress.getByName(h.address) }.getOrNull()
            val sent = WakeOnLan.send(h.wolMac, (WakeOnLan.broadcastTargets() + listOfNotNull(own)).distinct())
            wolSent.merge(h.id, 1, Int::plus)
            wolNote = if (sent == 0) "${h.id}: nowhere to send" else null
        } catch (e: Exception) {
            wolNote = "${h.id}: ${e.javaClass.simpleName}"
        }
    }

    /** [wake] off the main thread, for the Hosts tab. */
    fun wakeNow(h: Host) = Thread({ wake(h, now = true) }, "wol").start()

    private var discovery: Discovery? = null
    private var discoveryUntil = 0L
    private val discoveryCheck = object : Runnable {
        override fun run() {
            val d = discovery ?: return
            if (SystemClock.elapsedRealtime() < discoveryUntil) main.postDelayed(this, 1000) else d.stop()
        }
    }

    /**
     * Looks for VNC and SSH servers on the local network (mDNS) for the next few seconds. The
     * Hosts tab calls this each time it refreshes, so looking stops soon after the tab is left.
     */
    fun discover() {
        discoveryUntil = SystemClock.elapsedRealtime() + 3000
        val d = discovery ?: Discovery(getSystemService(NsdManager::class.java)).also { discovery = it }
        if (!d.running) {
            d.start()
            main.postDelayed(discoveryCheck, 1000)
        }
    }

    /** What [discover] has found and resolved so far. */
    val discovered: List<Discovery.Found> get() = discovery?.takeIf { it.running }?.services.orEmpty()

    /** After the connections are remade, the screens show the new ones. */
    private fun reconnected() {
        startInput()
        dismiss()
        update()
        rebuilds++
    }

    private fun drawer(): FrameDrawer = when (scene) {
        "colour" -> SolidColourDrawer(TEST_COLOUR)
        else -> {
            val kind = ScreensDrawer.parseKind(scene) ?: TestSource.PATTERN
            val live = bridge
            val steer = if (live == null) replaySteering() else null
            steering = steer
            val elapsed = { (SystemClock.elapsedRealtimeNanos() - started) / 1e9 }
            val hub = vnc
            val terms = term
            val pages = web
            val pdfs = docs
            val clips = videos
            val phone = mirrors
            val external = { i: Int ->
                hub?.sourceFor(i) ?: terms?.sourceFor(i) ?: pages.sourceFor(i) ?: pdfs.sourceFor(i) ?: clips.sourceFor(i) ?: phone.sourceFor(i)
            }
            val focus = { v: Quat -> input?.let { it.updateGaze(v); it.focused } ?: -1 }
            when {
                live != null -> ScreensDrawer(
                    config, kind, still, view = { live.view() }, clock = if (still) ({ 0.0 }) else elapsed,
                    hud = { Hud(following = live.following, trackerLost = !live.tracker.connected) }, external = external, focus = focus,
                )
                steer == null -> {
                    val hud = parseHud(hudSpec)
                    val clock: () -> Double = if (still) ({ 0.0 }) else elapsed
                    // the glasses' own sensor steers once it has sent motion frames (it may start or restart later);
                    // else the phone's, if the config says so; and the pan turns whatever steers (L7, 12.5)
                    ScreensDrawer(
                        config, kind, still, view = { pan.view(steeringHead()?.view() ?: Quat.IDENTITY) }, clock = clock,
                        hud = { steeringHead()?.let { g -> Hud(following = g.following, trackerLost = !g.tracker.connected) } ?: hud },
                        external = external, focus = focus,
                    )
                }
                steer.held -> {
                    // the desktop's render-replay frame at that step: marker and follow indicator included
                    val t = steer.seconds
                    ScreensDrawer(
                        config, kind, still = true, view = { steer.current }, clock = { t }, hud = { Hud(following = steer.following) },
                        external = external, focus = focus,
                    )
                }
                else -> ScreensDrawer(
                    config, kind, still, view = { steer.view(SystemClock.elapsedRealtimeNanos()) }, clock = elapsed,
                    hud = { Hud(following = steer.following) }, external = external, focus = focus,
                )
            }
        }
    }.also { d -> drawing = d; (d as? ScreensDrawer)?.hidden = hidden }

    /** Reads the recording the `replay` extra names (in `files/`); without one, or if it can't be read, nothing steers. */
    private fun loadReplay(name: String) {
        replayName = name
        replaySamples = null
        replayNote = ""
        if (name.isEmpty()) return
        try {
            replaySamples = ReplayDriver.samplesOf(File(filesDir, name).readBytes())
            replayNote = name
        } catch (e: Exception) {    // a missing or broken recording: draw unsteered, and say why
            replayNote = "unreadable (${e.javaClass.simpleName}: ${e.message})"
        }
    }

    /**
     * Reads the glasses' motion sensor over USB while the config's tracker is `auto`, `usb`,
     * `rayneo` or `xreal` (restarting it when the tracker, axes or worn threshold change). The scene
     * follows it once motion frames have come in; until then nothing changes, so a phone without
     * the glasses on its USB draws as before. Buttons act as the config's `buttons` say.
     */
    /** The USB probe (6.1) is about to read the glasses: let go of them. */
    override fun pauseUsb() {
        usb?.stop()
        usb = null
        usbSpec = null
    }

    /** The probe is done: read the glasses again, if the config says to. */
    override fun resumeUsb() = startUsb()

    private fun startUsb() {
        if (ProbeRunner.running) return                 // the probe has the glasses; it calls resumeUsb after
        val spec = "${config.tracker}|${config.imuAxes}|${config.wornThreshold}"
        if (spec == usbSpec) return
        usb?.stop()
        usb = null
        usbSpec = spec
        if (config.tracker !in setOf("auto", "usb", "rayneo", "xreal")) return
        val protocols = when (config.tracker) {
            "rayneo" -> listOf(RayNeoUsb(config.wornThreshold))
            "xreal" -> listOf(XrealUsb())
            else -> listOf(RayNeoUsb(config.wornThreshold), XrealUsb())
        }
        val axes = config.imuAxes.takeIf { it.isNotBlank() }?.let { runCatching { AxisMap.parse(it) }.getOrNull() } ?: AxisMap.IDENTITY
        val bus = usbBus ?: AndroidUsbBus(this).also { usbBus = it }
        val clock = object : UsbClock {
            override fun nanos() = SystemClock.elapsedRealtimeNanos()
            override fun sleep(ms: Long) = Thread.sleep(ms)
        }
        usb = LiveSteering(UsbGlassesTracker(bus, protocols, clock, axes), config.poseSettings(), SystemClock::elapsedRealtimeNanos,
            onEvent = { e -> main.post { onGlassesEvent(e) } }).also { it.start() }
    }

    /** A button on the glasses: recenter or change mode, as the config's `buttons` map says (desktop names). */
    private fun onGlassesEvent(e: TrackerOutput.Event) {
        when (config.buttons[e.name]) {
            "recenter" -> recenter()
            "mode" -> {
                val modes = Panel.MODES
                applyConfig(currentConfig.copy(mode = modes[(modes.indexOf(config.mode) + 1) % modes.size]))
            }
        }
    }

    /** The phone's own motion sensor steers while the config's tracker is `phone` (L7, execution plan 12.5). */
    private fun startPhone() {
        val want = config.tracker == "phone"
        if (want == (phone != null)) return
        phone?.stop()
        phone = null
        if (want) {
            phone = LiveSteering(PhoneTracker(this, SystemClock::elapsedRealtimeNanos), config.poseSettings(), SystemClock::elapsedRealtimeNanos)
                .also { it.start() }
        }
    }

    /** Connects to the bridge [spec] names (stopping any other); empty stops it. */
    private fun startBridge(spec: String) {
        bridge?.stop()
        bridge = null
        bridgeSpec = spec
        bridgeNote = ""
        if (spec.isEmpty()) return
        try {
            val (host, port) = BridgeTracker.parseAddress(spec)
            bridge = bridgeSteering(host, port, config.poseSettings(), SystemClock::elapsedRealtimeNanos).also { it.start() }
            bridgeNote = "$host:$port"
        } catch (e: NumberFormatException) {
            bridgeNote = "bad address ($spec)"
        }
    }

    /** Connects to the VNC hosts the config's screens show (closing the previous ones). */
    private fun startVnc() {
        vnc?.close()
        vnc = VncHub(
            config, { id -> secret(SecretStore.password("vnc", id))?.let { String(it).also { _ -> it.fill('\u0000') } } }, ::wake,
            // looked up at each attempt: the terminals' hub, which holds the SSH hosts, may be newer
            viaSsh = { id, address, port -> sshHost(id).connection().tunnel(port, address) },
        ).also { it.start() }
    }

    /** Routes input to the VNC monitors and terminals the config's screens show. */
    private fun startInput() {
        val targets = HashMap<Int, InputTarget>()
        vnc?.let { hub -> for (h in hub.hosts) for (m in h.monitors) hub.indexOf(m)?.let { targets[it] = VncTarget(h, m) } }
        term?.sessions?.forEach { (i, s) -> targets[i] = TermTarget(s.source) }
        for (p in web.all) {
            targets[p.index] = WebTarget(p.width, p.height, WebViewInput(p), p.cursor, history = { step ->
                p.view?.let { v -> if (step < 0 && v.canGoBack()) v.goBack() else if (step > 0 && v.canGoForward()) v.goForward() }
            })
        }
        for (d in docs.all) targets[d.index] = PdfTarget(d.width, d.height, d, d.cursor)
        for (v in videos.all) targets[v.index] = VideoTarget(v.width, v.height, v)
        input = InputRouter(config.screens, targets).also { r ->
            // without head tracking, focus moved by swipe turns the view to its screen (L7, 12.5)
            r.onSwipe = { i -> if (!headSteers()) config.screens.getOrNull(i)?.let { pan.turnTo(it) } }
        }
    }

    /** The connection to the SSH host [id], kept by the terminals' hub (for VNC tunnels and Mode D). */
    private fun sshHost(id: String): SshHost =
        term?.hosts?.get(id) ?: throw java.io.IOException(term?.notes?.firstOrNull { id in it } ?: "no SSH connection to \"$id\"")

    /** SSH hosts wanted with no terminal: those the screens' VNC hosts tunnel through, and Mode D's. */
    private fun tunnelHosts(): Set<String> {
        val used = config.screens.mapNotNull { (Source.parse(it.source) as? Source.Vnc)?.hostId }.toSet()
        return config.hosts.filter { it.kind == "vnc" && it.id in used && it.viaSsh.isNotEmpty() }.map { it.viaSsh }.toSet() +
            listOfNotNull(modeDHost)
    }

    // Mode D (11.5): the screens of `arcdesk host` on the computer behind an SSH host
    @Volatile private var modeDHost: String? = null
    @Volatile private var modeD = "-"
    @Volatile private var modeDNote: String? = null
    @Volatile private var modeDScreens = 0

    /**
     * Mode D (11.5): reads `arcdesk host`'s layout through the SSH host [sshHostId] and makes its
     * screens: one per served display, where the computer puts it, shown over VNC through the same
     * SSH connection. Runs in the background; the status says how it went.
     */
    fun screensFromHost(sshHostId: String) {
        modeDHost = sshHostId
        modeD = "fetching"
        modeDNote = null
        // no connection to it yet, or one that failed for good (a refused login): connect again, as
        // trusting a host key or saving a password does
        val h = term?.hosts?.get(sshHostId)
        if (h == null || h.state is SshHost.State.Failed) startTerminals(sshTrust)
        thread(isDaemon = true, name = "arcdesk-host-$sshHostId") {
            try {
                val layout = HostApi.layout(sshHost(sshHostId).connection(30_000))
                main.post {
                    try {
                        val (cfg, unserved) = config.withHostLayout(sshHostId, layout)
                        applyConfig(cfg)
                        modeDScreens = cfg.screens.size
                        modeD = "applied"
                        modeDNote = unserved.takeIf { it.isNotEmpty() }?.let { "not served: ${it.joinToString(",")}" }
                    } catch (e: IllegalArgumentException) {
                        modeD = "failed"
                        modeDNote = e.message
                    }
                }
            } catch (e: Exception) {
                modeD = "failed"
                modeDNote = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    /** Opens a terminal for each of the config's `ssh:<host>` screens (closing the previous ones). */
    private fun startTerminals(trust: Set<String>, reuse: Boolean = true) {
        val old = term
        sshTrust = trust
        sshAsked.clear()
        val prompt = HostKeyPrompt { host, port, key, _ ->
            (key.fingerprint in trust).also { if (!it) sshAsked += "$host:$port ${key.type} ${key.fingerprint}" }
        }
        val also = tunnelHosts()
        val wanted = config.screens.any { Source.parse(it.source) is Source.Ssh } || also.isNotEmpty()
        val key = if (wanted) appKey() else null
        val auth = { h: Host ->
            val pw = SecretStore.password("ssh", h.id)
            if (has(pw)) SshAuth.Password(h.user) { secret(pw) ?: CharArray(0) }
            else key?.let { k -> sshKeys.auth(h.user, k.id) { secret(SecretStore.passphrase(k.id)) } }
        }
        term = TermHub(config, auth, knownHosts, prompt, ::wake, also, previous = old.takeIf { reuse }).also { it.start() }
        old?.close()
    }

    /** Takes in an import file's secrets, if there is one (see [secrets]). */
    private fun importSecrets(): Int = try {
        secrets.import(File(filesDir, "secrets-import")).also { imported += it }
    } catch (e: Exception) {
        secretsNote = "import: ${e.javaClass.simpleName}"       // never the message: it may quote the file
        0
    }

    private fun has(name: String): Boolean = runCatching { secrets.has(name) }.getOrDefault(false)

    /** A secret's characters, or null if it is missing or can't be decrypted. */
    private fun secret(name: String): CharArray? = try {
        secrets.chars(name)
    } catch (e: Exception) {
        secretsNote = "$name: ${e.javaClass.simpleName}"
        null
    }

    private fun appKey(): SshKeyInfo? = sshKey ?: try {
        (sshKeys.list().firstOrNull() ?: sshKeys.generate(SshKeyType.ED25519, "arcdesk")).also { sshKey = it }
    } catch (e: Exception) {
        lastError = "ssh key: ${e.javaClass.simpleName}: ${e.message}"
        null
    }

    private fun dumpTerminals() {
        term?.sessions?.forEach { (i, s) ->
            runCatching { File(filesDir, "term-$i.txt").writeText(s.source.text().joinToString("\n") + "\n") }
        }
    }

    private fun replaySteering(): ReplaySteering? =
        replaySamples?.let { ReplaySteering(it, { config.poseSettings() }, replayStep.takeIf { s -> s >= 0 }) }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        usb?.stop()
        usb = null
        phone?.stop()
        phone = null
        usbBus?.close()
        usbBus = null
        main.removeCallbacks(discoveryCheck)
        discovery?.close()
        discovery = null
        bridge?.stop()
        bridge = null
        vnc?.close()
        vnc = null
        term?.close()
        term = null
        web.close()
        docs.close()
        videos.close()
        mirrors.close()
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
        shows++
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
        val c = config
        appendLine(
            "panel liveEdits=$liveEdits rebuilds=$rebuilds shows=$shows hidden=$hidden mode=${c.mode} stereo=${c.stereo}" +
                " workspace=${c.currentWorkspace?.replace(' ', '_') ?: "-"}" +
                (bridge?.let { " recenters=${it.recenters}" } ?: ""),
        )
        appendLine("settings " + Panel.GLOBAL.joinToString(" ") { "${it.key}=${Panel.get(c, it.key)}" })
        c.screens.forEachIndexed { i, sc ->
            appendLine(
                "screen=$i name=${sc.name.replace(' ', '_')} source=${sc.source} px=${sc.widthPx}x${sc.heightPx} enabled=${sc.enabled} " +
                    Panel.SCREEN.joinToString(" ") { "${it.key}=${Panel.get(sc, it.key)}" },
            )
        }
        usb?.tracker?.let { t ->               // the glasses' sensor on USB, shown or not (5.12)
            appendLine(t.statusLine())
            for ((f, note) in t.failures) appendLine("usbFailure=${f.name} usbNote=${note.replace(' ', '_')}")
        }
        phone?.let { appendLine(it.tracker.statusLine(it.current)) }       // the phone's own sensor (12.5)
        appendLine("pan yaw=${"%.1f".format(pan.yaw)} pitch=${"%.1f".format(pan.pitch)} turns=${pan.turns}")
        appendLine("steering " + listOf("usb" to usb, "phone" to phone, "bridge" to bridge).joinToString(" ") { (n, s) -> "$n=${s?.mode?.name?.lowercase() ?: "-"}" })
        web.all.forEach { appendLine(it.statusLine()) }      // web screens (9.2)
        docs.all.forEach { appendLine(it.statusLine()) }     // PDF screens (9.5)
        videos.all.forEach { appendLine(it.statusLine()) }   // video screens (9.3)
        mirrors.all.forEach { appendLine(mirrors.statusLine(it) + (mirrorNote?.let { n -> " mirrorNote=${n.replace(' ', '_')}" } ?: "")) }  // 9.1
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
            if (bridgeSpec.isNotEmpty()) {
                val b = bridge
                if (b == null) {
                    appendLine("bridge=$bridgeNote")
                } else {
                    val st = b.tracker.stats()
                    val (yaw, pitch, roll) = b.current.yawPitchRoll()
                    appendLine(
                        "bridge=$bridgeNote connected=${b.tracker.connected} samples=${st.samples} connects=${st.connects}" +
                            " rttP50Ms=${"%.2f".format(st.rttP50Ms)} rttP95Ms=${"%.2f".format(st.rttP95Ms)} rtts=${st.rttCount}" +
                            " tDev=${"%.3f".format(b.currentDeviceSeconds)} yaw=${"%.3f".format(deg(yaw))}" +
                            " pitch=${"%.3f".format(deg(pitch))} roll=${"%.3f".format(deg(roll))} following=${b.following}" +
                            " q=${b.current.toList().joinToString(",") { "%.6f".format(it) }}" +
                            (st.lastError?.let { " bridgeError=${it.replace(' ', '_')}" } ?: ""),
                    )
                }
            }
            if (replayName.isNotEmpty()) {
                val st = steering
                if (st == null || replaySamples == null) {
                    appendLine("replay=$replayNote${if (replaySamples != null) " step=- (not drawing yet)" else ""}")
                } else {
                    val (yaw, pitch, roll) = st.current.yawPitchRoll()
                    appendLine(
                        "replay=$replayNote step=${st.step} last=${st.lastStep} held=${st.held} loops=${st.loops}" +
                            " t=${"%.3f".format(st.seconds)} yaw=${"%.3f".format(deg(yaw))} pitch=${"%.3f".format(deg(pitch))}" +
                            " roll=${"%.3f".format(deg(roll))} following=${st.following}",
                    )
                }
            }
            vnc?.let { hub ->
                hub.notes.forEach { appendLine("vncNote=${it.replace(' ', '_')}") }
                for (h in hub.hosts) {
                    val st = h.session.stats()
                    val mons = h.monitors.joinToString(",") { m -> m.rect?.let { "${it.w}x${it.h}+${it.x}+${it.y}" } ?: "-" }
                    appendLine(
                        "vnc=${h.hostId} address=${h.session.host}:${h.session.port} connected=${st.connected} connects=${st.connects}" +
                            " fb=${st.width}x${st.height} serverScreens=${st.screens.size} monitors=$mons" +
                            " layoutRequested=${st.layoutRequested} layoutStatus=${st.layoutStatus ?: "-"}" +
                            " updates=${st.updates} rects=${st.rects} mb=${"%.1f".format(st.bytes / 1e6)}" +
                            " waits=${st.waits} waitMs=${"%.0f".format(st.waitMs)} timeouts=${st.timeouts}" +
                            " decodeMs=${"%.0f".format(st.decodeMs)} copyMs=${"%.0f".format(st.sinkMs)}" +
                            " cursor=${st.cursor ?: "-"} pointer=${h.session.pointer?.let { "${it.first},${it.second}" } ?: "-"}" +
                            (st.lastError?.let { " vncError=${it.replace(' ', '_')}" } ?: ""),
                    )
                }
            }
            if (vnc?.hosts?.isNotEmpty() == true || term != null) {
                val names = runCatching { secrets.names() }.getOrDefault(emptyList())
                appendLine(
                    "secrets count=${names.size} names=${names.joinToString(",").ifEmpty { "-" }} imported=$imported" +
                        " migrated=${runCatching { keyStorage.migrated }.getOrDefault(0)}" + (secretsNote?.let { " secretsError=$it" } ?: ""),
                )
            }
            term?.let { hub ->
                hub.notes.forEach { appendLine("termNote=${it.replace(' ', '_')}") }
                sshKey?.let { appendLine("sshKeyType=${it.type} sshKey=${it.publicKey.split(' ').getOrElse(1) { "-" }} sshKeyFingerprint=${it.fingerprint}") }
                sshAsked.forEach { appendLine("sshAsk=${it.replace(' ', ',')}") }
                for ((id, h) in hub.hosts) appendLine("sshHost=$id state=${h.state.javaClass.simpleName}")
                modeDHost?.let { appendLine("modeD=$modeD modeDHost=$it modeDScreens=$modeDScreens" + (modeDNote?.let { n -> " modeDNote=${n.replace(' ', '_')}" } ?: "")) }
                for ((i, t) in hub.sessions) {
                    val src = t.source
                    val g = src.grid
                    appendLine(
                        "term=$i host=${hub.hostOf(t)} open=${t.open} shells=${t.shells} grid=${src.term.cols}x${src.term.rows}" +
                            " texture=${g.textureW}x${g.textureH} cell=${g.cellW}x${g.cellH} fontPx=${"%.1f".format(g.fontPx)}" +
                            " fed=${src.fed} drawn=${src.drawnFed} draws=${src.draws} rowsDrawn=${src.rowsDrawn}" +
                            " drawMs=${"%.1f".format(src.stats.updateNanos / 1e6)} layoutMs=${"%.1f".format(src.layoutNanos / 1e6)} waitMs=${"%.1f".format(src.stats.waitNanos / 1e6)} glyphs=${src.rasterized} atlasResets=${src.atlasResets}" +
                            " title=${src.title.replace(' ', '_').ifEmpty { "-" }}" + (t.lastError?.let { " termError=${it.replace(' ', '_')}" } ?: ""),
                    )
                }
            }
            for (h in config.hosts) if (h.wolMac.isNotBlank()) appendLine("wol host=${h.id} mac=${h.wolMac} sent=${wolSent[h.id] ?: 0}")
            wolNote?.let { appendLine("wolError=${it.replace(' ', '_')}") }
            discovery?.let { d ->
                appendLine("discovery running=${d.running}" + (d.error?.let { " error=${it.replace(' ', '_')}" } ?: ""))
                for (f in d.services) appendLine("found type=${f.type} kind=${f.kind} name=${f.name.replace(' ', '_')} address=${f.address ?: "-"} port=${f.port}")
            }
            input?.takeIf { it.hasTargets }?.let { r ->
                appendLine(
                    "input focus=${r.focused} focusName=${r.focusedName.replace(' ', '_')} locked=${r.locked} keys=${r.keys}" +
                        " texts=${r.texts} moves=${r.moves} handoffs=${r.handoffs} focusChanges=${r.focusChanges} pinches=$pinches",
                )
            }
            appendLine("frames=${s.frames} fps=${"%.1f".format(s.fps)} maxIntervalMs=${"%.1f".format(s.maxIntervalMs)} surface=${s.width}x${s.height}")
            appendLine("render=${s.phase} initMs=${s.initMs} firstFrameMs=${s.firstFrameMs}")
            if (s.glRenderer.isNotEmpty()) appendLine("gl=${s.glRenderer}")
            s.error?.let { appendLine("glError=$it") }
            drawing?.sources?.let { list ->
                if (list.isNotEmpty()) appendLine("sources=${list.size} settled=${list.count { it.settled }}")
                drawing?.budget?.let {
                    appendLine("uploadBudgetMs=${it.frameNanos / 1e6} uploadMBps=${"%.0f".format(1000 / it.nanosPerByte)} ${it.storage.status()}")
                }
                for (src in list) {
                    val st = src.stats
                    appendLine(
                        "source ${src.label.replace(' ', '_')} ${when { src.external -> "external"; src is TermSource -> "terminal"; else -> "pixels" }} ${src.width}x${src.height}" +
                            " produced=${st.produced} uploads=${st.uploads} rects=${st.rects} mb=${"%.1f".format(st.bytes / 1e6)}" +
                            " updateMs=${st.updateNanos / 1_000_000} waitMs=${st.waitNanos / 1_000_000} deferred=${st.deferred}" +
                            " mapMs=${st.mapNanos / 1_000_000} copyMs=${st.copyNanos / 1_000_000} texMs=${st.texNanos / 1_000_000}" +
                            " settled=${src.settled}" + (st.digest?.let { " digest=$it" } ?: "") + (st.cpuDigest?.let { " cpuDigest=$it" } ?: ""),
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
