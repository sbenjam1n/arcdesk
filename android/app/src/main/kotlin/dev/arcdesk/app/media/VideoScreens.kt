package dev.arcdesk.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.view.KeyEvent
import android.view.Surface
import dev.arcdesk.app.input.InputTarget
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.source.ScreenSource
import dev.arcdesk.app.source.SurfaceTextureSource
import dev.arcdesk.app.web.WebTarget
import dev.arcdesk.core.Config
import dev.arcdesk.core.Source
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * `video:<uri>` screens (execution plan 9.3, index R§13). The platform's `MediaPlayer` decodes with
 * the phone's video decoder straight into the screen's `SurfaceTexture`: no copy, and no library.
 * A video plays as long as its screen, across rebuilds of the glasses' picture, and loops.
 */
class VideoHub(private val context: Context) {
    private val screens = ConcurrentHashMap<Int, VideoScreen>()     // the status reads it from a binder thread

    /**
     * Latch each frame as it arrives and show them in order ([dev.arcdesk.app.source.FrameQueue]),
     * so a 60 fps video loses none to the two displays' clocks; false latches on the renderer's
     * frames, as before (the `videoQueue` test extra). Taken at each rebuild of the glasses' picture.
     */
    @Volatile var queued = true

    /** Opens the config's video screens, keeping those whose video and size haven't changed. */
    fun sync(config: Config) {
        val wanted = HashMap<Int, Triple<String, Int, Int>>()
        config.screens.forEachIndexed { i, sc ->
            val src = Source.parse(sc.source) as? Source.Video ?: return@forEachIndexed
            wanted[i] = Triple(src.uri, sc.widthPx, sc.heightPx)
        }
        for ((i, s) in screens.entries.toList()) {
            if (wanted[i] != Triple(s.uri, s.width, s.height)) {
                s.close()
                screens.remove(i)
            }
        }
        for ((i, w) in wanted) {
            if (!screens.containsKey(i)) screens[i] = VideoScreen(context, i, config.screens[i].name, w.first, w.second, w.third, { queued })
        }
    }

    fun sourceFor(index: Int): ScreenSource? = screens[index]?.source

    val all: List<VideoScreen> get() = screens.values.sortedBy { it.index }

    fun close() {
        screens.values.forEach { it.close() }
        screens.clear()
    }
}

