package dev.arcdesk.app.source

import android.opengl.GLES30
import dev.arcdesk.core.vnc.Rect
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * CPU pixels shown on a screen (execution plan 5.3): ARGB ints, as the VNC framebuffer keeps them,
 * with the rectangles that changed since the last frame. A producer writes from its own thread
 * inside [edit]; on the GL thread, [update] uploads just the changes through a [PixelUploader].
 */
class PixelBufferSource(override val label: String, override val cursor: CursorOverlay? = null) : ScreenSource {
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

    private val lock = ReentrantLock()
    private val caughtUp = lock.newCondition()
    private val editor = Editor()
    private var pixels = IntArray(0)
    @Volatile private var w = 0
    @Volatile private var h = 0
    private val dirty = ArrayList<Rect>()
    private val uploader = PixelUploader()
    /** The row the last frame's upload stopped at, when its changes didn't all fit (GL thread). */
    private var resumeY = 0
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
    fun <T> edit(block: Editor.() -> T): T = lock.withLock {
        stats.produced++
        val r = editor.block()
        uploadedAll = dirty.isEmpty() && uploader.texture != 0
        r
    }

    /**
     * Waits until every change made so far is in the texture, or [timeoutMs] passes; false on
     * timeout. A producer calls this before making more, so it runs no faster than the uploads.
     */
    fun awaitUploaded(timeoutMs: Long): Boolean = lock.withLock {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (dirty.isNotEmpty() && !closed) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return false
            caughtUp.await(left, TimeUnit.MILLISECONDS)
        }
        true
    }

    override fun cpuDigest(): String = lock.withLock {
        val crc = java.util.zip.CRC32()
        val row = ByteArray(w * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = pixels[y * w + x]
                row[x * 3] = (p shr 16).toByte()
                row[x * 3 + 1] = (p shr 8).toByte()
                row[x * 3 + 2] = p.toByte()
            }
            crc.update(row)
        }
        "%08x".format(crc.value)
    }

    /** Called once by [close]: stop the producer here. */
    fun onClose(stop: () -> Unit) {
        onClose = stop
    }

    override fun attach() {}

    override fun update(budget: UploadBudget) {
        cursor?.update()
        val t0 = System.nanoTime()
        lock.withLock {
            val t1 = System.nanoTime()
            if (w == 0 || dirty.isEmpty()) return
            val planned = if (uploader.ensure(w, h)) {
                resumeY = 0
                listOf(Rect(0, 0, w, h))
            } else {
                UploadPlan.from(UploadPlan.plan(dirty, w, h), resumeY)
            }
            val (now, later) = UploadPlan.take(planned, budget.bytesLeft())
            dirty.clear()
            dirty.addAll(later)
            resumeY = later.firstOrNull()?.y ?: 0      // where this frame stopped: the next one starts there
            val bytes = uploader.upload(pixels, now, budget.storage)
            stats.mapNanos = uploader.mapNanos
            stats.copyNanos = uploader.copyNanos
            stats.texNanos = uploader.texNanos
            uploadedAll = later.isEmpty()
            val t2 = System.nanoTime()
            budget.spent(bytes, t2 - t1)
            stats.uploads++
            stats.rects += now.size
            stats.bytes += bytes
            if (later.isNotEmpty()) stats.deferred++
            stats.waitNanos += t1 - t0
            stats.updateNanos += t2 - t0
            if (later.isEmpty()) caughtUp.signalAll()
        }
    }

    override fun detach() {
        uploader.release()
        cursor?.release()
        lock.withLock {
            if (w > 0) editor.markAllDirty()
            uploadedAll = false
        }      // a new GL context needs everything again
    }

    override fun close() {
        if (closed) return
        closed = true
        lock.withLock { caughtUp.signalAll() }
        onClose?.invoke()
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
    }
}
