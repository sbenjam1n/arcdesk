package dev.arcdesk.app.gl

import android.opengl.GLES30
import dev.arcdesk.core.TestPattern
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Something a screen shows, as a GL texture (the desktop `Source`). Everything runs on the GL
 * thread: [glInit] once, [update] before every frame, [release] at the end. The full source
 * framework (dirty rectangles through a PBO ring, external textures) is execution plan 5.3.
 */
interface GlSource {
    val width: Int
    val height: Int
    /** The texture to draw; 0 until [glInit]. */
    val texture: Int
    /** Red and blue swapped (BGRA pixels). */
    val swapRb: Boolean get() = false
    val aspect: Double get() = width.toDouble() / height

    fun glInit()
    fun update()
    fun release()
}

/**
 * The built-in test pattern, the same picture as the desktop's (`TestPattern` in the core), with
 * its marker moving along the top. [clock] gives seconds; a fixed clock gives a still picture,
 * which the render comparison with the desktop needs.
 */
class TestPatternSource(
    override val width: Int,
    override val height: Int,
    private val label: String,
    private val clock: () -> Double,
) : GlSource {
    override var texture = 0
        private set
    private val pattern = TestPattern.make(width, height, label)
    private val strip = ByteArray(width * TestPattern.STRIP_H * 4)
    private val stripBuffer = ByteBuffer.allocateDirect(strip.size).order(ByteOrder.nativeOrder())
    private var lastMarker = Int.MIN_VALUE

    override fun glInit() {
        texture = Gl.texture2D()
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, Gl.direct(pattern),
        )
    }

    override fun update() {
        val t = clock()
        val x = TestPattern.markerX(width, t)
        if (x == lastMarker) return                 // nothing moved (always so with a still clock)
        lastMarker = x
        TestPattern.markerStrip(pattern, width, t, strip)
        stripBuffer.clear()
        stripBuffer.put(strip).position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, TestPattern.STRIP_Y, width, TestPattern.STRIP_H, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE,
            stripBuffer,
        )
    }

    override fun release() {
        Gl.deleteTexture(texture)
        texture = 0
    }
}
