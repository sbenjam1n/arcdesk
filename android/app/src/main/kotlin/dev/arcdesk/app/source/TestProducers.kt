package dev.arcdesk.app.source

import android.graphics.Bitmap
import android.graphics.Paint
import android.view.Surface
import dev.arcdesk.core.TestPattern
import dev.arcdesk.core.vnc.Rect
import kotlin.random.Random

/**
 * Synthetic producers for the source framework (execution plan 5.3). Each runs on its own thread.
 * They show the test pattern, the same as the desktop's, so the render comparison with desktop
 * ArcDesk checks each upload path end to end, or load the paths for frame-rate measurements.
 */
object TestProducers {
    /** The test pattern as ARGB ints (the pattern is RGBA bytes, alpha always 255). */
    fun patternArgb(w: Int, h: Int, label: String, t: Double?): IntArray {
        val rgba = TestPattern.make(w, h, label)
        if (t != null) {
            val strip = TestPattern.markerStrip(rgba, w, t)
            strip.copyInto(rgba, TestPattern.STRIP_Y * w * 4)
        }
        return IntArray(w * h) { i ->
            val o = i * 4
            (0xFF shl 24) or ((rgba[o].toInt() and 0xFF) shl 16) or ((rgba[o + 1].toInt() and 0xFF) shl 8) or (rgba[o + 2].toInt() and 0xFF)
        }
    }

    private fun loop(name: String, body: (stop: () -> Boolean) -> Unit): () -> Unit {
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val t = Thread({ body { stopped.get() } }, name).apply { isDaemon = true; start() }
        return { stopped.set(true); t.interrupt() }
    }

    private fun sleepFrame(ms: Long = 16): Boolean = try {
        Thread.sleep(ms); true
    } catch (e: InterruptedException) {
        false
    }

    /**
     * The test pattern, generated off the GL thread. With [still] the marker stays where [clock]
     * puts it at the start (t = 0, or a replay's moment); otherwise it moves along the top, one small
     * dirty rectangle per change, about 60 times a second.
     */
    fun pattern(source: PixelBufferSource, w: Int, h: Int, label: String, still: Boolean, clock: () -> Double) {
        val stop = loop("arcdesk-pattern-$label") { stopped ->
            val base = TestPattern.make(w, h, label)
            val first = patternArgb(w, h, label, clock())
            source.edit {
                resize(w, h)
                first.copyInto(pixels)
                if (still) finish()
            }
            if (still) return@loop
            val strip = ByteArray(w * TestPattern.STRIP_H * 4)
            var last = TestPattern.markerX(w, clock())
            while (!stopped() && sleepFrame()) {
                val t = clock()
                val x = TestPattern.markerX(w, t)
                if (x == last) continue
                last = x
                TestPattern.markerStrip(base, w, t, strip)
                source.edit {
                    for (i in 0 until w * TestPattern.STRIP_H) {
                        val o = i * 4
                        pixels[TestPattern.STRIP_Y * w + i] = (0xFF shl 24) or ((strip[o].toInt() and 0xFF) shl 16) or
                            ((strip[o + 1].toInt() and 0xFF) shl 8) or (strip[o + 2].toInt() and 0xFF)
                    }
                    markDirty(Rect(0, TestPattern.STRIP_Y, w, TestPattern.STRIP_H))
                }
            }
        }
        source.onClose(stop)
    }

