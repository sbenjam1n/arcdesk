package dev.arcdesk.app.doc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.view.KeyEvent
import android.view.Surface
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.source.CursorOverlay
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SurfaceTextureSource
import dev.arcdesk.app.web.WebScreen
import dev.arcdesk.app.web.WebTarget
import dev.arcdesk.core.Config
import dev.arcdesk.core.PdfLayout
import dev.arcdesk.core.Source
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `pdf:<uri>` screens (execution plan 9.5, index R§13): the platform's `PdfRenderer` draws pages
 * into bitmaps, and the pages are drawn onto the screen's `SurfaceTexture`, fit to its width at
 * first. A document stays open as long as its screen, across rebuilds of the glasses' picture.
 */
class PdfHub(private val context: Context) {
    private val screens = ConcurrentHashMap<Int, PdfScreen>()      // the status reads it from a binder thread

    /** Opens the config's PDF screens, keeping those whose document and size haven't changed. */
    fun sync(config: Config) {
        val wanted = HashMap<Int, Triple<String, Int, Int>>()
        config.screens.forEachIndexed { i, sc ->
            val src = Source.parse(sc.source) as? Source.Pdf ?: return@forEachIndexed
            wanted[i] = Triple(src.uri, sc.widthPx, sc.heightPx)
        }
        for ((i, s) in screens.entries.toList()) {
            if (wanted[i] != Triple(s.uri, s.width, s.height)) {
                s.close()
                screens.remove(i)
            }
        }
        for ((i, w) in wanted) {
            if (!screens.containsKey(i)) screens[i] = PdfScreen(context, i, config.screens[i].name, w.first, w.second, w.third)
        }
    }

    fun sourceFor(index: Int): ScreenSource? = screens[index]?.source

    val all: List<PdfScreen> get() = screens.values.sortedBy { it.index }

    fun close() {
        screens.values.forEach { it.close() }
        screens.clear()
    }
}

