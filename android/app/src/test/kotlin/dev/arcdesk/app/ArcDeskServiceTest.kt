package dev.arcdesk.app

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowLooper

/**
 * The service's display handling (execution plan 5.1) without a device: GL doesn't run under
 * Robolectric, so these check which display gets the Presentation and when, not what it draws.
 * The emulator and phone check (testinfra/device/check-presentation.sh) covers the drawing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArcDeskServiceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val displays = context.getSystemService(DisplayManager::class.java)

    private fun addGlasses(name: String = "SmartGlasses"): Int {
        val id = ShadowDisplayManager.addDisplay("w1920dp-h1080dp")
        val d = displays.getDisplay(id)
        shadowOf(d).setName(name)
        shadowOf(d).setFlags(Display.FLAG_PRESENTATION)
        return id
    }

    private fun shownPresentation(): Presentation? =
        (ShadowDialog.getLatestDialog() as? Presentation)?.takeIf { it.isShowing }

    @Test fun drawsOnTheGlassesWhenStarted() {
        val id = addGlasses()
        val service = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        val p = shownPresentation()
        assertNotNull(p)
        assertEquals(id, p!!.display.displayId)
        val text = service.statusText()
        assertTrue(text, "presentation=shown display=$id" in text)
        assertTrue(text, "display $id \"SmartGlasses\" presentation" in text)
        assertNotNull(shadowOf(service).lastForegroundNotification)
    }

    @Test fun aRecordingInFilesIsReadAndAMissingOneIsReported() {
        addGlasses()
        val rec = java.io.File(context.filesDir, "rec.adim")
        rec.writeBytes(
            dev.arcdesk.core.Adim.header() + (1..300).map {
                dev.arcdesk.core.Adim.imuFrame(it * 2_000_000L, dev.arcdesk.core.Vec3.ZERO, dev.arcdesk.core.Vec3(0.0, 9.8, 0.0))
            }.reduce { a, b -> a + b },
        )
        fun start(name: String) = android.content.Intent(context, ArcDeskService::class.java)
            .putExtra("replay", name).putExtra("replayStep", 30)
        val ok = Robolectric.buildService(ArcDeskService::class.java, start("rec.adim")).create().startCommand(0, 1).get()
        assertTrue(ok.statusText(), "replay=rec.adim" in ok.statusText())
        ok.onStartCommand(start("missing.adim"), 0, 2)
        assertTrue(ok.statusText(), "replay=unreadable (" in ok.statusText())
        assertNotNull(shownPresentation())                 // drawing goes on, unsteered
    }

    @Test fun waitsWhenThereIsNoExternalDisplay() {
        val service = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        assertEquals(null, shownPresentation())
        assertTrue(service.statusText(), "presentation=none" in service.statusText())
    }

    @Test fun followsTheGlassesBeingUnpluggedAndPluggedBackIn() {
        val service = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        val first = addGlasses()
        ShadowLooper.idleMainLooper()
        assertEquals(first, shownPresentation()?.display?.displayId)

        ShadowDisplayManager.removeDisplay(first)
        ShadowLooper.idleMainLooper()
        assertTrue(service.statusText(), "presentation=none" in service.statusText())

        val second = addGlasses()
        ShadowLooper.idleMainLooper()
        assertEquals(second, shownPresentation()?.display?.displayId)
    }

    /**
     * Android cancels a Presentation when its display changes size (`Presentation.handleDisplayChanged`),
     * as the glasses' does between 2D and side-by-side 3D. Robolectric doesn't, so this cancels it the
     * same way; the emulator check resizes a real display.
     */
    @Test fun showsItAgainWhenAndroidTakesItDown() {
        val id = addGlasses()
        val service = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
        val before = shownPresentation()!!
        before.cancel()
        ShadowLooper.idleMainLooper()
        val after = shownPresentation()
        assertNotNull("a new presentation is shown", after)
        assertTrue(after !== before)
        assertEquals(id, after!!.display.displayId)
        assertTrue(service.statusText(), "presentation=shown display=$id" in service.statusText())
    }

    @Test fun aConfigReloadedAtStartReachesTheRunningTrackers() {
        // the phone's sensor steers (L7), in anchored mode
        addGlasses()
        val f = java.io.File(context.filesDir, "config.json")
        f.writeText(dev.arcdesk.core.Config(tracker = "phone", mode = "anchored").toJson())
        val controller = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1)
        val service = controller.get()
        assertTrue(service.statusText(), "steering usb=- phone=anchored bridge=-" in service.statusText())
        // a new config file, and the app started again (as a check does): the tracker keeps running,
        // and now draws locked. It used to stay anchored, so the head still moved the screens.
        f.writeText(dev.arcdesk.core.Config(tracker = "phone", mode = "locked").toJson())
        controller.startCommand(0, 2)
        assertTrue(service.statusText(), "steering usb=- phone=locked bridge=-" in service.statusText())
    }

    @Test fun stoppingTheServiceTakesThePresentationDown() {
        addGlasses()
        val controller = Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1)
        val p = shownPresentation()!!
        controller.destroy()
        assertEquals(false, p.isShowing)
    }
}