    /**
     * The test pattern (marker at t = 0) arriving in random pieces on a black screen: a shuffled grid
     * of tiles, each split into random rectangles, plus random overlapping rectangles, 1 to 48 per
     * update. When it is complete the screen must equal the pattern, so the render comparison checks
     * that every sub-rectangle upload landed where it should, through both of [UploadPlan]'s paths.
     */
    fun pieces(source: PixelBufferSource, w: Int, h: Int, label: String, seed: Int = 5) {
        val stop = loop("arcdesk-pieces-$label") { stopped ->
            val target = patternArgb(w, h, label, 0.0)
            val rnd = Random(seed)
            source.edit { resize(w, h) }
            val tiles = ArrayList<Rect>()
            val tile = 96
            for (ty in 0 until h step tile) for (tx in 0 until w step tile) tiles.add(Rect(tx, ty, minOf(tile, w - tx), minOf(tile, h - ty)))
            tiles.shuffle(rnd)
            val pieces = ArrayList<Rect>()
            for (t in tiles) {
                // half the tiles arrive in two parts, split at a random row
                if (t.h >= 2 && rnd.nextBoolean()) {
                    val cut = 1 + rnd.nextInt(t.h - 1)
                    pieces.add(Rect(t.x, t.y, t.w, cut))
                    pieces.add(Rect(t.x, t.y + cut, t.w, t.h - cut))
                } else {
                    pieces.add(t)
                }
                if (rnd.nextInt(4) == 0) {           // an overlapping extra rectangle of any size
                    val rw = 1 + rnd.nextInt(400)
                    val rh = 1 + rnd.nextInt(300)
                    pieces.add(Rect(rnd.nextInt(w), rnd.nextInt(h), rw, rh))
                }
            }
            var i = 0
            while (i < pieces.size && !stopped()) {
                val n = 1 + rnd.nextInt(48)
                source.edit {
                    for (r in pieces.subList(i, minOf(pieces.size, i + n))) {
                        val c = UploadPlan.clip(r, Rect(0, 0, w, h)) ?: continue
                        for (y in c.y until c.bottom) target.copyInto(pixels, y * w + c.x, y * w + c.x, y * w + c.right)
                        markDirty(c)
                    }
                }
                i += n
                if (!sleepFrame(4)) break
            }
            if (i >= pieces.size) source.edit { finish() }
        }
        source.onClose(stop)
    }

    /** Load: [count] random rectangles of random colours per update, about 60 updates a second. */
    fun randomRects(source: PixelBufferSource, w: Int, h: Int, label: String, count: Int = 24, maxSide: Int = 240, seed: Int = 11) {
        val stop = loop("arcdesk-random-$label") { stopped ->
            val rnd = Random(seed)
            source.edit { resize(w, h) }
            while (!stopped() && sleepFrame()) {
                source.edit {
                    repeat(count) {
                        val r = Rect(rnd.nextInt(w), rnd.nextInt(h), 1 + rnd.nextInt(maxSide), 1 + rnd.nextInt(maxSide))
                        val c = UploadPlan.clip(r, Rect(0, 0, w, h)) ?: return@repeat
                        val argb = (0xFF shl 24) or rnd.nextInt(0x1000000)
                        for (y in c.y until c.bottom) pixels.fill(argb, y * w + c.x, y * w + c.right)
                        markDirty(c)
                    }
                }
            }
        }
        source.onClose(stop)
    }

    /**
     * Draws the test pattern into a [Surface] with a hardware Canvas, the way a video decoder or a
     * virtual display would fill it: a full frame each time, the marker moving unless [still].
     */
    class CanvasPattern(private val label: String, private val still: Boolean, private val clock: () -> Double) :
        SurfaceTextureSource.Producer {
        private var stop: (() -> Unit)? = null
        @Volatile override var finished = false
            private set

        override fun start(surface: Surface, width: Int, height: Int) {
            finished = false
            stop = loop("arcdesk-canvas-$label") { stopped ->
                // still: the whole pattern with its marker where the clock puts it, exactly the desktop's picture
                val base = Bitmap.createBitmap(
                    patternArgb(width, height, label, if (still) clock() else null), width, height, Bitmap.Config.ARGB_8888,
                )
                val marker = Paint().apply { color = 0xFFFF5050.toInt() }
                val bandTop = TestPattern.STRIP_Y.toFloat()
                val bandBottom = (TestPattern.STRIP_Y + TestPattern.STRIP_H).toFloat()
                do {
                    if (!surface.isValid) break
                    val c = try {
                        surface.lockHardwareCanvas()
                    } catch (e: IllegalStateException) {
                        break
                    }
                    c.drawBitmap(base, 0f, 0f, null)
                    if (!still) {
                        val x = TestPattern.markerX(width, clock())
                        c.drawRect(maxOf(0, x - 40).toFloat(), bandTop, minOf(width, x + 40).toFloat(), bandBottom, marker)
                    }
                    surface.unlockCanvasAndPost(c)
                    if (still) finished = true             // a SurfaceTexture keeps showing its last frame
                } while (!still && !stopped() && sleepFrame())
                base.recycle()
            }
        }

        override fun stop() {
            stop?.invoke()
            stop = null
        }
    }
}
