package dev.arcdesk.app.gl

import android.opengl.GLES30
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.UploadBudget
import dev.arcdesk.core.Config
import dev.arcdesk.core.Geometry
import dev.arcdesk.core.Mat4
import dev.arcdesk.core.Quat
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.Source
import dev.arcdesk.core.fovFromDiagonal
import dev.arcdesk.core.rad
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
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
 * display is 3840×1080, and the HUD. Screens show [ScreenSource]s: 2D textures and external
 * ones, each through its own build of the screen shader (5.3). GL thread only.
 */
class SceneRenderer(var config: Config) {
    private class ScreenView(val index: Int, var cfg: ScreenConfig, val source: ScreenSource) {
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

    /** The screen shader built for one kind of texture. */
    private class ScreenProgram(external: Boolean) {
        val id = Gl.program(Shaders.SCREEN_VS, Shaders.screenFs(external))
        val u = Uniforms(id)

        init {
            GLES30.glUseProgram(id)
            GLES30.glUniform1i(u["u_tex"], 0)
            GLES30.glUniform1i(u["u_cursor"], 2)
        }
    }

    private var textureProg: ScreenProgram? = null
    private var externalProg: ScreenProgram? = null
    private var flatProg = 0
    private lateinit var uf: Uniforms
    private var quad: StripMesh? = null
    private val screens = mutableListOf<ScreenView>()
    /** Draw no screens, only the HUD (the panel's Hide). */
    @Volatile var hidden = false
    /** How long each frame may spend uploading content; sources take turns going first. */
    val budget = UploadBudget()
    private var firstSource = 0
    private val digestWanted = AtomicBoolean(false)

    /** The screen (index in the config) with input focus, outlined; -1 for none. Set before each [draw]. */
    @Volatile var focused = -1

    /** Reads every 2D texture back after the next frame's uploads, into [dev.arcdesk.app.source.SourceStats.digest]. */
    fun requestDigest() = digestWanted.set(true)

    fun init() {
        textureProg = ScreenProgram(external = false)
        flatProg = Gl.program(Shaders.FLAT_VS, Shaders.FLAT_FS)
        uf = Uniforms(flatProg)
        quad = StripMesh(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), 2, listOf(0 to 2))
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    /**
     * Replaces the screens. Sources are attached here and detached when replaced or released; the
     * caller owns them otherwise (closing them stops their producers).
     */
    fun setScreens(pairs: List<Pair<ScreenConfig, ScreenSource>>) {
        releaseScreens()
        for ((i, pair) in pairs.withIndex()) {
            val (cfg, src) = pair
            if (src.external && externalProg == null) externalProg = ScreenProgram(external = true)  // only when needed
            src.attach()
            screens.add(ScreenView(i, cfg, src))
        }
    }

    /**
     * Takes a config that differs from the current one only live (placement, looks, optics; see
     * [dev.arcdesk.core.ConfigChange]): the same screens with the same sources.
     */
    fun updateConfig(new: Config) {
        require(new.screens.size == screens.size) { "a live change keeps the screens" }
        config = new
        for (sv in screens) sv.cfg = new.screens[sv.index]
    }

