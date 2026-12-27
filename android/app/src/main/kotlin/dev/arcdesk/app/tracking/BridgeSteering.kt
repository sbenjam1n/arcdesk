package dev.arcdesk.app.tracking

import dev.arcdesk.core.BridgeTracker
import dev.arcdesk.core.OrientationFilter
import dev.arcdesk.core.PoseController
import dev.arcdesk.core.PoseSettings
import dev.arcdesk.core.Quat
import dev.arcdesk.core.TrackerOutput
import dev.arcdesk.core.asSource

/**
 * Steers the scene live from desktop ArcDesk's `arcdesk imu-bridge` (execution plan 5.5, rung C-4):
 * the real glasses on the computer, or its simulator, through the same filter and pose controller
 * as the glasses on the phone will use. Samples arrive on the tracker's thread and frames are drawn
 * on the GL thread, so both go through one lock. [clockNanos] is the clock for both: samples are
 * stamped with it on arrival and the pose is asked for the view at its time, so prediction covers
 * the time since the last sample.
 */
class BridgeSteering(
    host: String,
    port: Int,
    settings: PoseSettings,
    private val clockNanos: () -> Long,
) {
    val tracker = BridgeTracker(host, port, clockNanos)
    private val lock = Any()
    private val filter = OrientationFilter()
    private val pose = PoseController(settings, filter.asSource())
    private var recentered = false
    private var sinceConnect = 0
    @Volatile var current: Quat = Quat.IDENTITY
        private set
    /** The device time (seconds since the bridge's first sample) of the latest sample [current] includes. */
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
            is TrackerOutput.Event -> if (o.name == "connected") synchronized(lock) {
                filter.reset()                                  // a new stream: settle and recenter again
                recentered = false
                sinceConnect = 0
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

    /** The scene's centre moves to where the head points now. */
    fun recenter() = synchronized(lock) { pose.recenter() }

    val recenters: Int get() = synchronized(lock) { pose.recenters }

    /** The view for a frame drawn now (GL thread). */
    fun view(): Quat = synchronized(lock) {
        val q = pose.view(clockNanos() / 1e9)
        current = q
        currentDeviceSeconds = tracker.lastDeviceSeconds
        following = pose.following
        q
    }
}
