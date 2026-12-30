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
 *
 * With [queued] (video, plan 9.3), frames are first latched as they arrive, on a thread of their
 * own, and shown in order ([FrameQueue]): a 2D texture, at the cost of one GPU copy a frame. Once
 * the frame interval is known, [keepQueue] says whether that is worth it. If not, the SurfaceTexture
 * comes back to the renderer's context and is latched directly from then on. The Surface stays the
 * same, so the producer sees nothing, and the last frame stays on screen. If the queue can't start,
 * frames are latched directly.
 */
class SurfaceTextureSource(
    override val label: String,
    override val width: Int,
    override val height: Int,
    private val producer: Producer,
    /** A local cursor over the frames (a web screen's pointer); null for none. */
    override val cursor: CursorOverlay? = null,
    /** Whether to start latching frames as they arrive ([FrameQueue]); asked at each attach. */
    private val queued: () -> Boolean = { false },
    /** Given the frame interval in nanoseconds, once known: whether to keep the queue. */
    private val keepQueue: (intervalNs: Long) -> Boolean = { true },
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
    @Volatile private var queue: FrameQueue? = null
    /** [keepQueue] has been asked since this attach. */
    private var decided = false
    /** [keepQueue] said no: later attaches latch directly from the start. */
    private var directForGood = false
    /** The interval [keepQueue] was asked about, for the status; 0 before. */
    @Volatile private var decidedNs = 0L
    // the queues before this one, for the status
    private var latchedBefore = 0L
    private var skippedBefore = 0L
    private var latchNanosBefore = 0L

    override val target get() = if (queue != null) GLES30.GL_TEXTURE_2D else GLES11Ext.GL_TEXTURE_EXTERNAL_OES
    /** 0 until the first frame arrives, so the screen isn't drawn from an empty texture. */
    override val texture get() = queue?.texture ?: if (hasFrame) tex else 0
    override val swapRb = false
    override val texMatrix = ScreenSource.IDENTITY.copyOf()
    override val stats = SourceStats()
    override val settled get() = producer.finished && hasFrame && !available.get() && (queue?.ring?.waitingCount ?: 0) == 0

    /** Frames missing between those shown, from their timestamps, and the frame interval. */
    val gaps = FrameGaps()

    /** `on`; `off`; `direct` once [keepQueue] said no; `failed:<why>` when the queue couldn't start. */
    @Volatile var queueState = "off"; private set

    /**
     * For the status, each key after [prefix]: the queue's state; the frame rate measured; frames
     * latched and pushed out; the latch thread's time a frame in microseconds; frames missing
     * between those shown.
     */
    fun queueStatus(prefix: String): String {
        val q = queue
        val latched = latchedBefore + (q?.latched ?: 0)
        val nanos = latchNanosBefore + (q?.latchNanos ?: 0)
        val us = if (latched > 0) nanos / latched / 1000 else 0
        val skipped = skippedBefore + (q?.ring?.skipped ?: 0)
        val iv = queue?.cadence?.intervalNs?.takeIf { it > 0 } ?: decidedNs.takeIf { it > 0 } ?: gaps.intervalNs
        val fps = if (iv > 0) "%.1f".format(java.util.Locale.ROOT, 1e9 / iv) else "-"
        return "${prefix}Queue=${queueState.replace(' ', '_')} ${prefix}Fps=$fps ${prefix}Latched=$latched ${prefix}Skipped=$skipped " +
            "${prefix}LatchUs=$us ${prefix}Missed=${gaps.missed}"
    }

    override fun attach() {
        decided = false
        if (queued() && !directForGood) {
            val st = SurfaceTexture(false)          // attached to no context: the queue's thread takes it
            st.setDefaultBufferSize(width, height)
            val q = FrameQueue(width, height, label)
            if (q.start(st)) {
                queue = q
                queueState = "on"
                surfaceTexture = st
                surface = Surface(st).also { producer.start(it, width, height) }
                return
            }
            queueState = "failed:${q.error}"
            st.release()
        } else {
            queueState = if (directForGood) "direct" else "off"
        }
        tex = externalTexture()
        val st = SurfaceTexture(tex)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener { available.set(true) }
        surfaceTexture = st
        surface = Surface(st).also { producer.start(it, width, height) }
    }

    /** A new frame is a texture latch (or, queued, the next texture of the ring): the budget doesn't apply. */
    override fun update(budget: UploadBudget) {
        cursor?.update()
        val q = queue
        if (q != null) {
            val t0 = System.nanoTime()
            val t = q.take()
            if (t != null) {
                stats.updateNanos += System.nanoTime() - t0
                gaps.shown(t.timestampNs)
                hasFrame = true
                stats.uploads++
                stats.produced = latchedBefore + q.latched
            }
            val c = q.cadence
            if (!decided && c.frames >= DECIDE_AFTER && c.intervalNs > 0) {
                decided = true
                decidedNs = c.intervalNs
                if (!keepQueue(c.intervalNs)) handBack(q)
            }
            return
        }
        val st = surfaceTexture ?: return
        if (!available.getAndSet(false)) return
        val t0 = System.nanoTime()
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        stats.updateNanos += System.nanoTime() - t0
        gaps.shown(st.timestamp)
        hasFrame = true
        stats.uploads++
        stats.produced = stats.uploads
    }

    /**
     * The SurfaceTexture comes back from the queue's thread to the renderer's context, showing the
     * frame it last latched; the queue goes.
     */
    private fun handBack(q: FrameQueue) {
        val st = surfaceTexture ?: return
        if (!q.giveBack()) {
            queueState = "failed:the latch thread didn't give the frames back"
            return
        }
        val t = externalTexture()
        try {
            st.attachToGLContext(t)
        } catch (e: RuntimeException) {
            GLES30.glDeleteTextures(1, intArrayOf(t), 0)
            queueState = "failed:attachToGLContext: ${e.message}"
            return
        }
        tex = t
        st.setOnFrameAvailableListener { available.set(true) }
        st.getTransformMatrix(texMatrix)
        available.set(true)                         // frames that came during the hand-back
        retire(q)
        directForGood = true
        queueState = "direct"
    }

    private fun retire(q: FrameQueue) {
        q.stop()
        latchedBefore += q.latched
        skippedBefore += q.ring.skipped
        latchNanosBefore += q.latchNanos
        queue = null
    }

    private fun externalTexture(): Int {
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(target, ids[0])
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    override fun detach() {
        producer.stop()
        queue?.let { retire(it) }                   // the SurfaceTexture detached from the queue's context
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

    companion object {
        /** Frames latched before [keepQueue] is asked: enough for the interval. */
        const val DECIDE_AFTER = 30
    }
}
