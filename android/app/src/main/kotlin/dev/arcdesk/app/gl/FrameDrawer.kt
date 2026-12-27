package dev.arcdesk.app.gl

import android.opengl.GLES30
import dev.arcdesk.core.Config
import dev.arcdesk.core.Quat

/** What [GlRenderThread] draws each frame. All calls on the GL thread, with a current context. */
interface FrameDrawer {
    fun init()
    fun draw(width: Int, height: Int)
    fun release()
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

/**
 * The config's screens, each showing the test pattern labelled with its name (as desktop
 * `render-replay` sets them up). [view] gives the head orientation each frame and [clock] the
 * seconds for the pattern's marker and the HUD. Real sources replace the pattern in 5.3 and later.
 */
class TestSceneDrawer(
    private val config: Config,
    private val view: () -> Quat,
    private val clock: () -> Double,
    private val hud: () -> Hud = { Hud() },
) : FrameDrawer {
    private val scene = SceneRenderer(config)

    override fun init() {
        scene.init()
        scene.setScreens(config.screens.map { it to TestPatternSource(it.widthPx, it.heightPx, it.name, clock) })
    }

    override fun draw(width: Int, height: Int) = scene.draw(width, height, view(), hud(), clock())

    override fun release() = scene.release()
}
