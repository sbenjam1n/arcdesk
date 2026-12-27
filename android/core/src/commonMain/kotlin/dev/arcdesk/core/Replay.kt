package dev.arcdesk.core

import kotlin.math.floor

/**
 * Plays IMU samples through the filter and pose controller on the recording's own clock, [fps] steps
 * a second: a port of desktop `replay_views`, the loop of `arcdesk render-replay` (execution plan
 * 5.4; keep the two in step). The same recording and config give the same view at every step on
 * both, so the app's frames can be compared with the desktop's at any moment of a recording.
 * testdata/golden/sim_golden.replay.json pins it.
 */
class ReplayDriver(private val samples: List<ImuSample>, settings: PoseSettings, val fps: Double = 60.0) {
    init {
        require(samples.isNotEmpty()) { "no IMU samples" }
    }

    val filter = OrientationFilter()
    val pose = PoseController(settings, filter.asSource())

    /** Host time of each sample: [T0] plus the device's intervals, as the desktop replays it. */
    private val times = DoubleArray(samples.size).also {
        var t = T0
        for (i in samples.indices) {
            if (i > 0) t += samples[i].dt
            it[i] = t
        }
    }

    /** The last step; the recording lasts about [lastStep] / [fps] seconds. */
    val lastStep = floor((times.last() - T0) * fps + 1e-9).toInt()
    var step = -1
        private set
    var view = Quat.IDENTITY
        private set
    val following get() = pose.following
    private var fed = 0
    private var recentered = false

    /** Seconds since the start at [k], computed as the desktop does (host time minus [T0]). */
    fun secondsAt(k: Int) = (T0 + k / fps) - T0

    /** Advances to step [k] (not before the current one), running every step on the way. Follow mode integrates per step. */
    fun advanceTo(k: Int): Quat {
        require(k >= step) { "step $k is before the current step $step" }
        while (step < k) {
            step++
            val now = T0 + step / fps
            while (fed < samples.size && times[fed] <= now + 1e-9) {
                filter.update(samples[fed].copy(tHost = times[fed]))
                fed++
            }
            if (!recentered && filter.samples > 200) {          // as the desktop app does
                pose.recenter()
                recentered = true
            }
            view = pose.view(now)
        }
        return view
    }

    companion object {
        /** The recording starts at this host time (0 would mean "no sample yet" to the filter). */
        const val T0 = 1.0

        /** Reads the IMU samples of an ADIM recording. */
        fun samplesOf(adim: ByteArray): List<ImuSample> = Adim.imuSamples(Adim.Decoder().feed(adim))
    }
}
