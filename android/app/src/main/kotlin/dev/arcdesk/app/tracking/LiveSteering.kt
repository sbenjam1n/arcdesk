package dev.arcdesk.app.tracking

import dev.arcdesk.core.BridgeTracker
import dev.arcdesk.core.HeadTracker
import dev.arcdesk.core.OrientationFilter
import dev.arcdesk.core.PoseController
import dev.arcdesk.core.PoseSettings
import dev.arcdesk.core.Quat
import dev.arcdesk.core.TrackerOutput
import dev.arcdesk.core.asSource

/**
 * Steers the scene live from a [tracker]'s motion samples, through the filter and pose controller:
 * the glasses on the phone's USB (5.12), or desktop ArcDesk's `arcdesk imu-bridge` (5.5, rung C-4).
 * Samples arrive on the tracker's thread and frames are drawn on the GL thread, so both go through
 * one lock. [clockNanos] is the clock for both: samples are stamped with it on arrival and the pose
 * is asked for the view at its time, so prediction covers the time since the last sample. The
 * tracker's other events (buttons, failures) go to [onEvent], on the tracker's thread.
 */
class LiveSteering<T : HeadTracker>(
    val tracker: T,
    settings: PoseSettings,
    private val clockNanos: () -> Long,
    private val deviceSeconds: (T) -> Double = { 0.0 },
    private val onEvent: (TrackerOutput.Event) -> Unit = {},
) {
    private val lock = Any()
    private val filter = OrientationFilter()
    private val pose = PoseController(settings, filter.asSource())
    private var recentered = false
    private var sinceConnect = 0
    @Volatile var current: Quat = Quat.IDENTITY
        private set
    /** The device time (for the bridge: seconds since its first sample) of the latest sample [current] includes. */
    @Volatile var currentDeviceSeconds = 0.0
        private set
    @Volatile var following = false
        private set

    fun start() = tracker.start(::onOutput)

    fun stop() = tracker.stop()

    private fun onOutput(o: TrackerOutput) {
        when (o) {
            is TrackerOutput.Imu -> synchronized(lock) {
                filter.update(o.sample)
                sinceConnect++
                if (!recentered && sinceConnect > 200) {        // as the desktop app does
                    pose.recenter()
                    recentered = true
                }
            }
            is TrackerOutput.Event -> {
                if (o.name == "connected") synchronized(lock) {
                    filter.reset()                              // a new stream: settle and recenter again
                    recentered = false
                    sinceConnect = 0
                }
                onEvent(o)
            }
            else -> {}
        }
    }

    /** New pose settings (mode, follow, prediction, jitter) from the panel, from the next frame. */
    fun settings(s: PoseSettings) = synchronized(lock) {
        val p = pose.settings
        val modeChanged = p.mode != s.mode
        p.mode = s.mode; p.followThreshold = s.followThreshold; p.followSpeed = s.followSpeed
        p.recenterPitch = s.recenterPitch; p.predictMs = s.predictMs; p.jitterDeg = s.jitterDeg
        if (modeChanged && s.mode != dev.arcdesk.core.Mode.LOCKED) pose.recenter()     // as the desktop's mode switch does
    }

    /** The mode the view is drawn in (anchored, follow or locked). */
    val mode: dev.arcdesk.core.Mode get() = synchronized(lock) { pose.settings.mode }

    /** The scene's centre moves to where the head points now. */
    fun recenter() = synchronized(lock) { pose.recenter() }

    val recenters: Int get() = synchronized(lock) { pose.recenters }

    /** The view for a frame drawn now (GL thread). */
    fun view(): Quat = synchronized(lock) {
        val q = pose.view(clockNanos() / 1e9)
        current = q
        currentDeviceSeconds = deviceSeconds(tracker)
        following = pose.following
        q
    }
}

/** Steering from desktop ArcDesk's IMU bridge at [host]:[port]. */
fun bridgeSteering(host: String, port: Int, settings: PoseSettings, clockNanos: () -> Long): LiveSteering<BridgeTracker> =
    LiveSteering(BridgeTracker(host, port, clockNanos), settings, clockNanos, { it.lastDeviceSeconds })
