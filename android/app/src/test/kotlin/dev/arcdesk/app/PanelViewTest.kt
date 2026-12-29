package dev.arcdesk.app

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import androidx.test.core.app.ApplicationProvider
import dev.arcdesk.app.ui.Colours
import dev.arcdesk.app.ui.PanelView
import dev.arcdesk.core.ScreenConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The control panel (execution plan 5.9) on the service, without a device: its views edit the
 * service's config, live where they can, and the edits are saved. The emulator check
 * (testinfra/device/check-panel.py) taps the real views and looks at the glasses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PanelViewTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun service(screens: List<ScreenConfig>): ArcDeskService {
        File(context.filesDir, "config.json").writeText(dev.arcdesk.core.Config(screens = screens).toJson())
        return Robolectric.buildService(ArcDeskService::class.java).create().startCommand(0, 1).get()
    }

    private fun panel(s: ArcDeskService): PanelView = PanelView(context) { s }.also {
        it.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
        it.layout(0, 0, 1080, 2400)
        it.refresh()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun <T : View> PanelView.find(tag: String): T = findViewWithTag(tag) ?: throw AssertionError("no view tagged $tag")

    @Test fun slidersAndTheShownBoxEditTheScreenLive() {
        val s = service(dev.arcdesk.core.Config.PRESETS["triple"]!!)
        val p = panel(s)
        p.find<Button>("chip.1").performClick()
        idle()
        val yaw = p.find<SeekBar>("screen.yaw")
        assertEquals(180, yaw.progress)                     // Center, yaw 0, on a slider from -90 to 90
        yaw.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        val stepped = s.currentConfig.screens[1].yaw
        assertTrue("yaw $stepped", stepped > 0)
        assertEquals(0.0, s.currentConfig.screens[0].yaw + 38, 1e-9)       // the others stay
        p.find<CheckBox>("screen.enabled").performClick()
        assertFalse(s.currentConfig.screens[1].enabled)
        assertEquals(2, s.liveEdits)
        assertEquals(0, s.rebuilds)
        // saved shortly after
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        val saved = dev.arcdesk.core.Config.fromJson(File(context.filesDir, "config.json").readText())
        assertEquals(stepped, saved.screens[1].yaw, 1e-9)
        assertFalse(saved.screens[1].enabled)
    }

    @Test fun workspacesAreSavedAndOpenedInOneTap() {
        val s = service(dev.arcdesk.core.Config.PRESETS["triple"]!!)
        val p = panel(s)
        // the triple layout, moved, saved as "Desk"
        p.find<Button>("chip.1").performClick()
        idle()
        p.find<SeekBar>("screen.yaw").onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        val desk = s.currentConfig.screens
        p.find<android.widget.EditText>("workspace.name").setText("Desk")
        p.find<Button>("workspace.save").performClick()
        idle()
        assertEquals(listOf("Desk"), s.currentConfig.workspaces.map { it.name })
        assertEquals("Desk", s.currentConfig.currentWorkspace)
        // another layout under the next default name
        p.find<Button>("preset.single").performClick()
        p.find<android.widget.EditText>("workspace.name").setText("")
        p.find<Button>("workspace.save").performClick()
        p.refresh()
        idle()
        assertEquals(listOf("Desk", "Workspace 2"), s.currentConfig.workspaces.map { it.name })
        assertEquals(1, s.currentConfig.screens.size)
        // one tap on "Desk" brings its three screens back where they were, and shows it as open
        val desks = p.find<Button>("workspace.Desk")
        desks.performClick()
        p.refresh()
        idle()
        assertEquals(desk, s.currentConfig.screens)
        assertEquals("Desk", s.currentConfig.currentWorkspace)
        assertEquals(Colours.ACCENT, p.find<Button>("workspace.Desk").currentTextColor)
        assertEquals("Desk", p.find<android.widget.EditText>("workspace.name").text.toString())
        // Remove takes the named one away
        p.find<Button>("workspace.remove").performClick()
        p.refresh()
        idle()
        assertEquals(listOf("Workspace 2"), s.currentConfig.workspaces.map { it.name })
        assertEquals(null, p.findViewWithTag<View>("workspace.Desk"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        assertEquals(listOf("Workspace 2"), dev.arcdesk.core.Config.fromJson(File(context.filesDir, "config.json").readText()).workspaces.map { it.name })
    }

    @Test fun trackingSettingsModesAndStereo() {
        val s = service(listOf(ScreenConfig("Main")))
        val p = panel(s)
        p.find<Button>("chip.tracking").performClick()
        idle()
        val fov = p.find<SeekBar>("global.fov_diagonal")
        fov.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        assertTrue(s.currentConfig.fovDiagonal < 46.0)
        p.find<Button>("mode.follow").performClick()
        assertEquals("follow", s.currentConfig.mode)
        p.find<Button>("action.stereo").performClick()
        assertTrue(s.currentConfig.stereo)
        p.find<Button>("action.hide").performClick()
        assertTrue(s.hidden)
        assertEquals(3, s.liveEdits)
        assertTrue(s.statusText().contains("mode=follow stereo=true"))
        // L7 (12.5): steer by the phone's own sensor (Robolectric's phone has none, and says so)
        p.find<CheckBox>("global.phone_tracker").performClick()
        idle()
        assertEquals("phone", s.currentConfig.tracker)
        assertTrue(s.statusText(), s.statusText().contains("phoneTracker connected=false samples=0"))
        p.find<CheckBox>("global.phone_tracker").performClick()
        idle()
        assertEquals("auto", s.currentConfig.tracker)
        assertFalse(s.statusText().contains("phoneTracker"))
    }

    @Test fun aScreenDraggedOnTheMapAtOnceWhileTheTrackingSettingsShowDoesntCrash() {
        val s = service(listOf(ScreenConfig("Main", distance = 2.0)))
        val p = panel(s)
        p.find<Button>("chip.tracking").performClick()
        idle()
        val map = p.find<View>("map") as dev.arcdesk.app.ui.RoomMapView
        val (hx, hy) = map.map.handle(s.currentConfig.screens[0])
        val t = SystemClock.uptimeMillis()
        // down and move before the selection's rebuild has run: the tracking rows are still showing
        map.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, hx.toFloat(), hy.toFloat(), 0))
        map.dispatchTouchEvent(MotionEvent.obtain(t, t + 10, MotionEvent.ACTION_MOVE, hx.toFloat() + 40, hy.toFloat(), 0))
        map.dispatchTouchEvent(MotionEvent.obtain(t, t + 20, MotionEvent.ACTION_UP, hx.toFloat() + 40, hy.toFloat(), 0))
        idle()
        assertTrue(s.currentConfig.screens[0].yaw > 0.5)
        p.find<SeekBar>("screen.yaw")                       // the screen's rows now
    }

    @Test fun draggingOnTheMapMovesAScreenAndAddingOneRebuilds() {
        val s = service(listOf(ScreenConfig("Main", distance = 2.0)))
        val p = panel(s)
        val map = p.find<View>("map")
        val m = (map as dev.arcdesk.app.ui.RoomMapView).map
        val (hx, hy) = m.handle(s.currentConfig.screens[0])
        val t = SystemClock.uptimeMillis()
        // 3 m away, 30° to the right
        val tx = m.originX + 3 * m.scale * kotlin.math.sin(Math.toRadians(30.0))
        val ty = m.originY - 3 * m.scale * kotlin.math.cos(Math.toRadians(30.0))
        for ((action, x, y) in listOf(Triple(MotionEvent.ACTION_DOWN, hx, hy), Triple(MotionEvent.ACTION_MOVE, (hx + tx) / 2, (hy + ty) / 2),
                                       Triple(MotionEvent.ACTION_MOVE, tx, ty), Triple(MotionEvent.ACTION_UP, tx, ty))) {
            map.dispatchTouchEvent(MotionEvent.obtain(t, t, action, x.toFloat(), y.toFloat(), 0))
        }
        val sc = s.currentConfig.screens[0]
        assertEquals(30.0, sc.yaw, 0.5)
        assertEquals(3.0, sc.distance, 0.02)
        assertEquals(1.0, sc.width, 0.02)                    // as wide as before: smaller on the glasses
        p.find<Button>("chip.add").performClick()
        idle()
        assertEquals(listOf("Main", "Screen 2"), s.currentConfig.screens.map { it.name })
        assertEquals(1, s.rebuilds)
        p.find<Button>("screen.remove").performClick()
        idle()
        assertEquals(listOf("Main"), s.currentConfig.screens.map { it.name })
        assertEquals(2, s.rebuilds)
    }

    @Test fun theMirrorLayoutAsksToCaptureThePhoneAtOnce() {
        val s = service(dev.arcdesk.core.Config.PRESETS["single"]!!)
        var asked = 0
        val p = PanelView(context, askMirror = { asked++ }) { s }.also {
            it.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
            it.layout(0, 0, 1080, 2400)
            it.refresh()
            idle()
        }
        // before the fix nothing showed on the glasses until the screen's own button was found
        p.find<Button>("preset.mirror").performClick()
        idle()
        assertEquals(listOf("mirror"), s.currentConfig.screens.map { it.source })
        assertEquals(1, asked)
        // the same layout again, or another edit: no second dialog (the screen's button stays for that)
        p.find<Button>("preset.mirror").performClick()
        p.find<SeekBar>("screen.yaw").onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        idle()
        assertEquals(1, asked)
        assertTrue(p.findViewWithTag<View>("screen.mirror") != null)
        // a screen whose source is typed as "mirror" asks too
        p.find<Button>("preset.single").performClick()
        idle()
        p.find<android.widget.EditText>("screen.source").apply { setText("mirror"); onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE) }
        idle()
        assertEquals("mirror", s.currentConfig.screens[0].source)
        assertEquals(2, asked)
    }
}
