package dev.arcdesk.app.source

import android.opengl.GLES30
import dev.arcdesk.core.vnc.Rect

/**
 * CPU pixels shown on a screen (execution plan 5.3): ARGB ints, as the VNC framebuffer keeps them,
 * with the rectangles that changed since the last frame. A producer writes from its own thread
 * inside [edit]; on the GL thread, [update] uploads just the changes through a [PixelUploader].
 */
class PixelBufferSource(override val label: String) : ScreenSource {
    /** What a producer can touch inside [edit]. */
    inner class Editor {
        val pixels: IntArray get() = this@PixelBufferSource.pixels
        val width: Int get() = w
        val height: Int get() = h

        fun markDirty(r: Rect) {
            if (!r.isEmpty()) dirty.add(r)
            if (dirty.size > 256) {             // a runaway producer: keep one bounding rectangle
                val u = dirty.reduce { a, b -> a.union(b) }
                dirty.clear()
                dirty.add(u)
            }
        }

        fun markAllDirty() = markDirty(Rect(0, 0, w, h))

        /** The producer is done: once this is uploaded the source is [settled]. */
        fun finish() {
            finished = true
        }

        /** Reallocates for a new size; the content starts black and all of it is dirty. */
        fun resize(width: Int, height: Int) {
            require(width > 0 && height > 0) { "size ${width}x$height" }
            w = width
            h = height
            this@PixelBufferSource.pixels = IntArray(width * height) { BLACK }
            dirty.clear()
            markAllDirty()
        }
    }

    private val lock = Any()
    private val editor = Editor()
    private var pixels = IntArray(0)
    @Volatile private var w = 0
    @Volatile private var h = 0
    private val dirty = ArrayList<Rect>()
    private val uploader = PixelUploader()
    @Volatile private var closed = false
    @Volatile private var finished = false
    @Volatile private var uploadedAll = false
    private var onClose: (() -> Unit)? = null

    override val width get() = w
    override val height get() = h
    override val target = GLES30.GL_TEXTURE_2D
    override val texture get() = uploader.texture
    override val swapRb = true
    override val texMatrix = ScreenSource.IDENTITY
    override val stats = SourceStats()
    override val settled get() = finished && uploadedAll

    /** Runs [block] with the pixels locked; any thread. */
    fun <T> edit(block: Editor.() -> T): T = synchronized(lock) {
        stats.produced++
        val r = editor.block()
        uploadedAll = dirty.isEmpty() && uploader.texture != 0
        r
    }

    /** Called once by [close]: stop the producer here. */
    fun onClose(stop: () -> Unit) {
        onClose = stop
    }

    override fun attach() {}

    override fun update(budget: UploadBudget) {
        val t0 = System.nanoTime()
        synchronized(lock) {
            val t1 = System.nanoTime()
            if (w == 0 || dirty.isEmpty()) return
            val planned = if (uploader.ensure(w, h)) listOf(Rect(0, 0, w, h)) else UploadPlan.plan(dirty, w, h)
            val (now, later) = UploadPlan.take(planned, budget.bytesLeft())
            dirty.clear()
            dirty.addAll(later)
            val bytes = uploader.upload(pixels, now)
            uploadedAll = later.isEmpty()
            val t2 = System.nanoTime()
            budget.spent(bytes, t2 - t1)
            stats.uploads++
            stats.rects += now.size
            stats.bytes += bytes
            if (later.isNotEmpty()) stats.deferred++
            stats.waitNanos += t1 - t0
            stats.updateNanos += t2 - t0
        }
    }

    override fun detach() {
        uploader.release()
        synchronized(lock) {
            if (w > 0) editor.markAllDirty()
            uploadedAll = false
        }      // a new GL context needs everything again
    }

    override fun close() {
        if (closed) return
        closed = true
        onClose?.invoke()
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
    }
}
