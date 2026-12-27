package dev.arcdesk.app.term

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.opengl.GLES30
import dev.arcdesk.app.gl.Gl
import dev.arcdesk.app.gl.Uniforms
import dev.arcdesk.core.term.GlyphAtlas
import dev.arcdesk.core.term.GlyphKey
import dev.arcdesk.core.term.RectList
import dev.arcdesk.core.term.TermGrid
import dev.arcdesk.core.term.TermLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Draws a terminal into its own texture (execution plan 5.7, index SSH-03): the texture is mapped
 * onto a floating screen like a VNC framebuffer. [TermLayout]'s lists become quads in texture
 * pixels: solid backgrounds, glyphs from the atlas tinted with their colour, then underlines, box
 * drawing and the cursor. Only the rows that changed are cleared and drawn again. Glyphs are drawn
 * with Android's monospace font the first time they appear and kept in [atlas]. GL thread only.
 */
class TermRenderer(val grid: TermGrid) {
    val atlas = GlyphAtlas.forGrid(grid)
    var texture = 0; private set
    /** Glyphs drawn into the atlas so far, and times it filled up and started over. */
    var rasterized = 0L; private set
    var atlasResets = 0; private set
    private var fbo = 0
    private var atlasTex = 0
    private var prog = 0
    private lateinit var u: Uniforms
    private var vao = 0
    private var vbo = 0
    /** Vertices are built in [verts] and copied to [buf] in one go: a put per float is slow on Android. */
    private var verts = FloatArray(0)
    private var n = 0
    private var buf: FloatBuffer = FloatBuffer.allocate(0)
    private val raster = GlyphRaster(grid, atlas)

