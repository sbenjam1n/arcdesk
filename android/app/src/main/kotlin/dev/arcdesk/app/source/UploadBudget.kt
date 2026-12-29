package dev.arcdesk.app.source

/**
 * How long one frame may spend uploading screen content (execution plan 5.3). The glasses must keep
 * their render rate whatever the screens do (R§19: "three 1080p remote screens without dropping the
 * glasses' render rate"), so content that doesn't fit waits for the next frame: a screen's content
 * may lag a frame or two under heavy change, head-tracked rendering never does.
 *
 * Sources ask [bytesLeft] before uploading and report what it cost with [spent]. The cost per byte
 * is measured as uploads happen, so the budget adapts to the device (the emulator pipes every byte
 * to the host; a phone's GPU shares memory with the CPU). GL thread only.
 */
class UploadBudget(var frameNanos: Long = DEFAULT_NANOS) {
    /** Measured cost of uploading, nanoseconds per byte; starts at a guess of 1 GB/s. */
    var nanosPerByte = 1.0
        private set
    private var left = 0L
    /** How the pixel buffers get their storage, measured once for all the scene's sources (execution plan 8.7). */
    val storage = PboStorage()

    fun beginFrame() {
        left = frameNanos
    }

    /** Bytes that still fit in this frame; 0 once it is spent. */
    fun bytesLeft(): Long = if (left <= 0) 0 else (left / nanosPerByte).toLong()

    fun spent(bytes: Long, nanos: Long) {
        left -= nanos
        // only uploads big enough for the per-call overhead not to dominate say what a byte costs
        if (bytes >= MEASURE_BYTES) nanosPerByte = 0.8 * nanosPerByte + 0.2 * (nanos.toDouble() / bytes)
    }

    companion object {
        /** A quarter of a 60 Hz frame. [VERIFY on the phone at 120 Hz (S2)] */
        const val DEFAULT_NANOS = 4_000_000L
        const val MEASURE_BYTES = 64 * 1024L
    }
}
