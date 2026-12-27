package dev.arcdesk.app

import dev.arcdesk.app.gl.Hud
import org.junit.Assert.assertEquals
import org.junit.Test

class HudSpecTest {
    @Test fun emptyMeansNoOverlay() {
        assertEquals(Hud(), ArcDeskService.parseHud(null))
        assertEquals(Hud(), ArcDeskService.parseHud(""))
    }

    @Test fun everyPartIsRead() {
        assertEquals(
            Hud(calibrating = 0.5, trackerLost = true, following = true, flashUntil = Double.MAX_VALUE),
            ArcDeskService.parseHud("lost, following,calibrating=0.5,flash"),
        )
    }

    @Test fun unknownPartsAreIgnored() {
        assertEquals(Hud(following = true), ArcDeskService.parseHud("following,sparkles,calibrating=x"))
    }
}