class PdfScreen(
    private val context: Context,
    val index: Int,
    val name: String,
    val uri: String,
    val width: Int,
    val height: Int,
) : PdfTarget.Control {
    /** A local arrow where the trackpad's pointer is, as on a web screen. */
    val cursor = CursorOverlay().apply {
        setShape(WebScreen.ARROW)
        moveTo(width / 2, height / 2)
    }

    // PdfRenderer is used by one thread; frames are drawn by another, so scrolling never waits for a render
    private val renderThread = HandlerThread("arcdesk-pdf-$index").apply { start() }
    private val drawThread = HandlerThread("arcdesk-pdf-draw-$index").apply { start() }
    private val renderer = Handler(renderThread.looper)
    private val drawer = Handler(drawThread.looper)
    private val renderPending = AtomicBoolean(false)
    private val drawPending = AtomicBoolean(false)

    private val lock = Any()                         // the layout and the rendered pieces
    private var layout: PdfLayout? = null
    /** What has been rendered of each page near the screen: a region at a scale. */
    private class Piece(val scale: Double, val region: PdfLayout.Rect, val bitmap: Bitmap)
    private val pieces = HashMap<Int, Piece>()

    private var pdf: PdfRenderer? = null             // the render thread's
    private var fd: ParcelFileDescriptor? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var closed = false

    // what the status shows
    @Volatile var state = "opening"; private set
    @Volatile var error = ""; private set
    @Volatile var pages = 0; private set
    @Volatile var page = 0; private set              // 0-based
    @Volatile var zoom = 1.0; private set
    @Volatile var scrollY = 0; private set
    @Volatile var renders = 0; private set
    @Volatile var renderMs = 0L; private set
    @Volatile var draws = 0; private set

    val source = SurfaceTextureSource(name, width, height, object : SurfaceTextureSource.Producer {
        override fun start(surface: Surface, width: Int, height: Int) {
            this@PdfScreen.surface = surface
            requestDraw()
        }
        // a frame being drawn finishes first: the Surface's own lock holds its release back
        override fun stop() { surface = null }
    }, cursor)

    init { renderer.post(::open) }

    override fun edit(f: (PdfLayout) -> Unit) {
        synchronized(lock) {
            val l = layout ?: return
            f(l)
            publish(l)
        }
        requestDraw()
    }

    private fun publish(l: PdfLayout) {
        page = l.page
        zoom = l.zoom
        scrollY = l.scrollY
    }

    // --- opening --------------------------------------------------------------------------------

    private fun open() {
        try {
            val f = descriptor()
            fd = f
            val r = PdfRenderer(f)
            pdf = r
            val sizes = (0 until r.pageCount).map { i -> r.openPage(i).use { PdfLayout.PageSize(it.width.toDouble(), it.height.toDouble()) } }
            synchronized(lock) { layout = PdfLayout(sizes, width, height).also(::publish) }
            pages = sizes.size
            state = "open"
        } catch (e: Exception) {
            // not a PDF, can't be read, needs a password (SecurityException), no network...
            state = "failed"
            error = "${e.javaClass.simpleName}: ${e.message ?: ""}".trim().trimEnd(':')
        }
        requestRender()
        requestDraw()
    }

    private fun descriptor(): ParcelFileDescriptor {
        val u = Uri.parse(uri)
        return when (u.scheme) {
            "content" -> {
                val f = context.contentResolver.openFileDescriptor(u, "r") ?: throw FileNotFoundException(uri)
                if (seekable(f)) f else {
                    // a stream (some providers give a pipe): PdfRenderer needs to seek, so keep a copy
                    f.close()
                    val copy = cacheFile("pdf")
                    context.contentResolver.openInputStream(u)?.use { copyTo(it, copy) } ?: throw FileNotFoundException(uri)
                    ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }
            "http", "https" -> ParcelFileDescriptor.open(download(uri), ParcelFileDescriptor.MODE_READ_ONLY)
            "file" -> ParcelFileDescriptor.open(File(u.path ?: throw FileNotFoundException(uri)), ParcelFileDescriptor.MODE_READ_ONLY)
            else -> ParcelFileDescriptor.open(if (uri.startsWith("/")) File(uri) else File(context.filesDir, uri), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    private fun seekable(f: ParcelFileDescriptor) = try {
        Os.lseek(f.fileDescriptor, 0, OsConstants.SEEK_SET)
        true
    } catch (e: ErrnoException) {
        false
    }

    private fun cacheFile(ext: String) = File(File(context.cacheDir, "pdf").apply { mkdirs() }, "screen-$index.$ext")

    private fun copyTo(input: InputStream, out: File) {
        val part = cacheFile("part")
        part.outputStream().use { o ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_BYTES) throw IOException("larger than ${MAX_BYTES / 1_000_000} MB")
                o.write(buf, 0, n)
            }
        }
        if (!part.renameTo(out)) throw IOException("can't keep the copy")
    }

    private fun download(url: String): File {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val out = cacheFile("pdf")
            c.inputStream.use { copyTo(it, out) }
            return out
        } finally {
            c.disconnect()
        }
    }

    // --- rendering ------------------------------------------------------------------------------

    private fun requestRender() {
        if (!closed && !renderPending.getAndSet(true)) renderer.post(::renderNext)
    }

    private class Job(val page: Int, val scale: Double, val region: PdfLayout.Rect)

    /** Renders one piece: the first page that shows without enough of it rendered, then the pages either side. */
    private fun renderNext() {
        renderPending.set(false)
        val r = pdf ?: return
        val job = synchronized(lock) {
            val l = layout ?: return
            val shown = l.visible()
            val near = listOf((shown.firstOrNull() ?: 0) - 1, (shown.lastOrNull() ?: 0) + 1).filter { it in 0 until l.pageCount && it !in shown }
            pieces.keys.retainAll((shown + near).toSet())
            (shown + near).firstNotNullOfOrNull { i ->
                val need = l.need(i)
                val region = if (need != null) l.region(i) else l.region(i).takeIf { it?.area == l.pageSize(i).let { (w, h) -> w.toLong() * h } }
                val p = pieces[i]
                when {
                    region == null -> null
                    p != null && p.scale == l.scale && p.region.contains(need ?: region) -> null
                    else -> Job(i, l.scale, region)
                }
            }
        } ?: return
        val t0 = SystemClock.elapsedRealtime()
        val bmp = Bitmap.createBitmap(job.region.w, job.region.h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)                  // pages are paper; PdfRenderer leaves the background clear
        try {
            r.openPage(job.page).use { pg ->
                val m = Matrix()
                m.setScale(job.scale.toFloat(), job.scale.toFloat())
                m.postTranslate(-job.region.x.toFloat(), -job.region.y.toFloat())
                pg.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        } catch (e: Exception) {
            error = "page ${job.page + 1}: ${e.javaClass.simpleName}"
            return
        }
        renderMs = SystemClock.elapsedRealtime() - t0
        renders++
        synchronized(lock) {
            // the zoom may have changed while it rendered: then it waits for the next render
            if (layout?.scale == job.scale) pieces[job.page] = Piece(job.scale, job.region, bmp)
        }
        requestDraw()
        requestRender()
    }

    // --- drawing --------------------------------------------------------------------------------

    private fun requestDraw() {
        if (!closed && !drawPending.getAndSet(true)) drawer.post(::draw)
    }

    private val paper = Paint().apply { color = Color.WHITE }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 28f; textAlign = Paint.Align.CENTER }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0000000.toInt() }
    private val message = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDDDDDD.toInt(); textSize = 40f; textAlign = Paint.Align.CENTER }

    private class Drawn(val page: PdfLayout.Rect, val piece: Piece?)

    private fun draw() {
        drawPending.set(false)
        val s = surface ?: return
        if (!s.isValid) return
        var missing = false
        var indicator: String? = null
        var scale = 1.0
        val drawn = ArrayList<Drawn>()
        synchronized(lock) {
            val l = layout
            if (l != null) {
                scale = l.scale
                for (i in l.visible()) {
                    val p = pieces[i]
                    if (p == null || p.scale != l.scale || l.need(i)?.let { !p.region.contains(it) } == true) missing = true
                    drawn += Drawn(l.onScreen(i), p)
                }
                publish(l)
                indicator = "${l.page + 1} / ${l.pageCount}" + if (l.zoom != 1.0) " · ${(l.zoom * 100).toInt()}%" else ""
            }
        }
        val c = try {
            s.lockHardwareCanvas()
        } catch (e: IllegalStateException) {
            return                                   // released meanwhile: a new Surface draws again
        } catch (e: IllegalArgumentException) {
            return
        }
        try {
            c.drawColor(BACKGROUND)
            if (indicator == null) {
                val text = if (state == "failed") "Couldn't open $name: $error" else "Opening $name…"
                c.drawText(text, width / 2f, height / 2f, message)
            }
            for (d in drawn) {
                val r = d.page
                c.drawRect(r.x.toFloat(), r.y.toFloat(), r.right.toFloat(), r.bottom.toFloat(), paper)
                d.piece?.let { drawPiece(c, r, it, scale) }
            }
            indicator?.let { drawIndicator(c, it) }
        } finally {
            s.unlockCanvasAndPost(c)
        }
        draws++
        if (missing) requestRender()
    }

    /** A piece where it belongs on [page]; one from another zoom is stretched to fit until the new one is rendered. */
    private fun drawPiece(c: Canvas, page: PdfLayout.Rect, p: Piece, scale: Double) {
        val f = scale / p.scale
        val dst = RectF(
            (page.x + p.region.x * f).toFloat(), (page.y + p.region.y * f).toFloat(),
            (page.x + p.region.right * f).toFloat(), (page.y + p.region.bottom * f).toFloat(),
        )
        c.drawBitmap(p.bitmap, null, dst, if (f == 1.0) null else smooth)
    }

    private fun drawIndicator(c: Canvas, text: String) {
        val w = label.measureText(text) + 36f
        val h = 48f
        val right = width - 24f
        val bottom = height - 24f
        c.drawRoundRect(right - w, bottom - h, right, bottom, 24f, 24f, pill)
        c.drawText(text, right - w / 2, bottom - h / 2 + 10f, label)
    }

    fun close() {
        closed = true
        source.close()
        renderer.post {
            pdf?.close()
            pdf = null
            fd?.close()
            fd = null
        }
        renderThread.quitSafely()
        drawThread.quitSafely()
    }

    fun statusLine(): String =
        "pdf pdfScreen=$index pdfUri=${uri.replace(' ', '_')} pdfState=$state pdfPages=$pages pdfPage=${page + 1} " +
            "pdfZoom=${String.format(Locale.US, "%.2f", zoom)} pdfScrollY=$scrollY pdfRenders=$renders pdfRenderMs=$renderMs " +
            "pdfDraws=$draws pdfFrames=${source.stats.uploads}" + if (error.isNotEmpty()) " pdfError=${error.replace(' ', '_')}" else ""

    companion object {
        const val BACKGROUND = 0xFF2B2B2B.toInt()
        /** A document copied or downloaded is kept on the phone: no bigger than this. */
        const val MAX_BYTES = 200_000_000L
    }
}