    /**
     * One frame on a [width]×[height] framebuffer. [view]: head orientation relative to the scene
     * (body → scene), as the pose controller gives it. [now]: seconds, for the HUD's flash.
     */
    fun draw(width: Int, height: Int, view: Quat, hud: Hud = Hud(), now: Double = 0.0) {
        budget.beginFrame()
        for (i in screens.indices) {
            val sv = screens[(firstSource + i) % screens.size]
            try {
                sv.source.update(budget)
            } catch (e: RuntimeException) {         // a broken source must not stop the renderer
                android.util.Log.w("ArcDesk", "source update failed", e)
            }
        }
        if (screens.isNotEmpty()) firstSource = (firstSource + 1) % screens.size
        if (digestWanted.getAndSet(false)) {
            for (sv in screens) if (!sv.source.external && sv.source.texture != 0) {
                sv.source.stats.cpuDigest = sv.source.cpuDigest()
                sv.source.stats.digest = digest(sv.source)
            }
        }
        // The frame's own pass starts only now, after the sources' work: terminals draw into their
        // textures, and the frame queue flushes. On a tiled GPU (the XP8's Adreno) nothing splits it.
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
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

    /**
     * The sharpening a screen gets. None for a video: it has no small text to keep crisp, and
     * sharpening brings out the encoder's artefacts. On the XP8's Adreno 508 its four extra samples
     * of a 1080p60 video took the glasses from 60 fps to 48.
     */
    private fun sharpenFor(sc: ScreenConfig): Float = if (sc.sourceSpec is Source.Video) 0f else config.sharpen.toFloat()

    private fun drawScene(view: Mat4, aspect: Double) {
        val vfov = fovFromDiagonal(config.fovDiagonal, aspect).second
        val pv = Mat4.perspective(rad(vfov), aspect, 0.05, 200.0) * view
        for (sv in screens.filter { it.cfg.enabled }.sortedBy { -it.cfg.distance }) {
            val src = sv.source
            if (src.texture == 0 || src.width == 0) continue
            val prog = (if (src.external) externalProg else textureProg) ?: continue
            val u = prog.u
            GLES30.glUseProgram(prog.id)
            GLES30.glUniform1f(u["u_sharpen"], sharpenFor(sv.cfg))
            if (src.external) GLES30.glUniformMatrix4fv(u["u_texm"], 1, false, src.texMatrix, 0)
            sv.ensureMesh()
            GLES30.glUniformMatrix4fv(u["u_mvp"], 1, false, (pv * sv.cfg.model()).toColumnMajor(), 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(src.target, src.texture)
            GLES30.glUniform2f(u["u_size"], src.width.toFloat(), src.height.toFloat())
            GLES30.glUniform1f(u["u_opacity"], sv.cfg.opacity.toFloat())
            GLES30.glUniform1f(u["u_bright"], 1f)
            GLES30.glUniform1i(u["u_swap_rb"], if (src.swapRb) 1 else 0)
            GLES30.glUniform1i(u["u_tex_alpha"], if (src.premultipliedAlpha) 1 else 0)
            GLES30.glUniform1i(u["u_focus"], if (sv.index == focused) 1 else 0)
            val cur = src.cursor
            val cr = cur?.rect
            val withCursor = cur != null && cur.texture != 0 && cr != null
            if (withCursor) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cur!!.texture)
                GLES30.glUniform4f(u["u_cursor_rect"], cr!![0], cr[1], cr[2], cr[3])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            }
            GLES30.glUniform1i(u["u_has_cursor"], if (withCursor) 1 else 0)
            sv.mesh?.draw()
            GLES30.glBindTexture(src.target, 0)
            if (withCursor) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            }
        }
    }

    /** CRC-32 over the texture's red, green and blue bytes, row by row from the top (as uploaded). */
    private fun digest(src: ScreenSource): String {
        val w = src.width
        val h = src.height
        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, src.texture, 0)
        val buf = ByteBuffer.allocateDirect(w * h * 4)
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 4)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, fbo, 0)
        val crc = CRC32()
        val px = ByteArray(w * 4)
        val row = ByteArray(w * 3)
        val (ri, bi) = if (src.swapRb) 2 to 0 else 0 to 2
        for (y in 0 until h) {
            buf.position(y * w * 4)
            buf.get(px)
            for (x in 0 until w) {
                row[x * 3] = px[x * 4 + ri]
                row[x * 3 + 1] = px[x * 4 + 1]
                row[x * 3 + 2] = px[x * 4 + bi]
            }
            crc.update(row)
        }
        return "%08x".format(crc.value)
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
            sv.source.detach()
        }
        screens.clear()
    }

    fun release() {
        releaseScreens()
        quad?.delete()
        quad = null
        textureProg?.let { GLES30.glDeleteProgram(it.id) }
        externalProg?.let { GLES30.glDeleteProgram(it.id) }
        if (flatProg != 0) GLES30.glDeleteProgram(flatProg)
        textureProg = null
        externalProg = null
        flatProg = 0
    }
}
