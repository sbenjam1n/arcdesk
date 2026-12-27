package dev.arcdesk.core

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Kotlin test pattern must be byte for byte the desktop one, so the Android renderer can be
 * compared with the desktop renderer (execution plan 5.2). The hashes come from
 * `arcdesk.capture.testpattern.make_pattern` (numpy), for example:
 *   .venv/bin/python -c "import hashlib; from arcdesk.capture.testpattern import make_pattern;
 *     print(hashlib.sha256(make_pattern(1920, 1080, 'ARCDESK').tobytes()).hexdigest())"
 */
class TestPatternTest {
    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun sameBytesAsTheDesktopPattern() {
        val cases = listOf(
            Triple(1920 to 1080, "ARCDESK", "0a518ef83f4b5b77fcbb685e0b5e4947a9e5421ea3c2da699fb223df18214213"),
            Triple(1920 to 1080, "Center", "1c46b67cb5e537b63822c757be9673576f41c329bf868fc10079420bf260850a"),
            // small: gratings, text and circles are clipped at the edges, as numpy slices clip
            Triple(640 to 360, "left/1", "e481abf3a2960bdd9eae78e98c4fea75747f31a6aaf994c0445a234adb7a2eaf"),
            Triple(3840 to 1080, "Ultrawide", "713be7eadb0ff4b5c8e66f45f891578775cd75517ef42f2179f9c0873fed0f33"),
        )
        for ((size, label, hash) in cases) {
            assertEquals(hash, sha256(TestPattern.make(size.first, size.second, label)), "${size.first}x${size.second} $label")
        }
    }

    @Test fun markerStripMatchesTheDesktopUpdate() {
        val p = TestPattern.make(1920, 1080)
        assertEquals(960, TestPattern.markerX(1920, 0.0))
        assertEquals("78807a673fa6a6e5602385ac7f2142beaca4ecde4c8b54349c97459026e371a4", sha256(TestPattern.markerStrip(p, 1920, 0.0)))
        assertEquals(1650, TestPattern.markerX(1920, 1.7))
        assertEquals("3b0be38494230046c1442e3c971cdbe8e6fbd5e4fa9b0b15ece9f4a0fb9fe787", sha256(TestPattern.markerStrip(p, 1920, 1.7)))
    }
}
