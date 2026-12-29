package dev.arcdesk.app.source

/**
 * How a [PixelUploader]'s pixel buffers get their storage, chosen by measuring (execution plan 8.7).
 * GPUs disagree on which is cheaper:
 *  - [Mode.WHOLE]: each buffer keeps storage for a whole frame, mapped with "invalidate" each upload.
 *    On the emulator (the Mac's GPU through a pipe) mapping is nearly free this way (about 0.02 ms),
 *    and new storage costs about 1.5 ms. On the XP8's Adreno 508, mapping and the transfer each cost
 *    about 1.5 ms whatever was used of the storage: 3 ms for a 200 KB change.
 *  - [Mode.SIZED]: fresh storage of just the upload's size each time (`glBufferData` with no data).
 *    On the Adreno, about 0.2 ms each for 200 KB; on the emulator, slower than [Mode.WHOLE].
 *
 * So the uploads try both for [probeLength] uploads, alternating, then keep the one that took less
 * time per byte. Every [probeEvery] uploads they try both again, in case the work has changed. An
 * upload that first gave a buffer its storage isn't counted: that is paid once per buffer, not per
 * upload. Shared by a scene's sources, so they learn together. GL thread only.
 */
class PboStorage(private val probeEvery: Int = 1024, private val probeLength: Int = 16) {
    enum class Mode { WHOLE, SIZED }

    /** What the uploads use between probes; [Mode.SIZED] until the first probe has decided. */
    @Volatile var chosen = Mode.SIZED
        private set
    /** Measured cost of each mode in the last probe, nanoseconds per byte; NaN until measured. */
    val nanosPerByte = doubleArrayOf(Double.NaN, Double.NaN)
    /** Probes decided so far. */
    var probes = 0
        private set
    private var left = probeLength           // counted uploads left in this probe
    private var since = 0                    // uploads since the last probe ended
    private val nanos = LongArray(2)
    private val bytes = LongArray(2)

    val probing: Boolean get() = left > 0

    /** The mode for the next upload. */
    fun next(): Mode = if (probing) (if (left % 2 == 0) Mode.SIZED else Mode.WHOLE) else chosen

    /** An upload in [mode] took [nanos] for [bytes]; [counted] false when it first gave its buffer storage. */
    fun record(mode: Mode, nanos: Long, bytes: Long, counted: Boolean = true) {
        if (!probing) {
            if (++since >= probeEvery) {
                since = 0
                left = probeLength
                this.nanos.fill(0)
                this.bytes.fill(0)
            }
            return
        }
        if (!counted || bytes <= 0) return
        this.nanos[mode.ordinal] += nanos
        this.bytes[mode.ordinal] += bytes
        if (--left > 0) return
        for (m in Mode.entries) nanosPerByte[m.ordinal] = if (this.bytes[m.ordinal] > 0) this.nanos[m.ordinal].toDouble() / this.bytes[m.ordinal] else Double.NaN
        val whole = nanosPerByte[Mode.WHOLE.ordinal]
        val sized = nanosPerByte[Mode.SIZED.ordinal]
        chosen = if (!whole.isNaN() && (sized.isNaN() || whole < sized)) Mode.WHOLE else Mode.SIZED
        probes++
    }

    /** For the status: `pbo=sized` with each mode's measured cost in microseconds a kilobyte. */
    fun status(): String = "pbo=${chosen.name.lowercase()}" +
        " pboWholeUsPerKb=%.2f pboSizedUsPerKb=%.2f pboProbes=$probes".format(
            nanosPerByte[Mode.WHOLE.ordinal] * 1.024, nanosPerByte[Mode.SIZED.ordinal] * 1.024,
        )
}
