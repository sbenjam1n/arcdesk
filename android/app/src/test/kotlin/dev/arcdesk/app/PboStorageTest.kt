package dev.arcdesk.app

import dev.arcdesk.app.source.PboStorage
import dev.arcdesk.app.source.PboStorage.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Choosing how pixel buffers get their storage by measuring both ways (execution plan 8.7). */
class PboStorageTest {
    /** [n] uploads of [bytes] each, costing what [cost] says per byte for the mode used. */
    private fun PboStorage.run(n: Int, bytes: Long = 200_000, fresh: (Mode) -> Boolean = { false }, cost: (Mode) -> Double) {
        repeat(n) {
            val m = next()
            record(m, (cost(m) * bytes).toLong(), bytes, counted = !fresh(m))
        }
    }

    // measured: per byte for a 200 KB change on the XP8's Adreno 508 (3 ms against 0.5), and for
    // random rectangles on the emulator (1.3 ms for 1.4 MB against 2.3 ms for 0.6 MB)
    private val adreno = { m: Mode -> if (m == Mode.WHOLE) 15.0 else 2.5 }
    private val emulator = { m: Mode -> if (m == Mode.WHOLE) 0.95 else 3.9 }

    @Test fun anAdrenoKeepsSizedStorageAndTheEmulatorWholeFrames() {
        val phone = PboStorage(probeLength = 16)
        assertTrue(phone.probing)
        phone.run(16, cost = adreno)
        assertFalse(phone.probing)
        assertEquals(Mode.SIZED, phone.chosen)
        assertEquals(Mode.SIZED, phone.next())
        assertTrue(phone.status(), phone.status().startsWith("pbo=sized pboWholeUsPerKb=15.36 pboSizedUsPerKb=2.56 pboProbes=1"))

        val emu = PboStorage(probeLength = 16)
        emu.run(16, cost = emulator)
        assertEquals(Mode.WHOLE, emu.chosen)
        assertEquals(Mode.WHOLE, emu.next())
    }

    @Test fun theProbeTriesBothInTurn() {
        val s = PboStorage(probeLength = 8)
        val modes = (1..8).map { s.next().also { m -> s.record(m, 1000, 1000) } }
        assertEquals(4, modes.count { it == Mode.WHOLE })
        assertEquals(4, modes.count { it == Mode.SIZED })
        assertTrue(modes.zipWithNext().all { (a, b) -> a != b })
    }

    @Test fun storageGivenOnceToABufferIsntCountedAgainstItsMode() {
        // whole frames are cheapest, but each of the ring's three buffers first needs its storage,
        // which costs far more: those uploads don't count, so the probe still sees whole frames win
        val s = PboStorage(probeLength = 16)
        var firsts = 3
        s.run(19, fresh = { m -> m == Mode.WHOLE && firsts-- > 0 }) { m -> if (m == Mode.WHOLE) 0.95 else 3.9 }
        assertEquals(Mode.WHOLE, s.chosen)
        assertEquals(0.95, s.nanosPerByte[Mode.WHOLE.ordinal], 0.01)
    }

    @Test fun itTriesAgainAfterAWhileAndFollowsAChange() {
        val s = PboStorage(probeEvery = 100, probeLength = 8)
        s.run(8, cost = emulator)
        assertEquals(Mode.WHOLE, s.chosen)
        s.run(99, cost = emulator)
        assertFalse(s.probing)
        s.run(1, cost = emulator)                   // the 100th since: a new probe starts
        assertTrue(s.probing)
        s.run(8, cost = adreno)                     // and this time sized storage is cheaper
        assertEquals(Mode.SIZED, s.chosen)
        assertEquals(2, s.probes)
    }
}
