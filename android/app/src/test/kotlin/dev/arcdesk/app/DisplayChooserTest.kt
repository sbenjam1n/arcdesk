package dev.arcdesk.app

import dev.arcdesk.app.display.DisplayChooser
import dev.arcdesk.app.display.DisplayInfo
import dev.arcdesk.app.display.DisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayChooserTest {
    private val phone = display(0, "Built-in Screen", presentation = false, DisplayMode(1, 1080, 2400, 60f))
    private val emulator = display(2, "Emulator 2D Display", presentation = true, DisplayMode(2, 1920, 1080, 60f))
    private val glasses = display(
        3, "SmartGlasses", presentation = true,
        DisplayMode(5, 1920, 1080, 60f), DisplayMode(6, 1920, 1080, 120f), DisplayMode(7, 3840, 1080, 60f),
    )
    private val projector = display(4, "HDMI Projector", presentation = true, DisplayMode(8, 3840, 2160, 30f))

    private fun display(id: Int, name: String, presentation: Boolean, vararg modes: DisplayMode) =
        DisplayInfo(id, name, presentation, modes.first().id, modes.toList())

    @Test fun thePhoneScreenIsNeverChosen() {
        assertNull(DisplayChooser.chooseDisplay(listOf(phone)))
        assertNull(DisplayChooser.chooseDisplay(listOf(phone.copy(presentation = true))))
    }

    @Test fun displaysThatAreNotForPresentationsAreSkipped() {
        assertNull(DisplayChooser.chooseDisplay(listOf(phone, emulator.copy(presentation = false))))
    }

    @Test fun theAppsOwnDisplaysAreNeverChosen() {
        // the phone's mirror: a presentation display with more pixels than the glasses (9.1)
        val mirror = display(12, "arcdesk-mirror-0", presentation = true, DisplayMode(9, 1080, 2400, 60f))
        assertEquals(2, DisplayChooser.chooseDisplay(listOf(phone, emulator, mirror))?.id)
        assertEquals(2, DisplayChooser.chooseDisplay(listOf(phone, emulator, mirror), rememberedName = "arcdesk-mirror-0")?.id)
        assertNull(DisplayChooser.chooseDisplay(listOf(phone, mirror)))
    }

    @Test fun anyPresentationDisplayWhenThereAreNoGlasses() {
        assertEquals(2, DisplayChooser.chooseDisplay(listOf(phone, emulator))?.id)
    }

    @Test fun knownGlassesWinOverABiggerDisplay() {
        assertEquals(3, DisplayChooser.chooseDisplay(listOf(phone, projector, glasses, emulator))?.id)
    }

    @Test fun theUsersEarlierChoiceWinsOverKnownGlasses() {
        assertEquals(4, DisplayChooser.chooseDisplay(listOf(phone, glasses, projector), rememberedName = "HDMI Projector")?.id)
    }

    @Test fun glassesNamesAreMatchedLoosely() {
        for (n in listOf("SmartGlasses", "RayNeo Air 3s", "XREAL One", "nreal light")) assertEquals(n, true, DisplayChooser.looksLikeGlasses(n))
        assertEquals(false, DisplayChooser.looksLikeGlasses("HDMI"))
    }

    @Test fun flatModeIsTheFastest16by9() {
        assertEquals(6, DisplayChooser.chooseMode(glasses)?.id)          // 1920x1080 at 120 Hz, not 3840x1080
    }

    @Test fun stereoModeIsTheSideBySideOne() {
        assertEquals(7, DisplayChooser.chooseMode(glasses, stereo = true)?.id)
    }

    @Test fun noSideBySideModeKeepsTheCurrentOne() {
        assertEquals(2, DisplayChooser.chooseMode(emulator, stereo = true)?.id)
    }
}
