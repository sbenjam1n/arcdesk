package dev.arcdesk.app.web

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.source.CursorOverlay
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SurfaceTextureSource
import dev.arcdesk.core.Config
import dev.arcdesk.core.Source
import dev.arcdesk.core.term.Mods
import dev.arcdesk.core.vnc.CursorShape
import org.json.JSONObject

/**
 * `web:<url>` screens (execution plan 9.2, index R§13). Each is a WebView in a `Presentation` on a
 * virtual display the app owns; the display renders into the screen's `SurfaceTexture`, so the
 * page reaches the glasses with no copy. The page lives as long as the screen: a rebuild of the
 * glasses' picture only gives the display a new Surface. Main thread, except [sourceFor].
 */
class WebHub(private val context: Context, private val main: Handler) {
    private val screens = java.util.concurrent.ConcurrentHashMap<Int, WebScreen>()      // the status reads it from a binder thread

    /** Makes the config's web screens, keeping those whose address and size haven't changed. */
    fun sync(config: Config) {
        val wanted = HashMap<Int, Triple<String, Int, Int>>()
        config.screens.forEachIndexed { i, sc ->
            val src = Source.parse(sc.source) as? Source.Web ?: return@forEachIndexed
            wanted[i] = Triple(src.url, sc.widthPx, sc.heightPx)
        }
        for ((i, s) in screens.entries.toList()) {
            if (wanted[i] != Triple(s.url, s.width, s.height)) {
                s.close()
                screens.remove(i)
            }
        }
        for ((i, w) in wanted) {
            if (!screens.containsKey(i)) screens[i] = WebScreen(context, main, i, config.screens[i].name, w.first, w.second, w.third)
        }
    }

    fun sourceFor(index: Int): ScreenSource? = screens[index]?.source

    val all: List<WebScreen> get() = screens.values.sortedBy { it.index }

    fun close() {
        screens.values.forEach { it.close() }
        screens.clear()
    }
}

class WebScreen(
    private val context: Context,
    private val main: Handler,
    val index: Int,
    val name: String,
    val url: String,
    val width: Int,
    val height: Int,
) {
    /** A local arrow, drawn by the screen shader where the trackpad's pointer is. */
    val cursor = CursorOverlay().apply {
        setShape(ARROW)
        moveTo(width / 2, height / 2)                // where the router's pointer starts
    }
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    var view: WebView? = null
        private set
    private var closed = false

    // what the status shows
    @Volatile var currentUrl = url; private set
    @Volatile var title = ""; private set
    @Volatile var progress = 0; private set
    @Volatile var loads = 0; private set
    @Volatile var error = ""; private set

    val source = SurfaceTextureSource(name, width, height, object : SurfaceTextureSource.Producer {
        // the GL thread: hand the Surface to the main thread, never wait for it (it may be waiting for us)
        override fun start(surface: Surface, width: Int, height: Int) { main.post { show(surface) } }
        override fun stop() { main.post { display?.surface = null } }
    }, cursor)

    private fun show(surface: Surface) {
        if (closed || !surface.isValid) return
        val d = display
        if (d != null) {
            d.surface = surface
            return
        }
        val dm = context.getSystemService(DisplayManager::class.java)
        // private to the app (no public flag): only our window can go there, and the glasses chooser ignores it
        val vd = dm.createVirtualDisplay("arcdesk-web-$index", width, height, DPI, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        display = vd
        presentation = Page(vd).also { it.show() }
    }

    @SuppressLint("SetJavaScriptEnabled")       // a browser: pages need their scripts
    private inner class Page(vd: VirtualDisplay) : Presentation(context, vd.display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val w = WebView(getContext())
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    currentUrl = url
                    error = ""
                }
                override fun onPageFinished(view: WebView, url: String) {
                    currentUrl = url
                    loads++
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceError) {
                    if (request.isForMainFrame) error = "${err.errorCode} ${err.description}"
                }
            }
            w.webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView, t: String?) { title = t ?: "" }
                override fun onProgressChanged(view: WebView, p: Int) { progress = p }
            }
            setContentView(w)
            w.isFocusable = true
            w.isFocusableInTouchMode = true
            w.requestFocus()
            w.loadUrl(url)
            view = w
        }
    }

    fun close() {
        closed = true
        source.close()
        view?.let { it.stopLoading(); it.destroy() }
        view = null
        presentation?.dismiss()
        presentation = null
        display?.release()
        display = null
    }

    /** Keys are prefixed: a status reader keeps the first of each key, and the renderer's `frames=` comes later. */
    fun statusLine(): String =
        "web webScreen=$index webUrl=${currentUrl.replace(' ', '_')} webTitle=${title.replace(' ', '_').ifEmpty { "-" }} webProgress=$progress " +
            "webLoads=$loads webFrames=${source.stats.uploads}" + if (error.isNotEmpty()) " webError=${error.replace(' ', '_')}" else ""

    companion object {
        /** CSS pixels are dp: at 160 dpi a 1920-pixel screen is 1920 CSS pixels wide, as on a desktop. */
        const val DPI = 160

        /** A classic arrow, twice the size of a desktop one (it is seen through glasses): X outline, . fill. */
        val ARROW: CursorShape = run {
            val rows = listOf(
                "X", "XX", "X.X", "X..X", "X...X", "X....X", "X.....X", "X......X", "X.......X", "X........X",
                "X.....XXXXX", "X..X..X", "X.X X..X", "XX  X..X", "X    X..X", "     X..X", "      XX",
            )
            val s = 2
            val w = rows.maxOf { it.length } * s
            val h = rows.size * s
            val argb = IntArray(w * h)
            for ((y, row) in rows.withIndex()) for ((x, c) in row.withIndex()) {
                val v = when (c) { 'X' -> 0xFF000000.toInt(); '.' -> 0xFFFFFFFF.toInt(); else -> 0 }
                for (dy in 0 until s) for (dx in 0 until s) argb[(y * s + dy) * w + x * s + dx] = v
            }
            CursorShape(w, h, 0, 0, argb)
        }
    }
}