class VideoScreen(
    private val context: Context,
    val index: Int,
    val name: String,
    val uri: String,
    val width: Int,
    val height: Int,
    queued: () -> Boolean = { true },
) : VideoTarget.Control {
    // the player and its callbacks live on one thread
    private val thread = HandlerThread("arcdesk-video-$index").apply { start() }
    private val handler = Handler(thread.looper)
    private var player: MediaPlayer? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var closed = false

    // what the status shows
    @Volatile var state = "preparing"; private set
    @Volatile var error = ""; private set
    @Volatile var videoW = 0; private set
    @Volatile var videoH = 0; private set
    @Volatile var durationMs = 0; private set
    @Volatile var muted = false; private set
    /** New Surfaces given to a playing (or paused) video: rebuilds of the glasses' picture. */
    @Volatile var reattached = 0; private set

    val source = SurfaceTextureSource(name, width, height, object : SurfaceTextureSource.Producer {
        override fun start(surface: Surface, width: Int, height: Int) {
            this@VideoScreen.surface = surface
            handler.post { attach(surface) }
        }
        // the GL thread, before it releases the Surface: the decoder lets go of it now, not later
        override fun stop() {
            surface = null
            try {
                player?.setSurface(null)
            } catch (e: IllegalStateException) {
                // released or failed: nothing holds the Surface
            }
        }
    }, queued = queued, keepQueue = { it < QUEUE_BELOW_NS })

    init { handler.post(::open) }

    private fun attach(s: Surface) {
        if (closed || surface !== s || !s.isValid) return
        try {
            val p = player ?: return
            p.setSurface(s)
            // a new Surface after none (a rebuild of the glasses' picture): the player makes a new
            // decoder but doesn't start it again by itself; a seek to where it is does
            if (state == "playing" || state == "paused") {
                reattached++
                p.seekTo(p.currentPosition.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC)
            }
        } catch (e: IllegalArgumentException) {
            // released between the check and here: the next Surface attaches
        } catch (e: IllegalStateException) {
        }
    }

    private fun open() {
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            val u = Uri.parse(uri)
            when (u.scheme) {
                "content", "file", "http", "https", "rtsp" -> p.setDataSource(context, u)
                else -> p.setDataSource((if (uri.startsWith("/")) File(uri) else File(context.filesDir, uri)).path)
            }
            p.isLooping = true
            p.setOnVideoSizeChangedListener { _, w, h -> videoW = w; videoH = h }
            p.setOnPreparedListener {
                durationMs = it.duration
                surface?.let(::attach)
                it.start()
                state = "playing"
            }
            p.setOnErrorListener { _, what, extra ->
                state = "failed"
                error = "player error $what/$extra"
                true
            }
            surface?.let { p.setSurface(it) }
            p.prepareAsync()
        } catch (e: Exception) {
            state = "failed"
            error = "${e.javaClass.simpleName}: ${e.message ?: ""}".trim().trimEnd(':')
        }
    }

    /** Runs [f] on the player's thread once it is playing or paused. */
    private fun withPlayer(f: (MediaPlayer) -> Unit) {
        handler.post {
            val p = player ?: return@post
            if (state == "playing" || state == "paused") {
                try {
                    f(p)
                } catch (e: IllegalStateException) {
                    error = "control: ${e.message}"
                }
            }
        }
    }

    override fun togglePause() = withPlayer { p ->
        if (p.isPlaying) {
            p.pause()
            state = "paused"
        } else {
            p.start()
            state = "playing"
        }
    }

    override fun seekBy(ms: Int) = withPlayer { p -> seek(p, p.currentPosition + ms) }

    override fun seekToFraction(f: Double) = withPlayer { p -> seek(p, (p.duration * f).toInt()) }

    private fun seek(p: MediaPlayer, ms: Int) {
        val d = p.duration
        val to = if (d > 0) ms.coerceIn(0, maxOf(0, d - 500)) else maxOf(0, ms)
        p.seekTo(to.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC)
    }

    override fun toggleMute() = withPlayer { p ->
        muted = !muted
        val v = if (muted) 0f else 1f
        p.setVolume(v, v)
    }

    /** Where the player is, in ms; -1 before it has prepared. */
    val positionMs: Int get() = try {
        if (state == "playing" || state == "paused") player?.currentPosition ?: -1 else -1
    } catch (e: IllegalStateException) {
        -1
    }

    /** The decoder's own counts (frames shown, frames dropped), from the player's metrics. */
    private fun metrics(): Pair<Long, Long> = try {
        val m = player?.metrics
        val frames = (m?.get(MediaPlayer.MetricsConstants.FRAMES) as? Number)?.toLong() ?: -1
        val dropped = (m?.get(MediaPlayer.MetricsConstants.FRAMES_DROPPED) as? Number)?.toLong() ?: -1
        frames to dropped
    } catch (e: Exception) {
        -1L to -1L
    }

    fun close() {
        closed = true
        source.close()
        handler.post {
            player?.release()
            player = null
        }
        thread.quitSafely()
    }

    companion object {
        /**
         * Frame intervals the queue is kept for: above about 52 fps. Slower video arrives at most
         * once a glasses frame, so latching it directly loses nothing (on the XP8, 361 of 366 frames
         * of a 30 fps clip shown), and the copy would be all cost.
         */
        const val QUEUE_BELOW_NS = 19_000_000L
    }

    fun statusLine(): String {
        val (frames, dropped) = metrics()
        return "video videoScreen=$index videoUri=${uri.replace(' ', '_')} videoState=$state videoSize=${videoW}x$videoH " +
            "videoPosMs=$positionMs videoDurMs=$durationMs videoDecoded=$frames videoDropped=$dropped " +
            "videoShown=${source.stats.uploads} ${source.queueStatus("video")} videoMuted=$muted videoReattached=$reattached" + if (error.isNotEmpty()) " videoError=${error.replace(' ', '_')}" else ""
    }
}

/**
 * The trackpad and keyboard on a video screen (execution plan 9.3), as video players have them:
 * a click, Space or K plays and pauses; Left and Right seek 5 s, J and L 10 s, the wheel 5 s a
 * notch; Home goes to the start and 0 to 9 to that tenth of the video; M mutes.
 */
class VideoTarget(private val w: Int, private val h: Int, private val control: Control) : InputTarget {
    interface Control {
        fun togglePause()
        fun seekBy(ms: Int)
        fun seekToFraction(f: Double)
        fun toggleMute()
    }

    override val size get() = w to h
    private var buttons = 0

    override fun pointer(x: Int, y: Int, buttons: Int) {
        if (buttons and 1 != 0 && this.buttons and 1 == 0) control.togglePause()
        this.buttons = buttons
    }

    override fun scroll(notches: Int, x: Int, y: Int) = control.seekBy(-notches * SEEK_MS)

    /** Sideways, as the wheel: fingers to the left go on. */
    override fun hscroll(notches: Int, x: Int, y: Int) = control.seekBy(-notches * SEEK_MS)

    override fun key(k: Key): Boolean {
        if (k.keyCode in WebTarget.PHONE_KEYS) return false
        if (!k.down) return true
        when (k.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (k.repeat == 0) control.togglePause()
            KeyEvent.KEYCODE_DPAD_LEFT -> control.seekBy(-SEEK_MS)
            KeyEvent.KEYCODE_DPAD_RIGHT -> control.seekBy(SEEK_MS)
            KeyEvent.KEYCODE_J -> control.seekBy(-2 * SEEK_MS)
            KeyEvent.KEYCODE_L -> control.seekBy(2 * SEEK_MS)
            KeyEvent.KEYCODE_MOVE_HOME -> control.seekToFraction(0.0)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> control.seekToFraction((k.keyCode - KeyEvent.KEYCODE_0) / 10.0)
            KeyEvent.KEYCODE_M -> if (k.repeat == 0) control.toggleMute()
        }
        return true
    }

    /** Nothing on a video takes typing. */
    override fun text(s: String) {}

    companion object {
        const val SEEK_MS = 5000
    }
}