/**
 * The trackpad and keyboard on a PDF screen (execution plan 9.5): the wheel and a drag with the
 * button held scroll; Page Up/Down and Space go a screen, arrows a little (left and right a page,
 * unless the page is wider than the screen); Home and End the ends; + and - zoom about the pointer;
 * 0 fits the width again and P the whole page.
 */
class PdfTarget(private val w: Int, private val h: Int, private val control: Control, private val cursor: CursorOverlay?) : InputTarget {
    /** Changes the layout under the screen's lock, then redraws. */
    fun interface Control {
        fun edit(f: (PdfLayout) -> Unit)
    }

    override val size get() = w to h
    private var buttons = 0
    private var lastX = w / 2
    private var lastY = h / 2

    override fun pointer(x: Int, y: Int, buttons: Int) {
        val px = x.coerceIn(0, w - 1)
        val py = y.coerceIn(0, h - 1)
        cursor?.moveTo(px, py)
        // the page follows the pointer while the button is held
        if (buttons and 1 != 0 && this.buttons and 1 != 0 && (px != lastX || py != lastY)) {
            val dx = lastX - px
            val dy = lastY - py
            control.edit { it.scrollBy(dx, dy) }
        }
        this.buttons = buttons
        lastX = px
        lastY = py
    }

    override fun scroll(notches: Int, x: Int, y: Int) = control.edit { it.scrollBy(0, -notches * NOTCH) }

