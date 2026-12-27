package dev.arcdesk.app.display

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import dev.arcdesk.app.gl.FrameDrawer
import dev.arcdesk.app.gl.FrameStats
import dev.arcdesk.app.gl.GlRenderThread

/**
 * The glasses' screen (R§6): a [Presentation] on their display holding one [SurfaceView] that
 * [GlRenderThread] draws on. Shown from the foreground service, so no activity has to stay open.
 */
class GlassesPresentation(
    context: Context,
    display: Display,
    private val modeId: Int,
    /** Makes the drawer for each new surface (a surface can be destroyed and created again). */
    private val drawer: () -> FrameDrawer,
    val stats: FrameStats,
) : Presentation(context, display) {
    private var renderer: GlRenderThread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.setBackgroundDrawable(null)
            if (modeId > 0) w.attributes = w.attributes.apply { preferredDisplayModeId = modeId }
        }
        val view = SurfaceView(context)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                renderer = GlRenderThread(holder.surface, drawer(), stats).also { it.start() }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                // the render thread asks EGL for the size every frame
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // EGL must let go of the surface before this returns
                renderer?.shutdown()
                renderer = null
            }
        })
        setContentView(view)
    }

    override fun onStop() {
        renderer?.shutdown()
        renderer = null
        super.onStop()
    }
}
