package dev.arcdesk.app.gl

import android.opengl.GLES30
import dev.arcdesk.app.source.PixelBufferSource
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SurfaceTextureSource
import dev.arcdesk.app.source.TestProducers
import dev.arcdesk.app.source.UploadBudget
import dev.arcdesk.core.Config
import dev.arcdesk.core.Quat

/** What [GlRenderThread] draws each frame. All calls on the GL thread, with a current context. */
interface FrameDrawer {
    fun init()
    fun draw(width: Int, height: Int)
    fun release()
    /** The screens' sources, for the status screen. Any thread. */
    val sources: List<ScreenSource> get() = emptyList()
    /** The upload budget, for the status screen; null when nothing is uploaded. */
    val budget: UploadBudget? get() = null
    /** Read every texture back on the next frame and put its CRC in the source's stats (tests). Any thread. */
    fun requestDigest() {}
}

/** A solid colour (execution plan 5.1's check that the Presentation path draws at all). */
class SolidColourDrawer(private val argb: Int) : FrameDrawer {
    override fun init() {}

    override fun draw(width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor((argb shr 16 and 0xff) / 255f, (argb shr 8 and 0xff) / 255f, (argb and 0xff) / 255f, (argb ushr 24) / 255f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    override fun release() {}
}

/** The synthetic sources a test scene can put on its screens (execution plan 5.3). */
enum class TestSource {
    /** The test pattern as CPU pixels, its marker strip uploaded as a dirty rectangle. */
    PATTERN,
    /** The still test pattern arriving in random pieces (sub-rectangle uploads, checked against the desktop). */
    PIECES,
    /** Random rectangles of random colours, about 60 updates a second (the upload load test). */
    RANDOM,
    /** The test pattern drawn into a Surface and shown as an external texture (zero copy). */
    SURFACE,
}

/**
 * The config's screens. A screen whose source [external] supplies (VNC, 5.6) shows that; every
 * other screen shows a synthetic source of [kind] labelled with the screen's name (as desktop
 * `render-replay` sets them up). [view] gives the head orientation each frame and [clock] the
 * seconds for the pattern's marker and the HUD; [still] keeps the pattern at t = 0, which the render
 * comparison with the desktop needs. The drawer owns the synthetic sources: [release] stops them.
 */
class ScreensDrawer(
    private val config: Config,
    private val kind: TestSource,
    private val still: Boolean,
    private val view: () -> Quat,
    private val clock: () -> Double,
    private val hud: () -> Hud = { Hud() },
    private val external: (Int) -> ScreenSource? = { null },
    /** Each frame, the view: returns the screen with input focus to outline, or -1 (execution plan 5.8). */
    private val focus: (Quat) -> Int = { -1 },
) : FrameDrawer {
    private val scene = SceneRenderer(config)
    private val pending = java.util.concurrent.atomic.AtomicReference<Config?>(null)
    /** Draw no screens (the panel's Hide). Any thread. */
    var hidden: Boolean
        get() = scene.hidden
        set(v) { scene.hidden = v }
    /** The view the last frame was drawn with (for the panel's map). */
    @Volatile var lastView: Quat = Quat.IDENTITY
        private set
    private val owned = mutableListOf<ScreenSource>()
    override val budget: UploadBudget get() = scene.budget
    override val sources: List<ScreenSource> = config.screens.mapIndexed { i, sc ->
        external(i) ?: source(sc.name, sc.widthPx, sc.heightPx).also { owned += it }
    }

    private fun source(label: String, w: Int, h: Int): ScreenSource = when (kind) {
        TestSource.SURFACE -> SurfaceTextureSource(label, w, h, TestProducers.CanvasPattern(label, still, clock))
        else -> PixelBufferSource(label).also {
            when (kind) {
                TestSource.PATTERN -> TestProducers.pattern(it, w, h, label, still, clock)
                TestSource.PIECES -> TestProducers.pieces(it, w, h, label)
                else -> TestProducers.randomRects(it, w, h, label)
            }
        }
    }

    override fun init() {
        scene.init()
        scene.setScreens(config.screens.zip(sources))
    }

    /** A live change of config (see [SceneRenderer.updateConfig]), taken on the next frame. Any thread. */
    fun update(config: Config) = pending.set(config)

    override fun draw(width: Int, height: Int) {
        pending.getAndSet(null)?.let { scene.updateConfig(it) }
        val v = view()
        lastView = v
        scene.focused = focus(v)
        scene.draw(width, height, v, hud(), clock())
    }

    override fun requestDigest() = scene.requestDigest()

    override fun release() {
        scene.release()
        owned.forEach { it.close() }
    }

    companion object {
        fun parseKind(scene: String): TestSource? = TestSource.entries.firstOrNull { it.name.equals(scene, ignoreCase = true) }
    }
}