    override fun hscroll(notches: Int, x: Int, y: Int) = control.edit { it.scrollBy(-notches * NOTCH, 0) }

    /** A pinch on the trackpad: zooms about the pointer. */
    override fun zoom(steps: Int, x: Int, y: Int) =
        control.edit { it.zoomBy(Math.pow(WebTarget.ZOOM_STEP, steps.toDouble()), x.coerceIn(0, w - 1), y.coerceIn(0, h - 1)) }

    override fun key(k: Key): Boolean {
        if (k.keyCode in WebTarget.PHONE_KEYS) return false
        if (!k.down) return true
        val screen = h * 9 / 10
        val ax = lastX
        val ay = lastY
        when (k.keyCode) {
            KeyEvent.KEYCODE_PAGE_DOWN -> control.edit { it.scrollBy(0, screen) }
            KeyEvent.KEYCODE_PAGE_UP -> control.edit { it.scrollBy(0, -screen) }
            KeyEvent.KEYCODE_SPACE -> control.edit { it.scrollBy(0, if (k.mods.shift) -screen else screen) }
            KeyEvent.KEYCODE_DPAD_DOWN -> control.edit { it.scrollBy(0, STEP) }
            KeyEvent.KEYCODE_DPAD_UP -> control.edit { it.scrollBy(0, -STEP) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> control.edit { if (it.wider) it.scrollBy(STEP, 0) else it.step(1) }
            KeyEvent.KEYCODE_DPAD_LEFT -> control.edit { if (it.wider) it.scrollBy(-STEP, 0) else it.step(-1) }
            KeyEvent.KEYCODE_MOVE_HOME -> control.edit { it.home() }
            KeyEvent.KEYCODE_MOVE_END -> control.edit { it.end() }
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> control.edit { it.zoomBy(ZOOM_STEP, ax, ay) }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> control.edit { it.zoomBy(1 / ZOOM_STEP, ax, ay) }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> control.edit { it.fitWidth() }
            KeyEvent.KEYCODE_P -> control.edit { it.fitPage() }
        }
        return true
    }

    /** Nothing on a PDF takes typing. */
    override fun text(s: String) {}

    companion object {
        /** Pixels per wheel notch: about three lines of 11 pt text at the default size. */
        const val NOTCH = 96
        /** Pixels per arrow press. */
        const val STEP = 48
        const val ZOOM_STEP = 1.25
    }
}
