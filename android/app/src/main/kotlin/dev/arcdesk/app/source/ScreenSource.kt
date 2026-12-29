package dev.arcdesk.app.source

import android.opengl.GLES30

/** Counters a source keeps for the status screen (R§16): what reached the GPU, and how much. */
class SourceStats {
    @Volatile var uploads = 0L; internal set
    @Volatile var rects = 0L; internal set
    @Volatile var bytes = 0L; internal set
    /** Content updates the producer made (frames for a video, rectangles batches for VNC). */
    @Volatile var produced = 0L; internal set
    /** Time the GL thread spent bringing the texture up to date (copy, transfer, waiting for the producer). */
    @Volatile var updateNanos = 0L; internal set
    /** Of that, waiting for the producer to let go of the pixels. */
    @Volatile var waitNanos = 0L; internal set
    /** Frames in which some of the changes had to wait for a later frame ([UploadBudget]). */
    @Volatile var deferred = 0L; internal set
    /** Of [updateNanos], for pixel uploads: mapping the buffer, copying the rows into it, and the transfer calls. */
    @Volatile var mapNanos = 0L; internal set
    @Volatile var copyNanos = 0L; internal set
    @Volatile var texNanos = 0L; internal set
    /**
     * CRC-32 of the texture as read back from the GPU, over each pixel's red, green and blue bytes
     * row by row (tests compare it with the server's pixels); null until [SceneRenderer] is asked.
     */
    @Volatile var digest: String? = null; internal set
    /** The same CRC over the CPU pixels a [PixelBufferSource] uploads from, taken at the same time. */
    @Volatile var cpuDigest: String? = null; internal set
}

/**
 * What one floating screen shows, as a GL texture (execution plan 5.3, R§4, R§6). Three kinds:
 *  - CPU pixels with changed rectangles ([PixelBufferSource]): VNC, test sources;
 *    uploaded through a ring of pixel buffer objects;
 *  - external textures ([SurfaceTextureSource]): video, phone mirroring, app virtual displays,
 *    zero-copy from a `Surface`;
 *  - GL-drawn sources that render into their own texture ([dev.arcdesk.app.term.TermSource]).
 *
 * [attach], [update] and [detach] run on the GL thread; producers feed a source from their own
 * threads. [width] and [height] are 0 until the first content arrives: the renderer skips the screen.
 */
interface ScreenSource {
    val label: String
    val width: Int
    val height: Int
    /** `GLES30.GL_TEXTURE_2D`, or `GLES11Ext.GL_TEXTURE_EXTERNAL_OES` for external textures. */
    val target: Int
    /** The texture to draw; 0 while there is none. */
    val texture: Int
    /** Pixels are BGRA in memory (ARGB ints on a little-endian CPU): the shader swaps red and blue. */
    val swapRb: Boolean
    /** Texture-coordinate transform, column-major 4×4 (a SurfaceTexture's); identity otherwise. */
    val texMatrix: FloatArray
    val stats: SourceStats
    /**
     * The producer has nothing more to change and the texture shows all of it (a still or finished
     * test source). Tests wait for this before comparing frames; live sources never settle.
     */
    val settled: Boolean
    /**
     * The texture's alpha is coverage and its colours are premultiplied by it, so what lies behind
     * shows through where it is clear (a see-through terminal). Otherwise alpha is ignored: VNC's
     * fourth byte is padding.
     */
    val premultipliedAlpha: Boolean get() = false
    /** A cursor drawn over the content (VNC's local cursor); null for none. */
    val cursor: CursorOverlay? get() = null
    val aspect: Double get() = if (height > 0) width.toDouble() / height else 16.0 / 9.0
    val external: Boolean get() = target != GLES30.GL_TEXTURE_2D

    fun attach()
    /**
     * Brings the texture up to date before a frame, within what is left of [budget]; cheap when
     * nothing changed. What doesn't fit is uploaded in later frames.
     */
    fun update(budget: UploadBudget)
    fun detach()
    /** CRC-32 of the CPU pixels, as [SourceStats.digest] (sources without CPU pixels: null). Any thread. */
    fun cpuDigest(): String? = null
    /** Stops the producer. Any thread; call [detach] on the GL thread as well. */
    fun close()

    companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    }
}