/** Where a web screen's input goes; the WebView itself, or a recorder in tests. */
interface WebInput {
    fun touch(e: MotionEvent): Boolean
    fun generic(e: MotionEvent): Boolean
    fun key(e: KeyEvent): Boolean
    fun insertText(s: String)
    /** Zooms the page by [factor] about its centre (a pinch on the trackpad). */
    fun zoom(factor: Float) {}
}

/** The WebView of [screen] as a [WebInput] (main thread). */
class WebViewInput(private val screen: WebScreen) : WebInput {
    override fun touch(e: MotionEvent) = screen.view?.dispatchTouchEvent(e) ?: false
    override fun generic(e: MotionEvent) = screen.view?.dispatchGenericMotionEvent(e) ?: false
    override fun key(e: KeyEvent) = screen.view?.dispatchKeyEvent(e) ?: false
    override fun zoom(factor: Float) { screen.view?.zoomBy(factor) }
    override fun insertText(s: String) {
        // into the focused field, whatever the characters: the page's editing, as if typed
        screen.view?.evaluateJavascript("document.execCommand('insertText', false, ${JSONObject.quote(s)})", null)
    }
}

/**
 * The trackpad and keyboard on a web screen (execution plan 9.2): the left button taps, as a
 * finger would (a drag scrolls the page); the pointer hovers as a mouse; the wheel scrolls; keys go
 * to the page, except the phone's own (Back, volume). Text from the phone's field is inserted into
 * the focused field. Alt+Left and Alt+Right go back and forward.
 */
