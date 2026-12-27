package dev.arcdesk.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SourceTest {
    @Test fun parsesEveryForm() {
        val cases = mapOf(
            "virtual" to Source.Virtual,
            "test" to Source.Test,
            "mirror" to Source.Mirror,
            "display:main" to Source.Display("main"),
            "display:SmartGlasses" to Source.Display("SmartGlasses"),
            "vnc:work-mac" to Source.Vnc("work-mac"),
            "vnc:work-mac#2" to Source.Vnc("work-mac", 2),
            "ssh:build.box_1" to Source.Ssh("build.box_1"),
            "web:https://example.com/a?b=c#frag" to Source.Web("https://example.com/a?b=c#frag"),
            "video:content://media/external/video/media/42" to Source.Video("content://media/external/video/media/42"),
            "app:org.mozilla.firefox" to Source.App("org.mozilla.firefox"),
            "pdf:content://com.android.providers.downloads.documents/document/msf%3A31" to
                Source.Pdf("content://com.android.providers.downloads.documents/document/msf%3A31"),
            "pdf:manuals/xp8.pdf" to Source.Pdf("manuals/xp8.pdf"),
        )
        for ((s, want) in cases) {
            assertEquals(want, Source.parse(s), s)
            assertEquals(s, want.format(), "format of $s")
        }
    }

    @Test fun malformedSourcesAreKeptVerbatim() {
        for (s in listOf("", "virtual:x", "display:", "vnc:", "vnc:#1", "vnc:mac#", "vnc:mac#-1", "vnc:mac#1x",
                         "vnc:bad host", "ssh:", "ssh:a b", "web:", "pdf:", "pdf: ", "app:notapackage", "app:1bad.pkg", "rdp:host", "VNC:mac")) {
            val src = Source.parse(s)
            assertEquals(Source.Unknown(s), src, s)
            assertEquals(s, src.format())
        }
    }
}

class ConfigModelTest {
    private val desk = Config(
        hosts = listOf(
            Host("work-mac", "vnc", "mac.local", security = "ard", viaSsh = "jump", wolMac = "aa:bb:cc:dd:ee:ff"),
            Host("jump", "ssh", "mac.local", user = "me"),
        ),
        workspaces = listOf(Workspace("Desk", "anchored", listOf(
            ScreenConfig("Left", "vnc:work-mac#0", yaw = -38.0),
            ScreenConfig("Shell", "ssh:jump", yaw = 38.0),
        ))),
        gazeFocus = false,
        refreshCap = 60,
    )

    @Test fun androidFieldsRoundTrip() {
        val back = Config.fromJson(desk.toJson())
        assertEquals(desk, back)
        assertEquals(5900, back.host("work-mac")!!.effectivePort)
        assertEquals(22, back.host("jump")!!.effectivePort)
    }

    @Test fun unknownKeysSurviveRoundTrip() {
        val src = """{"mode":"follow","present":"layer","hotkeys":{"recenter":"ctrl+alt+r"},"future_key":[1,2],
                      "screens":[{"name":"A","source":"vnc:x","window_title":"keep me"}],
                      "hosts":[{"id":"x","address":"h"}]}"""
        val c = Config.fromJson(src)
        assertEquals(Mode.FOLLOW, c.poseSettings().mode)
        assertEquals(setOf("present", "hotkeys", "future_key"), c.extras.keys)
        assertEquals(JsonPrimitive("keep me"), c.screens[0].extras["window_title"])
        val out = Config.json.parseToJsonElement(c.toJson()).jsonObject
        assertEquals(JsonPrimitive("layer"), out["present"])
        assertEquals("ctrl+alt+r", (out["hotkeys"]!!.jsonObject["recenter"] as JsonPrimitive).content)
        assertEquals(c, Config.fromJson(c.toJson()))
    }

    @Test fun openWorkspaceAppliesScreensAndMode() {
        val opened = desk.copy(mode = "follow").openWorkspace("Desk")
        assertEquals(listOf("Left", "Shell"), opened.screens.map { it.name })
        assertEquals("anchored", opened.mode)
        assertFailsWith<NoSuchElementException> { desk.openWorkspace("Nope") }
    }

    @Test fun workspacesAreSavedOpenedAndRemoved() {
        val opened = desk.openWorkspace("Desk")
        assertEquals("Desk", opened.currentWorkspace)
        assertEquals(null, desk.currentWorkspace)
        // a moved screen: no workspace is open any more, until it is saved again
        val moved = opened.copy(screens = opened.screens.map { it.copy(yaw = it.yaw + 5) })
        assertEquals(null, moved.currentWorkspace)
        val saved = moved.saveWorkspace(" Desk ")
        assertEquals(listOf("Desk"), saved.workspaces.map { it.name })
        assertEquals("Desk", saved.currentWorkspace)
        assertEquals(listOf(-33.0, 43.0), saved.workspaces[0].screens.map { it.yaw })
        // another name is added at the end, with the mode
        val two = saved.copy(screens = Config.PRESETS["single"]!!, mode = "follow").saveWorkspace("Reading")
        assertEquals(listOf("Desk", "Reading"), two.workspaces.map { it.name })
        assertEquals("follow", two.workspaces[1].mode)
        assertEquals("Reading", two.currentWorkspace)
        assertEquals("Desk", two.openWorkspace("Desk").currentWorkspace)
        assertEquals("anchored", two.openWorkspace("Desk").mode)
        // a workspace that sets a mode isn't open in another mode
        assertEquals(null, two.openWorkspace("Desk").copy(mode = "follow").currentWorkspace)
        assertEquals(listOf("Reading"), two.removeWorkspace("Desk").workspaces.map { it.name })
        assertEquals(two, Config.fromJson(two.toJson()))
        assertFailsWith<IllegalArgumentException> { desk.saveWorkspace("  ") }
    }

    @Test fun problemsFindsBrokenReferences() {
        assertEquals(emptyList(), desk.problems())
        assertEquals(emptyList(), Config().problems())
        val bad = desk.copy(
            hosts = desk.hosts + Host("work-mac", "vnc") + Host("odd", "rdp") + Host("tunnelled", "vnc", viaSsh = "work-mac") +
                Host("sleepy", "vnc", wolMac = "02:00:5e:10:00") + Host("woken", "vnc", wolMac = "02-00-5E-10-00-A1"),
            screens = listOf(
                ScreenConfig("Gone", "vnc:missing"),
                ScreenConfig("Wrong", "ssh:work-mac"),
                ScreenConfig("Junk", "vnc:"),
            ),
        )
        val p = bad.problems()
        assertTrue(p.any { "duplicate host id \"work-mac\"" in it }, p.toString())
        assertTrue(p.any { "unknown kind \"rdp\"" in it }, p.toString())
        assertTrue(p.any { "via_ssh \"work-mac\" is not an SSH host" in it }, p.toString())
        assertTrue(p.any { "no host \"missing\"" in it }, p.toString())
        assertTrue(p.any { "host \"work-mac\" is vnc, not ssh" in it }, p.toString())
        assertTrue(p.any { "unrecognised source \"vnc:\"" in it }, p.toString())
        assertTrue(p.any { "host \"sleepy\": wol_mac \"02:00:5e:10:00\" is not a MAC address" in it }, p.toString())
        assertEquals(7, p.size, p.toString())
    }

    @Test fun presetsCoverDesktopNames() {
        assertEquals(setOf("single", "big", "ultrawide", "triple", "stack", "mirror", "test"), Config.PRESETS.keys)
        assertEquals(Source.Mirror, Config.PRESETS["mirror"]!![0].sourceSpec)
    }
}
