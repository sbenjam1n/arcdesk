package dev.arcdesk.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HostLayoutTest {
    // what `arcdesk host --preset triple` serves on X11 (tests/test_host_x11.py)
    private val json = """{"platform": "x11", "displays": [
        {"name": "Left", "display": "ArcDesk-1", "x": 1920, "y": 0, "w": 1920, "h": 1080, "width_px": 1920, "height_px": 1080,
         "yaw": -38, "pitch": 0.0, "distance": 1.6, "width": 1.0, "curvature": 0.0, "vnc_port": 5901},
        {"name": "Center", "display": "ArcDesk-2", "x": 3840, "y": 0, "w": 1920, "h": 1080, "width_px": 1920, "height_px": 1080,
         "yaw": 0, "pitch": 0.0, "distance": 1.6, "width": 1.0, "curvature": 0.0, "vnc_port": 5902},
        {"name": "Right", "display": "ArcDesk-3", "x": 5760, "y": 0, "w": 1920, "h": 1080, "width_px": 1920, "height_px": 1080,
         "yaw": 38, "pitch": 0.0, "distance": 1.6, "width": 1.0, "curvature": 0.0, "vnc_port": 5903}],
        "vnc_host": "127.0.0.1"}"""
    private val desk = Host("desk", "ssh", "10.0.2.2", port = 2223, user = "arcdesk")

    @Test fun theHostsDisplaysBecomeScreensWhereItPutsThem() {
        val layout = HostLayout.fromJson(json)
        val start = Config(hosts = listOf(desk, Host("other", "vnc", "box")), screens = listOf(ScreenConfig("Page", "test")))
        val (cfg, unserved) = start.withHostLayout("desk", layout)
        assertEquals(emptyList(), unserved)
        assertEquals(listOf("Left", "Center", "Right"), cfg.screens.map { it.name })
        assertEquals(listOf(-38.0, 0.0, 38.0), cfg.screens.map { it.yaw })
        assertEquals(listOf("vnc:desk-left", "vnc:desk-center", "vnc:desk-right"), cfg.screens.map { it.source })
        val left = cfg.host("desk-left")!!
        assertEquals(Host("desk-left", "vnc", "127.0.0.1", port = 5901, label = "Left", security = "none", viaSsh = "desk"), left)
        assertEquals(listOf("desk", "other", "desk-left", "desk-center", "desk-right"), cfg.hosts.map { it.id })
        assertEquals(emptyList(), cfg.problems())
        // a later layout replaces this host's displays, and leaves the rest
        val two = HostLayout(displays = listOf(HostLayout.Display("Main Screen", vncPort = 5901), HostLayout.Display("Spare")))
        val (again, left2) = cfg.withHostLayout("desk", two)
        assertEquals(listOf("desk", "other", "desk-main-screen"), again.hosts.map { it.id })
        assertEquals(listOf("Spare"), left2)
        assertEquals(listOf("vnc:desk-main-screen"), again.screens.map { it.source })
        // survives the config file
        assertEquals(cfg, Config.fromJson(cfg.toJson()))
    }

    @Test fun nothingToShowIsAnError() {
        val cfg = Config(hosts = listOf(desk))
        assertFailsWith<IllegalArgumentException> { cfg.withHostLayout("desk", HostLayout(displays = listOf(HostLayout.Display("A")))) }
        assertFailsWith<IllegalArgumentException> { cfg.withHostLayout("nope", HostLayout.fromJson(json)) }
        assertFailsWith<IllegalArgumentException> { Config(hosts = listOf(Host("desk", "vnc"))).withHostLayout("desk", HostLayout.fromJson(json)) }
        assertEquals("a-b-c", HostLayout.slug(" A b/C "))
    }
}