class WebTarget(
    private val w: Int,
    private val h: Int,
    private val input: WebInput,
    private val cursor: CursorOverlay?,
    private val history: (Int) -> Unit = {},
    private val clock: () -> Long = SystemClock::uptimeMillis,
) : InputTarget {
    override val size get() = w to h
    private var buttons = 0
    private var downAt = 0L
    private val downKeys = HashMap<Int, Long>()

    private fun event(action: Int, x: Int, y: Int, source: Int, tool: Int, buttonState: Int = 0, vscroll: Float = 0f, hscroll: Float = 0f, down: Long = clock()): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = tool }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x.toFloat()
            this.y = y.toFloat()
            pressure = if (buttonState != 0 || action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) 1f else 0f
            size = 1f
            if (vscroll != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
            if (hscroll != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, hscroll)
        }
        return MotionEvent.obtain(down, clock(), action, 1, arrayOf(props), arrayOf(coords), 0, buttonState, 1f, 1f, 0, 0, source, 0)
    }

    private fun finger(action: Int, x: Int, y: Int) =
        event(action, x, y, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.TOOL_TYPE_FINGER, down = downAt)

    override fun pointer(x: Int, y: Int, buttons: Int) {
        val px = x.coerceIn(0, w - 1)
        val py = y.coerceIn(0, h - 1)
        cursor?.moveTo(px, py)
        val left = buttons and 1
        val was = this.buttons and 1
        this.buttons = buttons
        val e = when {
            left != 0 && was == 0 -> { downAt = clock(); finger(MotionEvent.ACTION_DOWN, px, py) }
            left != 0 -> finger(MotionEvent.ACTION_MOVE, px, py)
            was != 0 -> finger(MotionEvent.ACTION_UP, px, py)
            else -> null
        }
        if (e != null) {
            input.touch(e)
            e.recycle()
        } else {
            val hover = event(MotionEvent.ACTION_HOVER_MOVE, px, py, InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE)
            input.generic(hover)
            hover.recycle()
        }
    }

    override fun scroll(notches: Int, x: Int, y: Int) {
        val e = event(MotionEvent.ACTION_SCROLL, x.coerceIn(0, w - 1), y.coerceIn(0, h - 1), InputDevice.SOURCE_MOUSE,
            MotionEvent.TOOL_TYPE_MOUSE, vscroll = notches.toFloat())
        input.generic(e)
        e.recycle()
    }

    /**
     * The WebView (Chromium) takes the sideways axis positive to the left, as the vertical one
     * positive up: ours, measured on the emulator (check-trackpad.py). Android's documents say right.
     */
    override fun hscroll(notches: Int, x: Int, y: Int) {
        val e = event(MotionEvent.ACTION_SCROLL, x.coerceIn(0, w - 1), y.coerceIn(0, h - 1), InputDevice.SOURCE_MOUSE,
            MotionEvent.TOOL_TYPE_MOUSE, hscroll = notches.toFloat())
        input.generic(e)
        e.recycle()
    }

    override fun zoom(steps: Int, x: Int, y: Int) = input.zoom(Math.pow(ZOOM_STEP, steps.toDouble()).toFloat())

    override fun key(k: Key): Boolean {
        if (k.keyCode in PHONE_KEYS) return false
        if (k.mods.alt && (k.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || k.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (k.down && k.repeat == 0) history(if (k.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            return true
        }
        val now = clock()
        // a key's events carry the time it went down
        val down = if (k.down) {
            if (k.repeat == 0) downKeys[k.keyCode] = now
            downKeys[k.keyCode] ?: now
        } else {
            downKeys.remove(k.keyCode) ?: now
        }
        input.key(
            KeyEvent(
                down, now, if (k.down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, k.keyCode, k.repeat, meta(k.mods),
                KeyCharacterMap.VIRTUAL_KEYBOARD, k.scanCode, 0, InputDevice.SOURCE_KEYBOARD,
            ),
        )
        return true
    }

    override fun text(s: String) = input.insertText(s)

    companion object {
        /** A pinch's zoom step, as [TrackpadGestures.ZOOM_STEP]. */
        const val ZOOM_STEP = dev.arcdesk.app.input.TrackpadGestures.ZOOM_STEP

        /** Keys the phone keeps. */
        val PHONE_KEYS = setOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        )

        fun meta(m: Mods): Int =
            (if (m.shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0) or
                (if (m.ctrl) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0) or
                (if (m.alt) KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON else 0) or
                (if (m.meta) KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON else 0)
    }
}
