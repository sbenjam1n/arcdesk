package dev.arcdesk.app.source

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Frames that arrive in a [Surface] (execution plan 5.3, R§6 "zero-copy"): video from MediaCodec,
 * the phone's own screen through MediaProjection, app virtual displays. The renderer samples the
 * SurfaceTexture as an external texture; nothing is copied. [producer] gets the Surface on the GL
 * thread when the source is attached and is told to stop before it goes away.
 */
class SurfaceTextureSource(
    override val label: String,
    override val width: Int,
    override val height: Int,
    private val producer: Producer,
    /** A local cursor over the frames (a web screen's pointer); null for none. */
    override val cursor: CursorOverlay? = null,
) : ScreenSource {
    interface Producer {
        fun start(surface: Surface, width: Int, height: Int)
        fun stop()
        /** No more frames are coming (a still test producer that has drawn its frame). */
        val finished: Boolean get() = false
    }

    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val available = AtomicBoolean(false)
    private var tex = 0
    @Volatile private var hasFrame = false

    override val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
    /** 0 until the first frame arrives, so the screen isn't drawn from an empty texture. */
    override val texture get() = if (hasFrame) tex else 0
    override val swapRb = false
    override val texMatrix = ScreenSource.IDENTITY.copyOf()
    override val stats = SourceStats()
    override val settled get() = producer.finished && hasFrame && !available.get()

    override fun attach() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        tex = ids[0]
        GLES30.glBindTexture(target, tex)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val st = SurfaceTexture(tex)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener { available.set(true) }
        surfaceTexture = st
        surface = Surface(st).also { producer.start(it, width, height) }
    }

    /** A new frame is a texture latch, not a copy: the budget doesn't apply. */
    override fun update(budget: UploadBudget) {
        cursor?.update()
        val st = surfaceTexture ?: return
        if (!available.getAndSet(false)) return
        val t0 = System.nanoTime()
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        stats.updateNanos += System.nanoTime() - t0
        hasFrame = true
        stats.uploads++
        stats.produced = stats.uploads
    }

    override fun detach() {
        producer.stop()
        surface?.release()
        surfaceTexture?.release()
        surface = null
        surfaceTexture = null
        if (tex != 0) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
        tex = 0
        hasFrame = false
        cursor?.release()
    }

    override fun close() = producer.stop()
}
