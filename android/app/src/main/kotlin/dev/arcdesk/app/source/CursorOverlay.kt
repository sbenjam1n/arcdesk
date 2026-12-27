package dev.arcdesk.app.source

import android.opengl.GLES30
import dev.arcdesk.app.gl.Gl
import dev.arcdesk.core.vnc.CursorShape
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The local cursor over a screen (execution plan 5.6, index R§8.7): the remote cursor's shape as a
 * small texture, drawn by the screen shader at the pointer's position, so moving the pointer costs
 * no upload and the screen's own pixels stay as the server sent them. Shape and position are set
 * from any thread; [update] and [release] run on the GL thread.
 */
class CursorOverlay {
    private val lock = Any()
    private var pending: CursorShape? = null
    private var shapeChanged = false
    @Volatile var texture = 0
        private set
    @Volatile private var shape: CursorShape? = null
    /** Top-left corner in the screen's pixels (pointer minus hotspot), and size; null when hidden. */
    @Volatile var rect: FloatArray? = null
        private set

    fun setShape(s: CursorShape?) = synchronized(lock) {
        pending = s
        shapeChanged = true
    }

    /** The pointer is at ([x], [y]) in the screen's pixels; null hides the cursor (it is on another screen). */
    fun moveTo(x: Int?, y: Int?) {
        val s = synchronized(lock) { pending ?: shape }
        rect = if (x == null || y == null || s == null || s.w == 0 || s.h == 0) null
               else floatArrayOf((x - s.hotX).toFloat(), (y - s.hotY).toFloat(), s.w.toFloat(), s.h.toFloat())
    }

    val visible: Boolean get() = texture != 0 && rect != null

    fun update() {
        val s = synchronized(lock) {
            if (!shapeChanged) return
            shapeChanged = false
            pending
        }
        shape = s
        if (texture != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
            texture = 0
        }
        if (s == null || s.w == 0 || s.h == 0) return
        val buf = ByteBuffer.allocateDirect(s.w * s.h * 4).order(ByteOrder.nativeOrder())
        buf.asIntBuffer().put(s.argb)              // the screen's byte order: the shader swaps both alike
        texture = Gl.texture2D()
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, s.w, s.h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    /** Drops the texture (a new GL context uploads the shape again). */
    fun release() {
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
        synchronized(lock) {
            if (shape != null && pending == null) pending = shape
            shapeChanged = pending != null
        }
    }
}
