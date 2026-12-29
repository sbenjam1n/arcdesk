package dev.arcdesk.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelTest {
    @Test fun slidersSnapClampAndFormatAsTheDesktopPanel() {
        val yaw = Panel.SCREEN.first { it.key == "yaw" }
        assertEquals(360, yaw.steps)
        assertEquals(-20.5, yaw.snap(-20.4))
        assertEquals(90.0, yaw.snap(120.0))
        assertEquals(-90.0, yaw.valueAt(0))
        assertEquals(180, yaw.stepOf(0.0))
        assertEquals("-20.5", yaw.format(-20.5))
        val dist = Panel.SCREEN.first { it.key == "distance" }
        assertEquals(1.63, dist.snap(1.6312))
        assertEquals("1.60", dist.format(1.6))
        val jitter = Panel.GLOBAL.first { it.key == "jitter_deg" }
        assertEquals(0.035, jitter.snap(0.0333))
        assertEquals("0.035", jitter.format(0.035))
        assertEquals("16", Panel.GLOBAL.first { it.key == "predict_ms" }.format(16.0))
    }

    @Test fun everyScreenNumberAndSettingCanBeReadAndSet() {
        var sc = ScreenConfig()
        for (s in Panel.SCREEN) {
            val v = s.valueAt(s.steps / 3)
            sc = Panel.set(sc, s.key, v)
            assertEquals(v, Panel.get(sc, s.key), s.key)
        }
        assertEquals(listOf(-30.0, -20.0, -10.0, 2.26, 2.13, 0.33, 0.4), Panel.SCREEN.map { Panel.get(sc, it.key) })
        var cfg = Config()
        for (s in Panel.GLOBAL) {
            val v = s.valueAt(s.steps - 1)
            cfg = Panel.set(cfg, s.key, v)
            assertEquals(v, Panel.get(cfg, s.key), s.key)
        }
        // what JSON keeps is what was set, under the desktop's names
        val back = Config.fromJson(cfg.copy(screens = listOf(sc)).toJson())
        assertEquals(sc, back.screens[0])
        assertEquals(69.5, back.fovDiagonal)
        assertEquals(79.5, back.ipdMm)
    }

    @Test fun changesAreLiveUnlessScreensOrConnectionsChange() {
        val a = Config(screens = Config.PRESETS["triple"]!!)
        assertEquals(ConfigChange.NONE, ConfigChange.of(a, a.copy()))
        assertEquals(ConfigChange.LIVE, ConfigChange.of(a, a.copy(screens = a.screens.map { it.copy(yaw = it.yaw + 1, enabled = false) })))
        assertEquals(ConfigChange.LIVE, ConfigChange.of(a, a.copy(mode = "follow", stereo = true, fovDiagonal = 50.0)))
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(a, a.copy(screens = a.screens.drop(1))))
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(a, a.copy(screens = a.screens.map { it.copy(widthPx = 2560, heightPx = 1440) })))
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(a, a.copy(screens = a.screens.map { it.copy(name = it.name + "!") })))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(a, a.copy(screens = a.screens.map { it.copy(source = "ssh:box") })))
        // a web page is a connection too (9.2): a new address loads it
        val web = a.copy(screens = a.screens.map { it.copy(source = "web:https://example.org/") })
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(a, web))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(web, web.copy(screens = web.screens.map { it.copy(source = "web:https://example.org/b") })))
        // and so is a PDF (9.5): another document opens it
        val pdf = a.copy(screens = a.screens.map { it.copy(source = "pdf:a.pdf") })
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(a, pdf))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(pdf, pdf.copy(screens = pdf.screens.map { it.copy(source = "pdf:b.pdf") })))
        // and a video (9.3)
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(pdf, pdf.copy(screens = pdf.screens.map { it.copy(source = "video:clip.mp4") })))
        // the phone's mirror (9.1) isn't a connection, but its screen is made on a rebuild: any new source rebuilds
        val mirror = a.copy(screens = a.screens.map { it.copy(source = "mirror") })
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(a, mirror))
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(mirror, a))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(a, a.copy(hosts = listOf(Host("box", "ssh", "10.0.0.2")))))
        // a remote screen whose index moves needs its connection remade
        val b = a.copy(screens = a.screens + ScreenConfig("Term", source = "ssh:box"))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(b, b.copy(screens = b.screens.drop(1))))
        assertEquals(ConfigChange.CONNECTIONS, ConfigChange.of(b, b.copy(screens = b.screens.map { it.copy(widthPx = 2560) })))
        assertEquals(ConfigChange.LIVE, ConfigChange.of(b, b.copy(screens = b.screens.map { it.copy(width = 2.0, distance = 3.0) })))
        assertEquals(ConfigChange.SCREENS, ConfigChange.of(b, b.copy(screens = b.screens.dropLast(2) + b.screens.last().let { listOf(ScreenConfig("x"), it) })))
    }

    @Test fun newScreensAndPresets() {
        val one = listOf(ScreenConfig("A", yaw = 70.0))
        assertEquals(ScreenConfig("Screen 2", yaw = 90.0), Panel.newScreen(one))
        assertEquals("Screen 1", Panel.newScreen(emptyList()).name)
        assertEquals(listOf("Left", "Center", "Right"), Panel.preset(Config(), "triple").screens.map { it.name })
    }

    @Test fun theRoomMapPlacesPicksAndDragsScreens() {
        val map = RoomMap(900.0, 620.0)
        val ahead = ScreenConfig("Ahead", distance = 2.0, width = 1.0)
        val (hx, hy) = map.handle(ahead)
        assertEquals(450.0, hx, 1e-9)
        assertEquals(620.0 - 40 - 2.0 * 620 / 4.2, hy, 1e-9)
        // positive yaw is to the right, as on the desktop
        val right = ahead.copy(yaw = 90.0)
        val (rx, ry) = map.handle(right)
        assertEquals(450.0 + 2.0 * 620 / 4.2, rx, 1e-9)
        assertEquals(580.0, ry, 1e-9)
        // a curved screen bows towards the viewer at its ends
        val curved = map.points(ahead.copy(curvature = 1.0))
        assertTrue(curved.first().second > curved[curved.size / 2].second)
        assertEquals(curved.first().first, -curved.last().first, 1e-9)

        assertEquals(1, map.pick(listOf(ahead, right), rx + 5, ry - 5))
        assertNull(map.pick(listOf(ahead, right), 10.0, 10.0))

        // dragged to 30° right, 3 m away: it keeps its apparent size
        val s = map.scale
        val moved = map.drag(ahead, 450.0 + 3 * s * kotlin.math.sin(rad(30.0)), 580.0 - 3 * s * kotlin.math.cos(rad(30.0)))
        assertEquals(30.0, moved.yaw)
        assertEquals(3.0, moved.distance)
        assertEquals(1.5, moved.width)
        // and no nearer than 0.4 m, yaw to half a degree
        val close = map.drag(ahead, 451.0, 579.0)
        assertEquals(0.4, close.distance)
        assertTrue(abs(close.yaw * 2 - kotlin.math.round(close.yaw * 2)) < 1e-9)
        // a narrow screen (a phone's, 0.28 m at 1.6 m) keeps its apparent size all the way in: it
        // used to stop shrinking at 0.2 m wide, 1.14 m away, and grow on the glasses from there
        val phone = ahead.copy(width = 0.28, distance = 1.6)
        for (d in listOf(1.6, 1.2, 1.0, 0.8, 0.6, 0.4)) {
            val m = map.drag(phone, 450.0, 580.0 - d * s)
            assertEquals(d, m.distance, 1e-9)
            assertEquals(0.28 / 1.6, m.width / m.distance, 0.002, "apparent size at $d m")
        }
        // nearer than 0.4 m it turns about the viewer at 0.4 m, at the same size
        val turned = map.drag(phone, 450.0 + 0.2 * s, 580.0 - 0.2 * s)
        assertEquals(0.4, turned.distance)
        assertEquals(45.0, turned.yaw)
        assertEquals(0.07, turned.width, 1e-9)
        assertEquals(1.2, map.resize(ahead, 1.2).width)
        assertEquals(0.2, map.resize(ahead, 0.01).width)
    }
}
