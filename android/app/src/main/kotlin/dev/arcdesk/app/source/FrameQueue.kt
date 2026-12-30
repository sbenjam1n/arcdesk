package dev.arcdesk.app.source

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Video frames latched as they arrive, then shown in order (execution plan 9.3).
 *
 * The problem: a decoder feeding an app's SurfaceTexture replaces a frame still waiting with the
 * next. The player releases frames on the phone's display clock and the renderer latches on the
 * glasses', another 60 Hz clock. When the two are nearly in step, two frames often land in one
 * glasses frame and the first is lost: on the XP8, 5.5 frames a second of a 1080p60 video.
 *
 * The fix: a thread of its own, with a GL context shared with the renderer's, latches each frame
 * the moment it arrives. It copies the frame into a ring of 2D textures ([FrameRing]), and the
 * renderer takes them one per display frame. Fences order each copy before the renderer reads it,
 * and the renderer's reads before the next copy into that texture; the GPU waits on them, never a
 * thread, so the latch thread keeps up however busy the GPU is. The cost is one GPU copy of each
 * frame.
 *
 * The copy keeps the 2D convention: the texture's first row is the picture's top.
 *
 * The queue adopts a SurfaceTexture the caller made, detached ([start]), and can give it back
 * ([giveBack]): the producer keeps its Surface throughout, so the decoder doesn't start again.
 */
internal class FrameQueue(private val width: Int, private val height: Int, name: String) {
    val ring = FrameRing()
    private val thread = HandlerThread("arcdesk-latch-$name")
    private var handler: Handler? = null

    // the latch thread's
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surf: EGLSurface = EGL14.EGL_NO_SURFACE
    private val textures = IntArray(ring.slots)     // shared with the renderer's context
    private val fbos = IntArray(ring.slots)
    private var oes = 0
    private var program = 0
    private var uTexm = -1
    private var vbo = 0
    private var st: SurfaceTexture? = null
    private val m = FloatArray(16)

    /** Why the queue couldn't start, or stopped latching; null while it works. */
    @Volatile var error: String? = null; private set
    /** The frames' interval as they arrive. */
    val cadence = Cadence()
    /** Frames copied into the ring. */
    @Volatile var latched = 0L; private set
    /** The latch thread's time on them (latching and issuing the copy). */
    @Volatile var latchNanos = 0L; private set

    /** The texture to show (the GL thread's); 0 until the first frame. */
    var texture = 0; private set

    /**
     * On the GL thread, with the renderer's context current: starts the latch thread and its
     * context, and attaches [frames], a SurfaceTexture attached to no context, to it. False if any
     * of it fails, with [frames] detached again; the caller then latches directly.
     */
    fun start(frames: SurfaceTexture): Boolean {
        val display = EGL14.eglGetCurrentDisplay()
        val shared = EGL14.eglGetCurrentContext()
        if (display == EGL14.EGL_NO_DISPLAY || shared == EGL14.EGL_NO_CONTEXT) {
            error = "no current context"
            return false
        }
        thread.start()
        val h = Handler(thread.looper).also { handler = it }
        val ready = CountDownLatch(1)
        h.post {
            try {
                setUp(display, shared, h, frames)
            } catch (e: RuntimeException) {
                error = e.message ?: e.javaClass.simpleName
                tearDown()
            }
            ready.countDown()
        }
        if (!ready.await(START_TIMEOUT_MS, TimeUnit.MILLISECONDS)) error = "the latch thread didn't start"
        if (error != null || st == null) {
            stop()
            return false
        }
        return true
    }

