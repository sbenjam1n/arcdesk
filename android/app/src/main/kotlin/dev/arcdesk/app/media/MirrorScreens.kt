package dev.arcdesk.app.media

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.view.Surface
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SurfaceTextureSource
import dev.arcdesk.core.Config
import dev.arcdesk.core.Source
import java.util.concurrent.ConcurrentHashMap

/**
 * `mirror` screens (execution plan 9.1, index R§13): the phone's own screen, captured with
 * MediaProjection into a virtual display that renders straight into the screen's `SurfaceTexture`
 * (no copy). Capture needs the user's consent each session; the activity asks and hands the
 * projection over ([start]). One projection makes one virtual display (Android 14), so a rebuild of
 * the glasses' picture only gives that display a new Surface. Touch stays on the phone: the mirrored
 * content is the phone. Main thread, except [sourceFor] and the status.
 */
class MirrorHub(
    private val context: Context,
    private val main: Handler,
    /** The capture ended (the user stopped it, or no mirror screen is left), not at [close]: main thread. */
    private val onEnded: () -> Unit = {},
) {
    private val screens = ConcurrentHashMap<Int, MirrorScreen>()
    private var projection: MediaProjection? = null
    private var closing = false

    /** none (no mirror screen), waiting (for consent), running, or stopped (the user ended it). */
    @Volatile var state = "none"; private set
    @Volatile var starts = 0; private set
    val running get() = projection != null

    /** Makes the config's mirror screens, keeping those whose size hasn't changed. */
    fun sync(config: Config) {
        val wanted = HashMap<Int, Pair<Int, Int>>()
        config.screens.forEachIndexed { i, sc -> if (Source.parse(sc.source) is Source.Mirror) wanted[i] = sc.widthPx to sc.heightPx }
        for ((i, s) in screens.entries.toList()) {
            if (wanted[i] != (s.width to s.height)) {
                s.close()
                screens.remove(i)
            }
        }
        for ((i, wh) in wanted) {
            if (!screens.containsKey(i)) screens[i] = MirrorScreen(context, i, config.screens[i].name, wh.first, wh.second)
        }
        val p = projection
        when {
            screens.isEmpty() -> { stop(); state = "none" }
            // a new mirror screen while capturing: the first one shows it (one display a projection)
            p != null && screens.values.none { it.attached } -> first()?.attach(p)
            p == null && state == "none" -> state = "waiting"
        }
    }

    private fun first() = screens.values.minByOrNull { it.index }

    /** The user consented: capture into the first mirror screen. */
    fun start(p: MediaProjection) {
        stop()
        projection = p
        // required before the display is made (Android 14); the user can end it from the status bar
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { if (projection === p) ended() }
            }
        }, main)
        first()?.attach(p)
        state = "running"
        starts++
    }

    private fun ended() {
        screens.values.forEach { it.detach() }
        projection = null
        state = if (screens.isEmpty()) "none" else "stopped"
        if (!closing) onEnded()
    }

    fun stop() {
        val p = projection ?: return
        ended()
        p.stop()
    }

    fun sourceFor(index: Int): ScreenSource? = screens[index]?.source

    val all: List<MirrorScreen> get() = screens.values.sortedBy { it.index }

    fun close() {
        closing = true
        stop()
        screens.values.forEach { it.close() }
        screens.clear()
    }

    fun statusLine(s: MirrorScreen): String =
        "mirror mirrorScreen=${s.index} mirrorState=$state mirrorShowing=${s.attached} mirrorSize=${s.width}x${s.height} " +
            "mirrorFrames=${s.source.stats.uploads} mirrorStarts=$starts"
}

class MirrorScreen(private val context: Context, val index: Int, val name: String, val width: Int, val height: Int) {
    @Volatile private var display: VirtualDisplay? = null
    @Volatile private var surface: Surface? = null
    val attached get() = display != null

    val source = SurfaceTextureSource(name, width, height, object : SurfaceTextureSource.Producer {
        override fun start(surface: Surface, width: Int, height: Int) {
            this@MirrorScreen.surface = surface
            display?.surface = surface
        }
        // the GL thread, before it releases the Surface: the display lets go of it now
        override fun stop() {
            surface = null
            display?.surface = null
        }
    })

    fun attach(p: MediaProjection) {
        if (display != null) return
        // the phone's screen, scaled to fit (its shape kept) in the screen's pixels
        display = p.createVirtualDisplay(
            "arcdesk-mirror-$index", width, height, context.resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
        )
    }

    fun detach() {
        display?.release()
        display = null
    }

    fun close() {
        detach()
        source.close()
    }
}