    fun init() {
        texture = Gl.texture2D()
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, grid.textureW, grid.textureH)
        val f = IntArray(1)
        GLES30.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        atlasTex = Gl.texture2D(GLES30.GL_NEAREST)           // slots map onto cells pixel for pixel
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_R8, atlas.width, atlas.height)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        prog = Gl.program(VS, FS)
        u = Uniforms(prog)
        val a = IntArray(1)
        GLES30.glGenVertexArrays(1, a, 0)
        vao = a[0]
        GLES30.glGenBuffers(1, a, 0)
        vbo = a[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val stride = FLOATS * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 8)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, stride, 16)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /**
     * Clears rows [from]..[to] of the grid (null: the whole texture) to the layout's clear colour and
     * draws [layout], which must hold just those rows. Leaves the default framebuffer bound, scissor
     * off and the scene's blending (premultiplied) back on.
     */
    fun draw(layout: TermLayout, from: Int?, to: Int?) {
        atlas.beginFrame()
        // glyphs first: rasterizing may find the atlas full, and then every glyph is placed again
        if (!placeGlyphs(layout)) {
            atlas.clear()
            atlasResets++
            atlas.beginFrame()
            placeGlyphs(layout)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, grid.textureW, grid.textureH)
        if (from != null && to != null) {
            GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
            // texel row 0 is the top of the picture, as uploads put it: no flip
            GLES30.glScissor(0, grid.cellY(from), grid.textureW, (to - from + 1) * grid.cellH)
        }
        val c = layout.clearColor
        val ca = (c ushr 24) / 255f              // the texture is premultiplied: see ScreenSource.premultipliedAlpha
        GLES30.glClearColor((c shr 16 and 0xff) / 255f * ca, (c shr 8 and 0xff) / 255f * ca, (c and 0xff) / 255f * ca, ca)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(prog)
        GLES30.glUniform2f(u["u_size"], grid.textureW.toFloat(), grid.textureH.toFloat())
        GLES30.glUniform1i(u["u_atlas"], 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTex)
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        rects(layout.backgrounds)
        glyphs(layout)
        rects(layout.shapes)
        rects(layout.overlay)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Makes sure every glyph of [layout] is in the atlas; false when it is full. */
    private fun placeGlyphs(layout: TermLayout): Boolean {
        val g = layout.glyphs
        for (i in 0 until g.size) {
            val key = g.key[i]
            if (atlas.lookup(key) >= 0) continue
            val slot = atlas.allocate(key)
            if (slot < 0) return false
            raster.draw(atlasTex, atlas.slotX(slot), atlas.slotY(slot), layout.text(key), key)
            rasterized++
        }
        return true
    }

    private fun ensure(quads: Int) {
        val need = quads * 6 * FLOATS
        if (verts.size < need) verts = FloatArray(maxOf(need, verts.size * 2))
        if (buf.capacity() < need) buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        n = 0
    }

    private fun quad(x0: Float, y0: Float, x1: Float, y1: Float, u0: Float, v0: Float, u1: Float, v1: Float, argb: Int) {
        val r = (argb shr 16 and 0xff) / 255f
        val g = (argb shr 8 and 0xff) / 255f
        val b = (argb and 0xff) / 255f
        val a = (argb ushr 24) / 255f
        val f = verts
        var i = n
        fun v(x: Float, y: Float, s: Float, t: Float) {
            f[i] = x; f[i + 1] = y; f[i + 2] = s; f[i + 3] = t; f[i + 4] = r; f[i + 5] = g; f[i + 6] = b; f[i + 7] = a
            i += FLOATS
        }
        v(x0, y0, u0, v0); v(x1, y0, u1, v0); v(x0, y1, u0, v1)
        v(x0, y1, u0, v1); v(x1, y0, u1, v0); v(x1, y1, u1, v1)
        n = i
    }

    private fun flush(glyph: Boolean) {
        val vertices = n / FLOATS
        if (vertices == 0) return
        buf.clear()
        buf.put(verts, 0, n)
        buf.flip()
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 4, buf, GLES30.GL_STREAM_DRAW)
        GLES30.glUniform1i(u["u_glyph"], if (glyph) 1 else 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertices)
    }

    private fun rects(l: RectList) {
        ensure(l.size)
        for (i in 0 until l.size) {
            val x = l.x[i].toFloat(); val y = l.y[i].toFloat()
            quad(x, y, x + l.w[i], y + l.h[i], 0f, 0f, 0f, 0f, l.argb[i])
        }
        flush(false)
    }

    private fun glyphs(layout: TermLayout) {
        val g = layout.glyphs
        ensure(g.size)
        val m = atlas.margin
        val aw = atlas.width.toFloat()
        val ah = atlas.height.toFloat()
        for (i in 0 until g.size) {
            val slot = atlas.lookup(g.key[i])
            if (slot < 0) continue
            val sw = atlas.slotWidth(atlas.isWide(slot))
            val sx = atlas.slotX(slot).toFloat()
            val sy = atlas.slotY(slot).toFloat()
            val x = (g.x[i] - m).toFloat()
            val y = (g.y[i] - m).toFloat()
            quad(x, y, x + sw, y + atlas.slotH, sx / aw, sy / ah, (sx + sw) / aw, (sy + atlas.slotH) / ah, g.argb[i])
        }
        flush(true)
    }

    fun release() {
        if (prog != 0) GLES30.glDeleteProgram(prog)
        if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        GLES30.glDeleteTextures(2, intArrayOf(texture, atlasTex), 0)
        prog = 0; vbo = 0; vao = 0; fbo = 0; texture = 0; atlasTex = 0
    }

    private companion object {
        const val FLOATS = 8          // x, y, u, v, r, g, b, a
        const val VS = """#version 300 es
layout(location = 0) in vec2 a_pos;
layout(location = 1) in vec2 a_uv;
layout(location = 2) in vec4 a_col;
uniform vec2 u_size;
out vec2 v_uv;
out vec4 v_col;
void main() {
    v_uv = a_uv;
    v_col = a_col;
    gl_Position = vec4(a_pos / u_size * 2.0 - 1.0, 0.0, 1.0);
}
"""
        const val FS = """#version 300 es
precision mediump float;
in vec2 v_uv;
in vec4 v_col;
out vec4 frag;
uniform sampler2D u_atlas;
uniform int u_glyph;
void main() {
    float cover = u_glyph == 1 ? texture(u_atlas, v_uv).r : 1.0;
    frag = vec4(v_col.rgb, v_col.a * cover);
}
"""
    }
}

/** Draws glyphs with Android's monospace font into atlas slots, as coverage (white on clear). */
private class GlyphRaster(private val grid: TermGrid, private val atlas: GlyphAtlas) {
    private val paints = HashMap<Int, Paint>()
    private val narrow = Bitmap.createBitmap(atlas.slotWidth(false), atlas.slotH, Bitmap.Config.ALPHA_8)
    private val wide = Bitmap.createBitmap(atlas.slotWidth(true), atlas.slotH, Bitmap.Config.ALPHA_8)
    private val bytes = ByteBuffer.allocateDirect(wide.rowBytes * wide.height)

    private fun paint(bold: Boolean, italic: Boolean): Paint = paints.getOrPut((if (bold) 1 else 0) or (if (italic) 2 else 0)) {
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val face = Typeface.create(Typeface.MONOSPACE, style)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textSize = grid.fontPx.toFloat()
            color = Color.WHITE
            if (bold && !face.isBold) isFakeBoldText = true
            if (italic && !face.isItalic) textSkewX = -0.2f
        }
    }

    fun draw(texture: Int, x: Int, y: Int, text: String, key: Long) {
        val bmp = if (GlyphKey.isWide(key)) wide else narrow
        bmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawText(text, atlas.margin.toFloat(), (atlas.margin + grid.baseline).toFloat(), paint(GlyphKey.isBold(key), GlyphKey.isItalic(key)))
        bytes.clear()
        bmp.copyPixelsToBuffer(bytes)
        bytes.flip()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, bmp.rowBytes)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, x, y, bmp.width, bmp.height, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, bytes)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }
}