    /**
     * The GL thread: stops latching and detaches the SurfaceTexture, for the caller to attach to its
     * own context; frames arriving meanwhile wait in it. False if the latch thread didn't answer.
     */
    fun giveBack(): Boolean {
        val h = handler ?: return false
        val done = CountDownLatch(1)
        h.post {
            release()
            done.countDown()
        }
        return done.await(STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    /** The GL thread, once a display frame: moves on to the oldest frame waiting; null for none. */
    fun take(): FrameRing.Taken? {
        // the renderer's reads of the slot it stops showing; flushed now, so the latch thread's wait on
        // it can end before this frame's swap (cheap: the renderer updates its sources before its pass)
        val t = ring.take { GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0).also { GLES30.glFlush() } } ?: return null
        if (t.fence != 0L) {
            // the copy into it: the GPU waits, not this thread
            GLES30.glWaitSync(t.fence, 0, GLES30.GL_TIMEOUT_IGNORED)
            GLES30.glDeleteSync(t.fence)
        }
        texture = textures[t.slot]
        return t
    }

    /** The GL thread: stops latching and lets the context go, the SurfaceTexture detached (still the caller's to release). */
    fun stop() {
        texture = 0
        val h = handler ?: return
        handler = null
        val done = CountDownLatch(1)
        h.post {
            tearDown()
            done.countDown()
        }
        done.await(STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        thread.quitSafely()
    }

    private fun setUp(display: EGLDisplay, shared: EGLContext, h: Handler, frames: SurfaceTexture) {
        dpy = display
        val surfaceless = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)?.split(' ')?.contains("EGL_KHR_surfaceless_context") == true
        // the renderer's own config where no surface is needed: the most likely to share
        val config = if (surfaceless) configOf(display, shared) else pbufferConfig(display)
        ctx = EGL14.eglCreateContext(display, config, shared, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext: ${eglError()}" }
        if (!surfaceless) {
            surf = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(surf != EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface: ${eglError()}" }
        }
        check(EGL14.eglMakeCurrent(display, surf, surf, ctx)) { "eglMakeCurrent: ${eglError()}" }

        GLES30.glGenTextures(textures.size, textures, 0)
        GLES30.glGenFramebuffers(fbos.size, fbos, 0)
        for (i in textures.indices) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[i])
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
            params(GLES30.GL_TEXTURE_2D)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[i])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, textures[i], 0)
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "framebuffer incomplete: 0x${Integer.toHexString(status)}" }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        oes = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes)
        params(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        program = link()
        uTexm = GLES30.glGetUniformLocation(program, "u_texm")
        GLES30.glUseProgram(program)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "u_tex"), 0)
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val buf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(quad)
        buf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        val err = GLES30.glGetError()
        check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }

        frames.attachToGLContext(oes)
        st = frames
        frames.setOnFrameAvailableListener({ latch() }, h)
        // a frame that came while no context held it
        latch()
    }

    /** The latch thread, for each frame the producer queues: latch it, copy it into the next slot. */
    private fun latch() {
        val t = st ?: return
        val t0 = System.nanoTime()
        val before = t.timestamp
        try {
            t.updateTexImage()
        } catch (e: RuntimeException) {
            error = "updateTexImage: ${e.message}"
            return
        }
        if (t.timestamp == before) return       // nothing new: the catch-up latch after attaching, with no frame yet
        t.getTransformMatrix(m)
        val c = ring.claim()
        if (c.wait != 0L) {
            // the renderer's last reads of this slot, on the GPU (the least recently freed slot comes first)
            GLES30.glWaitSync(c.wait, 0, GLES30.GL_TIMEOUT_IGNORED)
            GLES30.glDeleteSync(c.wait)
        }
        if (c.stale != 0L) GLES30.glDeleteSync(c.stale)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[c.slot])
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUniformMatrix4fv(uTexm, 1, false, m, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        GLES30.glFlush()            // so the renderer's wait on the fence ends
        if (fence == 0L) {
            error = "glFenceSync: 0x${Integer.toHexString(GLES30.glGetError())}"
            ring.abandon(c.slot)
            return
        }
        ring.queued(c.slot, fence, t.timestamp)
        cadence.frame(t.timestamp)
        latched++
        latchNanos += System.nanoTime() - t0
    }

    /** The latch thread: lets go of the SurfaceTexture, detached (that deletes [oes]). */
    private fun release() {
        val t = st ?: return
        st = null
        t.setOnFrameAvailableListener(null)
        try {
            t.detachFromGLContext()
        } catch (e: RuntimeException) {
            error = "detachFromGLContext: ${e.message}"
        }
        oes = 0
    }

    /** The latch thread: everything [setUp] made, as far as it got. */
    private fun tearDown() {
        if (ctx != EGL14.EGL_NO_CONTEXT && EGL14.eglGetCurrentContext() == ctx) release()
        if (ctx != EGL14.EGL_NO_CONTEXT) {
            if (EGL14.eglGetCurrentContext() == ctx) {
                for (f in ring.drain()) GLES30.glDeleteSync(f)
                GLES30.glDeleteTextures(textures.size, textures, 0)
                GLES30.glDeleteFramebuffers(fbos.size, fbos, 0)
                if (oes != 0) GLES30.glDeleteTextures(1, intArrayOf(oes), 0)
                if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
                if (program != 0) GLES30.glDeleteProgram(program)
            }
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroyContext(dpy, ctx)
            ctx = EGL14.EGL_NO_CONTEXT
        }
        if (surf != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(dpy, surf)
            surf = EGL14.EGL_NO_SURFACE
        }
        textures.fill(0)
        fbos.fill(0)
        oes = 0
        vbo = 0
        program = 0
    }

    private fun params(target: Int) {
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun configOf(display: EGLDisplay, context: EGLContext): EGLConfig {
        val id = IntArray(1)
        check(EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0)) { "eglQueryContext: ${eglError()}" }
        return choose(display, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE))
    }

    private fun pbufferConfig(display: EGLDisplay): EGLConfig = choose(display, intArrayOf(
        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
        EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
        EGL14.EGL_NONE,
    ))

    private fun choose(display: EGLDisplay, attribs: IntArray): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "eglChooseConfig: ${eglError()}" }
        return configs[0]!!
    }

    private fun link(): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "copy shader: ${GLES30.glGetShaderInfoLog(s)}".also { GLES30.glDeleteShader(s) } }
            return s
        }
        val vs = compile(GLES30.GL_VERTEX_SHADER, COPY_VS)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, COPY_FS)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "copy program: ${GLES30.glGetProgramInfoLog(p)}".also { GLES30.glDeleteProgram(p) } }
        return p
    }

    private fun eglError() = "0x" + Integer.toHexString(EGL14.eglGetError())

    companion object {
        const val START_TIMEOUT_MS = 2000L
        const val STOP_TIMEOUT_MS = 2000L

        // The output's first row (y = -1) gets the picture's top: in a SurfaceTexture's transform, t = 1.
        private const val COPY_VS = """#version 300 es
layout(location = 0) in vec2 a_pos;
out vec2 v_st;
void main() {
    v_st = vec2((a_pos.x + 1.0) * 0.5, (1.0 - a_pos.y) * 0.5);
    gl_Position = vec4(a_pos, 0.0, 1.0);
}
"""
        private const val COPY_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES u_tex;
uniform mat4 u_texm;
in vec2 v_st;
out vec4 o_color;
void main() {
    o_color = texture(u_tex, (u_texm * vec4(v_st, 0.0, 1.0)).xy);
}
"""
    }
}
