package dev.arcdesk.app

import dev.arcdesk.app.term.FileKnownHosts
import dev.arcdesk.app.term.FileSshKeyStorage
import dev.arcdesk.app.term.TermHub
import dev.arcdesk.app.term.TermSource
import dev.arcdesk.core.Config
import dev.arcdesk.core.Host
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.ssh.HostKey
import dev.arcdesk.core.ssh.InMemoryKnownHosts
import dev.arcdesk.core.ssh.SshAuth
import dev.arcdesk.core.ssh.SshKeyType
import dev.arcdesk.core.ssh.SshKeys
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TermHubTest {
    @get:Rule val tmp = TemporaryFolder()

    private val config = Config(
        screens = listOf(
            ScreenConfig(name = "One", source = "ssh:box", width = 0.55),
            ScreenConfig(name = "Two", source = "ssh:box", width = 0.55),
            ScreenConfig(name = "Three", source = "ssh:nowhere"),
            ScreenConfig(name = "Four", source = "vnc:desk"),
        ),
        hosts = listOf(
            Host(id = "box", kind = "ssh", address = "10.0.0.2", user = "me", command = "tmux new -A -s main{n}"),
            Host(id = "desk", kind = "vnc", address = "10.0.0.3"),
        ),
    )

    @Test fun eachTerminalScreenGetsItsOwnSessionOnOneConnectionPerHost() {
        val hub = TermHub(config, { h -> SshAuth.Password(h.user) { "x".toCharArray() } }, InMemoryKnownHosts(), { _, _, _, _ -> false })
        assertEquals(listOf("box"), hub.hosts.keys.toList())
        assertEquals(listOf(0 to "tmux new -A -s main1", 1 to "tmux new -A -s main2"), hub.sessions.map { it.first to it.second.command })
        assertEquals(listOf("ssh:nowhere: no such SSH host in the config"), hub.notes)
        val src = hub.sourceFor(0) as TermSource
        assertEquals(TermHub.gridFor(config.screens[0]), src.grid)
        assertEquals(src.grid.textureW, src.width)
        assertTrue("lines 0.45 degrees tall fill the screen", src.grid.cols >= 80 && src.grid.rows >= 20)
        assertTrue(src.premultipliedAlpha)
        assertNull(hub.sourceFor(3))
        assertEquals("box", hub.hostOf(hub.sessions[1].second))
        hub.close()
    }

    @Test fun closingWhileTheSessionsWaitForAConnectionIsQuiet() {
        val crashes = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            // nothing listens on port 1: the host keeps retrying, and the sessions wait for it
            val unreachable = config.copy(hosts = listOf(config.hosts[0].copy(address = "127.0.0.1", port = 1)))
            val hub = TermHub(unreachable, { h -> SshAuth.Password(h.user) { "x".toCharArray() } }, InMemoryKnownHosts(), { _, _, _, _ -> false })
            hub.start()
            Thread.sleep(300)
            hub.close()
            Thread.sleep(300)
            assertEquals(emptyList<Throwable>(), crashes.toList())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun aHostWithoutCredentialsIsNotedAndNotOpened() {
        val hub = TermHub(config, { null }, InMemoryKnownHosts(), { _, _, _, _ -> false })
        assertTrue(hub.sessions.isEmpty())
        assertEquals(listOf("ssh:box: no key or password for me", "ssh:box: no key or password for me", "ssh:nowhere: no such SSH host in the config"), hub.notes)
    }

    @Test fun theTerminalKeepsWhatIsFedInSlicesAcrossThem() {
        val src = TermSource("t", TermHub.gridFor(config.screens[0]))
        val text = "x".repeat(6126) + "\r\nstill here: café"
        val bytes = text.encodeToByteArray()
        // slices are 2048 bytes: the third boundary (6144) falls inside the two-byte é, which the parser carries over
        assertEquals(0xC3, bytes[6143].toInt() and 0xff)
        src.feed(bytes)
        assertTrue(src.text().any { it.startsWith("still here: café") })
        assertEquals(bytes.size.toLong(), src.fed)
        src.close()
    }

    @Test fun keysAndHostKeysSurviveARestart() {
        val dir = tmp.newFolder("keys")
        val info = SshKeys(FileSshKeyStorage(dir)).generate(SshKeyType.ED25519, "arcdesk")
        val again = FileSshKeyStorage(dir)
        assertEquals(listOf(info), again.list())
        assertTrue(again.privateKey(info.id)!!.decodeToString().startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        SshKeys(again).auth("me", info.id)
        again.delete(info.id)
        assertTrue(FileSshKeyStorage(dir).list().isEmpty())
        assertArrayEquals(emptyArray<String>(), dir.list())

        val file = tmp.root.resolve("ssh/known_hosts")
        val key = HostKey("ssh-ed25519", "SHA256:abc")
        FileKnownHosts(file).apply { add("Box.local", 22, key); add("box.local", 22, key); add("box.local", 2222, HostKey("ssh-rsa", "SHA256:def")) }
        val known = FileKnownHosts(file)
        assertEquals(listOf(key), known.keys("BOX.local", 22))
        assertEquals(listOf(HostKey("ssh-rsa", "SHA256:def")), known.keys("box.local", 2222))
        assertTrue(known.keys("other", 22).isEmpty())
        assertEquals(2, file.readLines().size)
    }
}
