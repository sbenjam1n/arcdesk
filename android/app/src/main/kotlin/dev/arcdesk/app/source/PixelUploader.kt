package dev.arcdesk.app.source

import android.opengl.GLES20
import android.opengl.GLES30
import dev.arcdesk.app.gl.Gl
import dev.arcdesk.core.vnc.Rect
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Uploads changed rectangles of an ARGB pixel array into a 2D texture through a ring of pixel
 * buffer objects (execution plan 5.3, R§6 "dirty-rect upload"). GL thread only.
 *
 * A frame's rectangles are packed one after another into the next PBO, each a block of its own
 * rows, so only the changed pixels are mapped, copied and transferred: a frame-shaped layout would
 * map every row between the topmost and bottommost change, the whole frame for changes scattered
 * over it. Android's Java bindings have no glTexSubImage2D taking a PBO offset (a null buffer means
 * offset 0), so each block starts at a whole number of its own rows and is reached with
 * UNPACK_ROW_LENGTH = its width and UNPACK_SKIP_ROWS = its offset in rows. The copy is the only CPU
 * work; the transfer to the texture is asynchronous, and the ring lets it overlap the next frames.
 *
 * The PBOs get their storage one of two ways, whichever [PboStorage] measures as cheaper on this
 * GPU: a whole frame's storage kept and mapped with "invalidate", or fresh storage of just the
 * upload's size each time. Each way has its own ring, so trying one doesn't spoil the other's.
 * (Also tried on the XP8's Adreno 508, and slower: mapping unsynchronised behind fences, uploading
 * from CPU memory, and a ring of textures in case the driver copied a texture still in use.)
 */
class PixelUploader(private val ringSize: Int = 3) {
    var texture = 0
        private set
    var width = 0
        private set
    var height = 0
        private set
    private val whole = Ring(ringSize)
    private val sized = Ring(ringSize)
    /** Time spent so far mapping the buffer, copying rows into it, and in the transfer calls (unmap included). */
    var mapNanos = 0L
        private set
    var copyNanos = 0L
        private set
    var texNanos = 0L
        private set

    /** Makes the texture and PBOs fit [w]×[h]; returns true when they were (re)allocated (upload everything). */
    fun ensure(w: Int, h: Int): Boolean {
        if (w == width && h == height && texture != 0) return false
        release()
        width = w
        height = h
        texture = Gl.texture2D()
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h)
        whole.create()                              // storage comes with the first upload into each
        sized.create()
        return true
    }

    /**
     * Uploads [planned] (by [UploadPlan]: inside the frame) of [pixels], a [width]-wide ARGB array.
     * Returns the bytes copied.
     */
    fun upload(pixels: IntArray, planned: List<Rect>, storage: PboStorage): Long {
        if (planned.isEmpty() || texture == 0) return 0
        var rects = planned
        var offsets = pack(rects)
        if (offsets == null) {                      // more than fits (overlapping rectangles): their bounds
            rects = listOf(rects.reduce { a, b -> a.union(b) })
            offsets = pack(rects)!!
        }
        val used = offsets.last()
        val mode = storage.next()
        val ring = if (mode == PboStorage.Mode.WHOLE) whole else sized
        val k = ring.take()
        val t0 = System.nanoTime()
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, ring.ids[k])
        var fresh = false
        val mapped = if (mode == PboStorage.Mode.WHOLE) {
            if (!ring.stored[k]) {
                GLES30.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER, capacity(width, height), null, GLES30.GL_STREAM_DRAW)
                ring.stored[k] = true
                fresh = true
            }
            // only the bytes in use; "invalidate" lets the driver hand out fresh memory instead of
            // waiting for the GPU to finish with the last upload from this buffer
            GLES30.glMapBufferRange(
                GLES30.GL_PIXEL_UNPACK_BUFFER, 0, used,
                GLES30.GL_MAP_WRITE_BIT or GLES30.GL_MAP_INVALIDATE_BUFFER_BIT,
            ) as ByteBuffer?
        } else {
            // new storage, so nothing waits for the GPU and nothing needs invalidating
            GLES30.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER, used, null, GLES30.GL_STREAM_DRAW)
            GLES30.glMapBufferRange(GLES30.GL_PIXEL_UNPACK_BUFFER, 0, used, GLES30.GL_MAP_WRITE_BIT) as ByteBuffer?
        }
        if (mapped == null) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
            throw IllegalStateException("glMapBufferRange failed: 0x${Integer.toHexString(GLES30.glGetError())}")
        }
        val t1 = System.nanoTime()
        val ints = mapped.order(ByteOrder.nativeOrder()).asIntBuffer()
        var bytes = 0L
        for ((i, r) in rects.withIndex()) {
            var at = offsets[i] / 4
            for (y in r.y until r.bottom) {
                ints.position(at)
                ints.put(pixels, y * width + r.x, r.w)
                at += r.w
            }
            bytes += r.area * 4
        }
        val t2 = System.nanoTime()
        GLES30.glUnmapBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        for ((i, r) in rects.withIndex()) {
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, r.w)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_ROWS, offsets[i] / (r.w * 4))
            GLES20.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, r.x, r.y, r.w, r.h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, NO_BUFFER)
        }
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_ROWS, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        val t3 = System.nanoTime()
        storage.record(mode, t3 - t0, bytes, counted = !fresh)
        // whole frames lost: give their storage back until the next probe
        if (!storage.probing && storage.chosen == PboStorage.Mode.SIZED) whole.dropStorage()
        mapNanos += t1 - t0
        copyNanos += t2 - t1
        texNanos += t3 - t2
        return bytes
    }

    fun release() {
        Gl.deleteTexture(texture)
        texture = 0
        whole.delete()
        sized.delete()
        width = 0
        height = 0
    }

    /**
     * Where each rectangle's block starts in the PBO, in bytes, then the bytes used in all (one more
     * entry than [rects]); null if they don't fit.
     */
    private fun pack(rects: List<Rect>): IntArray? {
        val out = IntArray(rects.size + 1)
        var off = 0L
        for ((i, r) in rects.withIndex()) {
            val row = r.w * 4L
            off = (off + row - 1) / row * row           // a whole number of this block's rows
            out[i] = off.toInt()
            off += row * r.h
            if (off > capacity(width, height)) return null
        }
        out[rects.size] = off.toInt()
        return out
    }

    /** A ring of PBOs; [stored] says which hold a whole frame's storage ([PboStorage.Mode.WHOLE] only). */
    private class Ring(val size: Int) {
        val ids = IntArray(size)
        val stored = BooleanArray(size)
        private var next = 0

        fun create() {
            GLES30.glGenBuffers(size, ids, 0)
            stored.fill(false)
        }

        fun take(): Int = next.also { next = (next + 1) % size }

        fun dropStorage() {
            if (stored.none { it }) return
            for (i in ids.indices) if (stored[i]) {
                GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, ids[i])
                GLES30.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER, 0, null, GLES30.GL_STREAM_DRAW)
                stored[i] = false
            }
            GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        }

        fun delete() {
            if (ids[0] != 0) GLES30.glDeleteBuffers(size, ids, 0)
            ids.fill(0)
            stored.fill(false)
        }
    }

    companion object {
        /** With a PBO bound, the pixels pointer is an offset into it: null is offset 0. */
        private val NO_BUFFER: ByteBuffer? = null


        /** A frame, plus room for aligning [UploadPlan.MAX_RECTS] blocks to their rows. */
        fun capacity(w: Int, h: Int) = w * h * 4 + UploadPlan.MAX_RECTS * w * 4
    }
}
