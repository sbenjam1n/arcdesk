package dev.arcdesk.app.gl

import android.opengl.GLES30
import dev.arcdesk.core.Config
import dev.arcdesk.core.Geometry
import dev.arcdesk.core.Mat4
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.fovFromDiagonal
import dev.arcdesk.core.rad
import kotlin.math.round

/** The overlay state (desktop `_draw_hud`). */
data class Hud(
    /** Calibration progress 0..1 while the user should keep still; null when not calibrating. */
    val calibrating: Double? = null,
    val trackerLost: Boolean = false,
    /** Follow mode is moving the scene. */
    val following: Boolean = false,
    /** Recenter flash: corner brackets until this time ([SceneRenderer.draw]'s clock, seconds). */
    val flashUntil: Double = 0.0,
)

/**
 * Floating screens around the viewer: a port of the desktop renderer's scene (`renderer.py`
 * `draw`, `_draw_scene`, `_draw_hud`), execution plan 5.2. The same config gives the same picture:
 * curved meshes from the core's [Geometry], placement from [ScreenConfig.model], the projection
 * from the diagonal field of view, far screens first, the stereo side-by-side path when the
 * display is 3840×1080, and the HUD. GL thread only.
 */
class SceneRenderer(var config: Config) {
    private class ScreenView(val cfg: ScreenConfig, val source: GlSource) {
        var mesh: StripMesh? = null
        var key: List<Double>? = null

        fun ensureMesh() {
            val c = cfg
            val k = listOf(r(c.width, 4), r(source.aspect, 4), r(c.curvature, 3), r(c.distance, 3))
            if (k == key && mesh != null) return
            val data = Geometry.screenMesh(c.width, c.width / source.aspect, c.curvature, c.distance)
            mesh?.update(data) ?: run { mesh = StripMesh(data, 5, listOf(0 to 3, 1 to 2)) }
            key = k
        }

        private fun r(v: Double, digits: Int): Double {
            var m = 1.0
            repeat(digits) { m *= 10 }
            return round(v * m) / m
        }
    }

    private var screenProg = 0
    private var flatProg = 0
    private lateinit var u: Uniforms
    private lateinit var uf: Uniforms
    private var quad: StripMesh? = null
    private val screens = mutableListOf<ScreenView>()
    var hidden = false

    fun init() {
        screenProg = Gl.program(Shaders.SCREEN_VS, Shaders.SCREEN_FS)
        u = Uniforms(screenProg)
        flatProg = Gl.program(Shaders.FLAT_VS, Shaders.FLAT_FS)
        uf = Uniforms(flatProg)
        quad = StripMesh(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), 2, listOf(0 to 2))
        GLES30.glUseProgram(screenProg)
        GLES30.glUniform1i(u["u_tex"], 0)
        GLES30.glUniform1i(u["u_cursor"], 2)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    /** Replaces the screens; sources get [GlSource.glInit] here. */
    fun setScreens(pairs: List<Pair<ScreenConfig, GlSource>>) {
        releaseScreens()
        for ((cfg, src) in pairs) {
            if (src.texture == 0) src.glInit()
            screens.add(ScreenView(cfg, src))
        }
    }

    /**
     * One frame on a [width]×[height] framebuffer. [view]: head orientation relative to the scene
     * (body → scene), as the pose controller gives it. [now]: seconds, for the HUD's flash.
     */
    fun draw(width: Int, height: Int, view: Quat, hud: Hud = Hud(), now: Double = 0.0) {
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        for (sv in screens) {
            try {
                sv.source.update()
            } catch (e: RuntimeException) {         // a broken source must not stop the renderer
                android.util.Log.w("ArcDesk", "source update failed", e)
            }
        }
        if (!hidden) {
            val v = view.conj().toMat4()
            if (config.stereo && width >= 2.5 * height) {      // glasses in 3840×1080 side-by-side mode
                val half = width / 2
                val ipd = config.ipdMm / 1000.0
                for ((i, eye) in listOf(-1, 1).withIndex()) {
                    GLES30.glViewport(i * half, 0, half, height)
                    drawScene(Mat4.translate(-eye * ipd / 2, 0.0, 0.0) * v, half.toDouble() / height)
                }
                GLES30.glViewport(0, 0, width, height)
            } else {
                drawScene(v, width.toDouble() / height)
            }
        }
        drawHud(width, height, hud, now)
    }

