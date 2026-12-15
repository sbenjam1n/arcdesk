package dev.arcdesk.core.ssh

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HostKeyCheckTest {
    private val ed = HostKey("ssh-ed25519", "SHA256:AAAA")
    private val ed2 = HostKey("ssh-ed25519", "SHA256:BBBB")
    private val ec = HostKey("ecdsa-sha2-nistp256", "SHA256:CCCC")

    @Test fun firstUseAsks() = assertEquals(HostKeyDecision.FirstUse(ed, emptyList()), HostKeyCheck.decide(emptyList(), ed))
    @Test fun aKnownKeyIsTrusted() = assertEquals(HostKeyDecision.Trusted, HostKeyCheck.decide(listOf(ec, ed), ed))
    @Test fun aChangedKeyOfAKnownTypeIsBlocked() = assertEquals(HostKeyDecision.Changed(ed, ed2), HostKeyCheck.decide(listOf(ed), ed2))
    @Test fun aNewTypeAsksAndSaysWhatIsKnown() = assertEquals(HostKeyDecision.FirstUse(ed, listOf(ec)), HostKeyCheck.decide(listOf(ec), ed))

    @Test fun knownHostsArePerHostAndPortAndIgnoreCase() {
        val k = InMemoryKnownHosts()
        k.add("Server.LAN", 22, ed); k.add("server.lan", 22, ed)
        assertEquals(listOf(ed), k.keys("server.lan", 22))
        assertEquals(emptyList(), k.keys("server.lan", 2222))
    }

    @Test fun fingerprintsMustBeSha256() { assertFailsWith<IllegalArgumentException> { HostKey("ssh-rsa", "MD5:aa:bb") } }
}

class BackoffTest {
    @Test fun doublesUpToTheMaximumAndResets() {
        val b = Backoff(initialMs = 1_000, maxMs = 30_000, jitter = 0.0)
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000), List(7) { b.next() })
        b.reset()
        assertEquals(1_000L, b.next())
    }

    @Test fun jitterStaysWithinItsBand() {
        val b = Backoff(initialMs = 1_000, maxMs = 60_000, jitter = 0.2, random = Random(1))
        val first = List(200) { Backoff(initialMs = 1_000, jitter = 0.2, random = Random(it)).next() }
        assertTrue(first.all { it in 800..1_200 }, "${first.min()}..${first.max()}")
        assertTrue(first.distinct().size > 50, "jitter should vary the delay")
        repeat(10) { b.next() }
        assertTrue(b.next() <= 60_000)
    }
}
