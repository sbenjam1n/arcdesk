package dev.arcdesk.app

import dev.arcdesk.app.source.VncHub
import dev.arcdesk.app.term.TermHub
import dev.arcdesk.core.Config
import dev.arcdesk.core.Host
import dev.arcdesk.core.HostLayout
import dev.arcdesk.core.ssh.InMemoryKnownHosts
import dev.arcdesk.core.ssh.SshAuth
import dev.arcdesk.core.withHostLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Mode D (11.5): the screens of `arcdesk host`, reached over the SSH host's tunnel. */
class ModeDTest {
    private val layout = HostLayout(displays = listOf(
        HostLayout.Display("Left", yaw = -38.0, vncPort = 5901),
        HostLayout.Display("Right", yaw = 38.0, vncPort = 5902),
    ))
    private val desk = Host("desk", "ssh", "10.0.2.2", port = 2223, user = "arcdesk")
    private val config = Config(hosts = listOf(desk)).withHostLayout("desk", layout).first

    @Test fun theDisplaysAreReachedThroughTheSshHostNotTheNetwork() {
        val asked = CopyOnWriteArrayList<Triple<String, String, Int>>()
        val hub = VncHub(config, viaSsh = { id, address, port -> asked += Triple(id, address, port); throw java.io.IOException("no tunnel in the test") })
        assertEquals(listOf("desk-left", "desk-right"), hub.hosts.map { it.hostId })
        hub.start()
        val end = System.currentTimeMillis() + 5_000
        while (asked.map { it.third }.toSet() != setOf(5901, 5902) && System.currentTimeMillis() < end) Thread.sleep(20)
        hub.close()
        assertEquals(setOf(Triple("desk", "127.0.0.1", 5901), Triple("desk", "127.0.0.1", 5902)), asked.toSet())
        assertTrue(hub.hosts.all { it.session.stats().lastError?.contains("no tunnel") == true })
    }

    @Test fun aNewConfigKeepsTheConnectionsOfUnchangedHosts() {
        val auth = { h: Host -> SshAuth.Password(h.user) { "x".toCharArray() } }
        val two = config.copy(hosts = config.hosts + Host("box", "ssh", "10.0.0.9", user = "me"))
        val first = TermHub(two, auth, InMemoryKnownHosts(), { _, _, _, _ -> false }, alsoHosts = listOf("desk", "box"))
        val desk = first.hosts.getValue("desk")
        val moved = two.copy(hosts = two.hosts.map { if (it.id == "box") it.copy(address = "10.0.0.10") else it })
        val second = TermHub(moved, auth, InMemoryKnownHosts(), { _, _, _, _ -> false }, alsoHosts = listOf("desk", "box"), previous = first)
        assertTrue("unchanged: the same connection", second.hosts.getValue("desk") === desk)
        assertTrue("changed: a new one", second.hosts.getValue("box") !== first.hosts["box"])
        assertEquals(listOf("box"), first.hosts.keys.toList())
        first.close()
        assertTrue(desk.state !is dev.arcdesk.core.ssh.SshHost.State.Closed)
        second.close()
        assertTrue(desk.state is dev.arcdesk.core.ssh.SshHost.State.Closed)
    }

    @Test fun anSshHostCanBeKeptForTunnelsWithNoTerminal() {
        val auth = { h: Host -> SshAuth.Password(h.user) { "x".toCharArray() } }
        val hub = TermHub(config, auth, InMemoryKnownHosts(), { _, _, _, _ -> false }, alsoHosts = listOf("desk", "nowhere", "desk-left"))
        assertEquals(listOf("desk"), hub.hosts.keys.toList())
        assertEquals(emptyList<Any>(), hub.sessions)
        assertEquals(listOf("via_ssh nowhere: no such SSH host in the config", "via_ssh desk-left: no such SSH host in the config"), hub.notes)
        hub.close()
    }
}