    private fun drawScene(view: Mat4, aspect: Double) {
        val vfov = fovFromDiagonal(config.fovDiagonal, aspect).second
        val pv = Mat4.perspective(rad(vfov), aspect, 0.05, 200.0) * view
        GLES30.glUseProgram(screenProg)
        GLES30.glUniform1f(u["u_sharpen"], config.sharpen.toFloat())
        for (sv in screens.filter { it.cfg.enabled }.sortedBy { -it.cfg.distance }) {
            val src = sv.source
            if (src.texture == 0) continue
            sv.ensureMesh()
            GLES30.glUniformMatrix4fv(u["u_mvp"], 1, false, (pv * sv.cfg.model()).toColumnMajor(), 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, src.texture)
            GLES30.glUniform2f(u["u_size"], src.width.toFloat(), src.height.toFloat())
            GLES30.glUniform1f(u["u_opacity"], sv.cfg.opacity.toFloat())
            GLES30.glUniform1f(u["u_bright"], 1f)
            GLES30.glUniform1i(u["u_swap_rb"], if (src.swapRb) 1 else 0)
            GLES30.glUniform1i(u["u_has_cursor"], 0)      // the local cursor comes with VNC (5.6)
            sv.mesh?.draw()
        }
    }

    private fun rect(x: Double, y: Double, w: Double, h: Double, r: Float, g: Float, b: Float, a: Float) {
        GLES30.glUniform4f(uf["u_rect"], x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())
        GLES30.glUniform4f(uf["u_color"], r, g, b, a)
        quad?.draw()
    }

    private fun drawHud(fbw: Int, fbh: Int, hud: Hud, now: Double) {
        GLES30.glUseProgram(flatProg)
        val px = 2.0 / fbw
        val py = 2.0 / fbh
        // calibration progress bar (keep still)
        hud.calibrating?.takeIf { it < 1.0 }?.let { prog ->
            val w = 0.5
            rect(-w / 2, -0.82, w, 10 * py, 0.15f, 0.15f, 0.15f, 1f)
            rect(-w / 2, -0.82, w * prog, 10 * py, 1f, 0.6f, 0.1f, 1f)
        }
        // tracker missing: small red dot, top left
        if (hud.trackerLost) rect(-0.97, 0.93, 14 * px, 14 * py, 0.9f, 0.1f, 0.1f, 1f)
        // recenter flash: corner brackets
        if (now < hud.flashUntil) {
            val a = 0.8f
            val l = 60 * px
            val t = 4 * py
            val lh = 60 * py
            val tw = 4 * px
            for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
                rect(sx * 0.9 - (if (sx > 0) l else 0.0), sy * 0.88 - (if (sy > 0) t else 0.0), l, t, a, a, a, a)
                rect(sx * 0.9 - (if (sx > 0) tw else 0.0), sy * 0.88 - (if (sy > 0) lh else 0.0), tw, lh, a, a, a, a)
            }
        }
        // follow-mode indicator: a thin cyan line at the bottom while the scene moves
        if (hud.following) rect(-0.05, -0.97, 0.1, 3 * py, 0.2f, 0.8f, 1f, 0.8f)
    }

    private fun releaseScreens() {
        for (sv in screens) {
            sv.mesh?.delete()
            sv.source.release()
        }
        screens.clear()
    }

    fun release() {
        releaseScreens()
        quad?.delete()
        quad = null
        if (screenProg != 0) GLES30.glDeleteProgram(screenProg)
        if (flatProg != 0) GLES30.glDeleteProgram(flatProg)
        screenProg = 0
        flatProg = 0
    }
}
