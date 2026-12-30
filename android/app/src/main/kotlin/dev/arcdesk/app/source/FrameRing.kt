package dev.arcdesk.app.source

/**
 * The order of a video's frames, from the thread that copies each one as it arrives to the
 * renderer, which takes one per display frame (execution plan 9.3, [FrameQueue]). Slots index the
 * caller's textures. Each slot carries the fences that order the GPU's work on it: the renderer's
 * last read of a slot before the next write into it ([Claim.wait]), and a write before the reads
 * ([Taken.fence]). Fences are plain numbers here (`glFenceSync`'s), so the ring is Android-free.
 * Thread-safe.
 *
 * One slot is written at a time, up to [maxQueued] wait, one is shown, and the rest are free. A
 * frame queued while [maxQueued] already wait pushes out the oldest ([skipped]), so the picture is
 * never more than [maxQueued] frames behind the decoder.
 */
class FrameRing(val slots: Int = 4, val maxQueued: Int = 2) {
    /** A slot to write into, once the GPU has done [wait] (0: nothing to wait for); delete [stale] (0: none). */
    class Claim(val slot: Int, val wait: Long, val stale: Long)

    /** The frame to show now: wait for [fence] (0: none) before reading the slot. */
    class Taken(val slot: Int, val fence: Long, val timestampNs: Long)

    private val free = ArrayDeque<Int>()            // least recently freed first: their fences have had longest
    private val waiting = ArrayDeque<Int>()
    private val readFence = LongArray(slots)
    private val writeFence = LongArray(slots)
    private val stamp = LongArray(slots)
    private var writing = -1

    /** The slot on screen; -1 before the first frame. */
    var shown = -1; private set
    @Volatile var written = 0L; private set
    @Volatile var taken = 0L; private set
    /** Frames pushed out of a full queue before they were shown. */
    @Volatile var skipped = 0L; private set

    init {
        require(maxQueued >= 1 && slots >= maxQueued + 2) { "$slots slots can't hold $maxQueued waiting, one written and one shown" }
        for (i in 0 until slots) free.addLast(i)
    }

    val waitingCount: Int get() = synchronized(this) { waiting.size }

    /** The writer: the slot for the next frame. Never short: at most [maxQueued] wait and one is shown. */
    @Synchronized
    fun claim(): Claim {
        check(writing < 0) { "a frame is already being written" }
        val s = free.removeFirst()
        writing = s
        val c = Claim(s, readFence[s], writeFence[s])
        readFence[s] = 0
        writeFence[s] = 0
        return c
    }

    /** The writer: the frame in [slot] is written once the GPU passes [fence]. */
    @Synchronized
    fun queued(slot: Int, fence: Long, timestampNs: Long) {
        check(slot == writing) { "slot $slot isn't being written" }
        writing = -1
        writeFence[slot] = fence
        stamp[slot] = timestampNs
        waiting.addLast(slot)
        written++
        // the oldest goes; its fence stays with the slot, for the writer to delete when it comes round
        while (waiting.size > maxQueued) {
            free.addLast(waiting.removeFirst())
            skipped++
        }
    }

    /** The writer couldn't write [slot]: it goes back unused. */
    @Synchronized
    fun abandon(slot: Int) {
        check(slot == writing) { "slot $slot isn't being written" }
        writing = -1
        free.addFirst(slot)
    }

    /**
     * The renderer: the oldest frame waiting, or null for none (keep showing [shown]). The slot it
     * stops showing gets the fence [released] makes, on the renderer's reads of it so far.
     */
    @Synchronized
    fun take(released: () -> Long): Taken? {
        val s = waiting.removeFirstOrNull() ?: return null
        if (shown >= 0) {
            readFence[shown] = released()
            free.addLast(shown)
        }
        shown = s
        taken++
        val f = writeFence[s]
        writeFence[s] = 0
        return Taken(s, f, stamp[s])
    }

    /** Every fence still held, to delete as the queue goes; the ring is empty afterwards. */
    @Synchronized
    fun drain(): List<Long> {
        val fences = (readFence.asList() + writeFence.asList()).filter { it != 0L }
        readFence.fill(0)
        writeFence.fill(0)
        free.clear()
        waiting.clear()
        for (i in 0 until slots) free.addLast(i)
        writing = -1
        shown = -1
        return fences
    }
}

/**
 * Frames missing between those shown, from their timestamps (the status, plan 9.3). A gap of about
 * two frame intervals is one frame missing. The interval is the shortest of the last [window] gaps,
 * so missing frames don't stretch it. Gaps beyond [MAX_MISSING] missing frames (a pause, a seek)
 * don't count.
 */
class FrameGaps(private val window: Int = 32) {
    private val recent = LongArray(window)
    private var seen = 0
    private var next = 0
    private var last = 0L

    @Volatile var shown = 0L; private set
    @Volatile var missed = 0L; private set
    /** The frame interval, nanoseconds: the shortest recent gap; 0 until [MIN_SEEN] gaps. */
    @Volatile var intervalNs = 0L; private set

    fun shown(timestampNs: Long) {
        shown++
        if (last != 0L && timestampNs - last >= Cadence.BURST_NS) {
            val d = timestampNs - last
            if (seen >= MIN_SEEN) {
                val frames = Math.round(d.toDouble() / intervalNs)
                if (d >= 1.5 * intervalNs && frames <= MAX_MISSING + 1) missed += frames - 1
            }
            recent[next] = d
            next = (next + 1) % window
            seen = minOf(seen + 1, window)
            if (seen >= MIN_SEEN) {
                var iv = Long.MAX_VALUE
                for (i in 0 until seen) iv = minOf(iv, recent[i])
                intervalNs = iv
            }
        }
        if (timestampNs > last) last = timestampNs
    }

    companion object {
        /** Gaps seen before any counts: the interval needs a few. */
        const val MIN_SEEN = 4
        const val MAX_MISSING = 3
    }
}

/**
 * The frame interval of a stream of frames as they arrive: the median of the last [window] gaps,
 * which a start-up burst, a stall or a few frames the decoder dropped don't move (plan 9.3: whether
 * a video is fast enough to need the frame queue).
 */
class Cadence(private val window: Int = 31) {
    private val recent = LongArray(window)
    private var seen = 0
    private var next = 0
    private var last = 0L

    @Volatile var frames = 0L; private set
    /** 0 until [MIN_SEEN] gaps. */
    @Volatile var intervalNs = 0L; private set

    fun frame(timestampNs: Long) {
        frames++
        if (last != 0L && timestampNs > last) {
            recent[next] = timestampNs - last
            next = (next + 1) % window
            seen = minOf(seen + 1, window)
            if (seen >= MIN_SEEN) intervalNs = recent.copyOf(seen).sorted()[seen / 2]
        }
        if (timestampNs > last) last = timestampNs
    }

    companion object {
        const val MIN_SEEN = 8
        /** Frames closer than this are a burst (a decoder starting), not the video's rate: over 250 fps. */
        const val BURST_NS = 4_000_000L
    }
}
