package dev.arcdesk.app.tracking

import dev.arcdesk.core.ImuSample
import dev.arcdesk.core.PoseSettings
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ReplayDriver
import kotlin.math.floor

/**
 * Steers the scene with a head-tracking recording instead of the glasses (execution plan 5.4, rung
 * C-3): the recording goes through the same filter and pose controller as live tracking, on its own
 * clock ([ReplayDriver], the desktop's `render-replay` loop). With [holdStep] the view stays at that
 * step, which is deterministic, so the frame can be compared with desktop `render-replay`'s. Without
 * it the recording plays in real time, looping. [settings] makes fresh pose settings per playthrough.
 */
class ReplaySteering(
    private val samples: List<ImuSample>,
    private val settings: () -> PoseSettings,
    holdStep: Int? = null,
) {
    @Volatile private var driver = ReplayDriver(samples, settings())
    private var startedNanos = 0L
    val held: Boolean = holdStep != null
    val lastStep get() = driver.lastStep
    val fps get() = driver.fps
    @Volatile var loops = 0
        private set

    init {
        holdStep?.let { driver.advanceTo(it.coerceIn(0, driver.lastStep)) }
    }

    /** The view for a frame at [nowNanos] (GL thread). */
    fun view(nowNanos: Long): Quat {
        val d = driver
        if (held) return d.view
        if (startedNanos == 0L) startedNanos = nowNanos
        val k = floor((nowNanos - startedNanos) / 1e9 * d.fps).toInt()
        if (k > d.lastStep) {                           // from the top again, with a fresh filter
            driver = ReplayDriver(samples, settings())
            startedNanos = nowNanos
            loops++
            return driver.advanceTo(0)
        }
        return d.advanceTo(k)
    }

    val step get() = driver.step
    val following get() = driver.following
    /** Seconds into the recording at the current step, as the desktop counts them. */
    val seconds get() = driver.secondsAt(maxOf(0, driver.step))
    val current: Quat get() = driver.view
}
