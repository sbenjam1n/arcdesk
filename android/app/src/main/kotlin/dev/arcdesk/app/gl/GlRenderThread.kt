package dev.arcdesk.app.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Surface

/** What the render thread has done so far; read from any thread. */
class FrameStats {
    @Volatile var frames = 0L; internal set
    /** Frames per second over the last full second. */
    @Volatile var fps = 0f; internal set
    /** The longest gap between two frames in the last full second, in milliseconds. */
    @Volatile var maxIntervalMs = 0f; internal set
    @Volatile var width = 0; internal set
    @Volatile var height = 0; internal set
    @Volatile var glRenderer = ""; internal set
    @Volatile var error: String? = null; internal set
    /** Where the thread is: egl, init, first-frame, drawing, stopped. For diagnosing a device. */
    @Volatile var phase = "starting"; internal set
    /** Milliseconds the drawer's init and the first frame took. */
    @Volatile var initMs = 0L; internal set
    @Volatile var firstFrameMs = 0L; internal set
}

/**
 * Draws on one [Surface] with its own EGL context and GLES 3 (decision D3), one frame per
 * Choreographer callback, with [drawer] doing the drawing. Choreographer follows the default
 * display's vsync, which is the pacing question of spike S2 (risk R2): [FrameStats] records what
 * we actually get.
 */
class GlRenderThread(
    private val surface: Surface,
    private val drawer: FrameDrawer,
    val stats: FrameStats = FrameStats(),
) : Thread("arcdesk-gl") {
    @Volatile private var handler: Handler? = null
    @Volatile private var running = true

    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surf: EGLSurface = EGL14.EGL_NO_SURFACE

    private var windowStart = 0L
    private var windowFrames = 0
    private var windowMaxGap = 0L
    private var lastFrame = 0L
    private var drawerReady = false
    private val size = IntArray(2)

    /** Stops drawing and releases EGL; returns once the surface is no longer in use. */
    fun shutdown() {
        running = false
        handler?.post { Looper.myLooper()?.quit() }
        join(2000)
    }

    override fun run() {
        Looper.prepare()
        try {
            stats.phase = "egl"
            initEgl()
            stats.phase = "init"
            val t0 = SystemClock.elapsedRealtime()
            drawer.init()
            stats.initMs = SystemClock.elapsedRealtime() - t0
            drawerReady = true
            stats.phase = "first-frame"
        } catch (e: RuntimeException) {
            stats.error = e.message
            stats.phase = "stopped"
            releaseEgl()
            return
        }
        handler = Handler(Looper.myLooper()!!)
        val choreographer = Choreographer.getInstance()
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                drawFrame()
                choreographer.postFrameCallback(this)
            }
        }
        if (running) choreographer.postFrameCallback(callback)
        Looper.loop()
        choreographer.removeFrameCallback(callback)
        releaseEgl()
        stats.phase = "stopped"
    }

    private fun initEgl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(dpy != EGL14.EGL_NO_DISPLAY) { "no EGL display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(dpy, version, 0, version, 1)) { "eglInitialize failed: ${eglError()}" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no GLES 3 config: ${eglError()}" }
        val config = configs[0]!!
        ctx = EGL14.eglCreateContext(dpy, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed: ${eglError()}" }
        surf = EGL14.eglCreateWindowSurface(dpy, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(surf != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed: ${eglError()}" }
        check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent failed: ${eglError()}" }
        stats.glRenderer = "${GLES30.glGetString(GLES30.GL_RENDERER)} / ${GLES30.glGetString(GLES30.GL_VERSION)}"
    }

    private fun drawFrame() {
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, size, 1)
        val w = size[0]
        val h = size[1]
        if (w <= 0 || h <= 0) return
        stats.width = w
        stats.height = h
        val t0 = if (stats.frames == 0L) SystemClock.elapsedRealtime() else 0L
        try {
            drawer.draw(w, h)
            if (t0 != 0L) GLES30.glFinish()
        } catch (e: RuntimeException) {
            stats.error = "draw: ${e.message}"
            running = false
            Looper.myLooper()?.quit()
            return
        }
        if (!EGL14.eglSwapBuffers(dpy, surf)) {
            stats.error = "eglSwapBuffers failed: ${eglError()}"
            running = false
            Looper.myLooper()?.quit()
            return
        }
        if (t0 != 0L) {
            stats.firstFrameMs = SystemClock.elapsedRealtime() - t0
            stats.phase = "drawing"
        }
        countFrame(SystemClock.elapsedRealtimeNanos())
    }

    private fun countFrame(now: Long) {
        stats.frames++
        if (lastFrame != 0L) windowMaxGap = maxOf(windowMaxGap, now - lastFrame)
        lastFrame = now
        if (windowStart == 0L) windowStart = now
        windowFrames++
        val elapsed = now - windowStart
        if (elapsed >= 1_000_000_000L) {
            stats.fps = windowFrames * 1e9f / elapsed
            stats.maxIntervalMs = windowMaxGap / 1e6f
            windowStart = now
            windowFrames = 0
            windowMaxGap = 0
        }
    }

    private fun releaseEgl() {
        if (dpy == EGL14.EGL_NO_DISPLAY) return
        if (drawerReady) {
            drawerReady = false
            try {
                drawer.release()                    // still current: GL objects go with the context anyway
            } catch (e: RuntimeException) {
                stats.error = "release: ${e.message}"
            }
        }
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
        if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
        EGL14.eglTerminate(dpy)
        surf = EGL14.EGL_NO_SURFACE
        ctx = EGL14.EGL_NO_CONTEXT
        dpy = EGL14.EGL_NO_DISPLAY
    }

    private fun eglError() = "0x" + Integer.toHexString(EGL14.eglGetError())
}
